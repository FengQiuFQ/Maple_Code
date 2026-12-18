package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentHttpClient
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.McpDiscoveryTruncation
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject

internal class McpHttpClient(
    private val server: McpServerSetting,
    private val bearerToken: String?,
    /** 测试注入：替代重试前的等待。默认等待可被 [close] 立即打断。 */
    private val sleeper: ((Long) -> Unit)? = null,
) : McpClient {
    data class Discovery(
        val protocolVersion: String,
        val tools: List<McpToolDefinition>,
        val cacheTtlMs: Long?,
        val truncation: McpDiscoveryTruncation? = null,
    )

    private data class ToolList(
        val tools: List<McpToolDefinition>,
        val cacheTtlMs: Long?,
        val truncation: McpDiscoveryTruncation? = null,
    )

    private data class WireResponse(
        val json: JSONObject?,
        val sessionId: String?,
    )

    private val endpoint = validateMcpEndpoint(server.url)
    private val sse = if (server.transport == io.github.mangi.eta.data.model.McpTransport.SSE) McpSseConnection(server, bearerToken) else null
    private val requestIds = AtomicLong(1)
    private val toolHeadersByName = mutableMapOf<String, McpToolHeaders>()
    private val lifecycleLock = Any()
    private var activeCall: Call? = null
    private var closed = false
    private val closedSignal = CountDownLatch(1)
    @Volatile
    private var negotiatedVersion: String? = null
    @Volatile
    private var legacySessionId: String? = null

    override fun discoverTools(): Discovery {
        reportStatus(McpConnectionStatus.Connecting)
        val discovery = try {
            discoverToolsOnce()
        } catch (failure: Throwable) {
            reportStatus(McpConnectionStatus.Failed(McpFailureText.describe(failure)))
            throw failure
        }
        if (server.id.isNotBlank()) McpConnectionStatusStore.markConnected(server.id, discovery.tools.size)
        return discovery
    }

    private fun discoverToolsOnce(): Discovery {
        val requestedMode = server.protocolMode
        if (sse != null || requestedMode == McpProtocolMode.LEGACY) return discoverLegacy()
        if (requestedMode == McpProtocolMode.LATEST) return discoverLatest()
        return try {
            discoverLatest()
        } catch (failure: McpProtocolCompatibilityException) {
            discoverLegacy()
        }
    }

    override fun callTool(tool: McpToolDefinition, arguments: JSONObject): JSONObject {
        val result = try {
            callToolOnce(tool, arguments)
        } catch (failure: Throwable) {
            reportStatus(McpConnectionStatus.Failed(McpFailureText.describe(failure)))
            throw failure
        }
        if (server.id.isNotBlank()) McpConnectionStatusStore.markConnected(server.id)
        return result
    }

    private fun reportStatus(status: McpConnectionStatus) {
        if (server.id.isNotBlank()) McpConnectionStatusStore.update(server.id, status)
    }

    private fun callToolOnce(tool: McpToolDefinition, arguments: JSONObject): JSONObject {
        val version = negotiatedVersion ?: if (sse != null) initializeLegacy() else when (
            server.lastProtocolVersion ?: server.protocolMode
        ) {
            in SUPPORTED_LEGACY_PROTOCOL_VERSIONS -> initializeLegacy()
            else -> McpProtocolMode.LATEST.also { negotiatedVersion = it }
        }
        val parameterHeaders = if (version == McpProtocolMode.LATEST) {
            toolHeadersByName.getOrPut(tool.name) {
                McpToolHeaders.fromSchema(JSONObject(tool.inputSchemaJson))
            }.extract(arguments)
        } else {
            emptyMap()
        }
        fun invoke(sessionId: String?): JSONObject = unwrapResult(
            requireNotNull(
                request(
                    method = "tools/call",
                    name = tool.name,
                    params = JSONObject()
                        .put("name", tool.name)
                        .put("arguments", arguments),
                    protocolVersion = version,
                    sessionId = sessionId,
                    additionalHeaders = parameterHeaders,
                ).json,
            ) { AppStrings.get(R.string.mcp_err_tool_empty, "MCP 工具返回为空") },
        )
        // tools/call 不是幂等请求：会话过期时只清掉会话并报告失败，不自动重发。
        return if (version in SUPPORTED_LEGACY_PROTOCOL_VERSIONS) {
            withLegacySession(replayable = false, block = ::invoke)
        } else {
            invoke(sessionId = null)
        }
    }

    override fun close() {
        val call: Call?
        val sessionId: String?
        val protocolVersion: String?
        synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            call = activeCall
            activeCall = null
            sessionId = legacySessionId
            legacySessionId = null
            protocolVersion = negotiatedVersion
        }
        closedSignal.countDown()
        sse?.close()
        call?.cancel()
        if (sse == null && sessionId != null && protocolVersion in SUPPORTED_LEGACY_PROTOCOL_VERSIONS) {
            releaseLegacySession(sessionId, requireNotNull(protocolVersion))
        }
    }

    private fun discoverLatest(): Discovery {
        negotiatedVersion = McpProtocolMode.LATEST
        return try {
            val listed = listTools(McpProtocolMode.LATEST, sessionId = null)
            Discovery(McpProtocolMode.LATEST, listed.tools, listed.cacheTtlMs, listed.truncation)
        } catch (failure: McpHttpStatusException) {
            if (
                failure.code in setOf(400, 404, 405) &&
                failure.jsonRpcCode !in MODERN_JSON_RPC_ERRORS
            ) {
                throw McpProtocolCompatibilityException(failure)
            }
            throw failure
        } catch (failure: McpJsonRpcException) {
            if (failure.code == -32600) {
                throw McpProtocolCompatibilityException(failure)
            }
            throw failure
        }
    }

    private fun discoverLegacy(): Discovery {
        val listed = withLegacySession(replayable = true) { sessionId ->
            listTools(requireNotNull(negotiatedVersion), sessionId)
        }
        return Discovery(
            protocolVersion = requireNotNull(negotiatedVersion),
            tools = listed.tools,
            cacheTtlMs = null,
            truncation = listed.truncation,
        )
    }

    /**
     * 在旧协议会话里执行 [block]。携带会话的请求收到 404 或会话错误，说明会话已过期：
     * 可重放的请求（initialize、tools/list）重新握手一次后重发；不可重放的请求（tools/call）
     * 只清掉会话并抛出 [McpSessionExpiredException]，下一次调用会重新握手。
     */
    private fun <T> withLegacySession(replayable: Boolean, block: (String?) -> T): T {
        initializeLegacy()
        val sessionId = legacySessionId
        return try {
            block(sessionId)
        } catch (failure: IOException) {
            if (sessionId == null || !isSessionExpiry(failure)) throw failure
            legacySessionId = null
            // 不可重放：保留已协商的旧协议版本，下一次调用据此重新握手，而不是改走新协议。
            if (!replayable) throw McpSessionExpiredException()
            negotiatedVersion = null
            initializeLegacy()
            block(legacySessionId)
        }
    }

    private fun isSessionExpiry(failure: IOException): Boolean = when (failure) {
        is McpHttpStatusException -> failure.code == 404 ||
            (failure.code == 400 && failure.jsonRpcMessage.orEmpty().contains("session", ignoreCase = true))
        is McpJsonRpcException -> failure.serverMessage.contains("session", ignoreCase = true)
        else -> false
    }

    private fun initializeLegacy(): String {
        val currentVersion = negotiatedVersion
        if (currentVersion in SUPPORTED_LEGACY_PROTOCOL_VERSIONS && legacySessionId != null) {
            return requireNotNull(currentVersion)
        }
        val initialized = request(
            method = "initialize",
            params = JSONObject()
                .put("protocolVersion", McpProtocolMode.LEGACY)
                .put("capabilities", JSONObject())
                .put(
                    "clientInfo",
                    JSONObject().put("name", MapleBrand.APP_NAME).put("version", CLIENT_VERSION),
                ),
            protocolVersion = McpProtocolMode.LEGACY,
            sessionId = null,
        )
        val initializeResult = unwrapResult(
            requireNotNull(initialized.json) { AppStrings.get(R.string.mcp_err_init_empty, "MCP initialize 返回为空") }
        )
        val protocolVersion = initializeResult.optString("protocolVersion")
        require(protocolVersion in SUPPORTED_LEGACY_PROTOCOL_VERSIONS) {
            AppStrings.get(R.string.mcp_err_unsupported_protocol, "MCP 服务器返回了不支持的协议版本")
        }
        val newSessionId = initialized.sessionId
        val accepted = synchronized(lifecycleLock) {
            if (closed) {
                false
            } else {
                legacySessionId = newSessionId
                true
            }
        }
        if (!accepted) {
            newSessionId?.let { releaseLegacySession(it, protocolVersion) }
            error(AppStrings.get(R.string.mcp_err_client_closed, "MCP 客户端已关闭"))
        }
        notification(
            method = "notifications/initialized",
            protocolVersion = protocolVersion,
            sessionId = legacySessionId,
        )
        negotiatedVersion = protocolVersion
        return protocolVersion
    }

    private fun listTools(protocolVersion: String, sessionId: String?): ToolList {
        val tools = mutableListOf<McpToolDefinition>()
        val seenCursors = hashSetOf<String>()
        var cursor: String? = null
        var cacheTtlMs: Long? = null
        var catalogChars = 0
        repeat(MAX_LIST_PAGES) {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val response = request(
                method = "tools/list",
                params = params,
                protocolVersion = protocolVersion,
                sessionId = sessionId,
            ).json ?: error(AppStrings.get(R.string.mcp_err_tools_list_empty, "MCP tools/list 返回为空"))
            val result = unwrapResult(response)
            if (protocolVersion == McpProtocolMode.LATEST) {
                // 旧服务可能忽略现代协议元数据并仍以 200 返回，
                // 此时需要改走 initialize 协商。
                if (!result.has("resultType") || result.isNull("resultType")) {
                    throw McpProtocolCompatibilityException(
                        IOException(AppStrings.get(R.string.mcp_err_tools_list_legacy, "MCP tools/list 返回了旧协议结果"))
                    )
                }
                require(result.optString("resultType") == "complete") {
                    AppStrings.get(R.string.mcp_err_tools_list_unsupported, "MCP tools/list 返回了不支持的结果类型")
                }
                val pageTtl = result.nullableLong("ttlMs")?.coerceAtLeast(0L) ?: 0L
                cacheTtlMs = cacheTtlMs?.let { minOf(it, pageTtl) } ?: pageTtl
            }
            val page = result.optJSONArray("tools") ?: JSONArray()
            for (index in 0 until page.length()) {
                val rawTool = page.optJSONObject(index) ?: continue
                if (tools.size >= MAX_DISCOVERED_TOOLS) {
                    return ToolList(tools, cacheTtlMs, McpDiscoveryTruncation.TOOL_LIMIT)
                }
                val parsed = parseTool(rawTool)
                val estimatedChars = estimatedToolChars(parsed)
                if (tools.isNotEmpty() && catalogChars + estimatedChars > MAX_CATALOG_CHARS) {
                    return ToolList(tools, cacheTtlMs, McpDiscoveryTruncation.SIZE_LIMIT)
                }
                tools += parsed
                catalogChars += estimatedChars
            }
            // MCP 规范要求将游标视为不透明字符串：空字符串也是合法游标，仅缺失或 null 表示结束。
            val nextCursor = if (result.has("nextCursor") && !result.isNull("nextCursor")) {
                result.optString("nextCursor")
            } else {
                null
            } ?: return ToolList(tools, cacheTtlMs)
            if (!seenCursors.add(nextCursor)) {
                return ToolList(tools, cacheTtlMs, McpDiscoveryTruncation.CURSOR_LOOP)
            }
            cursor = nextCursor
        }
        return ToolList(tools, cacheTtlMs, McpDiscoveryTruncation.PAGE_LIMIT)
    }

    private fun parseTool(source: JSONObject): McpToolDefinition = parseToolDefinition(source)

    private fun request(
        method: String,
        params: JSONObject,
        protocolVersion: String,
        sessionId: String?,
        name: String? = null,
        additionalHeaders: Map<String, String> = emptyMap(),
    ): WireResponse {
        val id = requestIds.getAndIncrement()
        val decoratedParams = JSONObject(params.toString())
        if (protocolVersion == McpProtocolMode.LATEST) {
            decoratedParams.put(
                "_meta",
                (decoratedParams.optJSONObject("_meta") ?: JSONObject())
                    .put("io.modelcontextprotocol/protocolVersion", protocolVersion)
                    .put(
                        "io.modelcontextprotocol/clientInfo",
                        JSONObject().put("name", MapleBrand.APP_NAME).put("version", CLIENT_VERSION),
                    )
                    .put("io.modelcontextprotocol/clientCapabilities", JSONObject()),
            )
        }
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", id)
            .put("method", method)
            .put("params", decoratedParams)
        sse?.let { return WireResponse(it.exchange(body), "sse") }
        val httpRequest = Request.Builder()
            .url(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json, text/event-stream")
            .header(HEADER_PROTOCOL_VERSION, protocolVersion)
            .header(HEADER_METHOD, method)
            .apply {
                name?.let {
                    header(
                        HEADER_NAME,
                        if (protocolVersion == McpProtocolMode.LATEST) {
                            encodeMcpHeaderValue(it)
                        } else {
                            it
                        },
                    )
                }
                sessionId?.let { header(HEADER_SESSION_ID, it) }
                additionalHeaders.forEach { (headerName, headerValue) ->
                    header(headerName, headerValue)
                }
            }
            .applyAuthorization()
            .build()
        if (method !in IDEMPOTENT_METHODS) return execute(httpRequest, expectsBody = true, expectedId = id)
        var attempt = 0
        while (true) {
            try {
                return execute(httpRequest, expectsBody = true, expectedId = id)
            } catch (failure: IOException) {
                if (attempt >= MAX_TRANSIENT_RETRIES || !isTransient(failure) || isClosed()) throw failure
                attempt += 1
                reportStatus(
                    McpConnectionStatus.Retrying(attempt, MAX_TRANSIENT_RETRIES, McpFailureText.describe(failure)),
                )
                pause(retryDelayMs(failure, attempt))
                if (isClosed()) throw failure
                reportStatus(McpConnectionStatus.Connecting)
            }
        }
    }

    private fun isClosed(): Boolean = synchronized(lifecycleLock) { closed }

    /** 网络中断、超时，以及 HTTP 408／429／5xx 视为暂时性失败；协议与响应内容错误不重试。 */
    private fun isTransient(failure: IOException): Boolean = when (failure) {
        is McpHttpStatusException -> failure.code == 408 || failure.code == 429 || failure.code >= 500
        is McpJsonRpcException, is McpResponseException, is McpProtocolCompatibilityException,
        is McpSessionExpiredException -> false
        else -> true
    }

    private fun pause(delayMs: Long) {
        val override = sleeper
        if (override != null) {
            override(delayMs)
        } else {
            closedSignal.await(delayMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun notification(
        method: String,
        protocolVersion: String,
        sessionId: String?,
    ) {
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("method", method)
            .put("params", JSONObject())
        sse?.let { it.exchange(body); return }
        val httpRequest = Request.Builder()
            .url(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json, text/event-stream")
            .header(HEADER_PROTOCOL_VERSION, protocolVersion)
            .header(HEADER_METHOD, method)
            .apply { sessionId?.let { header(HEADER_SESSION_ID, it) } }
            .applyAuthorization()
            .build()
        execute(httpRequest, expectsBody = false, expectedId = null)
    }

    private fun execute(
        request: Request,
        expectsBody: Boolean,
        expectedId: Long?,
    ): WireResponse {
        val call = AgentHttpClient.client.newCall(request)
        synchronized(lifecycleLock) {
            check(!closed) { AppStrings.get(R.string.mcp_err_client_closed, "MCP 客户端已关闭") }
            check(activeCall == null) { AppStrings.get(R.string.mcp_err_client_busy, "MCP 客户端正在执行其他请求") }
            activeCall = call
        }
        try {
            call.execute().use { response ->
                val sessionId = response.header(HEADER_SESSION_ID)
                if (response.isSuccessful && !expectsBody) return WireResponse(null, sessionId)
                val json = if (response.isSuccessful) {
                    response.readWireJson(expectedId)
                } else {
                    runCatching { response.readWireJson(expectedId) }.getOrNull()
                }
                if (!response.isSuccessful) {
                    val error = json?.optJSONObject("error")
                    throw McpHttpStatusException(
                        code = response.code,
                        safeMessage = error?.optString("message")?.take(MAX_ERROR_CHARS)?.takeIf { it.isNotBlank() }
                            ?: response.safeErrorSummary(),
                        jsonRpcCode = error?.optInt("code"),
                        retryAfterMs = parseRetryAfterMs(response.header("Retry-After")),
                        jsonRpcMessage = error?.optString("message"),
                    )
                }
                if (json == null) throw McpResponseException(AppStrings.get(R.string.mcp_err_body_empty, "MCP 响应正文为空"))
                if (expectedId != null && json.opt("id")?.toString() != expectedId.toString()) {
                    throw McpResponseException(AppStrings.get(R.string.mcp_err_id_mismatch, "MCP 响应 id 不匹配"))
                }
                json.optJSONObject("error")?.let { error ->
                    throw McpJsonRpcException(
                        code = error.optInt("code"),
                        safeMessage = error.optString("message").take(MAX_ERROR_CHARS),
                    )
                }
                return WireResponse(json, sessionId)
            }
        } finally {
            synchronized(lifecycleLock) {
                if (activeCall === call) activeCall = null
            }
        }
    }

    private fun releaseLegacySession(sessionId: String, protocolVersion: String) {
        val request = Request.Builder()
            .url(endpoint)
            .delete()
            .header(HEADER_PROTOCOL_VERSION, protocolVersion)
            .header(HEADER_SESSION_ID, sessionId)
            .applyAuthorization()
            .build()
        AgentHttpClient.client.newCall(request).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                }
            }
        )
    }

    private fun Request.Builder.applyAuthorization(): Request.Builder = apply {
        bearerToken?.trim()?.takeIf { it.isNotBlank() }?.let { token ->
            header("Authorization", "Bearer $token")
        }
    }

    private fun unwrapResult(response: JSONObject): JSONObject =
        response.optJSONObject("result") ?: error(AppStrings.get(R.string.mcp_err_missing_result, "MCP 响应缺少 result"))

    private fun Response.readWireJson(expectedId: Long?): JSONObject? =
        if (header("Content-Type").orEmpty().contains("text/event-stream", ignoreCase = true)) {
            readSseJson(expectedId)
        } else {
            readBoundedBody().takeIf(String::isNotBlank)?.let(::JSONObject)
        }

    private fun Response.readBoundedBody(): String {
        val bytes = body.source().use { source ->
            val buffer = Buffer()
            while (buffer.size <= MAX_RESPONSE_BYTES) {
                val read = source.read(
                    buffer,
                    minOf(8_192L, MAX_RESPONSE_BYTES + 1L - buffer.size),
                )
                if (read == -1L) break
            }
            buffer.readByteArray()
        }
        require(bytes.size <= MAX_RESPONSE_BYTES) {
            AppStrings.get(R.string.mcp_err_response_too_large, "MCP 响应超过大小限制")
        }
        return bytes.toString(Charsets.UTF_8)
    }

    private fun Response.safeErrorSummary(): String =
        message.take(MAX_ERROR_CHARS).ifBlank { "HTTP $code" }

    private fun Response.readSseJson(expectedId: Long?): JSONObject? {
        val source = body.source()
        val dataLines = mutableListOf<String>()
        var totalBytes = 0L

        fun consumeEvent(): JSONObject? {
            if (dataLines.isEmpty()) return null
            val json = runCatching { JSONObject(dataLines.joinToString("\n")) }.getOrNull()
            dataLines.clear()
            return json?.takeIf { candidate ->
                expectedId == null || candidate.opt("id")?.toString() == expectedId.toString()
            }
        }

        while (true) {
            val line = source.readBoundedSseLine(MAX_RESPONSE_BYTES - totalBytes) ?: break
            totalBytes += line.toByteArray().size + 1L
            require(totalBytes <= MAX_RESPONSE_BYTES) {
                AppStrings.get(R.string.mcp_err_response_too_large, "MCP 响应超过大小限制")
            }
            when {
                line.isEmpty() -> consumeEvent()?.let { return it }
                line.startsWith(":") -> Unit
                line.startsWith("data:") -> dataLines += line.removePrefix("data:").removePrefix(" ")
            }
        }
        return consumeEvent()
    }

    private fun okio.BufferedSource.readBoundedSseLine(remainingBytes: Long): String? {
        require(remainingBytes > 0L) {
            AppStrings.get(R.string.mcp_err_response_too_large, "MCP 响应超过大小限制")
        }
        val newline = indexOf('\n'.code.toByte(), 0L, remainingBytes + 1L)
        if (newline >= 0L) {
            val line = readUtf8(newline)
            skip(1L)
            return line.removeSuffix("\r")
        }
        if (request(remainingBytes + 1L)) {
            throw McpResponseException(AppStrings.get(R.string.mcp_err_response_too_large, "MCP 响应超过大小限制"))
        }
        if (exhausted()) return null
        val tail = readUtf8().removeSuffix("\r")
        return tail.ifEmpty { null }
    }

    private fun JSONObject.nullableLong(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    internal companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val CLIENT_VERSION = "1"
        const val HEADER_PROTOCOL_VERSION = "MCP-Protocol-Version"
        const val HEADER_METHOD = "Mcp-Method"
        const val HEADER_NAME = "Mcp-Name"
        const val HEADER_SESSION_ID = "Mcp-Session-Id"
        const val MAX_RESPONSE_BYTES = 1_048_576L
        const val MAX_ERROR_CHARS = 200
        const val MAX_TITLE_CHARS = 160
        const val MAX_DESCRIPTION_CHARS = 2_000
        const val MAX_DISCOVERED_TOOLS = 2_048
        const val MAX_LIST_PAGES = 64
        const val MAX_CATALOG_CHARS = 2_000_000
        val SUPPORTED_LEGACY_PROTOCOL_VERSIONS = setOf(
            "2024-11-05",
            "2025-03-26",
            "2025-06-18",
            McpProtocolMode.LEGACY,
        )
        val MODERN_JSON_RPC_ERRORS = setOf(-32601, -32020, -32021, -32022)

        /** 只有这些请求在暂时性失败时自动重试；tools/call 可能已经产生副作用，绝不自动重发。 */
        val IDEMPOTENT_METHODS = setOf("initialize", "tools/list")
        const val MAX_TRANSIENT_RETRIES = 3
        const val BASE_RETRY_DELAY_MS = 1_000L
        const val MAX_RETRY_AFTER_MS = 60_000L

        /** 第 [attempt] 次重试前的等待：1 s、2 s、4 s；服务端给出 Retry-After 时按它等待，最多 60 s。 */
        fun retryDelayMs(failure: IOException, attempt: Int): Long {
            val retryAfter = (failure as? McpHttpStatusException)?.retryAfterMs
            if (retryAfter != null) return retryAfter.coerceIn(0L, MAX_RETRY_AFTER_MS)
            return BASE_RETRY_DELAY_MS shl (attempt - 1).coerceIn(0, 5)
        }

        /** Retry-After 可以是秒数或 HTTP 日期；无法解析时返回 null。 */
        fun parseRetryAfterMs(value: String?, nowMs: Long = System.currentTimeMillis()): Long? {
            val trimmed = value?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            trimmed.toLongOrNull()?.let { seconds -> return (seconds.coerceAtLeast(0L)) * 1_000L }
            val date = runCatching {
                SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(trimmed)
            }.getOrNull() ?: return null
            return (date.time - nowMs).coerceAtLeast(0L)
        }

        /** 供 stdio 传输复用的工具定义解析。 */
        fun parseToolDefinition(source: JSONObject): McpToolDefinition {
            val name = source.optString("name").trim()
            val schema = source.optJSONObject("inputSchema")
            val annotations = source.optJSONObject("annotations")
            fun JSONObject.optionalBoolean(key: String): Boolean? = if (has(key) && !isNull(key)) optBoolean(key) else null
            return McpToolDefinition(
                name = name,
                title = source.optString("title").ifBlank {
                    annotations?.optString("title").orEmpty()
                }.take(MAX_TITLE_CHARS),
                description = source.optString("description").take(MAX_DESCRIPTION_CHARS),
                inputSchemaJson = (schema ?: JSONObject()).toString(),
                readOnlyHint = annotations?.optionalBoolean("readOnlyHint"),
                destructiveHint = annotations?.optionalBoolean("destructiveHint"),
                idempotentHint = annotations?.optionalBoolean("idempotentHint"),
                openWorldHint = annotations?.optionalBoolean("openWorldHint"),
            )
        }

        fun estimatedToolChars(tool: McpToolDefinition): Int =
            tool.name.length + tool.title.length + tool.description.length + tool.inputSchemaJson.length + 128
    }
}

/** HTTP 状态失败。消息按状态类别写成本地说明，不显示状态码；[code] 只用于分类与重试判断。 */
internal class McpHttpStatusException(
    val code: Int,
    safeMessage: String,
    val jsonRpcCode: Int? = null,
    val retryAfterMs: Long? = null,
    val jsonRpcMessage: String? = null,
) : IOException(McpFailureText.httpStatus(code, safeMessage.take(200)))

/** JSON-RPC 错误。消息只带服务端的说明文字；[code] 只用于协议判断。 */
internal class McpJsonRpcException(
    val code: Int,
    safeMessage: String,
) : IOException(McpFailureText.jsonRpc(safeMessage.take(200))) {
    val serverMessage: String = safeMessage.take(200)
}

/** 响应内容不合协议（为空、id 不匹配、超过大小限制）；不属于暂时性失败，不重试。 */
internal class McpResponseException(message: String) : IOException(message)

private class McpProtocolCompatibilityException(cause: Throwable) : IOException(cause.message, cause)

internal fun validateMcpEndpoint(raw: String): okhttp3.HttpUrl {
    return raw.trim().toHttpUrlOrNull() ?: error(AppStrings.get(R.string.mcp_err_invalid_url, "MCP 地址无效"))
}
