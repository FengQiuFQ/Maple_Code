package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpToolDefinition
import org.json.JSONObject

/** 一个 MCP 服务器的客户端，与传输方式无关。 */
internal interface McpClient : AutoCloseable {
    fun discoverTools(): McpHttpClient.Discovery

    /** 返回 tools/call 的 result 对象。 */
    fun callTool(tool: McpToolDefinition, arguments: JSONObject): JSONObject
}

/** 按服务器配置的传输方式打开客户端：http 走 Streamable HTTP，stdio 在 Linux 环境里启动本地进程。 */
internal fun openMcpClient(server: McpServerSetting, bearerToken: String?): McpClient =
    if (server.isStdio) McpStdioClient(server) else McpHttpClient(server, bearerToken)
