package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolExecutorTest {
    private val entry = PluginEntry("@maple/toolbox", "1.0.0", "Toolbox", enabled = true, generation = 7,
        tools = listOf(JSONObject("""{"type":"function","function":{"name":"count","parameters":{"type":"object","properties":{"text":{"type":"string"}}}}}""")))
    private val snapshot = PluginToolRunSnapshot.capture(listOf(entry))
    private val call = AgentModelClient.ToolCall("original-call-id", snapshot.tools.single().modelName, """{"text":"中文\n😀"}""", 4)

    @Test
    fun executionUsesTheOriginalIdentityArgumentsAndResultWithSeparatePresentation() {
        val output = "Count: 6\n原始返回"
        val executor = PluginToolExecutor(snapshot, "conversation-42", { listOf(entry) }) { owner, op, params ->
            assertEquals(entry.generation, owner.generation)
            assertEquals("tool", op)
            assertEquals("count", params.getString("name"))
            assertEquals(call.id, params.getString("callId"))
            assertEquals("conversation-42", params.getString("sessionId"))
            assertEquals("中文\n😀", params.getJSONObject("arguments").getString("text"))
            JSONObject().put("text", output).put("meta", JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("value", 6)))
        }
        val result = executor.use { it.execute(call) }
        assertEquals(output, result.content)
        assertFalse(result.content.contains("dsh-go/view"))
        assertFalse(result.isError)
        assertTrue(result.sensitive)
        val card = PluginToolPresentation.decode(result.presentationJson)
        assertNotNull(card)
        assertEquals(call.id, card!!.getString("callId"))
        assertTrue(PluginToolPresentation.matchesToolName(card, call.name))
    }

    @Test
    fun disabledRemovedAndRestartedInstancesDoNotReceiveOldCalls() {
        val requests = AtomicInteger()
        listOf(emptyList(), listOf(entry.copy(enabled = false)), listOf(entry.copy(generation = 8)), listOf(entry.copy(error = "exited")))
            .forEach { current ->
                PluginToolExecutor(snapshot, "session", { current }) { _, _, _ -> requests.incrementAndGet(); JSONObject().put("text", "unexpected") }
                    .use { executor -> assertEquals("PLUGIN_INSTANCE_CHANGED", JSONObject(executor.execute(call).content).getString("code")) }
            }
        assertEquals(0, requests.get())
    }

    @Test
    fun resultFromAnInstanceThatChangedDuringExecutionIsDiscarded() {
        var current = listOf(entry)
        val result = PluginToolExecutor(snapshot, "session", { current }) { _, _, _ ->
            current = listOf(entry.copy(generation = 8))
            JSONObject().put("text", "old instance result")
        }.use { it.execute(call) }
        assertEquals("PLUGIN_INSTANCE_CHANGED", JSONObject(result.content).getString("code"))
        assertTrue(result.isError)
        assertNull(result.presentationJson)
    }

    @Test
    fun failureIsNotConvertedToSuccessOrRetriedAndMalformedResultIsReported() {
        val count = AtomicInteger()
        val failed = PluginToolExecutor(snapshot, "session", { listOf(entry) }) { _, _, _ ->
            count.incrementAndGet()
            JSONObject().put("text", "upstream quota exceeded").put("isError", true)
        }.use { it.execute(call) }
        assertTrue(failed.isError)
        assertEquals("upstream quota exceeded", failed.content)
        assertEquals(1, count.get())
        val invalid = PluginToolExecutor(snapshot, "session", { listOf(entry) }) { _, _, _ -> JSONObject().put("unexpected", true) }
            .use { it.execute(call) }
        assertTrue(invalid.isError)
        assertEquals("PLUGIN_RESULT_INVALID", JSONObject(invalid.content).getString("code"))
        assertNull(invalid.presentationJson)
    }

    @Test
    fun invalidArgumentsAndUnknownMappedNamesNeverReachTheHost() {
        val requests = AtomicInteger()
        PluginToolExecutor(snapshot, "session", { listOf(entry) }) { _, _, _ -> requests.incrementAndGet(); JSONObject().put("text", "unexpected") }
            .use { executor ->
                assertEquals("INVALID_ARGUMENTS", JSONObject(executor.execute(call.copy(argumentsJson = "[]")).content).getString("code"))
                assertEquals("PLUGIN_TOOL_NOT_AVAILABLE", JSONObject(executor.execute(call.copy(name = "plugin_other_tool")).content).getString("code"))
            }
        assertEquals(0, requests.get())
    }

    @Test
    fun closeCancelsThePendingRequestAndRejectsFutureRequests() {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        val executor = PluginToolExecutor(snapshot, "session", { listOf(entry) }) { _, _, _ ->
            started.countDown()
            try { awaitCancellation() } finally { cancelled.countDown() }
        }
        try {
            val pending = worker.submit<AgentModelClient.ToolResult> { executor.execute(call) }
            assertTrue(started.await(3, TimeUnit.SECONDS))
            executor.close()
            assertTrue(cancelled.await(3, TimeUnit.SECONDS))
            assertTrue(assertThrows(ExecutionException::class.java) { pending.get(3, TimeUnit.SECONDS) }.cause is CancellationException)
            assertEquals("PLUGIN_CALL_STOPPED", JSONObject(executor.execute(call).content).getString("code"))
        } finally {
            executor.close()
            worker.shutdownNow()
        }
    }
}
