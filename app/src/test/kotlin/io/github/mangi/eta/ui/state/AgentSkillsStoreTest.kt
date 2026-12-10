package io.github.mangi.eta.ui.state

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import io.github.mangi.eta.agent.skill.SkillIndexService
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AgentSkillsStoreTest {
    @get:Rule val temporaryFolder = TemporaryFolder()
    private lateinit var context: Context
    private lateinit var scope: CoroutineScope
    private var previousIndex: Any? = null
    private val sharedIndexField = SkillRuntime::class.java.getDeclaredField("sharedIndexService").apply {
        isAccessible = true
    }

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        val application = RuntimeEnvironment.getApplication()
        application.deleteDatabase("eta.db")
        val files = temporaryFolder.newFolder("app-files")
        context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = files
        }
        previousIndex = sharedIndexField.get(SkillRuntime)
        sharedIndexField.set(SkillRuntime, null)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    @After
    fun tearDown() {
        scope.coroutineContext[Job]?.cancel()
        runBlocking { awaitIdle() }
        sharedIndexField.set(SkillRuntime, previousIndex)
        EtaDatabase.closeForTests()
    }

    @Test
    fun constructingStoreDoesNotReadSkillStorage() {
        val unreadableContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = error("Skill storage read during store construction")
        }

        val store = AgentSkillsStore(unreadableContext, scope)

        assertTrue(store.skillsState.isLoading)
        assertTrue(store.skillsState.skills.isEmpty())
    }

    @Test
    fun customGroupMoveOrderAndSwitchesReachTheRuntimeAndSurviveRefresh(): Unit = runBlocking {
        val store = AgentSkillsStore(context, scope)
        store.refreshSkills()
        awaitIdle()
        assertEquals(52, store.skillsState.groups.sumOf { it.skillIds.size })
        assertTrue(store.skillsState.groups.all { it.name.isNotBlank() })

        store.createGroup("Project notes")
        awaitIdle()
        val group = store.skillsState.groups.single { it.name == "Project notes" }
        assertEquals(group.id, store.skillsState.importGroupId)
        store.moveSkill("docx", group.id)
        awaitIdle()
        assertEquals(listOf("docx"), store.skillsState.groups.single { it.id == group.id }.skillIds)

        store.moveGroup(group.id, -1)
        awaitIdle()
        val expectedOrder = store.skillsState.groups.map { it.id }
        assertEquals(group.id, expectedOrder[expectedOrder.lastIndex - 1])
        store.toggleGroup(group.id, false)
        awaitIdle()
        val index = SkillRuntime.createIndexService(context)
        assertFalse(index.listInstalledSkills().any { it.id == "docx" })
        assertTrue(index.listInstalledSkills().any { it.id == "pdf" })

        val reopened = AgentSkillsStore(context, scope)
        reopened.refreshSkills()
        awaitIdle()
        assertEquals(expectedOrder, reopened.skillsState.groups.map { it.id })
        assertFalse(reopened.skillsState.skills.single { it.id == "docx" }.enabled)
        reopened.toggleGroup(group.id, true)
        awaitIdle()
        assertTrue(index.listInstalledSkills().any { it.id == "docx" })
    }

    @Test
    fun laterSingleSwitchWinsOverQueuedGroupToggle(): Unit = runBlocking {
        val store = AgentSkillsStore(context, scope)
        store.refreshSkills()
        awaitIdle()

        store.toggleGroup("documents", false)
        store.toggleSkill("xlsx", true)
        awaitIdle()

        val index = SkillRuntime.createIndexService(context)
        val installed = index.listSkillsForManagement().associateBy { it.id }
        val documentIds = store.skillsState.groups.single { it.id == "documents" }.skillIds
        assertTrue(installed.getValue("xlsx").enabled)
        documentIds.filter { it != "xlsx" }.forEach { assertFalse(it, installed.getValue(it).enabled) }
        assertTrue(installed.getValue("game-engine").enabled)
        assertEquals(
            installed.filterValues { it.enabled }.keys,
            store.skillsState.skills.filter { it.enabled }.map { it.id }.toSet(),
        )
    }

    @Test
    fun importKeepsItsChosenGroupAcrossReplacementConfirmation(): Unit = runBlocking {
        val id = "imported-example"
        val skillFile = File(SkillRuntime.skillsRoot(context), "$id/SKILL.md").also { it.parentFile.mkdirs() }
        skillFile.writeText("---\nname: $id\ndescription: Import fixture.\n---\nOriginal body.\n")
        val index: SkillIndexService = SkillRuntime.createIndexService(context)
        index.registerInstalledUserSkills(listOf(id))
        val digest = "a".repeat(64)
        var calls = 0
        val gateway = SkillZipImportGateway { _, replacing, expectedId, expectedDigest ->
            calls++
            if (!replacing) {
                SkillZipImportOutcome.Conflict(
                    listOf(SkillZipImportOutcome.ConflictingSkill(id, id, "user", true)),
                    digest,
                )
            } else {
                assertEquals(id, expectedId)
                assertEquals(digest, expectedDigest)
                skillFile.appendText("Replacement body.\n")
                index.registerInstalledUserSkills(listOf(id))
                SkillZipImportOutcome.Success(listOf(SkillZipImportOutcome.InstalledSkill(id, id)))
            }
        }
        val store = AgentSkillsStore(context, scope, gateway)
        store.refreshSkills()
        awaitIdle()
        store.selectImportGroup("research")
        store.importSkillZip("content://skill-fixture/package.zip")
        awaitIdle()
        assertNotNull(store.skillsState.replacement)

        store.selectImportGroup("documents")
        store.confirmSkillZipReplacement()
        awaitIdle()

        assertEquals(2, calls)
        assertFalse(store.skillsState.notice?.isError ?: true)
        assertTrue(id in store.skillsState.groups.single { it.id == "research" }.skillIds)
        assertFalse(id in store.skillsState.groups.single { it.id == "documents" }.skillIds)
        assertTrue(id in index.listGroupedSkillsForManagement().groups.single { it.id == "research" }.skillIds)
    }

    private suspend fun awaitIdle() {
        withTimeout(15_000) {
            do {
                shadowOf(Looper.getMainLooper()).idle()
                delay(5)
            } while (scope.coroutineContext[Job]!!.children.any())
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
