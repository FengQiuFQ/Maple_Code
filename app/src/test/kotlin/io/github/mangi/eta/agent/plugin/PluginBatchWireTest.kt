package io.github.mangi.eta.agent.plugin

import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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

/** Offline JVM integration with the pinned original package and the app's actual Node host. */
class PluginBatchWireTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun originalBatchAdoptsTheAnswerReturnedThroughTheBidirectionalJsonLinesChannel() = runBlocking {
        val root = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val archive = File(root, "work/dsh-go-audit-233/packages/dshgo-batch-requirements-1.0.1.tgz")
        assumeTrue("The pinned original batch archive is absent", archive.isFile)
        assertEquals(
            "sha512-wzU/tqHDL8JzA5vw3tB4Ql+aP0fVHWBM7NOkQq2KOsj88tEDP/1o8jOYs7mun75KBy4D6R90cwPS4aiPTjMcSg==",
            "sha512-" + Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-512").digest(archive.readBytes())),
        )
        val pkg = temp.newFolder("package").canonicalFile
        val manifest = PluginPackageArchive.extract(archive, pkg)
        assertEquals("dshgo-batch-requirements", manifest.getString("name"))
        assertEquals("1.0.1", manifest.getString("version"))
        val originals = listOf("package.json", "cordis.patch.yml", "lib/index.js", "lib/organize.js",
            "lib/split.js", "lib/test-split.mjs").associateWith { File(pkg, it).readBytes() }
        val host = File(root, "app/src/main/assets/plugin_host").canonicalFile
        val preload = File(root, "tools/tests/plugin_business.offline.mjs").canonicalFile
        val workspaces = temp.newFolder("workspaces-package").canonicalFile
        val launch = ProcessBuilder(
            "node", "--permission", "--allow-fs-read=$host",
            "--allow-fs-read=$pkg", "--allow-fs-write=$pkg",
            "--allow-fs-read=$workspaces", "--allow-fs-write=$workspaces",
            "--allow-fs-read=$preload", "--import", preload.toURI().toString(),
            File(host, "host.mjs").path, pkg.path, workspaces.path,
        ).directory(pkg).redirectError(ProcessBuilder.Redirect.INHERIT)
        launch.environment().apply {
            val system = filterKeys { it.equals("SystemRoot", true) || it.equals("WINDIR", true) }
            clear()
            putAll(system)
            put("HOME", File(pkg, ".home").path)
            put("USERPROFILE", File(pkg, ".home").path)
            put("TMP", pkg.path)
            put("TEMP", pkg.path)
            put("NO_COLOR", "1")
        }
        val process = launch.start()
        try {
            PluginProcessConnection(process.inputStream, process.outputStream).use { channel ->
                channel.start()
                val scope = JSONObject().put("sessionId", "abc")
                val hostContext = JSONObject().put("sessionId", "abc")
                    .put("model", JSONObject().put("provider", "p").put("id", "m"))
                fun params() = JSONObject().put("id", "batch").put("surface", "panel")
                    .put("locale", "zh-Hans").put("scope", scope).put("hostContext", hostContext)
                fun action(name: String) = params().put("action", name).put("userGesture", true)
                suspend fun panelUntil(accept: (JSONObject) -> Boolean): JSONObject {
                    var panel = channel.request("view", params(), 5_000)
                    withTimeout(3_000) {
                        while (!accept(panel)) {
                            delay(25)
                            panel = channel.request("view", params(), 5_000)
                        }
                    }
                    assertEquals(0, panel.getJSONArray("issues").length())
                    return panel
                }
                val init = channel.request("init", JSONObject().put("locale", "zh-Hans"), 10_000)
                assertEquals("ok", init.getJSONObject("native").getString("state"))
                assertEquals(listOf("Unsupported injected services: sessionController"),
                    init.getJSONArray("issues").let { array -> (0 until array.length()).map(array::getString) })
                val initial = panelUntil { true }
                val input = nodes(initial.getJSONObject("view")).first { it.optString("bind") == "data.input" }
                assertEquals("inputChanged", input.getString("onChange"))
                val draft = "统一会员入口。\n登录改用手机号验证码。订单列表需要导出 CSV。🍁"
                val changed = channel.request("invoke", action(input.getString("onChange"))
                    .put("userGesture", false).put("value", JSONObject().put("bind", "data.input").put("value", draft)), 5_000)
                assertEquals(0, changed.getJSONArray("issues").length())
                panelUntil { it.getJSONObject("data").getString("input") == draft }

                val calls = LinkedBlockingQueue<JSONObject>()
                val items = listOf("登录页支持手机号验证码登录。", "订单列表增加 CSV 导出。")
                val answer = JSONObject().put("background", "统一会员入口。").put("items", JSONArray(items))
                val entry = PluginEntry("dshgo-batch-requirements", "1.0.1", "Batch", installedFrom = "",
                    enabled = true, modelTextEnabled = true, generation = 1L, native = init.getJSONObject("native"))
                val tap = action("organize").put("v", 1).put("pkg", entry.name)
                    .put("value", JSONObject().put("values", JSONObject().put("data.input", draft)))
                val organized = runPluginModelAction(entry, tap, MutableStateFlow(listOf(entry)),
                    context = { PluginHostContext(it, provider = "p", modelId = "m") }, infer = { route, request ->
                    assertEquals(PluginModelRoute("p", "m"), route)
                    calls.add(JSONObject(request.toString()))
                    JSONObject().put("reason", "stop").put("text", answer.toString())
                }) { callback -> channel.request("invoke", tap, 10_000, modelCall = callback) }
                assertEquals(0, organized.getJSONArray("issues").length())
                assertTrue(organized.getBoolean("deferred"))
                assertEquals(1, calls.size)
                val call = calls.single()
                assertEquals(1, call.getInt("attempt"))
                assertEquals("p", call.getString("provider"))
                assertEquals("m", call.getString("model"))
                assertEquals(8192, call.getInt("maxTokens"))
                assertTrue(call.getString("system").contains("\"background\": string, \"items\": string[]"))
                val prompt = call.get("input").toString()
                assertTrue(prompt, prompt.contains(JSONObject.quote(draft)))
                val effects = nodes(organized.getJSONArray("effects")).toList()
                assertEquals("整理完成，共 2 条，点「采用整理结果」", effects.first { it.optString("type") == "toast" }.getString("text"))
                val patch = effects.first { it.optString("type") == "patch" }.getJSONObject("data")
                assertFalse(patch.getBoolean("organizing"))
                assertTrue(patch.getString("formattedBody").contains(items.first()))
                val preview = panelUntil { it.getJSONObject("data").getString("formattedBody") == patch.getString("formattedBody") }
                assertEquals(draft, preview.getJSONObject("data").getString("input"))
                assertEquals("", preview.getJSONObject("data").getString("background"))
                assertFalse(nodes(preview.getJSONObject("view")).any { it.optString("type") == "list" })
                val adopt = nodes(preview.getJSONObject("view")).first { it.optString("action") == "applyFormatted" }
                assertEquals("采用整理结果", adopt.getString("label"))
                val applied = channel.request("invoke", action(adopt.getString("action")), 5_000)
                assertEquals(0, applied.getJSONArray("issues").length())
                val adopted = panelUntil { it.getJSONObject("data").getString("background") == answer.getString("background") }
                assertEquals(draft, adopted.getJSONObject("data").getString("input"))
                assertEquals(patch.getString("formattedBody"), adopted.getJSONObject("data").getString("formattedBody"))
                val entries = nodes(adopted.getJSONObject("view")).first { it.optString("type") == "list" }.getJSONArray("items")
                assertEquals(items, (0 until entries.length()).map { entries.getJSONObject(it).getString("subtitle") })
                assertEquals("Adoption must reuse the returned answer", 1, calls.size)
            }
            assertTrue("Host did not shut down on stdin close", process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            for ((path, bytes) in originals) assertArrayEquals("Original package changed: $path", bytes, File(pkg, path).readBytes())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }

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
