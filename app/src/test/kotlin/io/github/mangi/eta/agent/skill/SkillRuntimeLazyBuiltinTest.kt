package io.github.mangi.eta.agent.skill

import io.github.mangi.eta.data.db.EtaDatabase
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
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
class SkillRuntimeLazyBuiltinTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @Test
    fun indexingAndTogglingBuiltinsDoesNotExpandArchives() {
        val root = temporaryFolder.newFolder("index-only")
        val index = SkillIndexService(context, root)
        val indexed = indexedBuiltins()

        val entries = index.listInstalledSkills().associateBy { it.id }

        assertTrue(indexed.isNotEmpty())
        indexed.forEach { builtin ->
            val id = builtin.getString("id")
            val entry = requireNotNull(entries[id])
            assertTrue(entry.installed && entry.enabled)
            assertEquals(builtin.getString("description"), entry.description)
            assertEquals(builtin.optString("compatibility").takeIf(String::isNotBlank), entry.compatibility)
            assertFalse(File(root, id).exists())
        }
        val id = indexed.first().getString("id")
        assertFalse(index.setSkillEnabled(id, false).enabled)
        assertTrue(index.setSkillEnabled(id, true).enabled)
        index.listSkillsForManagement(forceRefresh = true)
        assertFalse(File(root, id).exists())
    }

    @Test
    fun loadingManifestEntryExpandsOnlyRequestedSkillAndItsResources() {
        val root = temporaryFolder.newFolder("single-load")
        val index = SkillIndexService(context, root)
        val builtin = indexedBuiltins().first { it.optBoolean("hasReferences") }
        val id = builtin.getString("id")
        val entry = index.listInstalledSkills().single { it.id == id }

        val loaded = requireNotNull(SkillLoader(root, index).load(entry, "test"))

        assertEquals(id, loaded.skillId)
        assertTrue(loaded.bodyMarkdown.isNotBlank())
        assertTrue(File(root, "$id/SKILL.md").isFile)
        assertTrue(loaded.loadedReferences.isNotEmpty())
        assertTrue(
            SkillResourceReader(root).readText(entry, loaded.loadedReferences.first()) is SkillResourceReadResult.Success
        )
        indexedBuiltins().filter { it.getString("id") != id }.forEach {
            assertFalse(File(root, it.getString("id")).exists())
        }
        assertTrue(index.listSkillsForManagement(forceRefresh = true).any { it.id == id && it.installed })
    }

    @Test
    fun slashReferencesKeepDistinctIdsAndRecheckEnabledStateBeforeLoadingFiles() {
        val root = temporaryFolder.newFolder("slash-references")
        val ids = listOf("test-slash", "testslash")
        ids.forEach { id ->
            val dir = File(root, id).apply { mkdirs() }
            File(dir, "SKILL.md").writeText("---\nname: $id\ndescription: fixture\n---\nBody for $id!")
        }
        val index = SkillIndexService(context, root)
        val skills = index.contextForRun()
        val loader = SkillLoader(root, index)
        fun read(id: String): String {
            val projection = SkillReferenceProjection(skills) { loader.load(it, "test") }
            val marker = SkillReferenceProjection.reference(id)
            projection.bind("current", marker)
            val input = JSONObject().put("_eta_message_id", "current").put("role", "user").put("content", marker)
            return projection.project(JSONArray().put(input)).getJSONObject(0).getString("content")
        }
        ids.forEach { id -> assertTrue("Body for $id!" in read(id)) }
        index.setSkillEnabled(ids.first(), false)
        assertFalse("Body for" in read(ids.first()))
        assertTrue("Body for testslash!" in read(ids.last()))
    }

    @Test
    fun anotherIndexCannotReviveDisabledOrRemovedUnexpandedBuiltin() {
        val root = temporaryFolder.newFolder("two-indexes")
        val first = SkillIndexService(context, root)
        val second = SkillIndexService(context, root)
        val id = indexedBuiltins().first().getString("id")
        first.listInstalledSkills()

        second.setSkillEnabled(id, false)
        assertNull(first.findInstalledSkill(id))
        assertFalse(File(root, id).exists())
        second.setSkillEnabled(id, true)
        assertTrue(second.deleteSkill(id))
        assertNull(first.findInstalledSkill(id))
        assertFalse(File(root, id).exists())
        assertThrows(IllegalArgumentException::class.java) { first.setSkillEnabled(id, true) }
        assertFalse(first.listSkillsForManagement(forceRefresh = true).single { it.id == id }.installed)

        val reinstalled = second.installBuiltinSkill(id)
        assertTrue(reinstalled.installed && reinstalled.enabled)
        assertTrue(File(root, "$id/SKILL.md").isFile)
        assertNotNull(first.findInstalledSkill(id))
    }

    @Test
    fun existingUnregisteredUserDirectoryIsPreservedOnBuiltinNameCollision() {
        val root = temporaryFolder.newFolder("user-collision")
        val id = indexedBuiltins().first().getString("id")
        val userFile = File(root, "$id/SKILL.md").also { it.parentFile.mkdirs() }
        val content = "---\nname: $id\ndescription: User copy survives.\n---\nUser instructions."
        userFile.writeText(content)
        val index = SkillIndexService(context, root)

        val entry = index.listInstalledSkills().single { it.id == id }

        assertEquals(USER_SKILL_SOURCE, entry.source)
        assertEquals("User copy survives.", entry.description)
        assertThrows(IllegalArgumentException::class.java) { index.installBuiltinSkill(id) }
        assertEquals(content, userFile.readText())
    }

    @Test
    fun archiveRefreshPreservesUserDataAndLeavesNoPendingTransaction() {
        val root = temporaryFolder.newFolder("asset-refresh")
        val id = indexedBuiltins().first().getString("id")
        assertNotNull(SkillIndexService(context, root).findInstalledSkill(id))
        val notes = File(root, "$id/data/notes.md").also { it.parentFile.mkdirs() }
        notes.writeText("Keep my local notes.")
        File(root, "$id/SKILL.md").writeText("stale bundled instructions")
        File(root, "$id/.maple-builtin-sha256").writeText("0".repeat(64))

        val entry = requireNotNull(SkillIndexService(context, root).findInstalledSkill(id))

        assertEquals("Keep my local notes.", notes.readText())
        assertFalse(File(entry.skillFilePath).readText().contains("stale bundled instructions"))
        assertTrue(recoverPendingSkillOperations(root).isEmpty())
        assertTrue(skillInstallerWorkRoot(root).listFiles().orEmpty().none { it.isDirectory })
    }

    @Test
    fun interruptedBuiltinCommitIsRecoveredBeforeLazyLoad() {
        val root = temporaryFolder.newFolder("interrupted-load")
        val index = SkillIndexService(context, root)
        val id = indexedBuiltins().first().getString("id")
        index.listInstalledSkills()
        val operation = createSkillRecoveryOperationDirectory(root)
        val journal = PendingSkillRecoveryJournal.begin(
            root,
            operation,
            listOf(
                SkillRecoveryRecord(
                    id = id,
                    originalTargetExisted = false,
                    registrySnapshot = SkillRegistryRecoverySnapshot(
                        skillId = id,
                        entryExisted = true,
                        enabled = true,
                        source = BUILTIN_SKILL_SOURCE,
                        installState = "installed",
                    ),
                )
            ),
        )
        val partial = File(root, "$id/SKILL.md").also { it.parentFile.mkdirs() }
        partial.writeText("partial uncommitted instructions")
        journal.markNewTargetCommitted(id)

        val restored = requireNotNull(SkillIndexService(context, root).findInstalledSkill(id))

        assertFalse(File(restored.skillFilePath).readText().contains("partial uncommitted instructions"))
        assertFalse(operation.exists())
    }

    @Test
    fun archiveHashCoversCentralDirectoryAndExtractionRejectsUnsafeEntries() {
        val valid = archive("SKILL.md" to "instructions", "references/guide.md" to "guide")
        val target = temporaryFolder.newFolder("valid-archive")
        extractBuiltinSkillArchive(valid.inputStream(), target, sha256(valid))
        assertEquals("guide", File(target, "references/guide.md").readText())

        val traversal = archive("../outside.txt" to "outside")
        assertThrows(IllegalArgumentException::class.java) {
            extractBuiltinSkillArchive(traversal.inputStream(), temporaryFolder.newFolder("traversal"), sha256(traversal))
        }
        assertFalse(File(temporaryFolder.root, "outside.txt").exists())
        val duplicate = archive("SKILL.md" to "first", "skill.md" to "second")
        assertThrows(IllegalArgumentException::class.java) {
            extractBuiltinSkillArchive(duplicate.inputStream(), temporaryFolder.newFolder("duplicate"), sha256(duplicate))
        }
        assertThrows(IllegalArgumentException::class.java) {
            extractBuiltinSkillArchive(valid.inputStream(), temporaryFolder.newFolder("bad-digest"), "0".repeat(64))
        }
        val oversized = archive("SKILL.md" to "x".repeat(512 * 1_024 + 1))
        assertThrows(IllegalArgumentException::class.java) {
            extractBuiltinSkillArchive(oversized.inputStream(), temporaryFolder.newFolder("oversized"), sha256(oversized))
        }
    }

    private fun indexedBuiltins(): List<JSONObject> = context.assets.open("builtin_skills/manifest.json")
        .bufferedReader().use { reader ->
            val skills = JSONObject(reader.readText()).getJSONArray("skills")
            (0 until skills.length()).map(skills::getJSONObject).filter { it.optBoolean("indexFromManifest") }
        }

    private fun archive(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            files.forEach { (path, content) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return bytes.toByteArray()
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}
