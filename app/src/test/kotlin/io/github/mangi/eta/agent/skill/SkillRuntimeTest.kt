package io.github.mangi.eta.agent.skill

import io.github.mangi.eta.data.db.EtaDatabase
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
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
class SkillRuntimeTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        RuntimeEnvironment.getApplication().deleteDatabase("eta.db")
    }

    @Test
    fun seedBuiltinSkillsDoesNotOverwriteExistingBuiltinData() {
        val skillsRoot = temporaryFolder.newFolder("skills")
        val service = SkillIndexService(
            context = RuntimeEnvironment.getApplication(),
            skillsRoot = skillsRoot,
        )
        service.seedBuiltinSkillsIfNeeded()
        val dataFile = File(skillsRoot, "skill-creator/data/notes.md")
        dataFile.parentFile?.mkdirs()
        dataFile.writeText("preserve existing data\n")

        // 模拟旧版本遗留的英文 SKILL.md，再次 seed 应同步为最新内置版本但不清除同目录数据。
        val skillFile = File(skillsRoot, "skill-creator/SKILL.md")
        skillFile.writeText("---\nname: skill-creator\ndescription: Old English copy.\n---\n")

        service.listSkillsForManagement(forceRefresh = true)

        assertEquals("preserve existing data\n", dataFile.readText())
        assertFalse(skillFile.readText().contains("Old English copy."))

        val userSkill = File(skillsRoot, "cache-probe/SKILL.md")
        userSkill.parentFile?.mkdirs()
        userSkill.writeText(
            """
            ---
            name: cache-probe
            description: Verify explicit index refresh.
            ---

            # Cache probe
            """.trimIndent()
        )

        assertFalse(service.listSkillsForManagement().any { it.id == "cache-probe" })
        assertTrue(
            service.listSkillsForManagement(forceRefresh = true).any { it.id == "cache-probe" }
        )
    }

    @Test
    fun seedBuiltinSkillsRemovesRetiredBuiltinsWithoutTouchingUserSkills() {
        val context = RuntimeEnvironment.getApplication()
        val skillsRoot = temporaryFolder.newFolder("retired-skills")
        val retiredDir = File(skillsRoot, "retired-builtin-probe").apply { mkdirs() }
        File(retiredDir, "SKILL.md").writeText("---\nname: retired-builtin-probe\ndescription: legacy\n---\n")
        val userFile = File(skillsRoot, "retired-user-probe/SKILL.md").also { it.parentFile.mkdirs() }
        val userContent = "---\nname: retired-user-probe\ndescription: User-managed skill.\n---\nUser instructions."
        userFile.writeText(userContent)
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            EtaDatabase.get(context).skillDao().upsertRegistryEntry(
                io.github.mangi.eta.data.db.SkillRegistryEntity(
                    skillId = "retired-builtin-probe",
                    enabled = false,
                    source = BUILTIN_SKILL_SOURCE,
                    installState = "installed",
                ),
            )
            EtaDatabase.get(context).skillDao().upsertRegistryEntry(
                io.github.mangi.eta.data.db.SkillRegistryEntity(
                    skillId = "retired-user-probe",
                    enabled = false,
                    source = USER_SKILL_SOURCE,
                    installState = "installed",
                ),
            )
        }

        val service = SkillIndexService(context = context, skillsRoot = skillsRoot)
        val entries = service.listSkillsForManagement(forceRefresh = true)

        assertFalse(retiredDir.exists())
        assertTrue(entries.none { it.id == "retired-builtin-probe" })
        assertEquals(userContent, userFile.readText())
        val userEntry = entries.single { it.id == "retired-user-probe" }
        assertEquals(USER_SKILL_SOURCE, userEntry.source)
        assertFalse(userEntry.enabled)
        val manifest = context.assets.open("builtin_skills/manifest.json").bufferedReader().use {
            JSONObject(it.readText()).getJSONArray("skills")
        }
        val builtinIds = (0 until manifest.length()).map { manifest.getJSONObject(it).getString("id") }.toSet()
        assertEquals(builtinIds + "retired-user-probe", entries.map { it.id }.toSet())
    }

    @Test
    fun builtinApkSkillIsSeededAndEnabled() {
        val skillsRoot = temporaryFolder.newFolder("apk-skills")
        val service = SkillIndexService(RuntimeEnvironment.getApplication(), skillsRoot)

        val entry = service.listSkillsForManagement(forceRefresh = true).single { it.id == "apk-reverse" }

        assertTrue(entry.enabled)
        assertTrue(service.isBuiltinSkillId("apk-reverse"))
        val content = File(skillsRoot, "apk-reverse/SKILL.md").readText()
        assertTrue(content.contains("file_editor patch"))
        assertTrue(content.contains("apkeditor b"))
    }

    @Test
    fun builtinSkillInstallerManifestAndFileHaveValidMetadata() {
        val workingDirectory = File(requireNotNull(System.getProperty("user.dir")))
        val assetsRoot = listOf(
            File(workingDirectory, "app/src/main/assets"),
            File(workingDirectory, "src/main/assets"),
        ).first { it.isDirectory }
        val manifest = JSONObject(File(assetsRoot, "builtin_skills/manifest.json").readText())
        val skills = manifest.getJSONArray("skills")
        val installer = (0 until skills.length())
            .map { skills.getJSONObject(it) }
            .single { it.getString("id") == "skill-installer" }

        assertTrue(installer.getString("description").isNotBlank())
        val parsed = SkillParser.parseSkillFile(File(assetsRoot, installer.getString("assetPath") + "/SKILL.md"))
        assertEquals("skill-installer", parsed?.frontmatter?.get("name"))
        assertTrue(parsed?.frontmatter?.get("description").orEmpty().isNotBlank())
    }

    @Test
    fun scanAndDeleteNeverFollowSkillDirectorySymlinkOutsideRoot() {
        val skillsRoot = temporaryFolder.newFolder("symlink-skills")
        val externalRoot = temporaryFolder.newFolder("external-skill")
        val externalSkill = File(externalRoot, "SKILL.md")
        externalSkill.writeText(
            "---\nname: external-skill\ndescription: Must remain outside.\n---\n"
        )
        val link = File(skillsRoot, "linked-skill")
        try {
            Files.createSymbolicLink(link.toPath(), externalRoot.toPath())
        } catch (error: Exception) {
            assumeNoException(error)
        }
        val service = SkillIndexService(
            context = RuntimeEnvironment.getApplication(),
            skillsRoot = skillsRoot,
        )

        val indexed = service.listSkillsForManagement(forceRefresh = true)

        assertFalse(indexed.any { it.id == "external-skill" })
        assertFalse(service.deleteSkill("external-skill"))
        assertTrue(externalSkill.isFile)
        assertTrue(externalSkill.readText().contains("Must remain outside"))
    }

    @Test
    fun scanRejectsSymlinkedSkillFileAndNormalDeleteUsesPrivateBackupFlow() {
        val skillsRoot = temporaryFolder.newFolder("delete-skills")
        val externalFile = File(temporaryFolder.newFolder("external-file"), "SKILL.md")
        externalFile.writeText(
            "---\nname: linked-file\ndescription: Must not be indexed.\n---\n"
        )
        val linkedRoot = File(skillsRoot, "linked-file").also { it.mkdirs() }
        try {
            Files.createSymbolicLink(File(linkedRoot, "SKILL.md").toPath(), externalFile.toPath())
        } catch (error: Exception) {
            assumeNoException(error)
        }
        val normalRoot = File(skillsRoot, "normal-user").also { it.mkdirs() }
        File(normalRoot, "SKILL.md").writeText(
            "---\nname: normal-user\ndescription: Delete this user Skill.\n---\n"
        )
        val externalDirectory = temporaryFolder.newFolder("delete-external-directory")
        val externalMarker = File(externalDirectory, "keep.txt").also {
            it.writeText("nested symlink target must survive")
        }
        try {
            Files.createSymbolicLink(
                File(normalRoot, "linked-external").toPath(),
                externalDirectory.toPath(),
            )
        } catch (error: Exception) {
            assumeNoException(error)
        }
        val service = SkillIndexService(
            context = RuntimeEnvironment.getApplication(),
            skillsRoot = skillsRoot,
        )

        val indexed = service.listSkillsForManagement(forceRefresh = true)

        assertFalse(indexed.any { it.id == "linked-file" })
        assertTrue(indexed.any { it.id == "normal-user" })
        assertTrue(service.deleteSkill("normal-user"))
        assertFalse(normalRoot.exists())
        assertTrue(externalFile.exists())
        assertTrue(externalMarker.isFile)
        assertEquals("nested symlink target must survive", externalMarker.readText())
        assertTrue(
            service.listSkillsForManagement(forceRefresh = true).none { it.id == "normal-user" }
        )
    }

    @Test
    fun builtinCleanupUnlinksDirectorySymlinkWithoutDeletingExternalContent() {
        val skillsRoot = temporaryFolder.newFolder("builtin-link-skills")
        val externalRoot = temporaryFolder.newFolder("builtin-link-external")
        val externalMarker = File(externalRoot, "SKILL.md").also {
            it.writeText("external content must survive")
        }
        val targetLink = File(skillsRoot, "skill-creator")
        try {
            Files.createSymbolicLink(targetLink.toPath(), externalRoot.toPath())
        } catch (error: Exception) {
            assumeNoException(error)
        }

        assertFalse(isSafeBuiltinSkillInstallation(targetLink))
        val deleted = deleteSkillPathWithoutFollowingLinks(skillsRoot, targetLink)

        assertTrue(deleted)
        assertFalse(Files.exists(targetLink.toPath(), LinkOption.NOFOLLOW_LINKS))
        assertTrue(externalMarker.isFile)
        assertEquals("external content must survive", externalMarker.readText())
    }
}
