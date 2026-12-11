package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.data.model.McpDiscoveryTruncation
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

/**
 * stdio 传输的客户端：连接由 [McpStdioProcessPool] 持有，本对象关闭时进程不随之结束（空闲后由进程池停止）。
 * 工具发现是幂等的，进程中途退出时等进程池重启后重试；tools/call 不自动重发。
 */
internal class McpStdioClient(
    private val server: McpServerSetting,
) : McpClient {
    override fun discoverTools(): McpHttpClient.Discovery {
        var attempt = 0
        while (true) {
            try {
                val discovery = McpStdioProcessPool.use(server) { lease ->
                    val listed = listTools(lease)
                    McpHttpClient.Discovery(
                        protocolVersion = lease.protocolVersion,
                        tools = listed.first,
                        cacheTtlMs = null,
                        truncation = listed.second,
                    )
                }
                McpConnectionStatusStore.markConnected(server.id, discovery.tools.size)
                return discovery
            } catch (failure: IOException) {
                // 进程在请求途中退出：进程池会按退避重启，这里最多再试两次。启动本身失败、协议错误不再重试。
                val restarting = failure is McpStdioException && McpStdioProcessPool.isRunningOrRestarting(server.id)
                if (restarting && attempt < DISCOVERY_RETRIES) {
                    attempt += 1
                    Thread.sleep(McpHttpClient.BASE_RETRY_DELAY_MS shl (attempt - 1))
                    continue
                }
                // 进程池正在重启时保留“重试中”的状态；其余情况如实记为失败。
                if (McpConnectionStatusStore.get(server.id) !is McpConnectionStatus.Retrying) {
                    McpConnectionStatusStore.update(
                        server.id,
                        McpConnectionStatus.Failed(
                            McpFailureText.describe(failure),
                            (failure as? McpStdioException)?.stderrTail.orEmpty(),
                        ),
                    )
                }
                throw failure
            }
        }
    }

    override fun callTool(tool: McpToolDefinition, arguments: JSONObject): JSONObject =
        McpStdioProcessPool.use(server) { lease ->
            lease.connection.request(
                method = "tools/call",
                params = JSONObject().put("name", tool.name).put("arguments", arguments),
                timeoutMs = CALL_TIMEOUT_MS,
            )
        }.also { McpConnectionStatusStore.markConnected(server.id) }

    override fun close() = Unit

    private fun listTools(lease: McpStdioProcessPool.Lease): Pair<List<McpToolDefinition>, McpDiscoveryTruncation?> {
        val tools = mutableListOf<McpToolDefinition>()
        val seenCursors = hashSetOf<String>()
        var cursor: String? = null
        var catalogChars = 0
        repeat(McpHttpClient.MAX_LIST_PAGES) {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val result = lease.connection.request("tools/list", params, LIST_TIMEOUT_MS)
            val page = result.optJSONArray("tools") ?: JSONArray()
            for (index in 0 until page.length()) {
                val rawTool = page.optJSONObject(index) ?: continue
                if (tools.size >= McpHttpClient.MAX_DISCOVERED_TOOLS) return tools to McpDiscoveryTruncation.TOOL_LIMIT
                val parsed = McpHttpClient.parseToolDefinition(rawTool)
                if (parsed.name.isBlank()) continue
                val estimated = McpHttpClient.estimatedToolChars(parsed)
                if (tools.isNotEmpty() && catalogChars + estimated > McpHttpClient.MAX_CATALOG_CHARS) {
                    return tools to McpDiscoveryTruncation.SIZE_LIMIT
                }
                tools += parsed
                catalogChars += estimated
            }
            val nextCursor = if (result.has("nextCursor") && !result.isNull("nextCursor")) {
                result.optString("nextCursor")
            } else {
                null
            } ?: return tools to null
            if (!seenCursors.add(nextCursor)) return tools to McpDiscoveryTruncation.CURSOR_LOOP
            cursor = nextCursor
        }
        return tools to McpDiscoveryTruncation.PAGE_LIMIT
    }

    private companion object {
        const val DISCOVERY_RETRIES = 2
        const val LIST_TIMEOUT_MS = 60_000L
        const val CALL_TIMEOUT_MS = 300_000L
    }
}
