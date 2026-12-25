package io.github.mangi.eta.agent.plugin

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional integration check against the local, unmodified market and dependency archives. */
class PluginOriginalDependenciesTest {
    private val npmFallback = setOf(
        "@xmanrui/dsh-im", "dsh-ghg", "dsh-go-skills-manager", "dsh-library",
        "dsh-locator", "dsh-refkeeper", "local-mcp-manager", "@liustack/modsearch",
        "dsh-opencode-go", "dsh-realtime-assistant", "dsh-remote-bridge",
        "@ccch1mneyyy/dsh-media",
    )
    private val remainingNpmFallback = setOf(
        "@elvisw/dsh-magic-context", "@liustack/modlens", "@mist-rill/dsh-remote-dshgo", "@taxueseek/argo-dsh",
        "dsh-check-pack", "dsh-contract-suite", "dsh-dida", "dsh-finops-suite", "dsh-image-designer",
        "dsh-image-editor", "dsh-science-plugin", "dsh-tiaforge",
    )
    private val schemaDirect = setOf("@anysearch/anysearch-dsh", "dsh-pet-remielle-desktop", "dsh-prompt-rewriter", "dsh-tower")
    private val windowsOnly = setOf("dsh-click", "dsh-pet-remielle-desktop")
    private val schemaPeers = setOf(
        "@keenable/dsh-keenable", "dsh-autotier", "dsh-codemod", "dsh-compact-manager", "dsh-fast",
        "dsh-go-imagegen", "dsh-gongwen-word-check", "dsh-memento", "dsh-output-styles", "dsh-tencent-meeting",
    )
    private val schemaPins = setOf("@sinclair/typebox" to "0.34.41", "@deepseek-ai/schemastery" to "3.18.5",
        "@standard-schema/spec" to "1.1.0", "@deepseek-ai/cosmokit" to "1.8.6")
    private val transportPins = setOf("ipaddr.js" to "2.3.0", "parallel-web" to "1.3.0", "eventsource-parser" to "3.1.0",
        "@deepseek-ai/schemastery" to "3.20.0", "@deepseek-ai/cosmokit" to "1.10.1")
    private val transportDirect = setOf("@mist-rill/dsh-remote-dshgo", "@parallel-web/dsh-web-search", "dsh-plugin-vscode")
    private val managerPins = setOf(
        "@modelcontextprotocol/client" to "2.4.0", "@modelcontextprotocol/core" to "2.4.0",
        "cross-spawn" to "7.1.2", "path-key" to "3.1.1", "shebang-command" to "2.0.0", "shebang-regex" to "3.0.0",
        "which" to "2.0.2", "isexe" to "2.0.0", "eventsource" to "3.0.7", "pkce-challenge" to "5.0.2",
        "jose" to "6.3.1", "commander" to "15.1.0",
    )
    private val newlyPrepared = setOf("local-mcp-manager", "dsh-go-skills-manager", "dsh-realtime-assistant", "@taxueseek/argo-dsh")
    private val leafPins = setOf("commander" to "13.1.0", "zod" to "4.6.7",
        "@huggingface/tokenizers" to "0.2.0", "onnxruntime-common" to "1.31.0-dev.20260911-2a43ec07e")
    private val leafPrepared = setOf("@liustack/modsearch", "dsh-dida", "@elvisw/dsh-magic-context")
    private val round39Prepared = setOf("@liustack/modlens", "dsh-tiaforge", "dsh-refkeeper",
        "dsh-finops-suite", "dsh-contract-suite", "dsh-check-pack")
    private val round40Expected by lazy {
        JSONObject(requireNotNull(javaClass.getResourceAsStream("/plugin_round40_dependencies.json"))
            .bufferedReader().use { it.readText() })
    }
    private val round40Prepared = setOf("@ccch1mneyyy/dsh-media", "dsh-image-designer", "dsh-image-editor",
        "dsh-remote-bridge", "dsh-science-plugin")
    private val round39Expected by lazy {
        JSONObject(requireNotNull(javaClass.getResourceAsStream("/plugin_round39_dependencies.json"))
            .bufferedReader().use { it.readText() })
    }
    private val supportedRange = Regex("""[~^]?\d+\.\d+\.\d+""")
    private val moduleManifest = Regex("(?:^|/)node_modules/(?:@[^/]+/)?[^/]+/package\\.json$")

