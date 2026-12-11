package io.github.mangi.eta.agent.mcp

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** stdio 传输的分帧、id 匹配、服务端请求应答与关闭行为。 */
class McpStdioConnectionTest {
    private val executor = Executors.newCachedThreadPool()
    private val serverOutput = QueueInputStream()
    private val clientWrites = LineCaptureOutputStream()
    private val logs = LinkedBlockingQueue<String>()
    private val closedCalls = AtomicInteger()
    private val closedCause = LinkedBlockingQueue<Any>()

    private fun connection(maxMessageBytes: Int = 1 shl 20) = McpStdioConnection(
        input = serverOutput,
        output = clientWrites,
        onLog = { logs.put(it) },
        onClosed = { cause ->
            closedCalls.incrementAndGet()
            closedCause.put(cause ?: NO_CAUSE)
        },
        maxMessageBytes = maxMessageBytes,
        threadName = "mcp-stdio-test",
    ).also { it.start() }

    @After
    fun tearDown() {
        serverOutput.end()
        executor.shutdownNow()
    }

    private fun McpStdioConnection.requestAsync(method: String, timeoutMs: Long = 5_000): Future<JSONObject> =
        executor.submit(Callable { request(method, JSONObject().put("probe", method), timeoutMs) })

    private fun nextWrite(): JSONObject {
        val line = clientWrites.lines.poll(5, TimeUnit.SECONDS) ?: error("client wrote nothing")
        assertFalse("each message is a single line", line.contains('\n'))
        return JSONObject(line)
    }

    private fun failureOf(future: Future<*>): Throwable = try {
        future.get(5, TimeUnit.SECONDS)
        error("expected a failure")
    } catch (failure: ExecutionException) {
        failure.cause!!
    }

    @Test
    fun requestsAreFramedAsSingleJsonLines() {
        val connection = connection()
        val future = connection.requestAsync("tools/list")

        val sent = nextWrite()
        assertEquals("2.0", sent.getString("jsonrpc"))
        assertEquals("tools/list", sent.getString("method"))
        assertEquals("tools/list", sent.getJSONObject("params").getString("probe"))

        serverOutput.send("""{"jsonrpc":"2.0","id":${sent.get("id")},"result":{"tools":[]}}""" + "\n")
        assertEquals(0, future.get(5, TimeUnit.SECONDS).getJSONArray("tools").length())
        assertEquals(0, connection.inFlight)
    }

    @Test
    fun responsesAreMatchedByIdWhenTheyArriveOutOfOrder() {
        val connection = connection()
        val first = connection.requestAsync("first")
        val firstId = nextWrite().get("id")
        val second = connection.requestAsync("second")
        val secondId = nextWrite().get("id")

        serverOutput.send("""{"jsonrpc":"2.0","id":$secondId,"result":{"name":"second"}}""" + "\n")
        assertEquals("second", second.get(5, TimeUnit.SECONDS).getString("name"))
        assertFalse(first.isDone)

        serverOutput.send("""{"jsonrpc":"2.0","id":$firstId,"result":{"name":"first"}}""" + "\n")
        assertEquals("first", first.get(5, TimeUnit.SECONDS).getString("name"))
    }

