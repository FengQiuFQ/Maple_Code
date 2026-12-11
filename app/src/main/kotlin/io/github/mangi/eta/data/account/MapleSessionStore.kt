package io.github.mangi.eta.data.account

import android.content.Context
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.repository.McpSecretStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 本机保存的 Maple_AI 会话。只保存维持登录所需的内容：会话凭据、Cookie、所选分组，
 * 以及离线时用于立即展示的账户快照；不保存密码，也不保存推理密钥（推理密钥只在模型服务商里）。
 *
 * 存储格式与界面类型分开定义，界面类型调整不会让已保存的会话失效。
 */
@Serializable
internal data class MapleStoredSession(
    val userId: Long,
    val accessToken: String = "",
    val accessExpiresAt: Long = 0L,
    val sessionId: String = "",
    /** Set-Cookie 格式的账户站点 Cookie。 */
    val cookies: List<String> = emptyList(),
    val selectedGroup: String = "",
    val user: StoredUser,
    val groups: List<StoredGroup> = emptyList(),
    val status: StoredStatus? = null,
    val connection: StoredConnection? = null,
    /** 刚登录、用户还没选择想用的模型与分组：这期间不创建推理密钥，启动时也不自动接入。 */
    val awaitingChoice: Boolean = false,
) {
    fun credentials(): MapleCredentials = MapleCredentials(userId, accessToken, sessionId, accessExpiresAt)

    fun withCredentials(credentials: MapleCredentials): MapleStoredSession = copy(
        userId = credentials.userId,
        accessToken = credentials.accessToken,
        sessionId = credentials.sessionId,
        accessExpiresAt = credentials.accessExpiresAt,
    )

    override fun toString(): String = "MapleStoredSession(redacted)"

    @Serializable
    data class StoredUser(
        val id: Long,
        val username: String = "",
        val displayName: String = "",
        val email: String = "",
        val group: String = "",
        val quota: Long = 0L,
        val usedQuota: Long = 0L,
        val requestCount: Long = 0L,
    ) {
        fun toModel() = MapleAccountUser(id, username, displayName, email, group, quota, usedQuota, requestCount)

        companion object {
            fun of(user: MapleAccountUser) = StoredUser(
                user.id, user.username, user.displayName, user.email, user.group,
                user.quota, user.usedQuota, user.requestCount,
            )
        }
    }

    @Serializable
    data class StoredGroup(
        val name: String,
        val description: String = "",
        val ratio: Double = 1.0,
        val automatic: Boolean = false,
        val label: String = "",
        val platform: String = "",
    ) {
        fun toModel() = MapleAccountGroup(name, description, ratio, automatic, label, platform)

        companion object {
            fun of(group: MapleAccountGroup) = StoredGroup(group.name, group.description, group.ratio, group.automatic, group.label, group.platform)
        }
    }

    @Serializable
    data class StoredStatus(
        val quotaPerUnit: Double,
        val displayInCurrency: Boolean,
        val currencySymbol: String,
        val exchangeRate: Double,
        val passwordLoginEnabled: Boolean,
        val registerEnabled: Boolean,
        val emailVerificationRequired: Boolean,
        val checkInEnabled: Boolean,
        val humanVerificationRequired: Boolean,
        val defaultUseAutoGroup: Boolean = false,
        val passwordLoginEncryptionEnabled: Boolean = false,
    ) {
        fun toModel() = MapleServiceStatus(
            systemName = MapleBrand.SERVICE_NAME,
            quotaPerUnit = quotaPerUnit,
            displayInCurrency = displayInCurrency,
            currencySymbol = currencySymbol,
            exchangeRate = exchangeRate,
            passwordLoginEnabled = passwordLoginEnabled,
            registerEnabled = registerEnabled,
            emailVerificationRequired = emailVerificationRequired,
            checkInEnabled = checkInEnabled,
            humanVerificationRequired = humanVerificationRequired,
            defaultUseAutoGroup = defaultUseAutoGroup,
            passwordLoginEncryptionEnabled = passwordLoginEncryptionEnabled,
        )

        companion object {
            fun of(status: MapleServiceStatus) = StoredStatus(
                quotaPerUnit = status.quotaPerUnit,
                displayInCurrency = status.displayInCurrency,
                currencySymbol = status.currencySymbol,
                exchangeRate = status.exchangeRate,
                passwordLoginEnabled = status.passwordLoginEnabled,
                registerEnabled = status.registerEnabled,
                emailVerificationRequired = status.emailVerificationRequired,
                checkInEnabled = status.checkInEnabled,
                humanVerificationRequired = status.humanVerificationRequired,
                defaultUseAutoGroup = status.defaultUseAutoGroup,
                passwordLoginEncryptionEnabled = status.passwordLoginEncryptionEnabled,
            )
        }
    }

    /** 推理接入的展示信息；密钥本身不在这里，只有脱敏值。 */
    @Serializable
    data class StoredConnection(
        val group: String,
        val tokenName: String,
        val maskedKey: String,
        val modelCount: Int,
        val syncedAtMillis: Long,
    ) {
        fun toModel() = MapleModelConnection(MapleBrand.PROVIDER_ID, group, tokenName, maskedKey, modelCount, syncedAtMillis)

        companion object {
            fun of(connection: MapleModelConnection) = StoredConnection(
                connection.group, connection.tokenName, connection.maskedKey, connection.modelCount, connection.syncedAtMillis,
            )
        }
    }
}

internal interface MapleSessionStore {
    fun read(): MapleStoredSession?
    fun write(session: MapleStoredSession)
    fun clear()
}

/**
 * 会话以 Android Keystore AES/GCM 密文保存在应用私有偏好中。
 * 直接复用 [McpSecretStore] 的加解密实现，以独立的槽位名存放，不另写一份密钥管理代码。
 */
internal class KeystoreMapleSessionStore(context: Context) : MapleSessionStore {
    private val secrets = McpSecretStore(context.applicationContext)

    /** 读取失败（密钥不可用、格式变化）一律视为没有会话，用户重新登录即可。 */
    override fun read(): MapleStoredSession? {
        val encoded = secrets.bearerToken(SLOT) ?: return null
        return runCatching { json.decodeFromString<MapleStoredSession>(encoded) }.getOrNull()
    }

    override fun write(session: MapleStoredSession) {
        secrets.setBearerToken(SLOT, json.encodeToString(session))
    }

    override fun clear() {
        secrets.clear(SLOT)
    }

    private companion object {
        /** MCP 服务器 ID 是 UUID，这个固定槽位名不会与之冲突。 */
        const val SLOT = "maple-account-session-v1"
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