    @Test
    fun originalMarketManifestsRespectTheLinuxArm64InstallerBoundary() {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val packages = File(root, "work/dsh-go-audit-233/packages")
        val blocked = mutableSetOf<String>()
        for (plugin in originalMarket(root)) {
            val name = plugin.getString("name")
            val version = plugin.getString("version")
            val source = archive(packages, name, version)
            val bytes = verifiedManifest(source, name, version, plugin.getJSONObject("integrity").getString("sri"))
            assumeTrue("Original market archive is absent: $name", bytes != null)
            if (name !in windowsOnly) {
                PluginPackageRules.validate(JSONObject(requireNotNull(bytes).toString(Charsets.UTF_8).removePrefix("\uFEFF")))
                continue
            }
            val directory = Files.createTempDirectory("maple-platform-").toFile()
            try {
                val error = assertThrows(IOException::class.java) { runBlocking { PluginPackageArchive.extract(source, directory) } }
                assertTrue("$name: ${error.message}", error.message.orEmpty().contains("win32") && error.message.orEmpty().contains("linux"))
                blocked += name
            } finally {
                assertTrue(directory.deleteRecursively())
            }
        }
        assertEquals(windowsOnly, blocked)
    }

    @Test
    fun originalArchivesInstallAndReopenAllLinuxArm64Closures() = runBlocking {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val latest = originalMarket(root)
        val catalog = File(root, "app/src/main/assets/plugin_dependencies.json").readText()
        val locks = JSONObject(File(root, "app/src/main/assets/plugin_dependency_layouts.json").readText())
        val layouts = locks.getJSONObject("layouts")
        val layoutPins = locks.getJSONArray("pins")
        assertEquals(228, layoutPins.length())
        val lockedNames = npmFallback + remainingNpmFallback - newlyPrepared - leafPrepared - round39Prepared - round40Prepared
        assertEquals(lockedNames, layouts.keys().asSequence().toSet())
        assertEquals(262, lockedNames.sumOf { layouts.getJSONObject(it).getJSONObject("paths").length() })
        val pins = JSONArray(catalog).let { array -> (0 until array.length()).map(array::getJSONObject) }
        assertEquals(262, pins.size)
        assertEquals(round40Prepared, round40Expected.getJSONObject("targets").keys().asSequence().toSet())
        val appended = round39Expected.getJSONArray("pinCoordinates")
        assertEquals((0 until appended.length()).map { index ->
            appended.getJSONArray(index).let { it.getString(0) to it.getString(1) }
        }, pins.subList(98, 162).map { it.getString("name") to it.getString("version") })
        val privatePins = pins.filter { (it.getString("name") to it.getString("version")) in schemaPins }
        assertEquals(schemaPins, privatePins.map { it.getString("name") to it.getString("version") }.toSet())
        assertEquals(transportPins, pins.filter { (it.getString("name") to it.getString("version")) in transportPins }
            .map { it.getString("name") to it.getString("version") }.toSet())
        assertEquals(managerPins, pins.filter { (it.getString("name") to it.getString("version")) in managerPins }
            .map { it.getString("name") to it.getString("version") }.toSet())
        assertEquals(leafPins, pins.filter { (it.getString("name") to it.getString("version")) in leafPins }
            .map { it.getString("name") to it.getString("version") }.toSet())
        assertEquals(listOf("4.6.6", "4.6.7", "4.4.3"), pins.filter { it.getString("name") == "zod" }.map { it.getString("version") })
        assertEquals(listOf("15.1.0", "13.1.0"), pins.filter { it.getString("name") == "commander" }.map { it.getString("version") })
        val runtimePins = pins.filter { it.getString("name") in setOf("chokidar", "readdirp", "undici", "ws") }
        assertEquals(setOf("chokidar" to "5.0.0", "readdirp" to "5.1.1", "undici" to "7.30.5", "undici" to "7.30.0", "undici" to "8.10.0", "ws" to "8.21.3"),
            runtimePins.map { it.getString("name") to it.getString("version") }.toSet())
        val previous = latest.filter {
            (it.optJSONObject("stagedDependencies")?.length() ?: 0) > 0 || (it.optJSONObject("stagedPeerDependencies")?.length() ?: 0) > 0
        }
        assertEquals(55, previous.size)
        val privateDirect = latest.filter { plugin ->
            val declared = plugin.getJSONObject("static").optJSONObject("dependenciesDeclared")
            privatePins.any { pin -> matches(pin.getString("version"), declared?.optString(pin.getString("name")).orEmpty()) }
        }
        assertEquals(schemaDirect, privateDirect.map { it.getString("name") }.toSet())
        val previousCases = (previous + privateDirect).distinctBy { it.getString("name") to it.getString("version") }
            .filterNot { it.getString("name") in windowsOnly }
        assertEquals(58, previousCases.size)
        val cases = latest.filterNot { it.getString("name") in windowsOnly }
        assertEquals(254, cases.size)
        val changedDirect = latest.filter { plugin ->
            val declared = plugin.getJSONObject("static").optJSONObject("dependenciesDeclared") ?: JSONObject()
            declared.keys().asSequence().any { name ->
                val selected = pins.firstOrNull { it.getString("name") == name && matches(it.getString("version"), declared.getString(name)) }
                selected != null && (name to selected.getString("version")) in transportPins
            }
        }.map { it.getString("name") }.toSet()
        assertEquals(transportDirect, changedDirect)
        val changedPeers = latest.filter { plugin ->
            val declared = plugin.getJSONObject("static").optJSONObject("peerDependenciesDeclared") ?: JSONObject()
            declared.keys().asSequence().any { name ->
                val selected = pins.firstOrNull { it.getString("name") == name && matches(it.getString("version"), declared.getString(name)) }
                selected != null && (name to selected.getString("version")) in transportPins
            }
        }.map { it.getString("name") }.toSet()
        assertEquals(setOf("dsh-go-context-gate", "dsh-go-plugin-skymoni", "dsh-opencode-go", "dsh-science-review",
            "dsh-suggestion-chips", "local-round-compaction"), changedPeers)
        val runtimeMatches = latest.filter { plugin ->
            listOf("dependenciesDeclared", "peerDependenciesDeclared").any { field ->
                val declared = plugin.optJSONObject("static")?.optJSONObject(field)
                runtimePins.any { pin ->
                    val range = declared?.optString(pin.getString("name")).orEmpty()
                    matches(pin.getString("version"), range)
                }
            }
        }.map { it.getString("name") }.toSet()
        assertEquals(setOf("@liustack/modlens", "@liustack/modsearch", "dsh-opencode-go", "dsh-permission-rules", "dsh-realtime-assistant", "dsh-remote-bridge", "dsh-xiaomi-tts"), runtimeMatches)
        assertEquals(4, previousCases.count { it.getJSONObject("stagedDependencies").has("fast-xml-parser") })
        assertEquals(12, previousCases.count { it.getJSONObject("stagedPeerDependencies").length() > 0 })
        assertEquals(5, previousCases.count { it.getJSONObject("stagedPeerDependencies").has("react") })
        val packages = File(root, "work/dsh-go-audit-233/packages")
        val vendor = File(root, "work/plugin-dev/vendor23")
        // Validate every archive that exists before skipping an incomplete local fixture set.
        val originals = cases.associate { plugin ->
            val name = plugin.getString("name")
            val version = plugin.getString("version")
            (name to version) to verifiedManifest(archive(packages, name, version), name, version, plugin.getJSONObject("integrity").getString("sri"))
        }
        val pinned = (pins + List(layoutPins.length(), layoutPins::getJSONObject)).associate { pin ->
            val name = pin.getString("name")
            val version = pin.getString("version")
            (name to version) to verifiedManifest(archive(vendor, name, version), name, version, pin.getString("sri"))
        }
        assumeTrue("Local original or fixed dependency archives are absent", originals.values.none { it == null } && pinned.values.none { it == null })
        var prepared = 0
        var previousPrepared = 0
        var emptyTrees = 0
        var fixedTrees = 0
        for (plugin in cases) {
            val name = plugin.getString("name")
            val version = plugin.getString("version")
            val identity = "$name@$version"
            val original = requireNotNull(originals[name to version])
            // New roots and the statically skipped zod packages use fixed original-manifest expectations.
            if (name in round39Prepared) {
                val expected = round39Expected.getJSONObject("targets").getJSONObject(name)
                assertEquals("$identity fixture version", expected.getString("version"), version)
                assertEquals("$identity fixture integrity", expected.getString("sri"), plugin.getJSONObject("integrity").getString("sri"))
            }
            val closure = when (name) {
                in lockedNames -> {
                    val paths = layouts.getJSONObject(name).getJSONObject("paths")
                    JSONObject().apply { paths.keys().forEach { put("node_modules/$it", paths.getString(it)) } }
                }
                in round40Prepared -> round40Closure(name)
                in round39Prepared -> round39Expected.getJSONObject("targets").getJSONObject(name).getJSONObject("closure")
                in schemaDirect -> schemaClosure(name == "dsh-tower")
                "@parallel-web/dsh-web-search" -> transportClosure().put("node_modules/eventsource-parser", "3.1.0")
                    .put("node_modules/ipaddr.js", "2.3.0").put("node_modules/parallel-web", "1.3.0")
                "dsh-plugin-vscode" -> transportClosure()
                "local-mcp-manager" -> mcpClosure()
                "dsh-go-skills-manager" -> JSONObject().put("node_modules/commander", "15.1.0").put("node_modules/yaml", "2.9.1")
                "dsh-realtime-assistant" -> schemaClosure(false).put("node_modules/ws", "8.21.3")
                "@taxueseek/argo-dsh" -> transportClosure()
                "@liustack/modsearch" -> JSONObject().put("node_modules/commander", "13.1.0").put("node_modules/undici", "7.30.5")
                "dsh-dida" -> JSONObject().put("node_modules/zod", "4.6.7")
                "@elvisw/dsh-magic-context" -> JSONObject().put("node_modules/@huggingface/tokenizers", "0.2.0")
                    .put("node_modules/onnxruntime-common", "1.31.0-dev.20260911-2a43ec07e")
                "dsh-fast", "dsh-observe" -> JSONObject().put("node_modules/zod", "4.6.6")
                else -> plugin.optJSONObject("stagedDependencyClosure") ?: JSONObject()
            }
            val directory = Files.createTempDirectory("maple-original-deps-").toFile().canonicalFile
            try {
                val source = archive(packages, name, version)
                PluginPackageArchive.extract(source, directory)
                assertArrayEquals("$identity extracted manifest", original, File(directory, "package.json").readBytes())
                val bundled = layouts.optJSONObject(name)?.optJSONObject("bundled")
                val bundledBytes = if (bundled == null) emptyMap() else {
                    assertEquals(8, bundled.length())
                    assertEquals("2.28.0", bundled.getString("nan"))
                    source.copyTo(File(directory, PluginPackageArchive.ORIGINAL_ARCHIVE))
                    File(directory, "node_modules").walkTopDown().filter { it.isFile }.associateWith { it.readBytes() }
                        .also { assertEquals(359, it.size) }
                }
                val requested = mutableListOf<Pair<String, String>>()
                val ready = PluginDependencies(JSONArray(catalog), locks).prepare(directory, { dependency, selectedVersion, destination ->
                    val coordinate = dependency to selectedVersion
                    assertTrue("$identity requested an unpinned dependency: $coordinate", pinned.containsKey(coordinate))
                    assertFalse("$identity fetch destination already exists", destination.exists())
                    requested += coordinate
                    val source = archive(vendor, dependency, selectedVersion)
                    source.inputStream().use { PluginPackageArchive.copy(it, destination, source.length()) }
                }, { _, _ -> })
                assertTrue("$identity pinned dependency preparation", ready)
                prepared++
                if (previousCases.any { it.getString("name") == name }) previousPrepared++
                val expected = closure.keys().asSequence().map { it.substringAfterLast("node_modules/") to closure.getString(it) }.toSet()
                assertEquals("$identity fetched coordinates", expected, requested.toSet())
                assertEquals("$identity fetches each archive once", expected.size, requested.size)
                if (name in round40Prepared) {
                    assertEquals("$identity unique archive fetches",
                        round40Expected.getJSONObject("targets").getJSONObject(name).getInt("archives"), requested.size)
                }
                val expectedManifests = pinned.toMutableMap()
                bundled?.keys()?.forEach { dependency ->
                    val versionInBundle = bundled.getString(dependency)
                    closure.put("node_modules/$dependency", versionInBundle)
                    expectedManifests[dependency to versionInBundle] = bundledBytes.getValue(File(directory, "node_modules/$dependency/package.json"))
                }
                assertClosure(identity, directory, closure, expectedManifests)
                if (closure.length() == 0) {
                    emptyTrees++
                    assertFalse("$identity created an empty dependency tree", File(directory, "node_modules").exists())
                } else fixedTrees++
                assertArrayEquals("$identity manifest after preparation", original, File(directory, "package.json").readBytes())
                val reopened = PluginDependencies(JSONArray(catalog), locks).prepare(directory, { dependency, selectedVersion, _ ->
                    error("$identity refetched $dependency@$selectedVersion after reopening")
                }, { _, _ -> })
                assertTrue("$identity reopened dependency preparation", reopened)
                assertArrayEquals("$identity manifest after reopening", original, File(directory, "package.json").readBytes())
                assertClosure(identity, directory, closure, expectedManifests)
                bundledBytes.forEach { (file, bytes) -> assertArrayEquals(file.path, bytes, file.readBytes()) }
            } finally {
                assertTrue("Temporary package directory was not removed: $directory", directory.deleteRecursively())
            }
        }
        // Keep the original 58-case cohort separate from later additions.
        assertEquals(46, previousCases.count { it.getString("name") !in npmFallback })
        assertEquals(58, previousPrepared)
        assertEquals(setOf("local-mcp-manager", "dsh-go-skills-manager", "dsh-realtime-assistant"),
            newlyPrepared.intersect(previousCases.map { it.getString("name") }.toSet()))
        assertEquals(setOf("@liustack/modsearch"), leafPrepared.intersect(previousCases.map { it.getString("name") }.toSet()))
        assertEquals(setOf("dsh-refkeeper"), round39Prepared.intersect(previousCases.map { it.getString("name") }.toSet()))
        assertEquals(254, prepared)
        assertEquals(180, emptyTrees)
        assertEquals(74, fixedTrees)
    }

