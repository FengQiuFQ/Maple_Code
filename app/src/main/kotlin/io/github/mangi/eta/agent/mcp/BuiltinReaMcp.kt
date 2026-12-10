package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.data.model.McpAuthorizationType
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpStdioConfig
import io.github.mangi.eta.data.model.McpTransport
import org.json.JSONObject

/** 安装器和进程池共用的内置服务器身份；普通 stdio 配置仍使用当前所选 Linux 环境。 */
internal object BuiltinReaMcp {
    const val SERVER_ID = "maple-builtin-rea"
    const val ROOT = "/opt/maple-code/rea"
    const val CATALOG_ASSET = "rea/mcp-catalog.json"
    private const val VIRTUAL_COMMAND = "builtin://rea"
    private const val DISTRIBUTION_ENV = "MAPLE_REA_DISTRIBUTION"
    private const val BACKEND_ENV = "MAPLE_REA_BACKEND"

    /** 只读取随包目录，未选择或探测 Linux 环境，命令标记也不会直接交给进程池。 */
    fun virtualSetting(name: String, catalog: String): McpServerSetting {
        val definitions = JSONObject(catalog).getJSONArray("tools")
        val tools = (0 until definitions.length()).map { index ->
            McpHttpClient.parseToolDefinition(definitions.getJSONObject(index))
        }
        require(tools.isNotEmpty() && tools.map { it.name }.toSet().size == tools.size)
        return McpServerSetting(
            id = SERVER_ID,
            name = name,
            url = "",
            authorizationType = McpAuthorizationType.NONE,
            tools = tools,
            enabledToolNames = tools.mapTo(linkedSetOf()) { it.name },
            transport = McpTransport.STDIO,
            stdio = McpStdioConfig(command = VIRTUAL_COMMAND, workingDirectory = "/workspace"),
        )
    }

    fun isVirtual(server: McpServerSetting): Boolean =
        server.id == SERVER_ID && server.stdio?.command == VIRTUAL_COMMAND

    /** 只接入已准备好的启动参数，本次运行冻结的工具与权限保持原值。 */
    fun withPreparedLaunch(frozen: McpServerSetting, prepared: McpServerSetting): McpServerSetting {
        require(frozen.id == SERVER_ID && prepared.id == SERVER_ID && !isVirtual(prepared))
        require(prepared.isStdio && prepared.stdio != null)
        return frozen.copy(
            transport = prepared.transport,
            stdio = prepared.stdio,
            lastProtocolVersion = prepared.lastProtocolVersion,
            lastRefreshedAt = prepared.lastRefreshedAt,
            toolsExpireAt = prepared.toolsExpireAt,
        )
    }

    fun setting(name: String, distribution: LinuxDistribution, backend: LinuxExecutionBackend): McpServerSetting = McpServerSetting(
        id = SERVER_ID,
        name = name,
        url = "",
        authorizationType = McpAuthorizationType.NONE,
        transport = McpTransport.STDIO,
        stdio = McpStdioConfig(
            command = "$ROOT/bin/rea",
            args = listOf("mcp"),
            env = mapOf(DISTRIBUTION_ENV to distribution.wireName, BACKEND_ENV to backend.wireName),
            workingDirectory = "/workspace",
        ),
    )

    fun distribution(server: McpServerSetting): LinuxDistribution? =
        if (server.id != SERVER_ID) null else LinuxDistribution.entries.firstOrNull {
            it.wireName == server.stdio?.env?.get(DISTRIBUTION_ENV)
        }

    fun backend(server: McpServerSetting): LinuxExecutionBackend? =
        if (server.id != SERVER_ID) null else LinuxExecutionBackend.entries.firstOrNull {
            it.wireName == server.stdio?.env?.get(BACKEND_ENV)
        }

    /** 升级只更新托管配置与目录，保留用户启停、工具权限和排序。 */
    fun merge(previous: McpServerSetting?, installed: McpServerSetting): McpServerSetting =
        installed.copy(
            enabled = previous?.enabled ?: true,
            enabledToolNames = if (previous == null) {
                installed.tools.mapTo(linkedSetOf()) { it.name }
            } else {
                previous.enabledToolNames.intersect(installed.tools.mapTo(hashSetOf()) { it.name })
            },
            createdAt = previous?.createdAt ?: installed.createdAt,
            sortOrder = previous?.sortOrder ?: installed.sortOrder,
        )
}
