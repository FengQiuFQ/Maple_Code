package io.github.mangi.eta.agent.plugin

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginModelStreamTest {
    private val input = PipedInputStream(4096)
    private val host = PipedOutputStream(input)
    private val writes = LinkedBlockingQueue<String>()
    private val output = object : ByteArrayOutputStream() {
        override fun flush() {
            writes.add(toString("UTF-8"))
            reset()
        }
    }
    private val changed = CountDownLatch(1)
    private val connection = PluginProcessConnection(input, output, onModelsChanged = changed::countDown)
        .also { it.start() }

    @After
    fun close() {
        host.close()
        connection.close()
    }

    @Test
    fun acknowledgementsFollowConsumptionAndUseIndependentSequenceNumbers() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = async(Dispatchers.IO) {
            connection.request("model.complete", JSONObject(), 10_000, onDelta = {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            })
        }
        val a = next().getLong("id")
        try {
            send(delta(a, 1))
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            send(JSONObject().put("id", 0).put("modelsChanged", true))
            assertTrue(changed.await(5, TimeUnit.SECONDS))
            val seen = mutableListOf<String>()
            val second = async(Dispatchers.IO) {
                connection.request("model.complete", JSONObject(), 5_000, onDelta = {
                    seen.add(it.getString("kind"))
                })
            }
            val start = next()
            assertEquals("model.complete", start.getString("op"))
            val b = start.getLong("id")
            for (seq in 1..2) {
                send(delta(b, seq))
                assertAck(b, seq)
            }
            finish(b)
            assertEquals(b, second.await().getLong("value"))
            assertEquals(listOf("thinking", "text"), seen)
        } finally {
            release.countDown()
        }
        assertAck(a, 1)
        finish(a)
        assertEquals(a, first.await().getLong("value"))
    }

    @Test
    fun cancellationDuringConsumptionSendsCancelInsteadOfAcknowledgement() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val request = async(Dispatchers.IO) {
            connection.request("model.complete", JSONObject(), 10_000, onDelta = {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            })
        }
        val id = next().getLong("id")
        send(delta(id, 1))
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            request.cancel()
        } finally {
            release.countDown()
        }
        request.join()
        assertCancel(id)
        send(delta(id, 2))
        finish(id)
        val view = async(Dispatchers.IO) { connection.request("view", JSONObject(), 5_000) }
        val viewId = next().also { assertEquals("view", it.getString("op")) }.getLong("id")
        finish(viewId)
        assertEquals(viewId, view.await().getLong("value"))
        assertTrue(writes.isEmpty())
    }

    @Test
    fun duplicateSequenceAndMixedResultFramesNeverReachConsumer() = runBlocking {
        for (mixed in listOf(false, true)) {
            val seen = mutableListOf<Int>()
            val request = async(Dispatchers.IO) {
                runCatching {
                    connection.request("model.complete", JSONObject(), 5_000, onDelta = {
                        seen.add(it.getInt("seq"))
                    })
                }.exceptionOrNull()
            }
            val id = next().getLong("id")
            send(delta(id, 1))
            assertAck(id, 1)
            send(if (mixed) delta(id, 2).put("result", JSONObject()) else delta(id, 1))
            assertTrue(request.await() is IOException)
            assertEquals(listOf(1), seen)
            assertCancel(id)
        }
    }

    private fun delta(id: Long, seq: Int) = JSONObject().put("id", id).put("modelDelta", JSONObject()
        .put("seq", seq).put("index", seq - 1).put("kind", if (seq == 1) "thinking" else "text").put("delta", "文本"))

    private fun finish(id: Long) = send(JSONObject().put("id", id).put("result", JSONObject().put("value", id)))

    private fun send(message: JSONObject) {
        host.write((message.toString() + "\n").toByteArray())
        host.flush()
    }

    private fun next() = JSONObject(writes.poll(5, TimeUnit.SECONDS) ?: error("Missing IPC frame"))

    private fun assertAck(id: Long, seq: Int) {
        val ack = next()
        assertEquals("model.ack", ack.getString("op"))
        assertEquals(id, ack.getLong("id"))
        assertEquals(seq, ack.getJSONObject("params").getInt("seq"))
    }

    private fun assertCancel(id: Long) {
        val cancel = next()
        assertEquals("cancel", cancel.getString("op"))
        assertEquals(id, cancel.getJSONObject("params").getLong("id"))
    }
}