    @Test
    fun originalHostPeerDeclarationsNeverInstallThePrivateSchemaPins() = runBlocking {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val latest = originalMarket(root)
        val catalog = File(root, "app/src/main/assets/plugin_dependencies.json").readText()
        val pins = JSONArray(catalog).let { array -> (0 until array.length()).map(array::getJSONObject) }
        val privatePins = pins.filter { (it.getString("name") to it.getString("version")) in schemaPins }
        assertEquals(schemaPins, privatePins.map { it.getString("name") to it.getString("version") }.toSet())
        val cases = latest.filter { plugin ->
            val declared = plugin.getJSONObject("static").optJSONObject("peerDependenciesDeclared")
            plugin.getString("name") !in schemaDirect && privatePins.any { pin ->
                matches(pin.getString("version"), declared?.optString(pin.getString("name")).orEmpty())
            }
        }
        assertEquals(schemaPeers, cases.map { it.getString("name") }.toSet())
        val packages = File(root, "work/dsh-go-audit-233/packages")
        val vendor = File(root, "work/plugin-dev/vendor23")
        val originals = cases.associate { plugin ->
            val name = plugin.getString("name")
            val version = plugin.getString("version")
            (name to version) to verifiedManifest(archive(packages, name, version), name, version, plugin.getJSONObject("integrity").getString("sri"))
        }
        val pinned = pins.associate { pin ->
            val name = pin.getString("name")
            val version = pin.getString("version")
            (name to version) to verifiedManifest(archive(vendor, name, version), name, version, pin.getString("sri"))
        }
        assumeTrue("Local original or fixed dependency archives are absent", originals.values.none { it == null } && pinned.values.none { it == null })
        var emptyTrees = 0
        for (plugin in cases) {
            val name = plugin.getString("name")
            val version = plugin.getString("version")
            val identity = "$name@$version"
            val original = requireNotNull(originals[name to version])
            // This package was statically skipped by the prior host audit, but its zod dependency is complete.
            val closure = if (name == "dsh-fast") JSONObject().put("node_modules/zod", "4.6.6")
                else plugin.optJSONObject("stagedDependencyClosure") ?: JSONObject()
            val directory = Files.createTempDirectory("maple-original-peers-").toFile().canonicalFile
            try {
                PluginPackageArchive.extract(archive(packages, name, version), directory)
                assertArrayEquals("$identity extracted manifest", original, File(directory, "package.json").readBytes())
                val requested = mutableListOf<Pair<String, String>>()
                assertTrue("$identity private dependency preparation", PluginDependencies(JSONArray(catalog)).prepare(directory, { dependency, selectedVersion, destination ->
                    val coordinate = dependency to selectedVersion
                    assertTrue("$identity requested an unpinned dependency: $coordinate", pinned.containsKey(coordinate))
                    assertFalse("$identity installed a host peer", dependency.startsWith("@deepseek-ai/"))
                    requested += coordinate
                    val source = archive(vendor, dependency, selectedVersion)
                    source.inputStream().use { PluginPackageArchive.copy(it, destination, source.length()) }
                }, { _, _ -> }))
                val expected = closure.keys().asSequence().map { it.substringAfterLast("node_modules/") to closure.getString(it) }.toSet()
                assertEquals("$identity fetched coordinates", expected, requested.toSet())
                assertClosure(identity, directory, closure, pinned)
                if (closure.length() == 0) {
                    emptyTrees++
                    assertFalse("$identity created an empty dependency tree", File(directory, "node_modules").exists())
                }
                assertTrue("$identity reopened dependency preparation", PluginDependencies(JSONArray(catalog)).prepare(directory, { dependency, selectedVersion, _ ->
                    error("$identity refetched $dependency@$selectedVersion after reopening")
                }, { _, _ -> }))
                assertClosure(identity, directory, closure, pinned)
                assertArrayEquals("$identity manifest after reopening", original, File(directory, "package.json").readBytes())
            } finally {
                assertTrue("Temporary package directory was not removed: $directory", directory.deleteRecursively())
            }
        }
        assertEquals(6, emptyTrees)
    }

