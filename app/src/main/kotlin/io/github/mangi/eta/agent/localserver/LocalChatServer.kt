package io.github.mangi.eta.agent.localserver

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.io.BufferedInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.BindException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject

internal sealed interface LocalServerStatus {
    data object Stopped : LocalServerStatus
    data object Starting : LocalServerStatus
    data class Running(val port: Int, val lanAccess: Boolean, val addresses: List<String>) : LocalServerStatus

    /** [portInUse] 为 true 表示端口已被其他应用占用。 */
    data class Failed(val reason: String, val portInUse: Boolean = false) : LocalServerStatus
}

internal data class LocalServerLogEntry(
    val at: Long,
    val client: String,
    val method: String,
    val path: String,
    val status: Int,
    val durationMs: Long,
    val model: String = "",
    val detail: String = "",
)

internal data class LocalServerState(
    val status: LocalServerStatus = LocalServerStatus.Stopped,
    val log: List<LocalServerLogEntry> = emptyList(),
)

/**
 * 本机 OpenAI 兼容对话服务：`GET /v1/models`、`POST /v1/chat/completions`（支持 stream）。
 * 请求走已配置的模型服务商（含备用密钥轮换），需要 Bearer 令牌。
 */
internal object LocalChatServer {
    private const val MAX_LOG = 200
    private const val MAX_CONNECTIONS = 4
    private val mutableState = MutableStateFlow(LocalServerState())
    val state: StateFlow<LocalServerState> = mutableState.asStateFlow()

    private val lock = Any()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var workers = Executors.newFixedThreadPool(MAX_CONNECTIONS)

    private var session: LocalServerSession? = null

    fun isRunning(): Boolean = mutableState.value.status is LocalServerStatus.Running

    fun start(config: LocalServerConfig) {
        synchronized(lock) {
            stopLocked(updateStatus = false)
            mutableState.update { it.copy(status = LocalServerStatus.Starting) }
            val socket = try {
                ServerSocket().apply {
                    reuseAddress = true
                    val host = if (config.lanAccess) InetAddress.getByName("0.0.0.0") else InetAddress.getLoopbackAddress()
                    bind(InetSocketAddress(host, config.port), 16)
                }
            } catch (failure: BindException) {
                mutableState.update {
                    it.copy(status = LocalServerStatus.Failed(failure.message ?: "BindException", portInUse = true))
                }
                return
            } catch (failure: IOException) {
                mutableState.update { it.copy(status = LocalServerStatus.Failed(failure.message ?: failure.javaClass.simpleName)) }
                return
            }
            serverSocket = socket
            val currentSession = LocalServerSession(config.token)
            session = currentSession
            if (workers.isShutdown) workers = Executors.newFixedThreadPool(MAX_CONNECTIONS)
            val pool = workers
            acceptThread = Thread({ acceptLoop(socket, pool, currentSession) }, "maple-local-server").apply {
                isDaemon = true
                start()
            }
            mutableState.update {
                it.copy(
                    status = LocalServerStatus.Running(
                        port = socket.localPort,
                        lanAccess = config.lanAccess,
                        addresses = if (config.lanAccess) lanAddresses() else listOf("127.0.0.1"),
                    ),
                )
            }
        }
    }

    fun stop() {
        synchronized(lock) { stopLocked(updateStatus = true) }
    }

    fun clearLog() {
        mutableState.update { it.copy(log = emptyList()) }
    }

    private fun stopLocked(updateStatus: Boolean) {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread = null
        session?.stop()
        session = null
        workers.shutdownNow()
        runCatching { workers.awaitTermination(1, TimeUnit.SECONDS) }
        if (updateStatus) mutableState.update { it.copy(status = LocalServerStatus.Stopped) }
    }

