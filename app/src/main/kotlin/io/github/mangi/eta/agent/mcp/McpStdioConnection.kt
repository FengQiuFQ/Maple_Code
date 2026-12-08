package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/**
 * stdio 传输上的一条 JSON-RPC 连接：每条消息一行 UTF-8 JSON（不含换行），按 id 把响应交还给等待中的请求。
 *
 * - 服务端发来的请求：`ping` 回 `{}`，其余回 -32601（客户端不提供这些能力）。
 * - 通知：`notifications/message` 写进日志，其余忽略。
 * - 批量数组逐条处理；不是 JSON 的输出行写进日志，不影响协议。
 * - 单行超过 [maxMessageBytes] 时丢弃整行并记一次超限；等待中的请求超时时据此报告“响应过大”。
 * - 输入结束（进程退出）时所有等待中的请求立即失败。
 */
internal class McpStdioConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val onLog: (String) -> Unit = {},
    private val onClosed: (Throwable?) -> Unit = {},
    private val maxMessageBytes: Int = McpHttpClient.MAX_RESPONSE_BYTES.toInt(),
    threadName: String = "mcp-stdio-reader",
) : AutoCloseable {
    private val requestIds = AtomicLong(1)
    private val pending = ConcurrentHashMap<String, CompletableFuture<JSONObject>>()
    private val writeLock = Any()
    private val closed = AtomicBoolean(false)
    private val oversizedLines = AtomicLong(0)
    private val reader = thread(start = false, isDaemon = true, name = threadName) { readLoop() }

    val isOpen: Boolean get() = !closed.get()

    /** 正在等待响应的请求数；空闲停止只在为 0 时进行。 */
    val inFlight: Int get() = pending.size

    fun start() {
        reader.start()
    }

    /** 发送请求并等待响应，返回 result 对象；JSON-RPC 错误抛 [McpJsonRpcException]。 */
    fun request(method: String, params: JSONObject?, timeoutMs: Long): JSONObject {
        if (!isOpen) throw closedFailure()
        val id = requestIds.getAndIncrement()
        val key = id.toString()
        val future = CompletableFuture<JSONObject>()
        pending[key] = future
        val oversizedBefore = oversizedLines.get()
        try {
            send(
                JSONObject()
                    .put("jsonrpc", "2.0")
                    .put("id", id)
                    .put("method", method)
                    .apply { if (params != null) put("params", params) },
            )
        } catch (failure: IOException) {
            pending.remove(key)
            throw McpStdioException(
                AppStrings.get(R.string.maple_mcp_stdio_write_failed, "Could not send the request to the server process."),
            )
        }
        // 发送后连接可能已经关闭（读线程在 put 之前清空了等待表），这里补一次检查。
        if (!isOpen) pending.remove(key)?.completeExceptionally(closedFailure())
        val response = try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (timeout: TimeoutException) {
            pending.remove(key)
            runCatching {
                notify("notifications/cancelled", JSONObject().put("requestId", id).put("reason", "timeout"))
            }
            if (oversizedLines.get() != oversizedBefore) {
                throw McpResponseException(AppStrings.get(R.string.mcp_err_response_too_large, "MCP 响应超过大小限制"))
            }
            throw McpStdioException(
                AppStrings.get(
                    R.string.maple_mcp_stdio_timeout,
                    "The server process did not answer within %1\$d seconds.",
                    (timeoutMs / 1_000L).toInt(),
                ),
            )
        } catch (failure: ExecutionException) {
            throw (failure.cause as? IOException) ?: closedFailure()
        } catch (interrupted: InterruptedException) {
            pending.remove(key)
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
        response.optJSONObject("error")?.let { error ->
            throw McpJsonRpcException(code = error.optInt("code"), safeMessage = error.optString("message"))
        }
        return response.optJSONObject("result")
            ?: throw McpResponseException(AppStrings.get(R.string.mcp_err_missing_result, "MCP 响应缺少 result"))
    }

    fun notify(method: String, params: JSONObject? = null) {
        send(
            JSONObject()
                .put("jsonrpc", "2.0")
                .put("method", method)
                .apply { if (params != null) put("params", params) },
        )
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { output.close() }
        runCatching { input.close() }
        failPending()
    }

    private fun send(message: JSONObject) {
        // JSONObject.toString() 会转义字符串里的换行，单行即一条完整消息。
        val bytes = (message.toString() + "\n").toByteArray(Charsets.UTF_8)
        synchronized(writeLock) {
            output.write(bytes)
            output.flush()
        }
    }

    private fun readLoop() {
        var failure: Throwable? = null
        try {
            val line = ByteArrayOutputStream()
            val chunk = ByteArray(8_192)
            var discarding = false
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                var start = 0
                for (index in 0 until read) {
                    if (chunk[index] != NEWLINE) continue
                    if (!discarding) {
                        // 整行在同一块里到达时也要按上限检查，不能只在跨块时检查。
                        if (line.size() + (index - start) > maxMessageBytes) {
                            reportOversized()
                        } else {
                            line.write(chunk, start, index - start)
                            handleLine(String(line.toByteArray(), Charsets.UTF_8))
                        }
                    }
                    line.reset()
                    discarding = false
                    start = index + 1
                }
                if (!discarding && start < read) {
                    if (line.size() + (read - start) > maxMessageBytes) {
                        // 超限的行不再缓存，丢到下一个换行为止。
                        line.reset()
                        discarding = true
                        reportOversized()
                    } else {
                        line.write(chunk, start, read - start)
                    }
                }
            }
            if (!discarding && line.size() > 0) handleLine(String(line.toByteArray(), Charsets.UTF_8))
        } catch (error: IOException) {
            if (isOpen) failure = error
        } finally {
            val wasOpen = closed.compareAndSet(false, true)
            failPending()
            if (wasOpen) onClosed(failure)
        }
    }

    private fun reportOversized() {
        oversizedLines.incrementAndGet()
        onLog(
            AppStrings.get(
                R.string.maple_mcp_stdio_line_too_large,
                "A message from the server process exceeded the size limit and was dropped.",
            ),
        )
    }

    internal fun handleLine(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        when (text.first()) {
            '{' -> runCatching { JSONObject(text) }
                .onSuccess(::dispatch)
                .onFailure { onLog(text.take(LOG_LINE_CHARS)) }
            '[' -> runCatching { JSONArray(text) }
                .onSuccess { batch ->
                    for (index in 0 until batch.length()) batch.optJSONObject(index)?.let(::dispatch)
                }
                .onFailure { onLog(text.take(LOG_LINE_CHARS)) }
            else -> onLog(text.take(LOG_LINE_CHARS))
        }
    }

    private fun dispatch(message: JSONObject) {
        val hasId = message.has("id") && !message.isNull("id")
        val method = message.optString("method").takeIf { message.has("method") && it.isNotBlank() }
        when {
            method != null && hasId -> answerServerRequest(method, message.get("id"))
            method != null -> if (method == "notifications/message") {
                val params = message.optJSONObject("params")
                val data = params?.opt("data")?.toString().orEmpty()
                val level = params?.optString("level").orEmpty()
                onLog(listOf(level, data).filter { it.isNotBlank() }.joinToString(": ").take(LOG_LINE_CHARS))
            }
            hasId -> pending.remove(normalizeId(message.get("id")))?.complete(message)
        }
    }

    private fun answerServerRequest(method: String, id: Any) {
        val reply = JSONObject().put("jsonrpc", "2.0").put("id", id)
        if (method == "ping") {
            reply.put("result", JSONObject())
        } else {
            reply.put("error", JSONObject().put("code", METHOD_NOT_FOUND).put("message", "Method not found: $method"))
        }
        runCatching { send(reply) }
    }

    private fun failPending() {
        val failure = closedFailure()
        // close 与读线程的 finally 可能同时清理；直接弱一致遍历，不按动态 size 构造快照。
        pending.forEach { (key, future) ->
            if (pending.remove(key, future)) future.completeExceptionally(failure)
        }
    }

    private fun closedFailure(): McpStdioException = McpStdioException(
        AppStrings.get(R.string.maple_mcp_stdio_exited, "The server process exited."),
    )

    internal companion object {
        private const val NEWLINE = '\n'.code.toByte()
        const val METHOD_NOT_FOUND = -32601
        const val LOG_LINE_CHARS = 2_000

        /** 服务端回显的 id 可能是整数、整数值的小数或字符串；统一成字符串键。 */
        fun normalizeId(value: Any?): String = when (value) {
            is Int, is Long, is Short, is Byte -> value.toString()
            is Number -> {
                val asDouble = value.toDouble()
                if (asDouble == Math.floor(asDouble) && !asDouble.isInfinite()) asDouble.toLong().toString() else value.toString()
            }
            else -> value.toString()
        }
    }
}