    private fun originalMarket(root: File): List<JSONObject> {
        val reports = listOf("round30/integrated/final/apk", "round32/final-host", "round33/final-host", "round34/final-host")
            .map { File(root, "work/plugin-dev/audit23/$it/report.json") }
        assumeTrue("Local original-package audit report is absent", reports.all { it.exists() })
        // Apply only exact package versions from incremental replays, not a replacement market.
        val latest = linkedMapOf<Pair<String, String>, JSONObject>()
        reports.forEachIndexed { index, file ->
            val plugins = JSONObject(file.readText()).getJSONArray("plugins")
            for (i in 0 until plugins.length()) {
                val row = plugins.getJSONObject(i)
                val key = row.getString("name") to row.getString("version")
                if (index > 0) assertEquals(latest.getValue(key).getJSONObject("integrity").getString("sri"),
                    row.getJSONObject("integrity").getString("sri"))
                latest[key] = row
            }
        }
        assertEquals(256, latest.size)
        return latest.values.toList()
    }

    // Keep historical report cohorts on their original stable-range discovery filter.
    private fun matches(version: String, range: String) = range.length <= 4096 &&
        range.split("||").all { supportedRange.matches(it.trim()) } && PluginSemver.satisfies(version, range)

    // Expand the frozen edge fixture, without using the installer's semver selector.
    private fun round40Closure(name: String): JSONObject {
        val target = round40Expected.getJSONObject("targets").getJSONObject(name)
        val children = round40Expected.getJSONObject("children")
        val result = JSONObject()
        fun expand(parent: String, edges: JSONObject) {
            for (child in edges.keys()) {
                val version = edges.getString(child)
                val path = parent + "node_modules/" + child
                result.put(path, version)
                children.optJSONObject("$child@$version")?.let { expand("$path/", it) }
            }
        }
        expand("", target.getJSONObject("roots"))
        assertEquals(name, target.getInt("locations"), result.length())
        return result
    }