    @Test
    fun idsEchoedAsStringsOrWholeDecimalsStillMatch() {
        val connection = connection()
        val stringEcho = connection.requestAsync("a")
        val stringId = nextWrite().getLong("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":"$stringId","result":{"ok":1}}""" + "\n")
        assertEquals(1, stringEcho.get(5, TimeUnit.SECONDS).getInt("ok"))

        val decimalEcho = connection.requestAsync("b")
        val decimalId = nextWrite().getLong("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$decimalId.0,"result":{"ok":2}}""" + "\n")
        assertEquals(2, decimalEcho.get(5, TimeUnit.SECONDS).getInt("ok"))
    }

    @Test
    fun normalizeIdHandlesEveryEchoShape() {
        assertEquals("7", McpStdioConnection.normalizeId(7))
        assertEquals("7", McpStdioConnection.normalizeId(7L))
        assertEquals("7", McpStdioConnection.normalizeId(7.0))
        assertEquals("7.5", McpStdioConnection.normalizeId(7.5))
        assertEquals("abc", McpStdioConnection.normalizeId("abc"))
    }

    @Test
    fun unknownIdsAreIgnoredAndDoNotCompleteOtherRequests() {
        val connection = connection()
        val pending = connection.requestAsync("wait")
        val id = nextWrite().getLong("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":${id + 100},"result":{"wrong":true}}""" + "\n")
        serverOutput.send("""{"jsonrpc":"2.0","id":$id,"result":{"right":true}}""" + "\n")
        val result = pending.get(5, TimeUnit.SECONDS)
        assertTrue(result.getBoolean("right"))
        assertFalse(result.has("wrong"))
    }

    @Test
    fun messagesSplitAcrossReadsAndSeveralPerReadAreReassembled() {
        val connection = connection()
        val first = connection.requestAsync("first")
        val firstId = nextWrite().get("id")
        val second = connection.requestAsync("second")
        val secondId = nextWrite().get("id")

        val firstLine = """{"jsonrpc":"2.0","id":$firstId,"result":{"text":"héllo"}}"""
        val secondLine = """{"jsonrpc":"2.0","id":$secondId,"result":{"text":"wörld"}}"""
        // 第一条拆成三段（含多字节字符中间），第二条与第一条的结尾在同一次读取里到达。
        val firstBytes = firstLine.toByteArray(Charsets.UTF_8)
        val cut = firstLine.indexOf('é') + 1
        serverOutput.sendBytes(firstBytes.copyOfRange(0, 10))
        serverOutput.sendBytes(firstBytes.copyOfRange(10, cut))
        serverOutput.sendBytes(firstBytes.copyOfRange(cut, firstBytes.size) + "\n$secondLine\n".toByteArray(Charsets.UTF_8))

        assertEquals("héllo", first.get(5, TimeUnit.SECONDS).getString("text"))
        assertEquals("wörld", second.get(5, TimeUnit.SECONDS).getString("text"))
    }

    @Test
    fun batchArraysAreDispatchedEntryByEntry() {
        val connection = connection()
        val first = connection.requestAsync("first")
        val firstId = nextWrite().get("id")
        val second = connection.requestAsync("second")
        val secondId = nextWrite().get("id")

        serverOutput.send(
            """[{"jsonrpc":"2.0","id":$firstId,"result":{"n":1}},{"jsonrpc":"2.0","id":$secondId,"result":{"n":2}}]""" + "\n",
        )
        assertEquals(1, first.get(5, TimeUnit.SECONDS).getInt("n"))
        assertEquals(2, second.get(5, TimeUnit.SECONDS).getInt("n"))
    }

    @Test
    fun jsonRpcErrorsBecomeTypedExceptions() {
        val connection = connection()
        val future = connection.requestAsync("tools/call")
        val id = nextWrite().get("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32602,"message":"bad arguments"}}""" + "\n")

        val failure = failureOf(future)
        assertTrue(failure is McpJsonRpcException)
        assertEquals(-32602, (failure as McpJsonRpcException).code)
        assertEquals("bad arguments", failure.serverMessage)
    }

    @Test
    fun serverPingIsAnsweredAndOtherServerRequestsGetMethodNotFound() {
        connection()
        serverOutput.send("""{"jsonrpc":"2.0","id":"p1","method":"ping"}""" + "\n")
        val pong = nextWrite()
        assertEquals("p1", pong.getString("id"))
        assertEquals(0, pong.getJSONObject("result").length())
        assertFalse(pong.has("error"))

        serverOutput.send("""{"jsonrpc":"2.0","id":9,"method":"sampling/createMessage","params":{}}""" + "\n")
        val refusal = nextWrite()
        assertEquals(9, refusal.getInt("id"))
        assertEquals(McpStdioConnection.METHOD_NOT_FOUND, refusal.getJSONObject("error").getInt("code"))
    }

    @Test
    fun plainOutputAndLogNotificationsGoToTheLog() {
        val connection = connection()
        serverOutput.send("server starting on stdio\n")
        serverOutput.send("""{"jsonrpc":"2.0","method":"notifications/message","params":{"level":"info","data":"ready"}}""" + "\n")
        serverOutput.send("{not json\n")

        assertEquals("server starting on stdio", logs.poll(5, TimeUnit.SECONDS))
        assertEquals("info: ready", logs.poll(5, TimeUnit.SECONDS))
        assertEquals("{not json", logs.poll(5, TimeUnit.SECONDS))
        assertTrue(connection.isOpen)
    }

    @Test
    fun oversizedLineInOneReadIsDroppedAndTheStreamRecovers() {
        val connection = connection(maxMessageBytes = 64)
        val dropped = connection.requestAsync("big", timeoutMs = 600)
        val droppedId = nextWrite().get("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$droppedId,"result":{"blob":"${"x".repeat(200)}"}}""" + "\n")

        // 超限的响应被丢弃：等待的请求到时报告“响应过大”，而不是普通超时。
        assertTrue(failureOf(dropped) is McpResponseException)
        assertNotNull(logs.poll(5, TimeUnit.SECONDS))
        val cancelled = nextWrite()
        assertEquals("notifications/cancelled", cancelled.getString("method"))
        assertEquals(droppedId.toString(), cancelled.getJSONObject("params").get("requestId").toString())

        val next = connection.requestAsync("small")
        val nextId = nextWrite().get("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$nextId,"result":{}}""" + "\n")
        assertEquals(0, next.get(5, TimeUnit.SECONDS).length())
    }

    @Test
    fun oversizedLineSpanningReadsIsDiscardedUntilTheNextNewline() {
        val connection = connection(maxMessageBytes = 64)
        serverOutput.send("x".repeat(50))
        serverOutput.send("y".repeat(50))
        serverOutput.send("z".repeat(50) + "\n")
        assertNotNull(logs.poll(5, TimeUnit.SECONDS))

        val next = connection.requestAsync("after")
        val nextId = nextWrite().get("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$nextId,"result":{"ok":true}}""" + "\n")
        assertTrue(next.get(5, TimeUnit.SECONDS).getBoolean("ok"))
        // 被丢弃的内容不会以日志行的形式漏出来。
        assertNull(logs.poll(200, TimeUnit.MILLISECONDS))
    }

    @Test
    fun timeoutSendsCancellationAndReportsSeconds() {
        val connection = connection()
        val future = connection.requestAsync("slow", timeoutMs = 300)
        val id = nextWrite().get("id")

        val failure = failureOf(future)
        assertTrue(failure is McpStdioException)
        val cancelled = nextWrite()
        assertEquals("notifications/cancelled", cancelled.getString("method"))
        assertEquals(id.toString(), cancelled.getJSONObject("params").get("requestId").toString())
        assertEquals(0, connection.inFlight)

        // 迟到的响应不会影响之后的请求。
        serverOutput.send("""{"jsonrpc":"2.0","id":$id,"result":{"late":true}}""" + "\n")
        val next = connection.requestAsync("next")
        val nextId = nextWrite().get("id")
        serverOutput.send("""{"jsonrpc":"2.0","id":$nextId,"result":{"late":false}}""" + "\n")
        assertFalse(next.get(5, TimeUnit.SECONDS).getBoolean("late"))
    }

    @Test
    fun endOfInputFailsPendingRequestsAndReportsTheExitOnce() {
        val connection = connection()
        val pending = connection.requestAsync("waiting")
        nextWrite()

        serverOutput.end()

        assertTrue(failureOf(pending) is McpStdioException)
        assertEquals(NO_CAUSE, closedCause.poll(5, TimeUnit.SECONDS))
        assertFalse(connection.isOpen)
        assertEquals(1, closedCalls.get())
        try {
            connection.request("after-exit", null, 1_000)
            fail("a closed connection must refuse requests")
        } catch (expected: McpStdioException) {
            // 预期：进程已退出。
        }
    }

    @Test
    fun closingFromOurSideDoesNotReportAnExit() {
        val connection = connection()
        val pending = connection.requestAsync("waiting")
        nextWrite()

        connection.close()

        assertTrue(failureOf(pending) is McpStdioException)
        assertNull(closedCause.poll(300, TimeUnit.MILLISECONDS))
        assertEquals(0, closedCalls.get())
    }

    @Test
    fun simultaneousCloseAndReaderExitDrainPendingRequestsWithoutThrowing() {
        // Exercise the real close/readLoop-finally race with the single pending entry
        // that previously made Kotlin's size-sensitive toList() throw on Linux CI.
        repeat(256) { iteration ->
            val input = QueueInputStream()
            val output = LineCaptureOutputStream()
            val readerFailure = AtomicReference<Throwable?>()
            val connection = McpStdioConnection(input, output, threadName = "mcp-close-race-$iteration")
            connection.start()
            val reader = requireNotNull(input.readers.poll(5, TimeUnit.SECONDS))
            reader.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, failure -> readerFailure.set(failure) }
            try {
                val request = connection.requestAsync("waiting")
                assertNotNull(output.lines.poll(5, TimeUnit.SECONDS))
                connection.close() // Closing input releases the reader and races both cleanup paths.
                assertTrue(failureOf(request) is McpStdioException)
                reader.join(5_000)
                assertFalse("reader must exit at iteration $iteration", reader.isAlive)
                assertNull("reader cleanup threw at iteration $iteration", readerFailure.get())
                assertEquals(0, connection.inFlight)
            } finally {
                connection.close()
                input.end()
                reader.join(5_000)
            }
        }
    }

    /** 测试端控制的输入流：按块送数据，[end] 表示进程退出。 */
    private class QueueInputStream : InputStream() {
        private val chunks = LinkedBlockingQueue<ByteArray>()
        val readers = LinkedBlockingQueue<Thread>()
        private var current: ByteArray? = null
        private var position = 0

        fun send(text: String) = sendBytes(text.toByteArray(Charsets.UTF_8))

        fun sendBytes(bytes: ByteArray) {
            if (bytes.isNotEmpty()) chunks.put(bytes)
        }

        fun end() = chunks.put(END)

        override fun read(): Int {
            val single = ByteArray(1)
            return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            readers.offer(Thread.currentThread())
            var chunk = current
            if (chunk == null || position >= chunk.size) {
                chunk = chunks.take()
                if (chunk === END) {
                    chunks.put(END)
                    return -1
                }
                current = chunk
                position = 0
            }
            val count = minOf(length, chunk.size - position)
            System.arraycopy(chunk, position, buffer, offset, count)
            position += count
            return count
        }

        override fun close() = end()

        private companion object {
            val END = ByteArray(0)
        }
    }

    /** 记录客户端写出的每一行。 */
    private class LineCaptureOutputStream : OutputStream() {
        val lines = LinkedBlockingQueue<String>()
        private val buffer = ByteArrayOutputStream()

        @Synchronized
        override fun write(byte: Int) {
            if (byte == '\n'.code) {
                lines.put(String(buffer.toByteArray(), Charsets.UTF_8))
                buffer.reset()
            } else {
                buffer.write(byte)
            }
        }

        @Synchronized
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            for (index in offset until offset + length) write(bytes[index].toInt() and 0xff)
        }
    }

    private companion object {
        val NO_CAUSE = Any()
    }
}
