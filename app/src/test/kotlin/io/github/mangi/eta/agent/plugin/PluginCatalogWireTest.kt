package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The original package runs offline through the app's Kotlin JSONL connection. */
class PluginCatalogWireTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun originalAliasUsesGrantedInstallRecordsAndRestoresNamesAfterRestart() = runBlocking {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val archive = File(root, "work/dsh-go-audit-233/packages/dsh-go-plugin-alias-1.0.2.tgz")
        assumeTrue("The pinned original alias archive is absent", archive.isFile)
        assertEquals(
            "sha512-DEM1Eod4v0KDiSemdiYg3Sn1hT5PfUPwosXWLEJoBAg49kK+joV+dWtOdSN5Q1gASXM05xXb5QaDuogF+FH/1w==",
            "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(archive.readBytes())),
        )
        val pkg = temp.newFolder("package").canonicalFile
        val manifest = PluginPackageArchive.extract(archive, pkg)
        assertEquals("dsh-go-plugin-alias", manifest.getString("name"))
        assertEquals("1.0.2", manifest.getString("version"))
        assertEquals("lib/index.js", manifest.getString("main"))
        assertFalse(manifest.has("exports"))
        assertTrue(matchesCatalogPackage(pkg, manifest))
        assertFalse(matchesCatalogPackage(pkg, JSONObject(manifest.toString()).put("main", "other.js")))
        val originals = pkg.walkTopDown().filter(File::isFile)
            .associate { it.relativeTo(pkg).path to it.readBytes() }
        val host = File(root, "app/src/main/assets/plugin_host").canonicalFile
        val preload = File(root, "tools/tests/plugin_business.offline.mjs").canonicalFile
        val workspaces = temp.newFolder("workspaces-package").canonicalFile
        val launch = ProcessBuilder(
            "node", "--permission", "--allow-fs-read=$host", "--allow-fs-read=$pkg", "--allow-fs-write=$pkg",
            "--allow-fs-read=$workspaces", "--allow-fs-write=$workspaces", "--allow-fs-read=$preload",
            "--import", preload.toURI().toString(), File(host, "host.mjs").path, pkg.path, workspaces.path,
        ).directory(pkg).redirectError(ProcessBuilder.Redirect.INHERIT)
        launch.environment().apply {
            keys.retainAll { it.equals("SystemRoot", true) || it.equals("WINDIR", true) }
            put("HOME", File(pkg, ".home").path)
            put("USERPROFILE", File(pkg, ".home").path)
            put("TMP", pkg.path)
            put("TEMP", pkg.path)
            put("NO_COLOR", "1")
        }
        fun record(name: String, enabled: Boolean, generation: Long, error: String? = null) =
            PluginEntry(name, "synthetic-private-version", "synthetic-private-title",
                description = "synthetic-private-description", enabled = enabled, generation = generation,
                error = error, installedFrom = "synthetic-private-market",
                projectPath = File(pkg, "synthetic-private-project").path,
                config = JSONObject().put("token", "synthetic-private-token"))
        val active = record("fixture-on", true, 9)
        val inactive = record("fixture-off", false, 8)
        val unstarted = record("fixture-starting", true, 0)
        val failed = record("fixture-failed", true, 7, "synthetic-private-error")
        var records = listOf(active, inactive, unstarted, failed)
        var states = listOf(active.name to true, inactive.name to false, unstarted.name to false, failed.name to false)
        val aliases = mapOf(active.name to "离线别名")

