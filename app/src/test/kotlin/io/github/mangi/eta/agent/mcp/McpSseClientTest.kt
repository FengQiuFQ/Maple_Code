package io.github.mangi.eta.agent.mcp

import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.data.model.McpAuthorizationType
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpTransport
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpSseClientTest {
    @Test
    fun legacyEventStreamSupportsPaginationAndRepeatedCallsOnOneConnection() = Fixture().use { fixture ->
        openMcpClient(fixture.config, "fixture-token").use { client ->
            val discovery = client.discoverTools()
            assertEquals("2024-11-05", discovery.protocolVersion)
            assertEquals(listOf("echo", "second"), discovery.tools.map { it.name })
            repeat(2) { index ->
                val result = client.callTool(discovery.tools.first(), JSONObject().put("text", "value-$index"))
                assertEquals("value-$index", result.getJSONArray("content").getJSONObject(0).getString("text"))
            }
            assertEquals(1, fixture.connections.get())
            assertEquals(2, fixture.toolCalls.get())
            assertEquals(1, fixture.initializations.get())
            assertFalse(fixture.badCredentials)
        }
    }

    @Test
    fun sideEffectingCallsAreNotRetriedOnHttpFailure() = Fixture(failCalls = true).use { fixture ->
        openMcpClient(fixture.config, "fixture-token").use { client ->
            val definition = client.discoverTools().tools.first()
            assertThrows(McpHttpStatusException::class.java) { client.callTool(definition, JSONObject()) }
            assertEquals(1, fixture.toolCalls.get())
        }
    }

    @Test
    fun closingTheClientCancelsAnOutstandingCallPromptly() = Fixture(holdCalls = true).use { fixture ->
        val client = openMcpClient(fixture.config, "fixture-token")
        val executor = Executors.newSingleThreadExecutor()
        try {
            val definition = client.discoverTools().tools.first()
            val call = executor.submit<Boolean> {
                try { client.callTool(definition, JSONObject()); false } catch (_: java.io.IOException) { true }
            }
            assertTrue(fixture.callArrived.await(3, TimeUnit.SECONDS))
            client.close()
            assertTrue(call.get(3, TimeUnit.SECONDS))
        } finally { client.close(); executor.shutdownNow() }
    }

    private class Fixture(private val failCalls: Boolean = false, private val holdCalls: Boolean = false) : AutoCloseable {
        val connections = AtomicInteger()
        val toolCalls = AtomicInteger()
        val initializations = AtomicInteger()
        val callArrived = CountDownLatch(1)
        private val closed = CountDownLatch(1)
        private val workers = Executors.newCachedThreadPool()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        @Volatile private var stream: OutputStream? = null
        @Volatile var badCredentials = false
        val config = McpServerSetting(id = "sse-fixture", name = "Fixture", url = "http://127.0.0.1:${server.address.port}/sse",
            transport = McpTransport.SSE, authorizationType = McpAuthorizationType.BEARER)

        init {
            server.executor = workers
            server.createContext("/sse") { exchange ->
                badCredentials = badCredentials || exchange.requestHeaders.getFirst("Authorization") != "Bearer fixture-token"
                connections.incrementAndGet()
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                stream = exchange.responseBody
                send("endpoint", "/messages?session=fixture")
                closed.await(15, TimeUnit.SECONDS)
                exchange.close()
            }
            server.createContext("/messages") { exchange ->
                badCredentials = badCredentials || exchange.requestHeaders.getFirst("Authorization") != "Bearer fixture-token"
                val request = JSONObject(exchange.requestBody.bufferedReader().readText())
                val method = request.getString("method")
                if (method == "tools/call") toolCalls.incrementAndGet()
                exchange.sendResponseHeaders(if (method == "tools/call" && failCalls) 503 else 202, -1)
                exchange.close()
                if (method == "tools/call") callArrived.countDown()
                if (request.has("id") && !(method == "tools/call" && (failCalls || holdCalls))) {
                    val result = when (method) {
                        "initialize" -> {
                            initializations.incrementAndGet()
                            JSONObject().put("protocolVersion", "2024-11-05").put("capabilities", JSONObject())
                        }
                        "tools/list" -> {
                            val second = request.getJSONObject("params").has("cursor")
                            JSONObject().put("tools", JSONArray().put(JSONObject().put("name", if (second) "second" else "echo")
                                .put("inputSchema", JSONObject().put("type", "object")))).apply { if (!second) put("nextCursor", "page2") }
                        }
                        else -> JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text")
                            .put("text", request.getJSONObject("params").getJSONObject("arguments").optString("text"))))
                    }
                    send("message", JSONObject().put("jsonrpc", "2.0").put("id", request.get("id")).put("result", result).toString())
                }
            }
            server.start()
        }

        @Synchronized private fun send(event: String, data: String) {
            stream?.apply { write("event: $event\ndata: $data\n\n".toByteArray()); flush() }
        }
        override fun close() { closed.countDown(); server.stop(0); workers.shutdownNow() }
    }
}
