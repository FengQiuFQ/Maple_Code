package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 一个 MCP 服务器在本次应用运行期间的连接状态；界面只展示这里记录的真实结果。 */
internal sealed interface McpConnectionStatus {
    /** 本次运行还没有连接过。 */
    data object Idle : McpConnectionStatus

    data object Connecting : McpConnectionStatus

    /** 第 [attempt] 次重试（共 [maxAttempts] 次）之前的等待；[reason] 是上一次失败的原因。 */
    data class Retrying(val attempt: Int, val maxAttempts: Int, val reason: String) : McpConnectionStatus

    /** 最近一次请求成功；stdio 表示进程在运行。[toolCount] 为最近一次发现的工具数。 */
    data class Connected(val toolCount: Int? = null) : McpConnectionStatus

    /** stdio 进程已停止（空闲超时或手动停止），下次使用时自动启动。 */
    data class Stopped(val idle: Boolean) : McpConnectionStatus

    /** [stderrTail] 是 stdio 进程退出前最后几行标准错误输出。 */
    data class Failed(val reason: String, val stderrTail: List<String> = emptyList()) : McpConnectionStatus
}

internal object McpConnectionStatusStore {
    private val _statuses = MutableStateFlow<Map<String, McpConnectionStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, McpConnectionStatus>> = _statuses.asStateFlow()

    fun get(serverId: String): McpConnectionStatus = _statuses.value[serverId] ?: McpConnectionStatus.Idle

    fun update(serverId: String, status: McpConnectionStatus) {
        _statuses.update { it + (serverId to status) }
    }

    /** 成功时保留已知的工具数，避免调用工具后把“发现了 N 个工具”抹掉。 */
    fun markConnected(serverId: String, toolCount: Int? = null) {
        _statuses.update { current ->
            val known = toolCount ?: (current[serverId] as? McpConnectionStatus.Connected)?.toolCount
            current + (serverId to McpConnectionStatus.Connected(known))
        }
    }

    fun clear(serverId: String) {
        _statuses.update { it - serverId }
    }
}

/** stdio 进程与本地连接层的失败；消息已经是本地化的用户可读原因。 */
internal class McpStdioException(message: String, val stderrTail: List<String> = emptyList()) : IOException(message)

/** 会话在一次不可重放的调用中过期；调用没有被自动重发。 */
internal class McpSessionExpiredException : IOException(
    AppStrings.get(
        R.string.maple_mcp_reason_session_expired,
        "The server ended the session during this call. The call was not sent again; run it again to reconnect.",
    ),
)

/**
 * 把各种失败转换成用户可读的原因：HTTP 状态与 JSON-RPC 错误码只用于分类，不直接显示；
 * 服务端自己给出的错误说明原样保留。
 */
internal object McpFailureText {
    fun describe(failure: Throwable): String = when (failure) {
        is McpHttpStatusException -> failure.message.orEmpty()
        is McpJsonRpcException -> failure.message.orEmpty()
        is McpStdioException -> failure.message.orEmpty()
        is McpSessionExpiredException -> failure.message.orEmpty()
        is SocketTimeoutException -> AppStrings.get(R.string.maple_mcp_reason_timeout, "The server did not respond in time.")
        is UnknownHostException -> AppStrings.get(R.string.maple_mcp_reason_unknown_host, "The server address could not be resolved.")
        is ConnectException -> AppStrings.get(R.string.maple_mcp_reason_connect, "Could not connect to the server.")
        is SSLException -> AppStrings.get(R.string.maple_mcp_reason_tls, "The secure connection to the server failed.")
        is IOException -> failure.message?.takeIf { it.isNotBlank() }
            ?: AppStrings.get(R.string.maple_mcp_reason_network, "The connection to the server was interrupted.")
        else -> failure.message?.takeIf { it.isNotBlank() }
            ?: AppStrings.get(R.string.maple_mcp_reason_generic, "The connection failed.")
    }

    /** HTTP 状态按类别写成本地说明；服务端给的简短说明（若有）接在后面。 */
    fun httpStatus(code: Int, serverMessage: String): String {
        val base = when {
            code == 401 || code == 403 -> AppStrings.get(
                R.string.maple_mcp_reason_unauthorized,
                "The server rejected the credentials. Update the token and try again.",
            )
            code == 404 -> AppStrings.get(R.string.maple_mcp_reason_not_found, "The server has no MCP service at this address.")
            code == 408 -> AppStrings.get(R.string.maple_mcp_reason_timeout, "The server did not respond in time.")
            code == 413 -> AppStrings.get(R.string.maple_mcp_reason_too_large, "The request was too large for the server.")
            code == 429 -> AppStrings.get(R.string.maple_mcp_reason_rate_limited, "The server is limiting requests right now.")
            code >= 500 -> AppStrings.get(R.string.maple_mcp_reason_unavailable, "The server is temporarily unavailable.")
            else -> AppStrings.get(R.string.maple_mcp_reason_rejected, "The server rejected the request.")
        }
        val detail = serverMessage.trim().takeIf { it.isNotBlank() && !it.startsWith("HTTP ") && !it.all(Char::isDigit) }
        return if (detail == null) base else "$base ($detail)"
    }

    fun jsonRpc(serverMessage: String): String {
        val detail = serverMessage.trim()
        return if (detail.isBlank()) {
            AppStrings.get(R.string.maple_mcp_reason_server_error, "The server returned an error.")
        } else {
            AppStrings.get(R.string.maple_mcp_reason_server_error_detail, "The server returned an error: %1\$s", detail)
        }
    }
}
