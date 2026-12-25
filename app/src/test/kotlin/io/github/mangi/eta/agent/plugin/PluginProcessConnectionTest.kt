package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginProcessConnectionTest {
    private val input = PipedInputStream(65_536)
    private val server = PipedOutputStream(input)
    private val output = LinesOutputStream()
    private val failures = LinkedBlockingQueue<IOException>()
    private val channel = PluginProcessConnection(input, output, failures::put).also { it.start() }

    @After
    fun tearDown() {
        server.close()
        channel.close()
    }

    @Test
    fun idleStopSendsEofOnceAndDeclinesNewRequests() = runBlocking {
        assertTrue(channel.endIfIdle())
        assertTrue(output.ended)
        assertFalse(channel.endIfIdle())
        assertTrue(runCatching { channel.request("view", JSONObject(), 100) }.exceptionOrNull() is IOException)
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun idleStopDoesNotCloseAnInFlightCall() = runBlocking {
        val pending = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        val sent = nextWrite()
        assertFalse(channel.endIfIdle())
        assertFalse(output.ended)
        respond(sent.getLong("id"), JSONObject().put("ok", true))
        assertTrue(pending.await().getBoolean("ok"))
        assertTrue(channel.endIfIdle())
    }

    @Test
    fun requestsUseJsonLinesAndConcurrentResponsesMatchIds() = runBlocking {
        val first = async(Dispatchers.IO) { channel.request("view", JSONObject().put("text", "中文\nnext"), 5_000) }
        val sentFirst = nextWrite()
        val second = async(Dispatchers.IO) { channel.request("feed", JSONObject(), 5_000) }
        val sentSecond = nextWrite()
        assertEquals("中文\nnext", sentFirst.getJSONObject("params").getString("text"))
        respond(sentSecond.getLong("id"), JSONObject().put("value", 2))
        assertEquals(2, second.await().getInt("value"))
        assertFalse(first.isCompleted)
        respond(sentFirst.getLong("id"), JSONObject().put("value", 1))
        assertEquals(1, first.await().getInt("value"))
    }

    @Test
    fun cancellationSendsOriginalIdAndLateResultDoesNotCompleteAnotherRequest() = runBlocking {
        val cancelled = async(Dispatchers.IO) { channel.request("tool", JSONObject(), 5_000) }
        val original = nextWrite()
        cancelled.cancelAndJoin()
        val cancel = nextWrite()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(original.getLong("id"), cancel.getJSONObject("params").getLong("id"))
        val next = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        val sent = nextWrite()
        respond(original.getLong("id"), JSONObject().put("late", true))
        respond(sent.getLong("id"), JSONObject().put("current", true))
        assertTrue(next.await().getBoolean("current"))
    }

    @Test
    fun pluginErrorPreservesReasonAndLeavesConnectionAvailable() = runBlocking {
        val first = async(Dispatchers.IO) {
            runCatching { channel.request("tool", JSONObject(), 5_000) }.exceptionOrNull()
        }
        val sent = nextWrite()
        send(JSONObject().put("id", sent.getLong("id")).put("error", "ENOENT: missing fixture"))
        assertEquals("ENOENT: missing fixture", first.await()?.message)
        val second = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        respond(nextWrite().getLong("id"), JSONObject())
        assertEquals(0, second.await().length())
        assertTrue(channel.isOpen)
    }

    @Test
    fun timeoutSendsCancellationToTheHost() = runBlocking {
        val request = async(Dispatchers.IO) { runCatching { channel.request("tool", JSONObject(), 100) }.exceptionOrNull() }
        val original = nextWrite()
        assertTrue(request.await() is TimeoutCancellationException)
        val cancel = nextWrite()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(original.getLong("id"), cancel.getJSONObject("params").getLong("id"))
    }

    @Test
    fun invokeRunsTwoOrderedModelCallsWithoutBlockingOtherResponses() = runBlocking {
        val calls = AtomicInteger()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val request = async(Dispatchers.IO) {
            channel.request("invoke", JSONObject(), 5_000) { params ->
                assertFalse(Thread.currentThread().name == "plugin-stdio")
                assertEquals(calls.incrementAndGet(), params.getInt("attempt"))
                if (params.getInt("attempt") == 1) {
                    started.complete(Unit)
                    release.await()
                }
                JSONObject().put("text", params.getString("input")).put("reason", "stop").put("private", "discard")
            }
        }
        val original = nextWrite()
        modelCall(original.getLong("id"), 1)
        withTimeout(5_000) { started.await() }
        val other = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        respond(nextWrite().getLong("id"), JSONObject().put("other", true))
        assertTrue(other.await().getBoolean("other"))
        release.complete(Unit)
        for (attempt in 1..2) {
            if (attempt == 2) modelCall(original.getLong("id"), attempt)
            val reply = nextWrite()
            assertEquals(original.getLong("id"), reply.getLong("id"))
            assertEquals("model.result", reply.getString("op"))
            val params = reply.getJSONObject("params")
            assertEquals(3, params.length())
            assertEquals(attempt, params.getInt("attempt"))
            assertEquals("input-$attempt", params.getString("text"))
            assertEquals("stop", params.getString("reason"))
        }
        respond(original.getLong("id"), JSONObject().put("done", true))
        assertTrue(request.await().getBoolean("done"))
        assertEquals(2, calls.get())
    }

    @Test
    fun modelFailuresExposeOnlyTheFixedUnavailableError() = runBlocking {
        for (failure in listOf(IOException("TOKEN=private"), CancellationException("private cancellation"))) {
            val request = async(Dispatchers.IO) {
                channel.request("invoke", JSONObject(), 5_000) { throw failure }
            }
            val original = nextWrite()
            modelCall(original.getLong("id"), 1)
            val reply = nextWrite()
            assertEquals(original.getLong("id"), reply.getLong("id"))
            assertEquals("model.result", reply.getString("op"))
            val params = reply.getJSONObject("params")
            assertEquals(2, params.length())
            assertEquals(1, params.getInt("attempt"))
            assertEquals("model-unavailable", params.getString("error"))
            assertFalse(reply.toString().contains("private"))
            respond(original.getLong("id"), JSONObject())
            request.await()
        }
    }

    @Test
    fun cancellingInvokeCancelsTheModelAndDiscardsLateModelCalls() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val request = async(Dispatchers.IO) {
            channel.request("invoke", JSONObject(), 5_000) {
                calls.incrementAndGet()
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    stopped.complete(Unit)
                }
            }
        }
        val original = nextWrite()
        modelCall(original.getLong("id"), 1)
        withTimeout(5_000) { started.await() }
        request.cancelAndJoin()
        assertTrue(stopped.isCompleted)
        val cancel = nextWrite()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(original.getLong("id"), cancel.getJSONObject("params").getLong("id"))
        modelCall(original.getLong("id"), 2)
        modelCall(Long.MAX_VALUE, 1)
        val next = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        respond(nextWrite().getLong("id"), JSONObject().put("current", true))
        assertTrue(next.await().getBoolean("current"))
        assertEquals(1, calls.get())
        assertTrue(output.lines.isEmpty())
        assertTrue(channel.isOpen)
    }

    @Test
    fun terminalResponsesCancelAnActiveModel() = runBlocking {
        for (isError in listOf(false, true)) {
            val started = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val request = async(Dispatchers.IO) {
                runCatching {
                    channel.request("invoke", JSONObject(), 5_000) {
                        try {
                            started.complete(Unit)
                            awaitCancellation()
                        } finally {
                            stopped.complete(Unit)
                        }
                    }
                }
            }
            val original = nextWrite()
            modelCall(original.getLong("id"), 1)
            withTimeout(5_000) { started.await() }
            if (isError) send(JSONObject().put("id", original.getLong("id")).put("error", "plugin fixture"))
            else respond(original.getLong("id"), JSONObject().put("done", true))
            val result = request.await()
            if (isError) assertEquals("plugin fixture", result.exceptionOrNull()?.message)
            else assertTrue(result.getOrThrow().getBoolean("done"))
            assertTrue(stopped.isCompleted)
            modelCall(original.getLong("id"), 2)
        }
        assertTrue(channel.isOpen)
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun eofCancelsAnActiveModelAndFailsItsRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val request = async(Dispatchers.IO) {
            runCatching {
                channel.request("invoke", JSONObject(), 5_000) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
            }.exceptionOrNull()
        }
        modelCall(nextWrite().getLong("id"), 1)
        withTimeout(5_000) { started.await() }
        server.close()
        assertTrue(request.await() is IOException)
        assertTrue(stopped.isCompleted)
        assertFalse(channel.isOpen)
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun invokeTimeoutCancelsAnActiveModel() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val request = async(Dispatchers.IO) {
            runCatching {
                channel.request("invoke", JSONObject(), 1_000) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
            }.exceptionOrNull()
        }
        val original = nextWrite()
        modelCall(original.getLong("id"), 1)
        withTimeout(5_000) { started.await() }
        assertTrue(request.await() is TimeoutCancellationException)
        assertTrue(stopped.isCompleted)
        val cancel = nextWrite()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(original.getLong("id"), cancel.getJSONObject("params").getLong("id"))
    }

    @Test
    fun concurrentModelCallsFailOnlyTheirInvocation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val request = async(Dispatchers.IO) {
            runCatching {
                channel.request("invoke", JSONObject(), 5_000) {
                    try {
                        started.complete(Unit)
                        awaitCancellation()
                    } finally {
                        stopped.complete(Unit)
                    }
                }
            }.exceptionOrNull()
        }
        val original = nextWrite()
        modelCall(original.getLong("id"), 1)
        withTimeout(5_000) { started.await() }
        val other = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        val otherId = nextWrite().getLong("id")
        modelCall(original.getLong("id"), 2)
        assertTrue(request.await() is IOException)
        assertTrue(stopped.isCompleted)
        assertCancellation(original.getLong("id"))
        respond(otherId, JSONObject().put("other", true))
        assertTrue(other.await().getBoolean("other"))
        assertTrue(channel.isOpen)
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun overflowingOneRequestQueueFailsThatRequestWithoutBlockingTheReader() = runBlocking {
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val blocked = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            val request = async(dispatcher) {
                runCatching {
                    channel.request("invoke", JSONObject(), 5_000) {
                        awaitCancellation()
                    }
                }.exceptionOrNull()
            }
            val original = nextWrite()
            val blocker = launch(dispatcher) {
                blocked.countDown()
                release.await()
            }
            assertTrue(blocked.await(5, TimeUnit.SECONDS))
            repeat(5) { modelCall(original.getLong("id"), 1) }
            val other = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
            respond(nextWrite().getLong("id"), JSONObject().put("other", true))
            assertTrue(other.await().getBoolean("other"))
            release.countDown()
            assertTrue(request.await() is IOException)
            blocker.join()
            assertCancellation(original.getLong("id"))
            assertTrue(channel.isOpen)
            assertTrue(output.lines.isEmpty())
        } finally {
            release.countDown()
            dispatcher.close()
        }
    }

    @Test
    fun modelCallsRequireACallbackOnTheInvokeOperation() = runBlocking {
        val calls = AtomicInteger()
        for (op in listOf("invoke", "view")) {
            val request = async(Dispatchers.IO) {
                runCatching {
                    if (op == "invoke") channel.request(op, JSONObject(), 5_000)
                    else channel.request(op, JSONObject(), 5_000) {
                        calls.incrementAndGet()
                        JSONObject()
                    }
                }.exceptionOrNull()
            }
            val original = nextWrite()
            modelCall(original.getLong("id"), 1)
            assertTrue(request.await() is IOException)
            assertCancellation(original.getLong("id"))
            assertTrue(channel.isOpen)
        }
        assertEquals(0, calls.get())
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun attemptsRejectOutOfOrderAndNonIntegerValues() = runBlocking {
        val calls = AtomicInteger()
        for (attempt in listOf("0", "2", "3", "1.0", "1.5", "\"1\"", "null", "true", "{}")) {
            val request = async(Dispatchers.IO) {
                runCatching {
                    channel.request("invoke", JSONObject(), 5_000) {
                        calls.incrementAndGet()
                        JSONObject()
                    }
                }.exceptionOrNull()
            }
            val original = nextWrite()
            sendRaw("{\"id\":${original.getLong("id")},\"modelCall\":{\"attempt\":$attempt}}")
            assertTrue("attempt=$attempt", request.await() is IOException)
            assertCancellation(original.getLong("id"))
            assertTrue(channel.isOpen)
        }
        assertEquals(0, calls.get())
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun modelAttemptsRejectReplaysAndMoreThanTwoCalls() = runBlocking {
        for (validAttempts in 1..2) {
            val calls = AtomicInteger()
            val request = async(Dispatchers.IO) {
                runCatching {
                    channel.request("invoke", JSONObject(), 5_000) {
                        calls.incrementAndGet()
                        JSONObject().put("text", "ok").put("reason", "stop")
                    }
                }.exceptionOrNull()
            }
            val original = nextWrite()
            for (attempt in 1..validAttempts) {
                modelCall(original.getLong("id"), attempt)
                assertEquals("model.result", nextWrite().getString("op"))
            }
            modelCall(original.getLong("id"), if (validAttempts == 1) 1 else 3)
            assertTrue(request.await() is IOException)
            assertCancellation(original.getLong("id"))
            assertEquals(validAttempts, calls.get())
            assertTrue(channel.isOpen)
        }
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun modelCallsCannotBeMixedWithTerminalFields() = runBlocking {
        val calls = AtomicInteger()
        for (terminal in listOf("result", "error")) {
            val request = async(Dispatchers.IO) {
                runCatching {
                    channel.request("invoke", JSONObject(), 5_000) {
                        calls.incrementAndGet()
                        JSONObject()
                    }
                }.exceptionOrNull()
            }
            val original = nextWrite()
            send(JSONObject().put("id", original.getLong("id"))
                .put("modelCall", JSONObject().put("attempt", 1))
                .put(terminal, if (terminal == "result") JSONObject() else "fixture"))
            assertTrue(request.await() is IOException)
            assertCancellation(original.getLong("id"))
            assertTrue(channel.isOpen)
        }
        assertEquals(0, calls.get())
        val mixed = async(Dispatchers.IO) {
            runCatching { channel.request("invoke", JSONObject(), 5_000) { JSONObject() } }.exceptionOrNull()
        }
        val original = nextWrite()
        send(JSONObject().put("id", original.getLong("id")).put("result", JSONObject()).put("error", "fixture"))
        assertTrue(mixed.await() is IOException)
        assertCancellation(original.getLong("id"))
        assertTrue(channel.isOpen)
        assertTrue(output.lines.isEmpty())
    }

    @Test
    fun multibyteResponsesCrossReadBufferBoundaries() = runBlocking {
        val request = async(Dispatchers.IO) { channel.request("view", JSONObject(), 5_000) }
        val value = "中文🍁".repeat(3_000)
        respond(nextWrite().getLong("id"), JSONObject().put("text", value))
        assertEquals(value, request.await().getString("text"))
    }

    @Test
    fun eofFailsAllRequestsImmediately() = runBlocking {
        val first = async(Dispatchers.IO) { runCatching { channel.request("one", JSONObject(), 5_000) }.exceptionOrNull() }
        nextWrite()
        val second = async(Dispatchers.IO) { runCatching { channel.request("two", JSONObject(), 5_000) }.exceptionOrNull() }
        nextWrite()
        server.close()
        assertTrue(first.await() is IOException)
        assertTrue(second.await() is IOException)
        assertFalse(channel.isOpen)
        assertTrue(failures.poll(5, TimeUnit.SECONDS) is IOException)
    }

    @Test
    fun invalidStdoutFailsPendingRequestWithoutWaitingForTimeout() = runBlocking {
        val pending = async(Dispatchers.IO) { runCatching { channel.request("view", JSONObject(), 5_000) }.exceptionOrNull() }
        nextWrite()
        server.write("unexpected console output\n".toByteArray())
        server.flush()
        assertTrue(pending.await() is IOException)
        assertFalse(channel.isOpen)
    }

    @Test
    fun oversizedSingleLineIsRejected() = runBlocking {
        val smallInput = PipedInputStream(4_096)
        val smallServer = PipedOutputStream(smallInput)
        val writes = LinesOutputStream()
        val small = PluginProcessConnection(smallInput, writes, maxMessageBytes = 128).also { it.start() }
        try {
            val pending = async(Dispatchers.IO) { runCatching { small.request("view", JSONObject(), 5_000) }.exceptionOrNull() }
            assertTrue(writes.lines.poll(5, TimeUnit.SECONDS) != null)
            smallServer.write(("x".repeat(129) + "\n").toByteArray())
            smallServer.flush()
            assertTrue(pending.await()?.message.orEmpty().contains("size limit"))
        } finally {
            smallServer.close()
            small.close()
        }
    }

    private fun nextWrite(): JSONObject = JSONObject(output.lines.poll(5, TimeUnit.SECONDS) ?: error("No request"))

    private fun assertCancellation(id: Long) {
        val cancel = nextWrite()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(id, cancel.getJSONObject("params").getLong("id"))
    }

    private fun respond(id: Long, result: JSONObject) = send(JSONObject().put("id", id).put("result", result))

    private fun modelCall(id: Long, attempt: Int) = send(JSONObject().put("id", id)
        .put("modelCall", JSONObject().put("attempt", attempt).put("input", "input-$attempt")))

    private fun send(value: JSONObject) = sendRaw(value.toString())

    private fun sendRaw(value: String) {
        server.write((value + "\n").toByteArray(Charsets.UTF_8))
        server.flush()
    }

    private class LinesOutputStream : OutputStream() {
        var ended = false
        override fun close() { ended = true }
        val lines = LinkedBlockingQueue<String>()
        private val line = ByteArrayOutputStream()

        @Synchronized
        override fun write(value: Int) {
            if (value == '\n'.code) {
                lines.put(line.toString("UTF-8"))
                line.reset()
            } else {
                line.write(value)
            }
        }
    }
}
