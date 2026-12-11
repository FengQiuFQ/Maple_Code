package io.github.mangi.eta.agent.localserver

import android.content.Context
import android.util.Base64
import java.security.SecureRandom
import kotlinx.coroutines.sync.Mutex

/** 本机对话服务的设置；默认关闭。令牌在第一次开启时生成。 */
internal data class LocalServerConfig(
    val enabled: Boolean,
    val token: String,
    val lanAccess: Boolean,
    val port: Int,
)

internal object LocalServerSettings {
    private const val PREFS = "maple_local_server"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TOKEN = "token"
    private const val KEY_LAN = "lan_access"
    private const val KEY_PORT = "port"
    const val DEFAULT_PORT = 11435
    const val MIN_PORT = 1024
    const val MAX_PORT = 65535

    @Volatile private var cachedConfig: LocalServerConfig? = null
    internal val uiWriteMutex = Mutex()

    fun cachedForUi(): LocalServerConfig? = cachedConfig

    @Synchronized
    fun load(context: Context): LocalServerConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return LocalServerConfig(
            enabled = prefs.getBoolean(KEY_ENABLED, false),
            token = prefs.getString(KEY_TOKEN, null).orEmpty(),
            lanAccess = prefs.getBoolean(KEY_LAN, false),
            port = prefs.getInt(KEY_PORT, DEFAULT_PORT),
        ).also { cachedConfig = it }
    }

    @Synchronized
    fun save(context: Context, config: LocalServerConfig) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putString(KEY_TOKEN, config.token)
            .putBoolean(KEY_LAN, config.lanAccess)
            .putInt(KEY_PORT, config.port)
            .apply()
        cachedConfig = config
    }

    /** 256 位随机令牌。 */
    fun newToken(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return "mc-" + Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