    private fun acceptLoop(socket: ServerSocket, pool: java.util.concurrent.ExecutorService, session: LocalServerSession) {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (_: IOException) {
                break
            }
            val connection = session.accept(client) ?: continue
            runCatching {
                pool.execute {
                    try {
                        connection.controller.throwIfCancelled()
                        handle(connection, session)
                    } catch (_: AgentRunCancelledException) {
                        // 服务停止时，请求已随本代连接一起取消。
                    } catch (_: IOException) {
                        // 客户端断开，或服务停止关闭了连接。
                    } finally {
                        session.finish(connection)
                    }
                }
            }.onFailure { session.finish(connection) }
        }
    }

    private fun handle(connection: LocalServerSession.Connection, session: LocalServerSession) {
        val client = connection.socket
        val started = System.currentTimeMillis()
        val remote = client.inetAddress?.hostAddress.orEmpty()
        client.use { socket ->
            socket.soTimeout = 60_000
            val output = socket.getOutputStream()
            val request = try {
                LocalHttpParser.read(BufferedInputStream(socket.getInputStream())) ?: return
            } catch (failure: LocalHttpException) {
                writeError(output, failure.status, failure.message.orEmpty(), "invalid_request_error")
                log(remote, "?", "?", failure.status, started, detail = failure.message.orEmpty())
                return
            } catch (_: IOException) {
                return
            }
            if (request.method == "OPTIONS") {
                writeJson(output, 200, JSONObject())
                return
            }
            if (!session.tokenMatches(request.bearerToken)) {
                writeError(output, 401, "Missing or wrong bearer token", "authentication_error")
                log(remote, request.method, request.path, 401, started)
                return
            }
            when {
                request.path == "/v1/models" && request.method == "GET" -> {
                    writeJson(output, 200, modelList())
                    log(remote, request.method, request.path, 200, started)
                }
                request.path == "/v1/chat/completions" && request.method == "POST" ->
                    chatCompletion(request, output, remote, started, connection.controller)
                request.path == "/v1/models" || request.path == "/v1/chat/completions" -> {
                    writeError(output, 405, "Method not allowed", "invalid_request_error")
                    log(remote, request.method, request.path, 405, started)
                }
                else -> {
                    writeError(output, 404, "Unknown path ${request.path}", "invalid_request_error")
                    log(remote, request.method, request.path, 404, started)
                }
            }
        }
    }

    private fun modelList(): JSONObject {
        val data = JSONArray()
        runBlocking { ProviderRepository.allProviders() }
            .filter { it.isEnabled }
            .forEach { provider ->
                provider.models.filter { it.isEnabled }.forEach { model ->
                    data.put(
                        JSONObject()
                            .put("id", model.modelId)
                            .put("object", "model")
                            .put("owned_by", provider.name),
                    )
                }
            }
        return JSONObject().put("object", "list").put("data", data)
    }

    private fun resolveConfig(modelName: String): AgentModelClient.ModelConfig? = runBlocking {
        if (modelName.isBlank()) return@runBlocking RuntimeConfigRepository.currentRuntimeConfig()
        ProviderRepository.allProviders()
            .asSequence()
            .filter { it.isEnabled }
            .flatMap { provider -> provider.models.asSequence().map { provider to it } }
            .firstOrNull { (_, model) -> model.isEnabled && model.modelId.equals(modelName.trim(), ignoreCase = true) }
            ?.let { (provider, model) -> RuntimeConfigRepository.buildRuntimeConfig(provider, model) }
    }

    private fun chatCompletion(
        request: LocalHttpRequest,
        output: OutputStream,
        remote: String,
        started: Long,
        controller: AgentRunController,
    ) {
        val body = runCatching { JSONObject(request.body) }.getOrNull()
        if (body == null) {
            writeError(output, 400, "Request body is not JSON", "invalid_request_error")
            log(remote, request.method, request.path, 400, started)
            return
        }
        val modelName = body.optString("model")
        val stream = body.optBoolean("stream", false)
        val messages = LocalChatMessages.toProviderMessages(body.optJSONArray("messages"))
        if (messages.length() == 0) {
            writeError(output, 400, "messages must contain at least one text message", "invalid_request_error")
            log(remote, request.method, request.path, 400, started, modelName)
            return
        }
        val config = resolveConfig(modelName)
        if (config == null) {
            writeError(output, 404, "Model not found or not enabled: $modelName", "invalid_request_error")
            log(remote, request.method, request.path, 404, started, modelName)
            return
        }
        controller.throwIfCancelled()
        val providerRequest = ProviderRequest(
            config = config.copy(hostedWebSearchEnabled = false),
            messages = messages,
            tools = JSONArray(),
            purpose = ProviderRequestPurpose.CHAT,
        )
        val id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "")
        val created = System.currentTimeMillis() / 1000
        val provider = ProviderClientFactory.getClient(config)
        if (stream) {
            var headersSent = false
            try {
                writeHead(output, 200, "text/event-stream")
                headersSent = true
                writeSse(output, chunk(id, created, config.model, JSONObject().put("role", "assistant"), null))
                provider.complete(providerRequest, controller) { event ->
                    if (event is ProviderEvent.BlockDelta && event.kind == AssistantBlockKind.TEXT && event.delta.isNotEmpty()) {
                        try {
                            writeSse(output, chunk(id, created, config.model, JSONObject().put("content", event.delta), null))
                        } catch (failure: IOException) {
                            controller.cancel()
                            throw failure
                        }
                    }
                }
                writeSse(output, chunk(id, created, config.model, JSONObject(), "stop"))
                output.write("data: [DONE]\n\n".toByteArray())
                output.flush()
                log(remote, request.method, request.path, 200, started, config.model, "stream")
            } catch (failure: Exception) {
                val message = failureMessage(failure)
                if (headersSent) {
                    runCatching {
                        writeSse(output, JSONObject().put("error", errorBody(message, "provider_error")))
                        output.write("data: [DONE]\n\n".toByteArray())
                        output.flush()
                    }
                } else {
                    runCatching { writeError(output, 502, message, "provider_error") }
                }
                log(remote, request.method, request.path, 502, started, config.model, message)
            }
            return
        }
        try {
            val response = provider.complete(providerRequest, controller)
            val content = response.assistantMessage.optString("content")
            val result = JSONObject()
                .put("id", id)
                .put("object", "chat.completion")
                .put("created", created)
                .put("model", config.model)
                .put(
                    "choices",
                    JSONArray().put(
                        JSONObject()
                            .put("index", 0)
                            .put("message", JSONObject().put("role", "assistant").put("content", content))
                            .put("finish_reason", "stop"),
                    ),
                )
            writeJson(output, 200, result)
            log(remote, request.method, request.path, 200, started, config.model)
        } catch (failure: Exception) {
            val message = failureMessage(failure)
            runCatching { writeError(output, 502, message, "provider_error") }
            log(remote, request.method, request.path, 502, started, config.model, message)
        }
    }

    private fun failureMessage(failure: Exception): String =
        (AgentModelFailure.transport(failure) ?: failure).message ?: failure.javaClass.simpleName

    private fun chunk(id: String, created: Long, model: String, delta: JSONObject, finish: String?): JSONObject =
        JSONObject()
            .put("id", id)
            .put("object", "chat.completion.chunk")
            .put("created", created)
            .put("model", model)
            .put(
                "choices",
                JSONArray().put(
                    JSONObject().put("index", 0).put("delta", delta).put("finish_reason", finish ?: JSONObject.NULL),
                ),
            )

    private fun errorBody(message: String, type: String): JSONObject =
        JSONObject().put("message", message).put("type", type)

    private fun writeError(output: OutputStream, status: Int, message: String, type: String) {
        writeJson(output, status, JSONObject().put("error", errorBody(message, type)))
    }

    private fun writeJson(output: OutputStream, status: Int, json: JSONObject) {
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(LocalHttpParser.statusText(status)).append("\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(head.toByteArray())
        output.write(bytes)
        output.flush()
    }

    private fun writeHead(output: OutputStream, status: Int, contentType: String) {
        val head = "HTTP/1.1 $status ${LocalHttpParser.statusText(status)}\r\n" +
            "Content-Type: $contentType; charset=utf-8\r\n" +
            "Cache-Control: no-cache\r\n" +
            "Access-Control-Allow-Origin: *\r\n" +
            "Connection: close\r\n\r\n"
        output.write(head.toByteArray())
        output.flush()
    }

    private fun writeSse(output: OutputStream, json: JSONObject) {
        output.write("data: $json\n\n".toByteArray(Charsets.UTF_8))
        output.flush()
    }

    private fun log(
        client: String,
        method: String,
        path: String,
        status: Int,
        started: Long,
        model: String = "",
        detail: String = "",
    ) {
        val entry = LocalServerLogEntry(
            at = started,
            client = client,
            method = method,
            path = path,
            status = status,
            durationMs = System.currentTimeMillis() - started,
            model = model,
            detail = detail,
        )
        mutableState.update { current -> current.copy(log = (listOf(entry) + current.log).take(MAX_LOG)) }
    }

    private fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .map { it.hostAddress.orEmpty() }
            .filter(String::isNotBlank)
    }.getOrDefault(emptyList()).ifEmpty { listOf("0.0.0.0") }
}

/** OpenAI 消息到 Provider 消息：只取 system / user / assistant 的文本，数组形式的 content 拼接其中的 text 部分。 */
internal object LocalChatMessages {
    fun toProviderMessages(source: JSONArray?): JSONArray {
        val result = JSONArray()
        source ?: return result
        for (index in 0 until source.length()) {
            val message = source.optJSONObject(index) ?: continue
            val role = message.optString("role")
            if (role != "system" && role != "user" && role != "assistant") continue
            val content = when (val raw = message.opt("content")) {
                is String -> raw
                is JSONArray -> buildString {
                    for (part in 0 until raw.length()) {
                        val item = raw.optJSONObject(part) ?: continue
                        if (item.optString("type") == "text") {
                            if (isNotEmpty()) append('\n')
                            append(item.optString("text"))
                        }
                    }
                }
                else -> ""
            }
            if (content.isBlank()) continue
            result.put(JSONObject().put("role", role).put("content", content))
        }
        return result
    }
}
