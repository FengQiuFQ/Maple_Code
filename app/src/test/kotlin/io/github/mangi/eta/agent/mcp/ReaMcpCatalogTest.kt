package io.github.mangi.eta.agent.mcp

import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReaMcpCatalogTest {
    @Test
    fun largeCatalogProjectsOnlyTwoSchemas() {
        val server = setting((1..263).map { definition("tool_$it", "Detailed input ".repeat(30)) })
        val projected = ReaMcpCatalog.project(server, "frozen-token")
        val tools = JSONArray().also(McpRunSnapshot(projected)::appendModelTools)

        assertEquals(listOf("rea_search_tools", "rea_call_tool"), projected.map { it.modelName })
        assertEquals(2, tools.length())
        assertTrue(tools.toString().toByteArray().size < 3000)
        assertTrue(projected.all { it.bearerToken == "frozen-token" })
    }

    @Test
    fun projectionReservesBothCatalogEntrypointsWithinTheExisting64ToolBudget() {
        val direct = setting((1..100).map { definition("direct_$it") }).copy(id = "remote")
        val builtin = setting((1..263).map { definition("rea_$it") })
        val snapshot = McpRunSnapshot.project(listOf(direct to null, builtin to null))

        assertEquals(64, snapshot.tools.size)
        assertEquals(62, snapshot.tools.count { it.operation == McpRunOperation.DIRECT })
        assertTrue(snapshot.resolve(ReaMcpCatalog.SEARCH) != null)
        assertTrue(snapshot.resolve(ReaMcpCatalog.CALL) != null)
        val disabled = McpRunSnapshot.project(listOf(direct to null, builtin.copy(enabledToolNames = emptySet()) to null))
        assertEquals(64, disabled.tools.size)
        assertTrue(disabled.tools.all { it.operation == McpRunOperation.DIRECT })
    }

    @Test
    fun searchOnlyReturnsEnabledToolsAndPagesWithoutDiscardingTheDirectory() {
        val server = setting(listOf(
            definition("inspect_android_package", "Inspect APK package metadata"),
            definition("inspect_android_class", "Inspect APK class source"),
            definition("disabled_android", "Inspect APK secret"),
        )).copy(enabledToolNames = setOf("inspect_android_package", "inspect_android_class"))
        val first = ReaMcpCatalog.search(server, JSONObject().put("query", "APK").put("limit", 1))
        val second = ReaMcpCatalog.search(server, JSONObject().put("query", "APK").put("limit", 1).put("offset", first.getInt("next_offset")))

        assertEquals(2, first.getInt("total"))
        assertEquals("inspect_android_class", first.getJSONArray("tools").getJSONObject(0).getString("name"))
        assertEquals("inspect_android_package", second.getJSONArray("tools").getJSONObject(0).getString("name"))
        assertFalse(second.has("next_offset"))
        assertFalse(first.toString().contains("disabled_android"))
        assertTrue(first.getJSONArray("tools").getJSONObject(0).has("input_schema"))
    }

    @Test
    fun exactToolNameRanksBeforeDescriptionMatches() {
        val server = setting(listOf(
            definition("other", "inspect_byte_entropy"),
            definition("inspect_byte_entropy", "File entropy"),
        ))
        val result = ReaMcpCatalog.search(server, JSONObject().put("query", "inspect_byte_entropy"))
        assertEquals("inspect_byte_entropy", result.getJSONArray("tools").getJSONObject(0).getString("name"))
    }

    @Test
    fun disabledServerHasNoCatalogAndCallsAreRejected() {
        val server = setting(listOf(definition("inspect_byte_entropy"))).copy(enabled = false)
        assertTrue(ReaMcpCatalog.project(server, null).isEmpty())
        val result = runCatching {
            ReaMcpCatalog.resolveCall(
                McpRunTool(ReaMcpCatalog.CALL, server, definition(ReaMcpCatalog.CALL), null),
                JSONObject().put("name", "inspect_byte_entropy").put("arguments", JSONObject()),
            )
        }
        assertTrue(result.isFailure)
    }

    @Test
    fun catalogCallReusesNormalClientAndFrozenPermissions() {
        val requests = AtomicInteger()
        val observed = AtomicReference<JSONObject>()
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/mcp") { exchange ->
                requests.incrementAndGet()
                observed.set(JSONObject(exchange.requestBody.bufferedReader().readText()))
                val bytes = """{"jsonrpc":"2.0","id":1,"result":{"resultType":"complete","content":[{"type":"text","text":"real tool result"}]}}""".toByteArray()
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try {
            val server = setting(listOf(definition("inspect_byte_entropy"), definition("disabled_tool")))
                .copy(url = "http://127.0.0.1:${http.address.port}/mcp", enabledToolNames = setOf("inspect_byte_entropy"))
            val executor = McpToolExecutor(McpRunSnapshot(ReaMcpCatalog.project(server, null)))
            val denied = executor.execute(AgentModelClient.ToolCall("1", ReaMcpCatalog.CALL,
                """{"name":"disabled_tool","arguments":{}}"""))
            assertEquals("MCP_TOOL_NOT_ENABLED", JSONObject(denied.content).getString("code"))
            assertEquals(0, requests.get())
            val result = executor.execute(AgentModelClient.ToolCall("2", ReaMcpCatalog.CALL,
                """{"name":"inspect_byte_entropy","arguments":{"path":"/workspace/fixture.apk"}}"""))
            executor.close()

            assertTrue(JSONObject(result.content).getBoolean("ok"))
            assertEquals(1, requests.get())
            assertEquals("inspect_byte_entropy", observed.get().getJSONObject("params").getString("name"))
            assertEquals("/workspace/fixture.apk", observed.get().getJSONObject("params").getJSONObject("arguments").getString("path"))
        } finally {
            http.stop(0)
        }
    }

    @Test
    fun localSearchNeverOpensClientAndClosedExecutorRejectsIt() {
        val server = setting(listOf(definition("inspect_byte_entropy")))
        val executor = McpToolExecutor(McpRunSnapshot(ReaMcpCatalog.project(server, null)))
        val result = executor.execute(AgentModelClient.ToolCall("1", ReaMcpCatalog.SEARCH, "{}"))
        assertEquals(1, JSONObject(result.content).getJSONArray("tools").length())
        executor.close()
        val closed = executor.execute(AgentModelClient.ToolCall("2", ReaMcpCatalog.SEARCH, "{}"))
        assertEquals("MCP_EXECUTOR_CLOSED", JSONObject(closed.content).getString("code"))
    }

    private fun definition(name: String, description: String = "") =
        McpToolDefinition(name, description = description, inputSchemaJson = """{"type":"object","properties":{"path":{"type":"string"}}}""")

    private fun setting(tools: List<McpToolDefinition>) = McpServerSetting(
        id = BuiltinReaMcp.SERVER_ID,
        name = "Local analysis",
        url = "http://127.0.0.1:1/mcp",
        lastProtocolVersion = McpProtocolMode.LATEST,
        tools = tools,
        enabledToolNames = tools.mapTo(linkedSetOf()) { it.name },
    )
}