        repeat(2) { restart ->
            withHost(launch) { channel, sent ->
                val init = channel.request("init", JSONObject().put("locale", "zh-Hans"), 10_000)
                assertEquals("ok", init.getJSONObject("native").getString("state"))
                assertEquals(0, init.getJSONArray("issues").length())
                assertEquals(listOf("alias"), init.getJSONArray("commands").objects().map { it.getString("name") })
                val entry = PluginEntry(manifest.getString("name"), manifest.getString("version"), "Alias",
                    enabled = true, generation = restart + 1L, installedFrom = "", pluginCatalogEnabled = true,
                    native = init.getJSONObject("native"), commands = init.getJSONArray("commands").objects(),
                    features = init.getJSONArray("features").strings().toSet())
                assertEquals(listOf("aliases"), entry.contributions("panels").map { it.getString("id") })
                assertTrue(entry.matchesPluginCatalog(entry))
                val installed = MutableStateFlow(listOf(entry) + records)
                fun expected() = listOf(entry.name to true) + states
                suspend fun call(op: String, params: JSONObject, granted: Boolean = true): JSONObject {
                    params.put("pluginCatalog", JSONArray().put(JSONObject()
                        .put("name", "forged-record-marker").put("enabled", true)))
                    val result = runPluginCatalog(entry, params, installed) { channel.request(op, params, 10_000) }
                    val message = sent.toString("UTF-8").lineSequence().filter(String::isNotBlank).map(::JSONObject).last()
                    assertEquals(op, message.getString("op"))
                    val wire = message.getJSONObject("params")
                    if (granted) {
                        val catalog = wire.getJSONArray("pluginCatalog").objects()
                        assertEquals(expected(), catalog.map { it.getString("name") to it.getBoolean("enabled") })
                        catalog.forEach { assertEquals(setOf("name", "enabled"), it.keys().asSequence().toSet()) }
                    } else assertFalse(wire.has("pluginCatalog"))
                    assertFalse(params.has("pluginCatalog"))
                    return result
                }
                suspend fun command(args: String, granted: Boolean = true) = call("command",
                    JSONObject().put("name", "alias").put("args", args).put("sessionId", "fixture-session"), granted)
                suspend fun panel(granted: Boolean = true) = call("view", JSONObject().put("id", "aliases")
                    .put("surface", "panel").put("locale", "zh-Hans")
                    .put("scope", JSONObject().put("sessionId", "fixture-session")), granted)

                if (restart == 0) {
                    installed.value = listOf(entry.copy(pluginCatalogEnabled = false)) + records
                    assertEquals(listing(emptyList()), command("list", false).getString("text"))
                    installed.value = listOf(entry) + records
                }
                val restored = if (restart == 0) emptyMap() else aliases
                assertEquals(listing(expected().map { it.first }, restored), command("list").getString("text"))
                val initial = panel()
                assertPanel(initial, expected(), restored)
                if (restart == 0) {
                    assertEquals("已改名：${active.name} → 离线别名", command("${active.name} 离线别名").getString("text"))
                    assertPanel(panel(), expected(), aliases)
                    assertEquals("离线别名", JSONObject(File(pkg,
                        ".maple-data/.dsh/cache/local-alias/catalog-aliases.json").readText()).getString(active.name))
                    assertFalse(File(pkg, ".maple-data/.dsh/cache/local-alias/aliases.json").exists())
                    records = listOf(active.copy(enabled = false), inactive.copy(enabled = true), failed)
                    states = listOf(active.name to false, inactive.name to true, failed.name to false)
                    installed.value = listOf(entry) + records
                    assertEquals(listing(expected().map { it.first }, aliases), command("list").getString("text"))
                    assertPanel(panel(), expected(), aliases)
                } else {
                    assertEquals("离线别名", initial.getJSONObject("data").getString(field(active.name) + "_name"))
                    installed.value = listOf(entry.copy(pluginCatalogEnabled = false)) + records
                    assertEquals(listing(emptyList()), command("list", false).getString("text"))
                    assertPanel(panel(false), emptyList(), emptyMap())
                }
                assertFalse(sent.toString("UTF-8").contains("synthetic-private-"))
                assertFalse(sent.toString("UTF-8").contains("forged-record-marker"))
                assertFalse("The host must use install records without creating a profile",
                    File(pkg, ".maple-data/.dsh/profiles").exists())
            }
        }
        originals.forEach { (path, bytes) -> assertArrayEquals("Original package changed: $path", bytes, File(pkg, path).readBytes()) }
    }

    private suspend fun withHost(
        launch: ProcessBuilder,
        action: suspend (PluginProcessConnection, ByteArrayOutputStream) -> Unit,
    ) {
        val process = launch.start()
        val sent = ByteArrayOutputStream()
        try {
            val output = object : OutputStream() {
                override fun write(value: Int) { sent.write(value); process.outputStream.write(value) }
                override fun write(bytes: ByteArray, offset: Int, count: Int) {
                    sent.write(bytes, offset, count)
                    process.outputStream.write(bytes, offset, count)
                }
                override fun flush() = process.outputStream.flush()
                override fun close() = process.outputStream.close()
            }
            PluginProcessConnection(process.inputStream, output).use { channel ->
                channel.start()
                action(channel, sent)
            }
            assertTrue("Host did not shut down on stdin close", process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }

    private fun listing(names: List<String>, aliases: Map<String, String> = emptyMap()): String =
        "插件别名（${names.size} 个）：\n" + names.joinToString("\n") { name ->
            val shown = aliases[name]?.let { "$it（$name）" } ?: name
            "$shown  ←  $name"
        }

    private fun assertPanel(result: JSONObject, states: List<Pair<String, Boolean>>, aliases: Map<String, String>) {
        assertEquals(0, result.getJSONArray("issues").length())
        val labels = nodes(result.getJSONObject("view")).filter { it.optString("type") == "collapsible" }
            .map { it.getString("label") }.toList()
        assertEquals(states.map { (name, enabled) ->
            val shown = aliases[name]?.let { "$it（$name）" } ?: name
            (if (enabled) "● 已启用" else "○ 已停用") + "  " + shown
        }, labels)
        val data = result.getJSONObject("data")
        assertEquals(setOf("aliases") + states.flatMap { listOf(field(it.first), field(it.first) + "_name") },
            data.keys().asSequence().toSet())
        states.forEach { (name, enabled) -> assertEquals(enabled, data.getBoolean(field(name))) }
    }

    private fun field(name: String) = "sw_" + name.replace(Regex("[^A-Za-z0-9]"), "_")

    private fun nodes(value: Any?): Sequence<JSONObject> = sequence {
        when (value) {
            is JSONObject -> {
                yield(value)
                for (key in value.keys()) yieldAll(nodes(value.opt(key)))
            }
            is JSONArray -> for (index in 0 until value.length()) yieldAll(nodes(value.opt(index)))
        }
    }
}
