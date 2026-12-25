package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.ui.components.plugin.PluginViewComponents
import io.github.mangi.eta.ui.components.plugin.pluginEffectList
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Opt-in release smoke test: uses the same archive, JSONL client and host as the app, without PRoot. */
class PluginEscapeArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun packagedEscapeRoundTripsFromDraftThroughPanelToEffects() = runBlocking {
        val path = System.getenv("MAPLE_ESCAPE_ARCHIVE")
        assumeNotNull(path)
        val source = File(requireNotNull(path))
        val pkg = temp.newFolder("package").canonicalFile
        val archive = File(pkg, PluginPackageArchive.ORIGINAL_ARCHIVE)
        source.inputStream().use { PluginPackageArchive.copy(it, archive, source.length()) }
        assertEquals("maple-text-escape", PluginPackageArchive.extract(archive, pkg).getString("name"))
        val host = File("src/main/assets/plugin_host").canonicalFile
        // Like PluginProcess, create the private home before granting file access to it.
        val data = File(pkg, ".maple-data").apply { mkdirs() }
        val process = ProcessBuilder(
            "node", "--permission", "--allow-fs-read=$host", "--allow-fs-read=$pkg",
            "--allow-fs-write=$data", File(host, "host.mjs").path, pkg.path,
        ).directory(pkg).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        try {
            PluginProcessConnection(process.inputStream, process.outputStream).use { channel ->
                channel.start()
                val scope = JSONObject().put("sessionId", "escape-test")
                val draft = "🍁 \"Maple Code\"\n中文"
                val expected = JSONObject.quote(draft)
                fun params() = JSONObject().put("scope", scope).put("id", "escape").put("locale", "zh-Hans")
                suspend fun invoke(input: JSONObject): JSONObject {
                    delay(270) // The bridge limits callbacks to four per second.
                    val response = channel.request("invoke", input.put("userGesture", true), 5_000)
                    assertEquals(0, response.getJSONArray("issues").length())
                    return pluginEffectList(response.getJSONArray("effects")).single()
                }
                val init = channel.request("init", JSONObject().put("locale", "zh-Hans"), 10_000)
                assertEquals("ok", init.getJSONObject("native").getString("state"))
                val open = invoke(params().put("surface", "composer.actions").put("id", "read-draft")
                    .put("context", JSONObject().put("draft", draft)))
                assertEquals("panel:escape", open.getString("page"))
                val panel = channel.request("view", params().put("components", JSONArray(PluginViewComponents)), 5_000)
                assertEquals(2, panel.getJSONObject("view").getInt("v"))
                assertEquals(draft, panel.getJSONObject("data").getString("inputText"))
                val patch = invoke(params().put("surface", "panel").put("action", "json-encode"))
                assertEquals(expected, patch.getJSONObject("data").getString("resultText"))
                for (action in listOf("copy", "insert")) {
                    val effect = invoke(params().put("surface", "panel").put("action", action))
                    assertEquals(action, effect.getString("type"))
                    assertEquals(expected, effect.getString("text"))
                }
            }
            assertTrue("Host did not shut down on stdin close", process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }
}