    private fun schemaClosure(tower: Boolean) = JSONObject()
        .put("node_modules/@deepseek-ai/schemastery", "3.18.5")
        .put("node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec", "1.1.0")
        .put("node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit", "1.8.6")
        .apply { if (tower) put("node_modules/@sinclair/typebox", "0.34.41") }

    private fun transportClosure() = JSONObject()
        .put("node_modules/@deepseek-ai/schemastery", "3.20.0")
        .put("node_modules/@deepseek-ai/schemastery/node_modules/@standard-schema/spec", "1.1.0")
        .put("node_modules/@deepseek-ai/schemastery/node_modules/@deepseek-ai/cosmokit", "1.10.1")

    private fun mcpClosure(): JSONObject {
        val client = "node_modules/@modelcontextprotocol/client"
        val spawn = "$client/node_modules/cross-spawn"
        return JSONObject()
            .put(client, "2.4.0").put(spawn, "7.1.2").put("$spawn/node_modules/path-key", "3.1.1")
            .put("$spawn/node_modules/shebang-command", "2.0.0")
            .put("$spawn/node_modules/shebang-command/node_modules/shebang-regex", "3.0.0")
            .put("$spawn/node_modules/which", "2.0.2").put("$spawn/node_modules/which/node_modules/isexe", "2.0.0")
            .put("$client/node_modules/eventsource", "3.0.7")
            .put("$client/node_modules/eventsource/node_modules/eventsource-parser", "3.1.0")
            .put("$client/node_modules/eventsource-parser", "3.1.0").put("$client/node_modules/jose", "6.3.1")
            .put("$client/node_modules/pkce-challenge", "5.0.2").put("$client/node_modules/zod", "4.6.6")
            .put("$client/node_modules/@modelcontextprotocol/core", "2.4.0")
            .put("$client/node_modules/@modelcontextprotocol/core/node_modules/zod", "4.6.6")
            .put("node_modules/zod", "4.6.6")
    }


