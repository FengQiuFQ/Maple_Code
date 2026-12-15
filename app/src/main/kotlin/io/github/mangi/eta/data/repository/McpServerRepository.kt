package io.github.mangi.eta.data.repository

import android.content.Context
import androidx.room.withTransaction
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.mcp.BuiltinReaPreparation
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.toDomain
import io.github.mangi.eta.data.db.toEntity
import io.github.mangi.eta.data.model.McpAuthorizationType
import io.github.mangi.eta.data.model.McpServerSetting
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object McpServerRepository {
    @Volatile
    private lateinit var applicationContext: Context
    private val builtinSeedLock = Mutex()
    @Volatile
    private var builtinSeeded = false

    fun init(context: Context) {
        if (!::applicationContext.isInitialized) {
            applicationContext = context.applicationContext
        }
    }

    fun serversFlow(): Flow<List<McpServerSetting>> = flow {
        ensureBuiltinRea()
        emitAll(dao().serversFlowRows().map { rows ->
            val db = EtaDatabase.get(context())
            val stored = db.withTransaction {
                val serverDao = db.mcpServerDao()
                rows.map { serverDao.restoreServer(it).toDomain() }
            }
            withStdioEnv(stored)
        })
    }.flowOn(Dispatchers.IO)

    suspend fun servers(): List<McpServerSetting> {
        ensureBuiltinRea()
        return withStdioEnv(dao().servers().map { it.toDomain() })
    }

    suspend fun enabledServers(): List<McpServerSetting> = servers().filter(McpServerSetting::enabled)

    /** 输入框只读本地目录；不发现服务器、不读取令牌或 stdio 环境。 */
    internal suspend fun cachedEnabledServers(): List<McpServerSetting> =
        dao().servers().map { it.toDomain() }.filter(McpServerSetting::enabled)

    /** 仅安装验证成功后替换虚拟配置；保留用户开关与工具权限。 */
    suspend fun registerBuiltinRea(installed: McpServerSetting): McpServerSetting {
        require(installed.id == BuiltinReaMcp.SERVER_ID)
        val previous = serverById(installed.id)
        val merged = BuiltinReaMcp.merge(previous, installed)
        return if (previous == null) add(merged, "") else merged.also { update(it) }
    }

    suspend fun serverById(id: String): McpServerSetting? {
        ensureBuiltinRea()
        return dao().serverById(id)?.toDomain()?.let { withStdioEnv(listOf(it)).single() }
    }

    /** 虚拟入口刷新只重读随包目录，不做协议发现，也不启动 Linux 进程。 */
    suspend fun refreshBuiltinCatalog(): McpServerSetting {
        val previous = requireNotNull(serverById(BuiltinReaMcp.SERVER_ID))
        require(BuiltinReaMcp.isVirtual(previous))
        val refreshed = withContext(Dispatchers.IO) { builtinCatalog() }
        return BuiltinReaMcp.merge(previous, refreshed).also { update(it) }
    }

    suspend fun prepareBuiltinRea(frozen: McpServerSetting): McpServerSetting =
        BuiltinReaPreparation.prepare(context(), frozen)

    suspend fun add(server: McpServerSetting, bearerToken: String): McpServerSetting {
        val added = server.copy(
            id = server.id.ifBlank { UUID.randomUUID().toString() },
            sortOrder = (servers().maxOfOrNull { it.sortOrder } ?: -1) + 1,
        )
        val secretStore = secrets()
        updateSecret(secretStore, added, bearerToken)
        try {
            McpStdioEnvSecrets.persist(added, secretStore.stdioEnvVault())
            dao().insert(McpStdioEnvSecrets.stripped(added).toEntity())
        } catch (failure: Throwable) {
            runCatching { secretStore.clear(added.id) }
            runCatching { secretStore.clearStdioEnv(added.id) }
            throw failure
        }
        return added
    }

    suspend fun update(server: McpServerSetting, bearerToken: String? = null) {
        val previous = requireNotNull(serverById(server.id)) {
            AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
        }
        val changesSecret = bearerToken != null ||
            (previous.authorizationType != McpAuthorizationType.NONE &&
                server.authorizationType == McpAuthorizationType.NONE)
        val secretStore = if (changesSecret) secrets() else null
        val previousToken = secretStore?.bearerToken(server.id)
        val updated = if (bearerToken != null) {
            server.copy(lastProtocolVersion = null, toolsExpireAt = null)
        } else {
            server
        }
        if (changesSecret && secretStore != null) {
            updateSecret(secretStore, updated, bearerToken.orEmpty())
        }
        val changesEnv = McpStdioEnvSecrets.envOf(previous) != McpStdioEnvSecrets.envOf(updated)
        val envVault = if (changesEnv) secrets().stdioEnvVault() else null
        try {
            envVault?.let { McpStdioEnvSecrets.persist(updated, it) }
            require(dao().update(McpStdioEnvSecrets.stripped(updated).toEntity()) == 1) {
                AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
            }
        } catch (failure: Throwable) {
            if (changesSecret && secretStore != null) runCatching {
                updateSecret(secretStore, previous, previousToken.orEmpty())
            }
            envVault?.let { vault -> runCatching { McpStdioEnvSecrets.persist(previous, vault) } }
            throw failure
        }
    }

    suspend fun setToolEnabled(serverId: String, toolName: String, enabled: Boolean) {
        val server = requireNotNull(serverById(serverId)) {
            AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
        }
        val names = server.enabledToolNames.toMutableSet()
        if (enabled) names += toolName else names -= toolName
        update(server.copy(enabledToolNames = names))
    }

    suspend fun setAllToolsEnabled(serverId: String, enabled: Boolean) {
        val server = requireNotNull(serverById(serverId)) {
            AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
        }
        val names = if (enabled) server.tools.mapTo(linkedSetOf()) { it.name } else emptySet()
        update(server.copy(enabledToolNames = names))
    }

    suspend fun setAllServersToolsEnabled(enabled: Boolean) {
        servers().forEach { server ->
            val names = if (enabled) server.tools.mapTo(linkedSetOf()) { it.name } else emptySet()
            if (names != server.enabledToolNames) {
                update(server.copy(enabledToolNames = names))
            }
        }
    }

    suspend fun delete(serverId: String) {
        val previous = requireNotNull(serverById(serverId)) {
            AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
        }
        val secretStore = secrets()
        val previousToken = secretStore.bearerToken(serverId)
        secretStore.clear(serverId)
        secretStore.clearStdioEnv(serverId)
        try {
            require(dao().delete(serverId) == 1) {
                AppStrings.get(R.string.repo_err_mcp_server_not_found, "MCP 服务器不存在")
            }
        } catch (failure: Throwable) {
            runCatching { updateSecret(secretStore, previous, previousToken.orEmpty()) }
            runCatching { McpStdioEnvSecrets.persist(previous, secretStore.stdioEnvVault()) }
            throw failure
        }
    }

    fun bearerToken(serverId: String): String? = secrets().bearerToken(serverId)

    /** 一次性增加随包入口；用户之后删除或停用时，读取列表不会将其重新启用。 */
    private suspend fun ensureBuiltinRea() {
        if (builtinSeeded) return
        withContext(Dispatchers.IO) {
            builtinSeedLock.withLock {
                if (builtinSeeded) return@withLock
                val preferences = context().getSharedPreferences("maple_builtin_mcp", Context.MODE_PRIVATE)
                if (!preferences.getBoolean("rea_catalog_seeded", false)) {
                    val db = EtaDatabase.get(context())
                    db.withTransaction {
                        if (db.mcpServerDao().serverById(BuiltinReaMcp.SERVER_ID) == null) {
                            db.mcpServerDao().insert(builtinCatalog().copy(sortOrder = -1).toEntity())
                        }
                    }
                    check(preferences.edit().putBoolean("rea_catalog_seeded", true).commit()) {
                        "REA catalog registration could not be saved"
                    }
                }
                builtinSeeded = true
            }
        }
    }

    private fun builtinCatalog(): McpServerSetting = BuiltinReaMcp.virtualSetting(
        context().getString(R.string.maple_rea_title),
        context().assets.open(BuiltinReaMcp.CATALOG_ASSET).bufferedReader().use { it.readText() },
    )

    private fun updateSecret(
        secretStore: McpSecretStore,
        server: McpServerSetting,
        bearerToken: String,
    ) {
        if (server.authorizationType == McpAuthorizationType.BEARER) {
            secretStore.setBearerToken(server.id, bearerToken)
        } else {
            secretStore.clear(server.id)
        }
    }

    /**
     * 补回 stdio 服务器的环境变量。旧版本留在 Room 里的明文 env 在这里转入密文并回写去掉明文；
     * 回写失败时下次读取会再试，密文里已有的值不受影响。
     */
    private suspend fun withStdioEnv(stored: List<McpServerSetting>): List<McpServerSetting> {
        if (stored.none { it.stdio != null }) return stored
        val vault = secrets().stdioEnvVault()
        return stored.map { server ->
            if (server.stdio == null) return@map server
            val loaded = runCatching { McpStdioEnvSecrets.load(server, vault) }
                .getOrElse { return@map server }
            if (loaded.migrated) {
                runCatching { dao().update(McpStdioEnvSecrets.stripped(server).toEntity()) }
            }
            loaded.server
        }
    }

    private fun dao() = EtaDatabase.get(context()).mcpServerDao()

    private fun secrets() = McpSecretStore(context())

    private fun context(): Context {
        check(::applicationContext.isInitialized) {
            "McpServerRepository.init(context) must be called in Application.onCreate()"
        }
        return applicationContext
    }
}
