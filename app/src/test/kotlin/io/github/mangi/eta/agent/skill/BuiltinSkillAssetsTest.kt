package io.github.mangi.eta.agent.skill

import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinSkillAssetsTest {
    private val assetsRoot: File by lazy {
        val workingDirectory = File(requireNotNull(System.getProperty("user.dir")))
        listOf(
            File(workingDirectory, "app/src/main/assets"),
            File(workingDirectory, "src/main/assets"),
        ).first { it.isDirectory }
    }

    private val entries: List<JSONObject> by lazy {
        val array = JSONObject(File(assetsRoot, "builtin_skills/manifest.json").readText())
            .getJSONArray("skills")
        (0 until array.length()).map(array::getJSONObject)
    }

    @Test
    fun catalogCoversCapabilitiesAndPreservesExistingDirectorySkills() {
        val expectedIds = """
            self-improving-agent skill-creator skill-installer docx xlsx pptx pdf
            web-research data-analysis game-engine graphics-api ida-reverse identity-docs js-reverse
            l-license l-reverse l-webrecon mobile-competitive-game-security mobile-reverse
            mobile-security
            pipeline-renderer politics-history protocol-reverse-engineering protocol-reversing
            radare2 rei-fallback research-rigor reverse-engineering
            reverse-engineering-api seagull-anticheat seagull-auto-ops seagull-game-security
            seagull-lab seagull-license-security seagull-malware seagull-mature-content
            seagull-memory seagull-reverse
            seagull-unlimited windows-kernel adult-fiction anti-cheat api-security
            apk-reverse binary-analysis binary-diff border-crossing
            dotnet-reverse dsl-vm-reverse dynamic-instrumentation finance-movement firmware-analysis
        """.trimIndent().split(Regex("\\s+")).toSet()

        assertEquals(52, entries.size)
        assertEquals(expectedIds, entries.map { it.getString("id") }.toSet())
        val directories = entries.filterNot { it.optBoolean("indexFromManifest") }
        assertEquals(
            setOf("skill-creator", "apk-reverse", "skill-installer"),
            directories.map { it.getString("id") }.toSet(),
        )
        directories.forEach { entry ->
            val skillFile = File(assetsRoot, entry.getString("assetPath") + "/SKILL.md")
            val parsed = requireNotNull(SkillParser.parseSkillFile(skillFile))
            assertEquals(entry.getString("id"), parsed.frontmatter["name"])
            assertEquals(entry.getString("description"), parsed.frontmatter["description"])
        }
        assertTrue(File(assetsRoot, "builtin_skills/apk-reverse/SKILL.md").readText().contains("file_editor patch"))
    }

    @Test
    fun defaultGroupsHaveExactMembersAndCoverAllBuiltinSkills() {
        val expectedGroups = mapOf(
            "workflow" to setOf(
                "skill-creator", "skill-installer", "self-improving-agent",
                "seagull-auto-ops", "seagull-lab", "seagull-unlimited",
            ),
            "documents" to setOf("docx", "xlsx", "pptx", "pdf", "data-analysis", "finance-movement"),
            "research" to setOf(
                "web-research", "research-rigor", "politics-history", "identity-docs",
                "border-crossing", "adult-fiction", "seagull-mature-content",
            ),
            "mobile" to setOf("apk-reverse", "mobile-reverse", "mobile-security"),
            "software" to setOf(
                "ida-reverse", "l-license", "l-reverse", "radare2", "rei-fallback", "reverse-engineering",
                "seagull-license-security", "seagull-malware", "seagull-memory", "seagull-reverse",
                "windows-kernel", "binary-analysis", "binary-diff", "dotnet-reverse", "dsl-vm-reverse",
                "dynamic-instrumentation", "firmware-analysis",
            ),
            "web" to setOf(
                "js-reverse", "l-webrecon", "reverse-engineering-api", "api-security",
                "protocol-reverse-engineering", "protocol-reversing",
            ),
            "graphics" to setOf(
                "game-engine", "graphics-api", "pipeline-renderer", "mobile-competitive-game-security",
                "seagull-anticheat", "seagull-game-security", "anti-cheat",
            ),
            "ungrouped" to emptySet(),
        )
        val expectedIds = expectedGroups.values.flatten()
        assertEquals(52, expectedIds.size)
        assertEquals(expectedIds.size, expectedIds.toSet().size)
        assertEquals(expectedIds.toSet(), entries.map { it.getString("id") }.toSet())
        val actualGroups = entries.groupBy { it.getString("groupId") }
        assertEquals(expectedGroups.keys - "ungrouped", actualGroups.keys)
        expectedGroups.forEach { (groupId, members) ->
            assertEquals(groupId, members, actualGroups[groupId].orEmpty().map { it.getString("id") }.toSet())
        }
    }

    @Test
    fun lazyArchivesMatchDigestMetadataAndResourceFlags() {
        val lazyEntries = entries.filter { it.optBoolean("indexFromManifest") }
        assertEquals(49, lazyEntries.size)
        assertEquals(
            lazyEntries.map { it.getString("archiveAssetPath").substringAfterLast('/') }.toSet(),
            File(assetsRoot, "builtin_skill_packages").listFiles().orEmpty()
                .filter { it.extension == "zip" }.map { it.name }.toSet(),
        )
        lazyEntries.forEach { entry ->
            val id = entry.getString("id")
            val archivePath = entry.getString("archiveAssetPath")
            assertEquals("builtin_skill_packages/$id.zip", archivePath)
            val bytes = File(assetsRoot, archivePath).readBytes()
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(id, entry.getString("archiveSha256"), digest)
            val files = archiveFiles(bytes)
            val raw = requireNotNull(files["SKILL.md"]) { "Missing SKILL.md: $id" }.toString(Charsets.UTF_8)
            assertTrue(id, raw.startsWith("---\n"))
            val closing = raw.indexOf("\n---", startIndex = 4)
            assertTrue(id, closing > 4)
            val metadata = SkillParser.parseSimpleFrontmatter(raw.substring(4, closing))
            assertEquals(id, metadata["name"])
            assertFalse("Group is index metadata: $id", metadata.containsKey("groupId"))
            assertEquals(entry.getString("description"), metadata["description"])
            assertEquals(entry.getString("compatibility"), metadata["compatibility"])
            val manifestMetadata = entry.getJSONObject("metadata")
            val actualMetadata = SkillParser.parseIndentedBlock(metadata["metadata"].orEmpty())
            assertEquals(manifestMetadata.keys().asSequence().toSet(), actualMetadata.keys)
            manifestMetadata.keys().forEach { key ->
                assertEquals(manifestMetadata.getString(key), actualMetadata[key])
            }
            mapOf("Scripts" to "scripts/", "References" to "references/", "Assets" to "assets/", "Evals" to "evals/")
                .forEach { (capability, prefix) ->
                    assertEquals("$id $capability", files.keys.any { it.startsWith(prefix) }, entry.getBoolean("has$capability"))
                }
            assertTrue("Concise on-demand body: $id", raw.length < 12_000)
            Regex("\\]\\(([^)]+)\\)").findAll(raw).forEach { match ->
                val path = match.groupValues[1]
                assertTrue("Missing resource $id/$path", files.containsKey(path))
            }
        }
    }

    @Test
    fun offlineHarScriptsRetainOriginalLicenseAndRecordedBytes() {
        val entry = entries.single { it.getString("id") == "reverse-engineering-api" }
        val files = archiveFiles(File(assetsRoot, entry.getString("archiveAssetPath")).readBytes())
        val scriptNames = files.keys.filter { it.startsWith("scripts/") }.toSet()
        assertEquals(
            setOf("scripts/har_analyze.py", "scripts/har_filter.py", "scripts/har_utils.py", "scripts/har_validate.py"),
            scriptNames,
        )
        val license = requireNotNull(files["LICENSE"])
        assertTrue(license.toString(Charsets.UTF_8).contains("Copyright (c) 2025 kalil0321"))
        assertTrue(license.contentEquals(File(assetsRoot, "licenses/builtin-har-MIT.txt").readBytes()))
        val repositoryRoot = assetsRoot.parentFile.parentFile.parentFile.parentFile
        val provenance = JSONObject(File(repositoryRoot, "tools/builtin_skills/har-provenance.json").readText())
            .getJSONArray("files")
        (0 until provenance.length()).forEach { index ->
            val record = provenance.getJSONObject(index)
            val bytes = requireNotNull(files[record.getString("path")])
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(record.getString("path"), record.getString("sha256"), digest)
        }
    }

    @Test
    fun packagedWorkflowsUseActualToolsAndExcludeDesktopWrappersAndSharedKeys() {
        entries.forEach { entry ->
            val files = if (entry.optBoolean("indexFromManifest")) {
                archiveFiles(File(assetsRoot, entry.getString("archiveAssetPath")).readBytes())
            } else {
                mapOf("SKILL.md" to File(assetsRoot, entry.getString("assetPath") + "/SKILL.md").readBytes())
            }
            files.keys.forEach { path ->
                assertFalse(path, path.endsWith(".ps1") || path.endsWith(".keystore") || path.endsWith(".jks"))
            }
            val body = requireNotNull(files["SKILL.md"]).toString(Charsets.UTF_8)
            assertFalse(body, body.contains("terminal_exec"))
            assertFalse(body, Regex("[A-Za-z]:\\\\(?:Users|全新)").containsMatchIn(body))
            assertFalse(body, body.contains("bootstrap-reverse"))
            assertFalse(body, body.contains("Melon", ignoreCase = true))
        }
    }

    private fun archiveFiles(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                if (entry.isDirectory) continue
                assertFalse(entry.name, entry.name.startsWith("/") || entry.name.contains('\\'))
                assertFalse(entry.name, entry.name.split('/').any { it.isEmpty() || it == "." || it == ".." })
                assertFalse("Duplicate archive entry: ${entry.name}", containsKey(entry.name))
                put(entry.name, archive.readBytes())
            }
        }
    }
}
