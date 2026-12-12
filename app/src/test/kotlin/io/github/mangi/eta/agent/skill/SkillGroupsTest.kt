package io.github.mangi.eta.agent.skill

import io.github.mangi.eta.R
import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SkillGroupsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After
    fun tearDown() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @Test
    fun defaultGroupsFollowManifestWhileUserSkillsIncludingNameCollisionsStayUngrouped() {
        val root = temporaryFolder.newFolder("default-groups")
        val manifest = manifestSkills()
        val collisionId = manifest.first { it.optBoolean("indexFromManifest") }.getString("id")
        writeSkill(root, collisionId)
        writeSkill(root, "user-skill")
        val index = SkillIndexService(context, root)

        val snapshot = index.listGroupedSkillsForManagement()

        assertEquals(BuiltinSkillGroup.entries.map { it.id }, snapshot.groups.map { it.id })
        assertTrue(snapshot.groups.all { it.name.isEmpty() })
        assertEquals(snapshot.skills.map { it.id }.toSet(), snapshot.groups.flatMap { it.skillIds }.toSet())
        manifest.filter { it.getString("id") != collisionId }.forEach { builtin ->
            assertEquals(builtin.getString("groupId"), groupFor(snapshot, builtin.getString("id")))
        }
        assertEquals(BuiltinSkillGroup.UNGROUPED.id, groupFor(snapshot, collisionId))
        assertEquals(BuiltinSkillGroup.UNGROUPED.id, groupFor(snapshot, "user-skill"))
        assertEquals(USER_SKILL_SOURCE, snapshot.skills.single { it.id == collisionId }.source)
    }

    @Test
    fun runSnapshotReadsDefaultGroupsWithoutSeedingAndUsesLocalizedNamesForSearch() {
        val root = temporaryFolder.newFolder("read-only-groups")
        writeSkill(root, "user-alpha")
        val index = SkillIndexService(context, root)
        val initial = index.contextForRun()
        assertTrue(runBlocking(Dispatchers.IO) { EtaDatabase.get(context).skillDao().groups().isEmpty() })
        val mobile = context.getString(R.string.maple_skills_group_mobile)
        assertEquals(mobile, initial.groups.single { it.id == BuiltinSkillGroup.MOBILE.id }.name)

        index.moveSkillToGroup("user-alpha", BuiltinSkillGroup.MOBILE.id)
        val moved = index.contextForRun()
        val result = SkillDiscovery.search(moved.installedSkills, moved.groups, "user-alpha", mobile, 0, 50)
        assertEquals("user-alpha", result.entries.single().id)
        assertEquals(mobile, result.groupsBySkill.getValue("user-alpha").name)
        assertTrue(runBlocking(Dispatchers.IO) { EtaDatabase.get(context).skillDao().groups().all { it.name.isEmpty() } })
    }

    @Test
    fun customGroupMembershipAndGroupOrderSurviveDatabaseReopenAndDefaultSeeding() {
        val root = temporaryFolder.newFolder("persist-groups")
        writeSkill(root, "user-alpha")
        writeSkill(root, "user-beta")
        val index = SkillIndexService(context, root)
        val customId = index.createSkillGroup("  My tools  ")
        index.moveSkillToGroup("user-alpha", customId)
        index.moveSkillToGroup("user-beta", customId)
        index.moveSkillGroup(customId, Int.MIN_VALUE)
        val expected = index.listGroupedSkillsForManagement()
        assertEquals(customId, expected.groups.first().id)
        assertEquals("My tools", expected.groups.first().name)
        assertEquals(listOf("user-alpha", "user-beta"), expected.groups.first().skillIds)

        EtaDatabase.closeForTests()
        val restored = SkillIndexService(context, root).listGroupedSkillsForManagement(forceRefresh = true)

        assertEquals(expected.groups, restored.groups)
        val reopenedIndex = SkillIndexService(context, root)
        reopenedIndex.moveSkillGroup(customId, -1)
        assertEquals(customId, reopenedIndex.listGroupedSkillsForManagement().groups.first().id)
        reopenedIndex.moveSkillGroup(customId, Int.MAX_VALUE)
        assertEquals(customId, reopenedIndex.listGroupedSkillsForManagement().groups.last().id)
        assertEquals(customId, groupFor(reopenedIndex.listGroupedSkillsForManagement(), "user-alpha"))
    }

    @Test
    fun batchSwitchChangesOnlyRequestedGroupAndRuntimeUsesSameEnabledStateWithoutUnpacking() {
        val root = temporaryFolder.newFolder("group-enabled")
        val first = SkillIndexService(context, root)
        val second = SkillIndexService(context, root)
        val before = first.listGroupedSkillsForManagement()
        val archiveIds = manifestSkills().filter { it.optBoolean("indexFromManifest") }.map { it.getString("id") }.toSet()
        val group = before.groups.first { it.skillIds.size >= 2 && it.skillIds.any { id -> id in archiveIds } }
        val affected = group.skillIds.toSet()
        val unaffected = before.skills.filter { it.id !in affected }

        second.setSkillGroupEnabled(group.id, false)

        assertTrue(first.listInstalledSkills().none { it.id in affected })
        group.skillIds.forEach { assertNull(first.findInstalledSkill(it)) }
        val after = first.listGroupedSkillsForManagement()
        assertTrue(after.skills.filter { it.id in affected }.all { !it.enabled })
        unaffected.forEach { entry -> assertEquals(entry.enabled, after.skills.single { it.id == entry.id }.enabled) }
        assertTrue(manifestSkills().filter { it.optBoolean("indexFromManifest") }.all {
            !File(root, it.getString("id")).exists()
        })

        second.setSkillGroupEnabled(group.id, true)

        assertTrue(first.listInstalledSkills().map { it.id }.containsAll(affected))
        val firstArchiveId = manifestSkills().first {
            it.getString("id") in affected && it.optBoolean("indexFromManifest")
        }.getString("id")
        assertNotNull(first.findInstalledSkill(firstArchiveId))
    }

    @Test
    fun explicitMoveWinsOverManifestDefaultsAndSurvivesRemoveAndReinstall() {
        val root = temporaryFolder.newFolder("move-builtin")
        val index = SkillIndexService(context, root)
        val builtin = manifestSkills().first { it.optBoolean("indexFromManifest") }
        val skillId = builtin.getString("id")
        val customId = index.createSkillGroup("Selected tools")
        index.moveSkillToGroup(skillId, customId)

        assertEquals(customId, groupFor(index.listGroupedSkillsForManagement(forceRefresh = true), skillId))
        assertTrue(index.deleteSkill(skillId))
        index.setSkillGroupEnabled(customId, true)
        assertFalse(index.listGroupedSkillsForManagement().skills.single { it.id == skillId }.installed)
        assertEquals(customId, groupFor(index.listGroupedSkillsForManagement(), skillId))
        index.installBuiltinSkill(skillId)

        EtaDatabase.closeForTests()
        val restored = SkillIndexService(context, root).listGroupedSkillsForManagement(forceRefresh = true)
        assertEquals(customId, groupFor(restored, skillId))
        assertTrue(restored.skills.single { it.id == skillId }.installed)
    }

    @Test
    fun emptyGroupSwitchDoesNotCreateHiddenEnableStateForFutureMembers() {
        val root = temporaryFolder.newFolder("empty-group")
        writeSkill(root, "future-member")
        val index = SkillIndexService(context, root)
        val groupId = index.createSkillGroup("Empty")
        assertTrue(index.listGroupedSkillsForManagement().groups.single { it.id == groupId }.skillIds.isEmpty())
        val before = registry()

        index.setSkillGroupEnabled(groupId, false)
        index.setSkillGroupEnabled(groupId, true)

        assertEquals(before, registry())
        index.moveSkillToGroup("future-member", groupId)
        assertTrue(index.listGroupedSkillsForManagement().skills.single { it.id == "future-member" }.enabled)
        index.setSkillGroupEnabled(groupId, false)
        assertNull(index.findInstalledSkill("future-member"))
        assertEquals(groupId, groupFor(index.listGroupedSkillsForManagement(), "future-member"))
    }

    @Test
    fun failedBatchSwitchRollsBackAllMemberRegistryChanges() {
        val root = temporaryFolder.newFolder("atomic-group-switch")
        writeSkill(root, "group-alpha")
        writeSkill(root, "group-beta")
        val index = SkillIndexService(context, root)
        val groupId = index.createSkillGroup("Atomic")
        index.moveSkillToGroup("group-alpha", groupId)
        index.moveSkillToGroup("group-beta", groupId)
        val before = registry()
        runBlocking(Dispatchers.IO) {
            EtaDatabase.get(context).openHelper.writableDatabase.execSQL(
                "CREATE TRIGGER reject_group_beta BEFORE INSERT ON skill_registry " +
                    "WHEN NEW.skill_id = 'group-beta' AND NEW.enabled = 0 " +
                    "BEGIN SELECT RAISE(ABORT, 'test group update failure'); END"
            )
        }

        assertThrows(Exception::class.java) { index.setSkillGroupEnabled(groupId, false) }

        assertEquals(before, registry())
        val after = index.listGroupedSkillsForManagement()
        assertTrue(after.skills.filter { it.id in setOf("group-alpha", "group-beta") }.all { it.enabled })
        assertEquals(listOf("group-alpha", "group-beta"), after.groups.single { it.id == groupId }.skillIds)
    }

    @Test
    fun invalidGroupActionsLeaveExistingAssignmentsUntouched() {
        val root = temporaryFolder.newFolder("invalid-group-actions")
        writeSkill(root, "known-skill")
        val index = SkillIndexService(context, root)
        val before = index.listGroupedSkillsForManagement()

        assertEquals(
            SkillGroupError.NAME_REQUIRED,
            assertThrows(SkillGroupException::class.java) { index.createSkillGroup("  ") }.reason,
        )
        assertEquals(
            SkillGroupError.NAME_TOO_LONG,
            assertThrows(SkillGroupException::class.java) { index.createSkillGroup("x".repeat(81)) }.reason,
        )
        assertEquals(
            SkillGroupError.SKILL_NOT_FOUND,
            assertThrows(SkillGroupException::class.java) {
                index.moveSkillToGroup("missing", BuiltinSkillGroup.WORKFLOW.id)
            }.reason,
        )
        assertEquals(
            SkillGroupError.GROUP_NOT_FOUND,
            assertThrows(SkillGroupException::class.java) { index.moveSkillToGroup("known-skill", "missing") }.reason,
        )
        assertEquals(
            SkillGroupError.GROUP_NOT_FOUND,
            assertThrows(SkillGroupException::class.java) { index.moveSkillGroup("missing", 1) }.reason,
        )
        assertEquals(
            SkillGroupError.GROUP_NOT_FOUND,
            assertThrows(SkillGroupException::class.java) { index.setSkillGroupEnabled("missing", false) }.reason,
        )

        assertEquals(before.groups, index.listGroupedSkillsForManagement().groups)
    }

    @Test
    fun concurrentCreationRejectsCaseInsensitiveDuplicateNamesWithinDatabaseTransaction() {
        val first = SkillGroupStore(context)
        val second = SkillGroupStore(context)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val creations = listOf(first to "  My Tools  ", second to "my tools").map { (store, name) ->
                executor.submit<Result<String>> {
                    check(start.await(10, TimeUnit.SECONDS))
                    runCatching { store.create(name) }
                }
            }
            start.countDown()
            val results = creations.map { it.get(10, TimeUnit.SECONDS) }

            assertEquals(1, results.count { it.isSuccess })
            assertEquals(
                SkillGroupError.NAME_DUPLICATE,
                (results.single { it.isFailure }.exceptionOrNull() as SkillGroupException).reason,
            )
            val groups = first.snapshot(emptyList(), emptyMap()).groups
            assertEquals(1, groups.count { it.name.equals("my tools", ignoreCase = true) })
        } finally {
            executor.shutdownNow()
        }
    }

    private fun registry() = runBlocking(Dispatchers.IO) { EtaDatabase.get(context).skillDao().registryEntries() }

    private fun groupFor(snapshot: SkillManagementSnapshot, skillId: String): String =
        snapshot.groups.single { skillId in it.skillIds }.id

    private fun writeSkill(root: File, id: String) {
        File(root, "$id/SKILL.md").apply {
            parentFile.mkdirs()
            writeText("---\nname: $id\ndescription: User skill $id.\n---\nUser instructions.")
        }
    }

    private fun manifestSkills(): List<JSONObject> = context.assets.open("builtin_skills/manifest.json")
        .bufferedReader().use { reader ->
            val skills = JSONObject(reader.readText()).getJSONArray("skills")
            (0 until skills.length()).map(skills::getJSONObject)
        }
}
