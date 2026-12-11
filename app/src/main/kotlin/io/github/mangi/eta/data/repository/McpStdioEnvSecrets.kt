package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.McpServerSetting

/** stdio 服务器环境变量的密文存取，按服务器 ID 分槽。 */
internal interface McpStdioEnvVault {
    fun read(serverId: String): Map<String, String>?
    fun write(serverId: String, env: Map<String, String>)
    fun clear(serverId: String)
}

/**
 * stdio MCP 服务器的环境变量（常含 API Key）只保存在 [McpStdioEnvVault]（Keystore 密文）里，
 * Room 行中的 stdio 配置不带 env。旧版本写进 Room 的明文 env 在第一次读取时转入密文，并由调用方回写去掉明文。
 */
internal object McpStdioEnvSecrets {
    /** 读取结果；[migrated] 为 true 表示这行仍带明文 env，调用方应以 [stripped] 回写。 */
    data class Loaded(val server: McpServerSetting, val migrated: Boolean)

    /** 服务器当前应保存的环境变量；非 stdio 时为空。 */
    fun envOf(server: McpServerSetting): Map<String, String> =
        if (server.isStdio) server.stdio?.env.orEmpty() else emptyMap()

    /** 写入 Room 前去掉 env。 */
    fun stripped(server: McpServerSetting): McpServerSetting {
        val config = server.stdio ?: return server
        return if (config.env.isEmpty()) server else server.copy(stdio = config.copy(env = emptyMap()))
    }

    /** 把 [server] 的环境变量写入密文；没有环境变量时清除旧值。 */
    fun persist(server: McpServerSetting, vault: McpStdioEnvVault) {
        val env = envOf(server)
        if (env.isEmpty()) vault.clear(server.id) else vault.write(server.id, env)
    }

    /** 为从 Room 读出的配置补回 env；行内仍有明文 env 时先转入密文。 */
    fun load(stored: McpServerSetting, vault: McpStdioEnvVault): Loaded {
        val config = stored.stdio ?: return Loaded(stored, migrated = false)
        if (config.env.isNotEmpty()) {
            vault.write(stored.id, config.env)
            return Loaded(stored, migrated = true)
        }
        val env = vault.read(stored.id).orEmpty()
        val restored = if (env.isEmpty()) stored else stored.copy(stdio = config.copy(env = env))
        return Loaded(restored, migrated = false)
    }
}
