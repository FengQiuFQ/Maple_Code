package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** 插件宿主的 JSONL 通道；stdout 只接受协议消息，stderr 由进程所有者收集。 */
internal class PluginProcessConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val onClosed: (IOException) -> Unit = {},
    private val maxMessageBytes: Int = 8 * 1024 * 1024,
    private val onModelsChanged: () -> Unit = {},
) : Closeable {
    private val ids = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, Channel<JSONObject>>()
    private val closed = AtomicBoolean(false)
    private val writeLock = ReentrantLock()
    private val reader = thread(start = false, isDaemon = true, name = "plugin-stdio") { readLoop() }

    val isOpen: Boolean get() = !closed.get()

    fun start() = reader.start()

    suspend fun request(
        op: String,
        params: JSONObject,
        timeoutMs: Long,
        onDelta: ((JSONObject) -> Unit)? = null,
        modelCall: (suspend (JSONObject) -> JSONObject)? = null,
    ): JSONObject {
        require((op == "model.complete") == (onDelta != null))
        if (!isOpen) throw exited()
        val id = ids.getAndIncrement()
        val messages = Channel<JSONObject>(3)
        pending[id] = messages
        try {
            send(id, op, params)
            if (!isOpen) pending.remove(id)?.close(exited())
            return withTimeout(timeoutMs) {
                awaitResponse(id, messages, modelCall.takeIf { op == "invoke" }, onDelta)
            }
        } catch (_: ProtocolOverflow) {
            cancelRequest(id)
            throw protocol()
        } catch (cancelled: CancellationException) {
            // 使用独立 id，不等待取消应答；宿主通过原 id 中止回调并丢弃迟到结果。
            cancelRequest(id)
            throw cancelled
        } catch (failure: Exception) {
            if (onDelta != null) cancelRequest(id)
            throw failure
        } finally {
            pending.remove(id)
            messages.cancel()
        }
    }

    private suspend fun awaitResponse(
        id: Long,
        messages: Channel<JSONObject>,
        modelCall: (suspend (JSONObject) -> JSONObject)?,
        onDelta: ((JSONObject) -> Unit)?,
    ): JSONObject = coroutineScope {
        var attempt = 0L
        var sequence = 0L
        var model: Deferred<JSONObject>? = null
        var response: JSONObject? = null
        try {
            while (response == null) {
                val message = select<JSONObject?> {
                    messages.onReceiveCatching { it.getOrThrow() }
                    model?.onAwait { result ->
                        send(id, "model.result", result)
                        model = null
                        null
                    }
                } ?: continue
                if (message.has("modelDelta")) {
                    if (onDelta == null || message.length() != 2) throw protocol()
                    val frame = message.optJSONObject("modelDelta") ?: throw protocol()
                    val seq = frame.opt("seq")
                    val index = frame.opt("index")
                    val delta = frame.opt("delta") as? String ?: throw protocol()
                    if ((seq !is Int && seq !is Long) || (seq as Number).toLong() != sequence + 1 ||
                        index !is Int || index < 0 || delta.length > 256 * 1024 ||
                        (frame.opt("kind") != "text" && frame.opt("kind") != "thinking")
                    ) throw protocol()
                    currentCoroutineContext().ensureActive()
                    onDelta(frame)
                    currentCoroutineContext().ensureActive()
                    send(id, "model.ack", JSONObject().put("seq", ++sequence))
                } else if (message.has("modelCall")) {
                    if (onDelta != null) throw protocol()
                    if (modelCall == null || model != null || message.has("result") || message.has("error")) {
                        rejectModelCall(id)
                    }
                    val params = message.optJSONObject("modelCall") ?: rejectModelCall(id)
                    val next = params.opt("attempt")
                    if (next !is Int && next !is Long && next !is Short && next !is Byte) rejectModelCall(id)
                    if ((next as Number).toLong() != attempt + 1 || attempt >= 2) rejectModelCall(id)
                    if (!isOpen) throw exited()
                    attempt++
                    model = async(Dispatchers.IO) {
                        try {
                            val result = modelCall(params)
                            JSONObject().put("attempt", attempt)
                                .put("text", result.getString("text")).put("reason", result.getString("reason"))
                        } catch (_: Exception) {
                            currentCoroutineContext().ensureActive()
                            JSONObject().put("attempt", attempt).put("error", "model-unavailable")
                        }
                    }
                } else {
                    if (onDelta != null && message.length() != 2) throw protocol()
                    if (modelCall != null && message.has("result") && message.has("error")) rejectModelCall(id)
                    val error = message.opt("error") as? String
                    when {
                        error != null -> throw IOException(error)
                        message.optJSONObject("result") != null -> response = message.getJSONObject("result")
                        else -> throw protocol()
                    }
                }
            }
            response
        } finally {
            model?.cancel()
        }
    }

    private fun send(id: Long, op: String, params: JSONObject) {
        val bytes = (JSONObject().put("id", id).put("op", op).put("params", params).toString() + "\n")
            .toByteArray(Charsets.UTF_8)
        // Match the host's stdin limit so one oversized request cannot poison other conversations.
        if (bytes.size > maxMessageBytes || bytes.size - 1 > 1024 * 1024) {
            throw IOException(text(R.string.maple_plugin_process_message_large, "The plugin message exceeds the size limit."))
        }
        writeLock.withLock {
            if (!isOpen) throw exited()
            output.write(bytes)
            output.flush()
        }
    }

    private fun cancelRequest(id: Long) {
        runCatching { send(ids.getAndIncrement(), "cancel", JSONObject().put("id", id)) }
    }

    private fun rejectModelCall(id: Long): Nothing {
        cancelRequest(id)
        throw protocol()
    }

    private fun readLoop() {
        var failure = exited()
        try {
            val line = ByteArrayOutputStream()
            val chunk = ByteArray(8_192)
            while (isOpen) {
                val count = input.read(chunk)
                if (count < 0) {
                    if (line.size() > 0) dispatch(line.toByteArray())
                    break
                }
                var start = 0
                for (index in 0 until count) {
                    if (chunk[index] != '\n'.code.toByte()) continue
                    append(line, chunk, start, index - start)
                    dispatch(line.toByteArray())
                    line.reset()
                    start = index + 1
                }
                append(line, chunk, start, count - start)
            }
        } catch (error: Exception) {
            failure = error as? IOException ?: IOException(
                text(R.string.maple_plugin_process_protocol, "The plugin returned an invalid protocol message."), error,
            )
        } finally {
            if (finish(failure)) onClosed(failure)
        }
    }

    private fun append(line: ByteArrayOutputStream, bytes: ByteArray, start: Int, count: Int) {
        if (line.size().toLong() + count > maxMessageBytes) {
            throw IOException(text(R.string.maple_plugin_process_message_large, "The plugin message exceeds the size limit."))
        }
        line.write(bytes, start, count)
    }

    private fun dispatch(bytes: ByteArray) {
        val raw = String(bytes, Charsets.UTF_8).trim()
        if (raw.isEmpty()) return
        val message = JSONObject(raw)
        val id = message.opt("id") as? Number ?: throw IOException(
            text(R.string.maple_plugin_process_protocol, "The plugin returned an invalid protocol message."),
        )
        if (id.toDouble() != id.toLong().toDouble()) throw IOException(
            text(R.string.maple_plugin_process_protocol, "The plugin returned an invalid protocol message."),
        )
        if (id.toLong() == 0L && message.opt("modelsChanged") == true && message.length() == 2) {
            onModelsChanged()
            return
        }
        pending[id.toLong()]?.let { messages ->
            if (messages.trySend(message).isFailure) messages.cancel(ProtocolOverflow())
        }
    }

    private fun finish(failure: IOException): Boolean {
        if (!closed.compareAndSet(false, true)) return false
        pending.forEach { (id, messages) ->
            if (pending.remove(id, messages)) messages.close(failure)
        }
        return true
    }

    /** Only a normal idle stop sends EOF. Never wait behind a blocked request writer. */
    fun endIfIdle(): Boolean {
        if (!writeLock.tryLock()) return false
        try {
            if (pending.isNotEmpty() || !finish(exited())) return false
            return runCatching { output.close() }.isSuccess
        } finally {
            writeLock.unlock()
        }
    }

    override fun close() {
        finish(exited())
        runCatching { output.close() }
        runCatching { input.close() }
    }

    private fun exited() = IOException(text(R.string.maple_plugin_process_exited, "The plugin process exited."))

    private fun protocol() = IOException(text(R.string.maple_plugin_process_protocol, "The plugin returned an invalid protocol message."))

    private class ProtocolOverflow : CancellationException()

    private fun text(id: Int, fallback: String) = AppStrings.get(id, fallback)
}
