package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginDependencyRangesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val archives = mutableMapOf<String, ByteArray>()
    private val pins = JSONArray()
    private val downloads = mutableListOf<String>()

    @Test
    fun mixedPrereleaseRangeKeepsFirstLockedSelectionAndPrivateChildren() = runBlocking {
        pin("@deepseek-ai/schemastery", "3.18.5", """{"leaf":"^1.0.0-beta.2"}""")
        pin("@deepseek-ai/schemastery", "3.20.0")
        pin("leaf", "1.0.0-beta.10")
        val dir = plugin("""{"dependencies":{"@deepseek-ai/schemastery":"3.18.5 || 3.19.0 || ^3.20.0-alpha.4"}}""")
        val original = File(dir, "package.json").readBytes()
        assertTrue(prepare(dir))
        assertEquals(listOf("@deepseek-ai/schemastery@3.18.5", "leaf@1.0.0-beta.10"), downloads)
        assertEquals("3.18.5", File(dir, "node_modules/@deepseek-ai/schemastery/main.js").readText())
        assertEquals("1.0.0-beta.10", File(dir, "node_modules/@deepseek-ai/schemastery/node_modules/leaf/main.js").readText())
        assertFalse(File(dir, "node_modules/leaf").exists())
        downloads.clear()
        assertTrue(prepare(dir))
        assertTrue(downloads.isEmpty())
        assertArrayEquals(original, File(dir, "package.json").readBytes())
    }

    @Test
    fun prereleaseOrderingAndCompatibilityBoundariesUseTheSharedSemverRules() = runBlocking {
        val cases = listOf(
            Triple("3.20.0-alpha.10", "^3.20.0-alpha.2", true),
            Triple("3.20.0-alpha.2", "^3.20.0-alpha.10", false),
            Triple("3.20.0-alpha.2", "3.20.0-alpha.2", true),
            Triple("3.20.0-alpha.2+build.7", "3.20.0-alpha.2", true),
            Triple("3.20.0-alpha.beta", "^3.20.0-alpha.2", true),
            Triple("3.20.0", "^3.20.0-alpha.2", true),
            Triple("3.20.0-alpha.2", "^3.20.0", false),
            Triple("4.0.0-alpha.1", "^3.20.0-alpha.2", false),
            Triple("3.21.0-alpha.1", "~3.20.0-alpha.2", false),
            Triple("3.20.8-beta.1", "~3.20.0-alpha.2", true),
            Triple("0.3.0-alpha.1", "^0.2.3-beta.1", false),
            Triple("0.2.8-alpha.1", "^0.2.3-beta.1", true),
            Triple("0.0.4-alpha.1", "^0.0.3-beta.1", false),
            Triple("0.0.3", "^0.0.3-beta.1", true),
            Triple("1.2.3-alpha.2", "1.2.3-alpha.2.0", false),
            Triple("1.2.3-alpha.2.0", "^1.2.3-alpha.2", true),
        )
        for ((index, case) in cases.withIndex()) {
            val (version, range, expected) = case
            val name = "range$index"
            pin(name, version)
            val dir = plugin(JSONObject().put("dependencies", JSONObject().put(name, range)).toString())
            downloads.clear()
            assertEquals("$version in $range", expected, prepare(dir))
            if (expected) assertEquals(version, File(dir, "node_modules/$name/main.js").readText())
            else assertTrue(downloads.isEmpty())
        }
    }

    @Test
    fun shortAndSpacedRangesKeepSharedPrereleaseFloorsAndUpperBounds() = runBlocking {
        val cases = listOf(
            Triple("3.24.9", "^3.25 || ^4.0", false),
            Triple("3.25.0-0", "^3.25 || ^4.0", true),
            Triple("3.25.0-alpha.1", "^3.25 || ^4.0", true),
            Triple("3.25.0", "^3.25 || ^4.0", true),
            Triple("3.99.0", "^3.25 || ^4.0", true),
            Triple("4.0.0-0", "^3.25 || ^4.0", true),
            Triple("4.0.0-alpha.1", "^3.25 || ^4.0", true),
            Triple("4.6.6", "^3.25 || ^4.0", true),
            Triple("4.99.0-alpha.1", "^3.25 || ^4.0", true),
            Triple("5.0.0-0", "^3.25 || ^4.0", false),
            Triple("5.0.0-alpha.1", "^3.25 || ^4.0", false),
            Triple("5.0.0", "^3.25 || ^4.0", false),
            Triple("0.99.0", "^1", false),
            Triple("1.0.0-0", "^1", true),
            Triple("1.0.0-alpha.1", "^1", true),
            Triple("1.9.0", "^1", true),
            Triple("2.0.0-0", "^1", false),
            Triple("2.0.0-alpha.1", "^1", false),
            Triple("3.99.0", "^4", false),
            Triple("4.0.0-0", "^4", true),
            Triple("4.6.6", "^4", true),
            Triple("5.0.0-0", "^4", false),
            Triple("0.99.0", "1", false),
            Triple("1.0.0-0", "1", true),
            Triple("1.0.0-alpha.1", "1", true),
            Triple("1.99.0-alpha.1", "1", true),
            Triple("2.0.0-0", "1", false),
            Triple("2.0.0", "1", false),
            Triple("2.1.2-alpha.1", ">= 2.1.2 < 3.0.0", false),
            Triple("2.1.2", ">= 2.1.2 < 3.0.0", true),
            Triple("2.99.0", ">= 2.1.2 < 3.0.0", true),
            Triple("3.0.0-0", ">= 2.1.2 < 3.0.0", true),
            Triple("3.0.0-alpha.1", ">= 2.1.2 < 3.0.0", true),
            Triple("3.0.0", ">= 2.1.2 < 3.0.0", false),
            Triple("2.1.2", ">=2.1.2 <3.0.0", true),
            Triple("2.1.2", "> 2.1.2 <= 2.2.0", false),
            Triple("2.2.0", "> 2.1.2 <= 2.2.0", true),
            Triple("2.2.1", "> 2.1.2 <= 2.2.0", false),
            Triple("4.0.0-alpha.1", ">=4.0.0", false),
            Triple("4.0.0", ">=4.0.0", true),
            Triple("4.0.0", "4 || ^4.0.0", true),
            Triple("4.0.0", ">= 2.1.2 < 3.0.0 || ^4", true),
            Triple("0.0.0-0", "0", true),
            Triple("0.9.0", "0", true),
            Triple("1.0.0-0", "0", false),
        )
        for ((index, case) in cases.withIndex()) {
            val (version, range, expected) = case
            assertEquals("$version in $range", expected, PluginSemver.satisfies(version, range))
            val name = "range$index"
            pin(name, version)
            downloads.clear()
            val dir = plugin(JSONObject().put("dependencies", JSONObject().put(name, range)).toString())
            assertEquals("$version in $range", expected, prepare(dir))
            if (expected) assertEquals(version, File(dir, "node_modules/$name/main.js").readText())
            else assertTrue(downloads.isEmpty())
        }
        val maximum = List(64) { ">=4.0.0" }.joinToString(" ")
        pin("limit", "4.0.0")
        assertTrue(prepare(plugin(JSONObject().put("dependencies", JSONObject().put("limit", maximum)).toString())))
    }

    @Test
    fun shortAndSpacedRangesSelectFirstPinAndKeepPrivateChildren() = runBlocking {
        pin("parent", "1.0.0", """{"zod":"^3.25 || ^4.0","vary":"^1","object-assign":"^4","safer-buffer":">= 2.1.2 < 3.0.0","wrappy":"1"}""")
        pin("zod", "4.6.6")
        pin("zod", "4.6.7")
        pin("vary", "1.1.2")
        pin("object-assign", "4.1.1")
        pin("safer-buffer", "2.1.2")
        pin("wrappy", "1.0.2")
        val dir = plugin("""{"dependencies":{"parent":"1"}}""")
        val original = File(dir, "package.json").readBytes()
        assertTrue(prepare(dir))
        assertEquals(setOf("parent@1.0.0", "zod@4.6.6", "vary@1.1.2", "object-assign@4.1.1", "safer-buffer@2.1.2", "wrappy@1.0.2"), downloads.toSet())
        assertEquals(6, downloads.size)
        assertEquals("4.6.6", File(dir, "node_modules/parent/node_modules/zod/main.js").readText())
        for (name in listOf("zod", "vary", "object-assign", "safer-buffer", "wrappy")) {
            assertFalse(File(dir, "node_modules/$name").exists())
        }
        downloads.clear()
        assertTrue(prepare(dir))
        assertTrue(downloads.isEmpty())
        assertArrayEquals(original, File(dir, "package.json").readBytes())
    }

    @Test
    fun everyAlternativeMustHaveSupportedCompleteSyntaxBeforeAnyDownload() = runBlocking {
        pin("lib", "4.0.0")
        val invalid = listOf(
            "", "*", "4.0", "=4.0.0", "v4.0.0", "4.0.0+build",
            "4.0.0-alpha.01", "04.0.0", "4.00.0", "4.0.00", "4.0.0-", "4.0.0-a..b",
            "9007199254740992.0.0", "4.0.0 ||", "|| 4.0.0", "4.0.0 || *",
            "4.0.0 || 4.0.0-alpha.01", "4.0.0 || 01.0.0", "4.0.0 || " + "a".repeat(4096),
            "~4",
            "~4.0",
            "^0",
            "^0.2",
            "^01",
            "^4.00",
            "01",
            ">= 4",
            ">= 4.0",
            "^ 4",
            "~ 4.0.0",
            "4.x",
            "^4.x",
            "> =4.0.0",
            ">= >4.0.0",
            ">=4.0.0<5.0.0",
            ">= 4.0.0 < 5.0.0 garbage",
            ">= 4.0.0 < 5.0.0 || *",
            "^4 || 4.0",
            ">= 4.0.0 < 5.0.0 || >= 4.0.0-alpha.01",
            "^9007199254740992",
            "9007199254740992",
            ">= 9007199254740992.0.0",
            ">=\u00a02.1.2 < 3.0.0",
            ">= 2.1.2\u00a0< 3.0.0",
            List(65) { ">=4.0.0" }.joinToString(" "),
            List(65) { "4.0.0" }.joinToString(" || "),
        )
        for (range in invalid) {
            val dir = plugin(JSONObject().put("dependencies", JSONObject().put("lib", range)).toString())
            assertFalse(range, prepare(dir))
            assertFalse(File(dir, "node_modules").exists())
        }
        assertTrue(downloads.isEmpty())
        assertTrue(prepare(plugin(JSONObject().put("dependencies", JSONObject()
            .put("lib", List(64) { "4.0.0" }.joinToString(" || "))).toString())))
    }

    @Test
    fun optionalRootsOverrideDirectAndPeerDeclarationsAndKeepTheCompleteTree() = runBlocking {
        pin("lib", "1.0.0")
        pin("lib", "2.0.0", """{"leaf":"~1.2.0-beta.1"}""")
        pin("leaf", "1.2.1")
        pin("only", "1.0.0")
        val dir = plugin("""{"dependencies":{"lib":"unsupported"},"optionalDependencies":{"lib":"2.0.0","only":"1.0.0"},"peerDependencies":{"lib":"1.0.0"}}""")
        val original = File(dir, "package.json").readBytes()
        assertTrue(prepare(dir))
        assertEquals(setOf("lib@2.0.0", "leaf@1.2.1", "only@1.0.0"), downloads.toSet())
        assertEquals(3, downloads.size)
        assertEquals("2.0.0", File(dir, "node_modules/lib/main.js").readText())
        assertEquals("1.2.1", File(dir, "node_modules/lib/node_modules/leaf/main.js").readText())
        assertFalse(File(dir, "node_modules/leaf").exists())
        downloads.clear()
        assertTrue(prepare(dir))
        assertTrue(downloads.isEmpty())
        assertArrayEquals(original, File(dir, "package.json").readBytes())
        val only = plugin("""{"optionalDependencies":{"only":"1.0.0"}}""")
        assertTrue(prepare(only))
        assertEquals(listOf("only@1.0.0"), downloads)
    }

    @Test
    fun missingOrUnsupportedOptionalClosuresReturnToNpmBeforeWriting() = runBlocking {
        pin("lib", "1.0.0")
        pin("parent", "1.0.0", """{"missing":"1.0.0"}""")
        for (json in listOf(
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":{"missing":"1.0.0"}}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":{"lib":"*"},"peerDependencies":{"lib":"1.0.0"}}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":{"lib":"2.0.0"}}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":{"parent":"1.0.0"}}""",
            """{"dependencies":{"missing":"1.0.0"},"optionalDependencies":{"lib":"1.0.0"}}""",
            """{"dependencies":{"parent":"1.0.0"}}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":null}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":[]}""",
            """{"dependencies":{"lib":"1.0.0"},"optionalDependencies":"lib"}""",
        )) {
            val dir = plugin(json)
            assertFalse(prepare(dir))
            assertEquals(listOf("package.json"), dir.list()!!.toList())
        }
        assertTrue(downloads.isEmpty())
    }

    @Test
    fun transitiveOptionalPinsAreRejectedBeforeDownloadAndArchivesNeverPublish() {
        val parent = pin("parent", "1.0.0", optional = JSONObject("""{"leaf":"1.0.0"}"""))
        pin("leaf", "1.0.0")
        val dir = plugin("""{"optionalDependencies":{"parent":"1.0.0"}}""")
        assertFalse(runBlocking { prepare(dir) })
        assertTrue(downloads.isEmpty())
        parent.remove("optionalDependencies")
        assertThrows(IOException::class.java) { runBlocking { prepare(dir) } }
        assertFalse(File(dir, "node_modules").exists())
        assertFalse(dir.list()!!.any { it.startsWith(".maple-deps-") })
    }

    @Test
    fun unexpectedArchiveOptionalKeepsThePreviouslyPublishedTree() = runBlocking {
        pin("lib", "1.0.0")
        pin("lib", "2.0.0", optional = JSONObject("""{"leaf":"1.0.0"}"""))
            .remove("optionalDependencies")
        val dir = plugin("""{"dependencies":{"lib":"1.0.0"}}""")
        assertTrue(prepare(dir))
        File(dir, "package.json").writeText("""{"optionalDependencies":{"lib":"2.0.0"}}""")
        assertThrows(IOException::class.java) { runBlocking { prepare(dir) } }
        assertEquals("1.0.0", File(dir, "node_modules/lib/main.js").readText())
        assertFalse(dir.list()!!.any { it.startsWith(".maple-deps-") })
    }

    private fun plugin(json: String) = temporary.newFolder().apply { File(this, "package.json").writeText(json) }

    private suspend fun prepare(dir: File) = PluginDependencies(pins).prepare(dir, { name, version, file ->
        val key = "$name@$version"
        downloads += key
        archives.getValue(key).inputStream().use { PluginPackageArchive.copy(it, file) }
    }, { _, _ -> })

    private fun pin(name: String, version: String, edges: String = "{}", optional: Any? = null): JSONObject {
        val manifest = JSONObject().put("name", name).put("version", version).put("dependencies", JSONObject(edges))
        if (optional != null) manifest.put("optionalDependencies", optional)
        val output = ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(output)).use { tar ->
            for ((path, text) in mapOf("package.json" to manifest.toString(), "main.js" to version)) {
                val bytes = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry("package/$path").apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        val bytes = output.toByteArray()
        archives["$name@$version"] = bytes
        val integrity = "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(bytes))
        return JSONObject(manifest.toString()).put("sri", integrity).also { pins.put(it) }
    }
}
