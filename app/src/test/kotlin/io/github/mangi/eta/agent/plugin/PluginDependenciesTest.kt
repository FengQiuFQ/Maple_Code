package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginDependenciesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val archives = mutableMapOf<String, ByteArray>()
    private val pins = JSONArray()
    private val downloads = mutableListOf<String>()
    private val progress = mutableListOf<Float>()

    @Test
    fun peerOnlyTreeResolvesPrivateVersionsAndRepairsModifiedContent() = runBlocking {
        val dir = plugin("""{"peerDependencies":{"@example/core":"^0.1.1","@deepseek-ai/dsh":"*","unlocked":"^2.0.0"}}""")
        pin("@example/core", "0.1.3", """{"lib":"^0.3.0","nested":"1.1.0"}""")
        pin("nested", "1.1.0", """{"lib":"^0.1.0"}""")
        pin("lib", "0.3.3")
        pin("lib", "0.1.2")
        assertTrue(prepare(dir))
        assertEquals(listOf(0f, .25f, .5f, .75f, 1f), progress)
        assertEquals(4, downloads.size)
        val modules = File(dir, "node_modules/@example/core/node_modules")
        val entry = File(modules, "nested/node_modules/lib/main.js")
        assertEquals("0.3.3", File(modules, "lib/main.js").readText())
        assertEquals("0.1.2", entry.readText())
        downloads.clear()
        assertTrue(prepare(dir))
        assertTrue(downloads.isEmpty())
        entry.writeText("0.0.0")
        assertTrue(prepare(dir))
        assertEquals("0.1.2", entry.readText())
        assertEquals(4, downloads.size)
    }

    @Test
    fun privateSchemaDependenciesResolveDirectAndNestedWithoutHoisting() = runBlocking {
        pin("@deepseek-ai/schemastery", "3.18.5", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.8.6"}""")
        pin("@standard-schema/spec", "1.1.0")
        pin("@deepseek-ai/cosmokit", "1.8.6")
        pin("@deepseek-ai/schemastery", "3.20.0", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.10.0"}""")
        pin("@deepseek-ai/cosmokit", "1.10.1")
        pin("@sinclair/typebox", "0.34.41")
        val dir = plugin("""{"dependencies":{"@sinclair/typebox":"^0.34.41","@deepseek-ai/schemastery":"~3.18.5","@deepseek-ai/cosmokit":"~1.8.6"},"peerDependencies":{"@deepseek-ai/schemastery":"3.19.0","@deepseek-ai/cosmokit":"~1.10.1"}}""")
        val original = File(dir, "package.json").readText()
        assertTrue(prepare(dir))
        assertEquals(setOf("@sinclair/typebox@0.34.41", "@deepseek-ai/schemastery@3.18.5",
            "@standard-schema/spec@1.1.0", "@deepseek-ai/cosmokit@1.8.6"), downloads.toSet())
        assertEquals(4, downloads.size)
        val expected = mapOf(
            "node_modules/@sinclair/typebox/main.js" to "0.34.41",
            "node_modules/@deepseek-ai/schemastery/main.js" to "3.18.5",
            "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec/main.js" to "1.1.0",
            "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit/main.js" to "1.8.6",
            "node_modules/@deepseek-ai/cosmokit/main.js" to "1.8.6",
        )
        val installed = File(dir, "node_modules").walkTopDown().filter { it.isFile && it.name == "main.js" }
            .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() }
        assertEquals(expected, installed)
        assertFalse(File(dir, "node_modules/@standard-schema/spec").exists())
        downloads.clear()
        assertTrue(prepare(dir))
        assertTrue(downloads.isEmpty())
        assertEquals(original, File(dir, "package.json").readText())
    }

    @Test
    fun webSearchAndVscodeKeepNewSchemaTreesPrivateAndReopenWithoutDownloads() = runBlocking {
        pin("@deepseek-ai/schemastery", "3.18.5", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.8.6"}""")
        pin("@deepseek-ai/cosmokit", "1.8.6")
        pin("@deepseek-ai/schemastery", "3.20.0", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.10.0"}""")
        pin("@standard-schema/spec", "1.1.0")
        pin("@deepseek-ai/cosmokit", "1.10.1")
        pin("eventsource-parser", "3.1.0")
        pin("ipaddr.js", "2.3.0")
        pin("parallel-web", "1.3.0")
        pin("@deepseek-ai/cordis", "4.2.0")
        for ((range, search) in listOf("3.20.0" to true, "^3.19.0" to false)) {
            downloads.clear()
            val direct = JSONObject().put("@deepseek-ai/schemastery", range)
            val expected = mutableMapOf(
                "node_modules/@deepseek-ai/schemastery/main.js" to "3.20.0",
                "node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec/main.js" to "1.1.0",
                "node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit/main.js" to "1.10.1",
            )
            if (search) for ((name, version) in mapOf("eventsource-parser" to "3.1.0", "ipaddr.js" to "2.3.0", "parallel-web" to "1.3.0")) {
                direct.put(name, version)
                expected["node_modules/$name/main.js"] = version
            }
            val dir = plugin(JSONObject().put("dependencies", direct)
                .put("peerDependencies", JSONObject("""{"@deepseek-ai/cordis":"4.2.0","@deepseek-ai/cosmokit":"~1.10.0"}""")).toString())
            val original = File(dir, "package.json").readText()
            assertTrue(prepare(dir))
            assertEquals(expected.size, downloads.size)
            assertEquals(expected, File(dir, "node_modules").walkTopDown().filter { it.isFile && it.name == "main.js" }
                .associate { it.relativeTo(dir).invariantSeparatorsPath to it.readText() })
            assertFalse(File(dir, "node_modules/@standard-schema/spec").exists())
            assertFalse(File(dir, "node_modules/@deepseek-ai/cosmokit").exists())
            assertFalse(File(dir, "node_modules/@deepseek-ai/cordis").exists())
            downloads.clear()
            assertTrue(prepare(dir))
            assertTrue(downloads.isEmpty())
            assertEquals(original, File(dir, "package.json").readText())
        }
    }

    @Test
    fun mcpAndCliClosuresKeepRepeatedModulesPrivateAndReuseDownloads() = runBlocking {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val catalog = JSONArray(File(root, "app/src/main/assets/plugin_dependencies.json").readText())
        val names = setOf("@modelcontextprotocol/client", "@modelcontextprotocol/core", "cross-spawn", "path-key",
            "shebang-command", "shebang-regex", "which", "isexe", "eventsource", "eventsource-parser", "pkce-challenge",
            "jose", "zod", "commander", "yaml")
        for (i in 0 until catalog.length()) {
            val entry = catalog.getJSONObject(i)
            if (entry.getString("name") in names) pin(entry.getString("name"), entry.getString("version"), entry.getJSONObject("dependencies").toString())
        }
        val manager = plugin("""{"dependencies":{"@modelcontextprotocol/client":"2.4.0","zod":"4.6.6"},"peerDependencies":{"@deepseek-ai/schemastery":"~3.19.0","@deepseek-ai/dsh-mcp-client":">=0.2.2-rc.1"}}""")
        val managerManifest = File(manager, "package.json").readText()
        assertTrue(prepare(manager))
        assertEquals(13, downloads.size)
        assertEquals(downloads.size, downloads.toSet().size)
        assertEquals(16, File(manager, "node_modules").walkTopDown().count { it.isFile && it.name == "main.js" })
        val client = "node_modules/@modelcontextprotocol/client"
        for (path in listOf("node_modules/zod", "$client/node_modules/zod", "$client/node_modules/@modelcontextprotocol/core/node_modules/zod")) {
            assertEquals("4.6.6", File(manager, "$path/main.js").readText())
        }
        for (path in listOf("$client/node_modules/eventsource-parser", "$client/node_modules/eventsource/node_modules/eventsource-parser")) {
            assertEquals("3.1.0", File(manager, "$path/main.js").readText())
        }
        assertFalse(File(manager, "node_modules/@deepseek-ai").exists())
        downloads.clear()
        assertTrue(prepare(manager))
        assertTrue(downloads.isEmpty())
        assertEquals(managerManifest, File(manager, "package.json").readText())
        val cli = plugin("""{"dependencies":{"commander":"^15.0.0","yaml":"^2.9.0"}}""")
        val cliManifest = File(cli, "package.json").readText()
        assertTrue(prepare(cli))
        assertEquals(setOf("commander@15.1.0", "yaml@2.9.1"), downloads.toSet())
        assertEquals(2, downloads.size)
        assertEquals("15.1.0", File(cli, "node_modules/commander/main.js").readText())
        assertEquals("2.9.1", File(cli, "node_modules/yaml/main.js").readText())
        downloads.clear()
        assertTrue(prepare(cli))
        assertTrue(downloads.isEmpty())
        assertEquals(cliManifest, File(cli, "package.json").readText())
    }

    @Test
    fun hostPeersStayUninstalledEvenWhenTheirPrivatePinsAreAvailable() = runBlocking {
        pin("@deepseek-ai/schemastery", "3.18.5", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.8.6"}""")
        pin("@standard-schema/spec", "1.1.0")
        pin("@deepseek-ai/cosmokit", "1.8.6")
        pin("@deepseek-ai/schemastery", "3.20.0", """{"@standard-schema/spec":"^1.1.0","@deepseek-ai/cosmokit":"~1.10.0"}""")
        pin("@deepseek-ai/cosmokit", "1.10.1")
        pin("@deepseek-ai/dsh", "1.0.0")
        val updated = plugin("""{"peerDependencies":{"@deepseek-ai/schemastery":"^3.19.0","@deepseek-ai/cosmokit":"~1.10.0"}}""")
        repeat(2) { assertTrue(prepare(updated)) }
        assertFalse(File(updated, "node_modules").exists())
        val peers = """{"@deepseek-ai/schemastery":"^3.18.4","@deepseek-ai/cosmokit":"^1.8.4","@deepseek-ai/dsh":"1.0.0"}"""
        val empty = plugin("""{"peerDependencies":$peers}""")
        repeat(2) { assertTrue(prepare(empty)) }
        assertFalse(File(empty, "node_modules").exists())
        assertTrue(downloads.isEmpty())
        assertTrue(progress.isEmpty())
        pin("lib", "1.0.0")
        val direct = plugin("""{"dependencies":{"lib":"1.0.0"},"peerDependencies":$peers}""")
        assertTrue(prepare(direct))
        assertEquals(listOf("lib@1.0.0"), downloads)
        assertEquals("1.0.0", File(direct, "node_modules/lib/main.js").readText())
        assertFalse(File(direct, "node_modules/@deepseek-ai").exists())
    }

    @Test
    fun hostServiceDirectDependenciesKeepNpmPathEvenWhenPinned() = runBlocking {
        pin("@deepseek-ai/dsh", "1.0.0")
        val dir = plugin("""{"dependencies":{"@deepseek-ai/dsh":"1.0.0"}}""")
        assertFalse(prepare(dir))
        assertTrue(downloads.isEmpty())
        assertTrue(progress.isEmpty())
        assertFalse(File(dir, "node_modules").exists())
    }

    @Test
    fun tildePinsStayWithinTheRequestedMinorIncludingNestedDependencies() = runBlocking {
        pin("sheet", "1.2.4", """{"part":"~0.3.1"}""")
        pin("part", "0.4.0")
        pin("part", "0.3.0")
        pin("part", "0.3.2")
        assertFalse(prepare(plugin("""{"dependencies":{"sheet":"~1.1.0"}}""")))
        assertFalse(prepare(plugin("""{"dependencies":{"sheet":"~1.2"}}""")))
        assertTrue(prepare(plugin("""{"dependencies":{"sheet":"~1.2.1"}}""")))
        assertEquals(listOf("sheet@1.2.4", "part@0.3.2"), downloads)
    }

    @Test
    fun everyAlternativeMustBeSupportedEvenWhenOnePinMatches() = runBlocking {
        pin("wrapper", "1.4.0", """{"tokens":"^3.0.0 || ^4.0.0"}""")
        pin("tokens", "5.0.0")
        pin("tokens", "4.0.0")
        for (range in listOf("^4.0.0 || *", "4.0 || ^4.0.0", "^4.0.0 ||", "~2.1.0 || ^3.0.0")) {
            assertFalse(prepare(plugin("""{"dependencies":{"tokens":"$range"}}""")))
        }
        assertTrue(prepare(plugin("""{"dependencies":{"wrapper":"1.4.0"}}""")))
        assertEquals(listOf("wrapper@1.4.0", "tokens@4.0.0"), downloads)
    }

    @Test
    fun incompleteDirectTreesAndBundledPackagesKeepNpmPathWithoutPartialWrites() = runBlocking {
        pin("lib", "0.1.2")
        for (json in listOf(
            """{"dependencies":{"lib":"0.1.2","other":"^1.1.1"}}""",
            """{"dependencies":{"lib":"0.2.0"},"peerDependencies":{"lib":"0.1.2"}}""",
            """{"dependencies":{"lib":"0.1.2"},"optionalDependencies":{"other":"*"}}""",
            """{"dependencies":{"lib":"0.1.2"},"bundledDependencies":["lib"]}""",
        )) {
            val dir = plugin(json)
            assertFalse(prepare(dir))
            assertFalse(File(dir, "node_modules").exists())
        }
        val dir = plugin("""{"dependencies":{"lib":"0.1.2"}}""")
        val bundled = File(dir, "node_modules/lib/main.js")
        bundled.parentFile!!.mkdirs()
        bundled.writeText("bundled")
        assertFalse(prepare(dir))
        assertEquals("bundled", bundled.readText())
        assertTrue(downloads.isEmpty())
    }

    @Test
    fun wrongDigestIdentityOrDeclaredEdgesNeverPublish() {
        pin("lib", "1.0.0")
        val dir = plugin("""{"dependencies":{"lib":"1.0.0"}}""")
        val row = pins.getJSONObject(0)
        val bytes = archives.getValue("lib@1.0.0")
        archives["lib@1.0.0"] = bytes + 0
        assertThrows(IOException::class.java) { runBlocking { prepare(dir) } }
        archives["lib@1.0.0"] = bytes
        row.put("version", "1.0.1")
        archives["lib@1.0.1"] = bytes
        File(dir, "package.json").writeText("""{"dependencies":{"lib":"1.0.1"}}""")
        assertThrows(IOException::class.java) { runBlocking { prepare(dir) } }
        pin("child", "1.0.0")
        row.put("version", "1.0.0").put("dependencies", JSONObject("""{"child":"1.0.0"}"""))
        File(dir, "package.json").writeText("""{"dependencies":{"lib":"1.0.0"}}""")
        assertThrows(IOException::class.java) { runBlocking { prepare(dir) } }
        assertEquals(listOf("package.json"), dir.list()!!.toList())
    }

    @Test
    fun interruptedReplacementKeepsOldTreeAndRetryUsesNewSelection() = runBlocking {
        pin("lib", "1.0.0")
        pin("lib", "2.0.0")
        val dir = plugin("""{"dependencies":{"lib":"1.0.0"}}""")
        assertTrue(prepare(dir))
        val entry = File(dir, "node_modules/lib/main.js")
        File(dir, "package.json").writeText("""{"dependencies":{"lib":"2.0.0"}}""")
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PluginDependencies(pins).prepare(dir, { _, _, _ -> throw CancellationException() }, { _, _ -> })
            }
        }
        assertEquals("1.0.0", entry.readText())
        assertFalse(dir.list()!!.any { it.startsWith(".maple-deps-") })
        assertTrue(prepare(dir))
        assertEquals("2.0.0", entry.readText())
    }

    @Test
    fun round39InstallerClosuresReuseUniqueArchivesAndSkipLifecycleScripts() = runBlocking {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val catalog = JSONArray(File(root, "app/src/main/assets/plugin_dependencies.json").readText())
        val fixture = JSONObject(requireNotNull(javaClass.getResourceAsStream("/plugin_round39_dependencies.json"))
            .bufferedReader().use { it.readText() })
        assertEquals(262, catalog.length())
        for (index in 0 until catalog.length()) {
            val row = catalog.getJSONObject(index)
            pin(row.getString("name"), row.getString("version"), row.getJSONObject("dependencies").toString(), index >= 98)
        }
        val targets = fixture.getJSONObject("targets")
        for (name in targets.keys()) {
            val row = targets.getJSONObject(name)
            val expected = row.getJSONObject("closure")
            val dir = plugin(row.getJSONObject("manifest").toString())
            val original = File(dir, "package.json").readText()
            downloads.clear()
            progress.clear()
            assertTrue("$name fixed preparation", prepare(dir))
            assertEquals("$name unique archive downloads", row.getInt("uniqueArchives"), downloads.size)
            assertEquals("$name duplicate download", downloads.size, downloads.toSet().size)
            val installed = File(dir, "node_modules").walkTopDown().filter { it.isFile && it.name == "main.js" }
                .associate { it.parentFile.relativeTo(dir).invariantSeparatorsPath to it.readText() }
            assertEquals(expected.keys().asSequence().associateWith { expected.getString(it) }, installed)
            for ((path, _) in installed) {
                val scripts = JSONObject(File(dir, "$path/package.json").readText()).optJSONObject("scripts") ?: continue
                assertEquals(setOf("preinstall", "install", "postinstall", "prepare"), scripts.keys().asSequence().toSet())
                scripts.keys().forEach { assertEquals("node -e process.exit(79)", scripts.getString(it)) }
            }
            assertEquals(original, File(dir, "package.json").readText())
            downloads.clear()
            progress.clear()
            assertTrue("$name reopened preparation", prepare(dir))
            assertTrue("$name reopened download", downloads.isEmpty())
            assertTrue("$name reopened extraction", progress.isEmpty())
            assertEquals(original, File(dir, "package.json").readText())
        }
    }

    @Test
    fun onlyTheAuditedDirectMediaEdgeUsesTheHomePathsHostProjection() = runBlocking {
        val home = "@deepseek-ai/dsh-home-paths"
        val range = "0.2.1-rc.4 || >=0.2.2-rc.1 <0.3.0-0 || >=0.3.0-alpha.1 <0.4.0-0"
        fun media() = JSONObject().put("name", "@ccch1mneyyy/dsh-media").put("version", "0.4.0")
            .put("dependencies", JSONObject().put(home, range).put("image-size", "2.0.2"))
        pin("image-size", "2.0.2")
        pin(home, "0.3.0-rc.2")
        pin("parent", "1.0.0", JSONObject().put(home, range).toString())
        for (other in listOf(
            media().put("name", "other"), media().put("version", "0.4.1"),
            media().apply { getJSONObject("dependencies").put(home, "0.3.0-rc.2") },
            media().put("optionalDependencies", JSONObject().put(home, range)),
            media().apply { getJSONObject("dependencies").put("parent", "1.0.0") },
        )) assertFalse(prepare(plugin(other.toString())))
        assertTrue(downloads.isEmpty())
        val dir = plugin(media().toString())
        assertTrue(prepare(dir))
        assertEquals(listOf("image-size@2.0.2"), downloads)
        assertFalse(File(dir, "node_modules/$home").exists())
    }

    @Test
    fun lucideReactRequiresItsOwnReachablePinnedReactPeer() = runBlocking {
        pin("lucide-react", "0.468.0")
        val dir = plugin("""{"dependencies":{"lucide-react":"^0.468.0"}}""")
        assertFalse(prepare(dir))
        pin("react", "18.3.1")
        assertFalse(prepare(plugin("""{"dependencies":{"lucide-react":"0.468.0"},"peerDependencies":{"react":"^17.0.0"}}""")))
        assertTrue(downloads.isEmpty())
        assertTrue(prepare(dir))
        assertEquals("18.3.1", File(dir, "node_modules/react/main.js").readText())
        assertFalse(File(dir, "node_modules/lucide-react/node_modules/react").exists())
    }

    @Test
    fun magicContextExactPrereleaseUsesTheExistingSelectorWithoutLifecycle() = runBlocking {
        val version = "1.31.0-dev.20260911-2a43ec07e"
        pin("@huggingface/tokenizers", "0.2.0", scripts = true)
        pin("onnxruntime-common", version, scripts = true)
        for (other in listOf("1.31.0-dev.20260911-2a43ec07f", "1.31.0", "1.31.1")) {
            val rejected = plugin(JSONObject().put("dependencies", JSONObject()
                .put("@huggingface/tokenizers", "0.2.0").put("onnxruntime-common", other)).toString())
            assertFalse(prepare(rejected))
        }
        assertTrue(downloads.isEmpty())
        val dir = plugin(JSONObject().put("dependencies", JSONObject()
            .put("@huggingface/tokenizers", "0.2.0").put("onnxruntime-common", version)).toString())
        assertTrue(prepare(dir))
        assertEquals(2, downloads.size)
        assertEquals(setOf("@huggingface/tokenizers@0.2.0", "onnxruntime-common@$version"), downloads.toSet())
        assertEquals(version, File(dir, "node_modules/onnxruntime-common/main.js").readText())
    }

    @Test
    fun exactManifestLayoutUsesNearestDependenciesAndLeavesOtherRootsUntouched() = runBlocking {
        pin("alpha", "1.0.0", """{"shared":"1.0.0"}""")
        pin("beta", "1.0.0", """{"shared":"2.0.0"}""")
        pin("shared", "1.0.0")
        pin("shared", "2.0.0")
        val raw = """{"name":"demo","version":"0.3.0","dependencies":{"alpha":"1.0.0","beta":"1.0.0"}}"""
        val paths = JSONObject("""{"alpha":"1.0.0","beta":"1.0.0","shared":"1.0.0","beta/node_modules/shared":"2.0.0"}""")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        val layout = JSONObject().put("version", "0.3.0").put("manifestSha256", digest).put("paths", paths)
        val locks = JSONObject().put("pins", pins).put("layouts", JSONObject().put("demo", layout))
        suspend fun install(dir: File) = PluginDependencies(JSONArray(), locks).prepare(dir, { name, version, target ->
            val key = "$name@$version"
            downloads += key
            archives.getValue(key).inputStream().use { PluginPackageArchive.copy(it, target) }
        }, { _, _ -> })
        val dir = plugin(raw)
        assertFalse(install(plugin("$raw ")))
        paths.put("../outside", "1.0.0")
        assertFalse(install(dir))
        paths.remove("../outside")
        paths.remove("beta/node_modules/shared")
        assertFalse(install(dir))
        assertTrue(downloads.isEmpty())
        paths.put("beta/node_modules/shared", "2.0.0")
        assertTrue(install(dir))
        val modules = File(dir, "node_modules")
        assertFalse(File(modules, "alpha/node_modules").exists())
        assertEquals("2.0.0", File(modules, "beta/node_modules/shared/main.js").readText())
        val marker = File(modules, ".maple-pins").readText()
        val shared = File(modules, "shared/main.js")
        shared.writeText("damaged")
        val good = archives.getValue("shared@2.0.0")
        archives["shared@2.0.0"] = archives.getValue("shared@1.0.0")
        assertThrows(IOException::class.java) { runBlocking { install(dir) } }
        assertEquals("damaged", shared.readText())
        assertEquals(marker, File(modules, ".maple-pins").readText())
        assertFalse(dir.listFiles()!!.any { it.name.startsWith(".maple-deps-") })
        archives["shared@2.0.0"] = good
        assertTrue(install(dir))
        assertEquals("1.0.0", shared.readText())
        downloads.clear()
        assertTrue(install(dir))
        assertTrue(downloads.isEmpty())
    }

    private fun plugin(json: String) = temporary.newFolder().apply { File(this, "package.json").writeText(json) }

    private suspend fun prepare(dir: File) = PluginDependencies(pins).prepare(dir, { name, version, file ->
        val key = "$name@$version"
        downloads += key
        archives.getValue(key).inputStream().use { PluginPackageArchive.copy(it, file) }
    }, { _, fraction -> progress += fraction })

    private fun pin(name: String, version: String, edges: String = "{}", scripts: Boolean = false) {
        val meta = JSONObject().put("name", name).put("version", version).put("dependencies", JSONObject(edges))
        if (scripts) meta.put("scripts", JSONObject().apply {
            for (name in listOf("preinstall", "install", "postinstall", "prepare")) put(name, "node -e process.exit(79)")
        })
        val output = ByteArrayOutputStream()
        TarArchiveOutputStream(GZIPOutputStream(output)).use { tar ->
            for ((path, text) in mapOf("package.json" to meta.toString(), "main.js" to version)) {
                val bytes = text.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry("package/$path").apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
        val bytes = output.toByteArray()
        archives["$name@$version"] = bytes
        val digest = MessageDigest.getInstance("SHA-512").digest(bytes)
        pins.put(meta.put("sri", "sha512-" + Base64.getEncoder().encodeToString(digest)))
    }
}