    private fun assertClosure(identity: String, directory: File, closure: JSONObject, pinned: Map<Pair<String, String>, ByteArray?>) {
        val manifests = File(directory, "node_modules").walkTopDown().filter {
            it.isFile && moduleManifest.containsMatchIn(it.relativeTo(directory).invariantSeparatorsPath)
        }.associateBy { it.parentFile.relativeTo(directory).invariantSeparatorsPath }
        assertEquals("$identity installed paths", closure.keys().asSequence().toSet(), manifests.keys)
        closure.keys().forEach { path ->
            val name = path.substringAfterLast("node_modules/")
            val version = closure.getString(path)
            val bytes = manifests.getValue(path).readBytes()
            assertIdentity("$identity/$path", bytes, name, version)
            assertArrayEquals("$identity/$path original manifest", requireNotNull(pinned[name to version]), bytes)
        }
    }

    private fun archive(directory: File, name: String, version: String) = File(directory,
        if (name == "@deepseek-ai/cosmokit" && version == "1.10.1") "cosmokit-1.10.1.tgz"
        else "${name.replace("/", "__")}-$version.tgz")

    private fun verifiedManifest(source: File, name: String, version: String, expectedIntegrity: String): ByteArray? {
        if (!source.exists()) return null
        assertTrue("Archive must be a file: $source", source.isFile)
        val digest = MessageDigest.getInstance("SHA-512")
        source.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        PluginPackageArchive.verifyIntegrity(expectedIntegrity, "sha512-" + Base64.getEncoder().encodeToString(digest.digest()))
        val bytes = originalManifest(source)
        assertIdentity(source.path, bytes, name, version)
        return bytes
    }

    private fun originalManifest(source: File): ByteArray {
        GZIPInputStream(source.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextEntry ?: break
                    if (entry.name.removePrefix("./") == "package/package.json") {
                        assertTrue("Invalid original manifest entry: $source", entry.isFile && entry.size in 0L..PluginPackageArchive.MAX_MANIFEST_BYTES)
                        return tar.readBytes().also { assertEquals("Truncated original manifest: $source", entry.size, it.size.toLong()) }
                    }
                }
            }
        }
        error("Missing original package/package.json: $source")
    }

    private fun assertIdentity(context: String, bytes: ByteArray, name: String, version: String) {
        val manifest = JSONObject(bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF"))
        assertEquals("$context name", name, manifest.getString("name"))
        assertEquals("$context version", version, manifest.getString("version"))
    }
}
