package io.github.mangi.eta.agent.mcp

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import java.io.IOException
import java.net.InetSocketAddress
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** HTTP 传输的暂时性失败重试：只重试幂等请求，按退避或 Retry-After 等待，状态如实记录。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class McpHttpReliabilityTest {
    private val servers = mutableListOf<HttpServer>()
    private val serverIds = mutableListOf<String>()

    @After
    fun tearDown() {
        servers.forEach { it.stop(0) }
        serverIds.forEach(McpConnectionStatusStore::clear)
    }

    private fun setting(url: String, id: String): McpServerSetting {
        serverIds += id
        return McpServerSetting(id = id, name = "Test", url = url, protocolMode = McpProtocolMode.LATEST)
    }

    @Test
    fun toolListRetriesServerErrorsWithBackoffAndReportsEachAttempt() {
        val listCalls = AtomicInteger()
        val url = localServer { exchange ->
            if (listCalls.incrementAndGet() <= 2) exchange.respond(503, "") else exchange.respond(200, TOOL_LIST)
        }
        val delays = CopyOnWriteArrayList<Long>()
        val statuses = CopyOnWriteArrayList<McpConnectionStatus>()
        val configured = setting(url, "retry-503")

        val discovery = McpHttpClient(configured, bearerToken = null, sleeper = { delay ->
            delays += delay
            statuses += McpConnectionStatusStore.get(configured.id)
        }).use { it.discoverTools() }

        assertEquals(listOf("search"), discovery.tools.map { it.name })
        assertEquals(3, listCalls.get())
        assertEquals(listOf(1_000L, 2_000L), delays.toList())
        assertEquals(listOf(1, 2), statuses.map { (it as McpConnectionStatus.Retrying).attempt })
        statuses.forEach { status ->
            status as McpConnectionStatus.Retrying
            assertEquals(McpHttpClient.MAX_TRANSIENT_RETRIES, status.maxAttempts)
            // 原因是本地说明，不显示原始状态码。
            assertFalse(status.reason.contains("503"))
            assertTrue(status.reason.isNotBlank())
        }
        assertEquals(McpConnectionStatus.Connected(1), McpConnectionStatusStore.get(configured.id))
    }

    @Test
    fun retryAfterIsHonouredAndCappedAtSixtySeconds() {
        val listCalls = AtomicInteger()
        val url = localServer { exchange ->
            when (listCalls.incrementAndGet()) {
                1 -> exchange.respond(429, "", mapOf("Retry-After" to "7"))
                2 -> exchange.respond(503, "", mapOf("Retry-After" to "3600"))
                else -> exchange.respond(200, TOOL_LIST)
            }
        }
        val delays = CopyOnWriteArrayList<Long>()

        McpHttpClient(setting(url, "retry-after"), bearerToken = null, sleeper = { delays += it }).use { it.discoverTools() }

        assertEquals(listOf(7_000L, McpHttpClient.MAX_RETRY_AFTER_MS), delays.toList())
    }

    @Test
    fun retriesStopAfterTheLimitAndTheFailureIsReported() {
        val listCalls = AtomicInteger()
        val url = localServer { exchange ->
            listCalls.incrementAndGet()
            exchange.respond(502, "")
        }
        val delays = CopyOnWriteArrayList<Long>()
        val configured = setting(url, "retry-limit")

        val failure = runCatching {
            McpHttpClient(configured, bearerToken = null, sleeper = { delays += it }).use { it.discoverTools() }
        }.exceptionOrNull()

        assertTrue(failure is McpHttpStatusException)
        assertEquals(1 + McpHttpClient.MAX_TRANSIENT_RETRIES, listCalls.get())
        assertEquals(listOf(1_000L, 2_000L, 4_000L), delays.toList())
        val status = McpConnectionStatusStore.get(configured.id) as McpConnectionStatus.Failed
        assertEquals(failure!!.message, status.reason)
        assertFalse(status.reason.contains("502"))
    }

    @Test
    fun nonTransientErrorsAreNotRetried() {
        val listCalls = AtomicInteger()
        val url = localServer { exchange ->
            listCalls.incrementAndGet()
            exchange.respond(401, "")
        }
        val delays = CopyOnWriteArrayList<Long>()

        val failure = runCatching {
            McpHttpClient(setting(url, "no-retry-401"), bearerToken = null, sleeper = { delays += it }).use { it.discoverTools() }
        }.exceptionOrNull()

        assertTrue(failure is McpHttpStatusException)
        assertEquals(1, listCalls.get())
        assertTrue(delays.isEmpty())
    }

    @Test
    fun toolCallIsNeverRetriedAutomatically() {
        val toolCalls = AtomicInteger()
        val url = localServer { exchange ->
            val body = JSONObject(exchange.requestBody.bufferedReader().use { it.readText() })
            when (body.getString("method")) {
                "tools/list" -> exchange.respond(200, TOOL_LIST)
                "tools/call" -> {
                    toolCalls.incrementAndGet()
                    exchange.respond(503, "")
                }
                else -> exchange.respond(400, "")
            }
        }
        val delays = CopyOnWriteArrayList<Long>()

        McpHttpClient(setting(url, "no-replay"), bearerToken = null, sleeper = { delays += it }).use { client ->
            val tool = client.discoverTools().tools.single()
            try {
                client.callTool(tool, JSONObject())
                fail("tools/call must surface the failure")
            } catch (expected: McpHttpStatusException) {
                assertEquals(503, expected.code)
            }
        }

        assertEquals(1, toolCalls.get())
        assertTrue(delays.isEmpty())
    }

    @Test
    fun closingDuringTheWaitStopsFurtherAttempts() {
        val listCalls = AtomicInteger()
        val url = localServer { exchange ->
            listCalls.incrementAndGet()
            exchange.respond(503, "")
        }
        val client = AtomicReference<McpHttpClient>()
        client.set(McpHttpClient(setting(url, "close-during-wait"), bearerToken = null, sleeper = { client.get().close() }))

        val failure = runCatching { client.get().discoverTools() }.exceptionOrNull()

        assertTrue(failure is McpHttpStatusException)
        assertEquals(1, listCalls.get())
    }

    @Test
    fun retryAfterAcceptsSecondsAndHttpDates() {
        assertEquals(5_000L, McpHttpClient.parseRetryAfterMs("5"))
        assertEquals(0L, McpHttpClient.parseRetryAfterMs("-3"))
        assertNull(McpHttpClient.parseRetryAfterMs(null))
        assertNull(McpHttpClient.parseRetryAfterMs("  "))
        assertNull(McpHttpClient.parseRetryAfterMs("soon"))

        val date = ZonedDateTime.of(2015, 10, 21, 7, 28, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(30_000L, McpHttpClient.parseRetryAfterMs("Wed, 21 Oct 2015 07:28:00 GMT", nowMs = date - 30_000L))
        assertEquals(0L, McpHttpClient.parseRetryAfterMs("Wed, 21 Oct 2015 07:28:00 GMT", nowMs = date + 5_000L))
    }

    @Test
    fun backoffDoublesWithoutRetryAfter() {
        val plain = IOException("reset")
        assertEquals(listOf(1_000L, 2_000L, 4_000L), (1..3).map { McpHttpClient.retryDelayMs(plain, it) })
    }

    private fun localServer(handler: (HttpExchange) -> Unit): String {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/mcp", handler)
            start()
        }
        servers += server
        return "http://127.0.0.1:${server.address.port}/mcp"
    }

    private fun HttpExchange.respond(status: Int, body: String, headers: Map<String, String> = emptyMap()) {
        headers.forEach(responseHeaders::set)
        if (body.isNotEmpty()) responseHeaders.set("Content-Type", "application/json")
        val bytes = body.toByteArray()
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private companion object {
        const val TOOL_LIST =
            """{"jsonrpc":"2.0","id":1,"result":{"resultType":"complete","tools":[{"name":"search","inputSchema":{"type":"object"}}]}}"""
    }
}
