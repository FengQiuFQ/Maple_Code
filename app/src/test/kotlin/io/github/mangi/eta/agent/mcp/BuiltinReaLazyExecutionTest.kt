package io.github.mangi.eta.agent.mcp

import android.app.Application
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BuiltinReaLazyExecutionTest {
    private val catalog = """{"tools":[
        {"name":"inspect_byte_entropy","inputSchema":{"type":"object","properties":{"path":{"type":"string"}}}},
        {"name":"inspect_android_package","inputSchema":{"type":"object"}}
    ]}"""

    private fun virtual() = BuiltinReaMcp.virtualSetting("REA", catalog)

    private fun installed(frozen: McpServerSetting) = BuiltinReaMcp.setting(
        frozen.name, LinuxDistribution.DEBIAN, LinuxExecutionBackend.PROOT,
    ).copy(
        tools = frozen.tools,
        enabledToolNames = frozen.tools.mapTo(linkedSetOf()) { it.name },
        lastProtocolVersion = McpProtocolMode.LEGACY,
    )

    private fun call(name: String = "inspect_byte_entropy") = AgentModelClient.ToolCall(
        "call", ReaMcpCatalog.CALL, JSONObject().put("name", name).put("arguments", JSONObject().put("path", "/workspace/a")).toString(),
    )

    @Test
    fun catalogSearchAndRejectedCallsNeverPrepareOrOpenAClient() {
        val prepares = AtomicInteger()
        val clients = AtomicInteger()
        val server = virtual().copy(enabledToolNames = setOf("inspect_byte_entropy"))
        McpToolExecutor(
            McpRunSnapshot(ReaMcpCatalog.project(server, null)),
            prepareBuiltinRea = { prepares.incrementAndGet(); installed(it) },
            clientFactory = { _, _ -> clients.incrementAndGet(); FakeClient() },
        ).use { executor ->
            val search = JSONObject(executor.execute(AgentModelClient.ToolCall("search", ReaMcpCatalog.SEARCH, "{}")).content)
            assertEquals(1, search.getJSONArray("tools").length())
            assertEquals("MCP_TOOL_NOT_ENABLED", JSONObject(executor.execute(call("inspect_android_package")).content).getString("code"))
            assertEquals("MCP_TOOL_NOT_ENABLED", JSONObject(executor.execute(call("unknown")).content).getString("code"))
            assertEquals("UNKNOWN_MCP_TOOL", JSONObject(executor.execute(AgentModelClient.ToolCall("x", "unknown", "{}")).content).getString("code"))
        }
        assertEquals(0, prepares.get())
        assertEquals(0, clients.get())
    }

    @Test
    fun disabledEntryHasNoModelToolsAndDoesNotInstall() {
        val server = virtual().copy(enabled = false)
        var prepared = false
        McpToolExecutor(McpRunSnapshot(ReaMcpCatalog.project(server, null)), prepareBuiltinRea = {
            prepared = true
            installed(it)
        }).use { executor ->
            assertFalse(executor.contains(ReaMcpCatalog.CALL))
            assertEquals("UNKNOWN_MCP_TOOL", JSONObject(executor.execute(call()).content).getString("code"))
        }
        assertFalse(prepared)
        assertTrue(McpRunSnapshot.project(listOf(virtual().copy(enabledToolNames = emptySet()) to null)).tools.isEmpty())
    }

    @Test
    fun firstCallPreparesOnceThenReusesTheNormalClientWithFrozenPermissions() {
        val prepares = AtomicInteger()
        val clients = AtomicInteger()
        val observed = AtomicReference<McpServerSetting>()
        val fake = FakeClient()
        val frozen = virtual().copy(enabledToolNames = setOf("inspect_byte_entropy"))
        McpToolExecutor(
            McpRunSnapshot(ReaMcpCatalog.project(frozen, null)),
            prepareBuiltinRea = { prepares.incrementAndGet(); installed(it) },
            clientFactory = { server, _ -> clients.incrementAndGet(); observed.set(server); fake },
        ).use { executor ->
            repeat(2) { assertTrue(JSONObject(executor.execute(call()).content).getBoolean("ok")) }
            assertEquals("MCP_TOOL_NOT_ENABLED", JSONObject(executor.execute(call("inspect_android_package")).content).getString("code"))
        }
        assertEquals(1, prepares.get())
        assertEquals(1, clients.get())
        assertEquals(2, fake.calls.get())
        assertFalse(BuiltinReaMcp.isVirtual(observed.get()))
        assertEquals(frozen.enabledToolNames, observed.get().enabledToolNames)
    }

    @Test
    fun failedPreparationCanBeRetriedWithoutCachingASuccessOrStartingAClient() {
        val prepares = AtomicInteger()
        val clients = AtomicInteger()
        McpToolExecutor(
            McpRunSnapshot(ReaMcpCatalog.project(virtual(), null)),
            prepareBuiltinRea = {
                if (prepares.incrementAndGet() == 1) error("dependency download HTTP 403")
                installed(it)
            },
            clientFactory = { _, _ -> clients.incrementAndGet(); FakeClient() },
        ).use { executor ->
            val failed = JSONObject(executor.execute(call()).content)
            assertFalse(failed.getBoolean("ok"))
            assertTrue(failed.getString("message").contains("403"))
            assertEquals(0, clients.get())
            assertTrue(JSONObject(executor.execute(call()).content).getBoolean("ok"))
        }
        assertEquals(2, prepares.get())
        assertEquals(1, clients.get())
    }

    @Test
    fun closingTheExecutorCancelsAWaitingPreparationWithoutHanging() {
        val entered = CountDownLatch(1)
        val gate = CompletableDeferred<Unit>()
        val result = AtomicReference<AgentModelClient.ToolResult>()
        val clients = AtomicInteger()
        val executor = McpToolExecutor(
            McpRunSnapshot(ReaMcpCatalog.project(virtual(), null)),
            prepareBuiltinRea = { entered.countDown(); gate.await(); installed(it) },
            clientFactory = { _, _ -> clients.incrementAndGet(); FakeClient() },
        )
        val caller = thread { result.set(executor.execute(call())) }
        try {
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            executor.close()
            caller.join(2_000)
            assertFalse(caller.isAlive)
            assertNotNull(result.get())
            assertEquals("MCP_EXECUTOR_CLOSED", JSONObject(result.get().content).getString("code"))
            assertEquals(0, clients.get())
        } finally {
            executor.close()
            gate.complete(Unit)
            caller.join(2_000)
        }
    }

    private class FakeClient : McpClient {
        val calls = AtomicInteger()
        override fun discoverTools(): McpHttpClient.Discovery = error("discovery must not run during execution")
        override fun callTool(tool: McpToolDefinition, arguments: JSONObject): JSONObject {
            calls.incrementAndGet()
            return JSONObject("""{"content":[{"type":"text","text":"actual result"}]}""")
        }
        override fun close() = Unit
    }
}
