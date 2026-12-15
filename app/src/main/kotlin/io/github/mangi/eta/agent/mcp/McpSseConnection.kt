package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.model.McpServerSetting
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/** 旧式 HTTP+SSE：GET 保持事件流，endpoint 事件给出 POST 地址，按 JSON-RPC ID 配对响应。 */
internal class McpSseConnection(server: McpServerSetting, private val token: String?) : AutoCloseable {
    private val url = validateMcpEndpoint(server.url)
    private val client = AgentHttpClient.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS).followRedirects(false).followSslRedirects(false).build()
    private val endpoint = CompletableFuture<HttpUrl>()
    private val pending = ConcurrentHashMap<String, CompletableFuture<JSONObject>>()
    private val calls = ConcurrentHashMap.newKeySet<Call>()
    @Volatile private var closed = false
    private var started = false

    @Synchronized
    private fun start() {
        if (closed) throw interrupted()
        if (started) return
        started = true
        val call = client.newCall(request(url).get().header("Accept", "text/event-stream").build())
        calls += call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { calls.remove(call); fail(e) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        if (!it.isSuccessful) throw McpHttpStatusException(it.code, "")
                        if (!it.header("Content-Type").orEmpty().startsWith("text/event-stream", true)) throw interrupted()
                        var event = "message"
                        val data = StringBuilder()
                        var eventBytes = 0L
                        val source = it.body.source()
                        while (!closed) {
                            // 每个事件与每行都有上限；心跳不会无限累积。
                            val line = source.readUtf8LineStrict(McpHttpClient.MAX_RESPONSE_BYTES)
                            if (line.isEmpty()) {
                                if (data.isNotEmpty()) receive(event, data.toString())
                                data.setLength(0)
                                eventBytes = 0
                                event = "message"
                            } else if (line.startsWith("event:")) event = line.substring(6).trim()
                            else if (line.startsWith("data:")) {
                                eventBytes += line.toByteArray(Charsets.UTF_8).size
                                if (eventBytes > McpHttpClient.MAX_RESPONSE_BYTES) throw interrupted()
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substring(5).removePrefix(" "))
                                if (data.length > McpHttpClient.MAX_RESPONSE_BYTES) throw interrupted()
                            }
                        }
                    }
                } catch (failure: Exception) {
                    fail(failure as? IOException ?: IOException(failure.message, failure))
                } finally {
                    calls.remove(call)
                    fail(interrupted())
                }
            }
        })
    }

    private fun receive(event: String, data: String) {
        if (event == "endpoint") {
            val destination = url.resolve(data.trim()) ?: throw interrupted()
            // 令牌只发往用户配置的同源服务，不接受 SSE 事件切到其他站点。
            if (destination.scheme != url.scheme || destination.host != url.host || destination.port != url.port ||
                destination.username.isNotEmpty() || destination.password.isNotEmpty()
            ) throw interrupted()
            endpoint.complete(destination)
        } else if (event == "message") {
            val message = JSONObject(data)
            if (message.has("id")) pending[message.get("id").toString()]?.complete(message)
        }
    }

    fun exchange(message: JSONObject): JSONObject? {
        start()
        val destination = await(endpoint)
        if (closed) throw interrupted()
        val id = message.opt("id")?.toString()
        val result = id?.let { CompletableFuture<JSONObject>().also { future -> pending[it] = future } }
        val call = client.newCall(request(destination).post(message.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream").build())
        call.timeout().timeout(60, TimeUnit.SECONDS)
        calls += call
        try {
            if (closed) call.cancel()
            call.execute().use { response ->
                if (!response.isSuccessful) throw McpHttpStatusException(response.code, "")
                // 旧 SSE 请求的响应通过事件流返回，POST 的 202 不是工具执行成功。
            }
            return result?.let(::await)
        } finally {
            calls.remove(call)
            if (id != null) pending.remove(id)
        }
    }

    private fun request(destination: HttpUrl): Request.Builder = Request.Builder().url(destination).apply {
        header("User-Agent", io.github.mangi.eta.core.MapleBrand.USER_AGENT)
        if (!token.isNullOrBlank()) header("Authorization", "Bearer $token")
    }

    private fun <T> await(future: CompletableFuture<T>): T = try {
        future.get(60, TimeUnit.SECONDS)
    } catch (_: TimeoutException) {
        throw SocketTimeoutException(AppStrings.get(R.string.maple_mcp_reason_timeout, "The server did not respond in time."))
    } catch (e: ExecutionException) {
        throw (e.cause as? IOException ?: IOException(e.cause))
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException(e)
    }

    private fun fail(error: IOException) {
        endpoint.completeExceptionally(error)
        pending.values.forEach { it.completeExceptionally(error) }
        closed = true
        calls.forEach(Call::cancel)
    }

    override fun close() {
        fail(interrupted())
        calls.forEach(Call::cancel)
        calls.clear()
    }

    private fun interrupted() = IOException(AppStrings.get(R.string.maple_mcp_reason_network, "The connection to the server was interrupted."))
}
