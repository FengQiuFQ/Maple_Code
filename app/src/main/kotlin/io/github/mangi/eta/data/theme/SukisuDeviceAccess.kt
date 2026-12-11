/*
 * SukiSU 主题站点的匿名设备访问协议（client/access、client/refresh 与 X-Sukisu-Theme-Token），
 * 参考 SukiSU-Nova/SukiSU-Nova（https://github.com/SukiSU-Nova/SukiSU-Nova，GPL-3.0）的
 * ThemeStoreAccessRepository 及其在 MapleSU 中的移植。
 */
package io.github.mangi.eta.data.theme

import android.content.Context
import io.github.mangi.eta.core.MapleBrand
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 设备凭据的持久化；Android 上是私有 SharedPreferences，测试里是内存表。 */
internal interface SukisuCredentialStore {
    fun read(key: String): String?

    fun write(key: String, value: String)

    fun remove(key: String)
}

internal class SharedPreferencesCredentialStore(context: Context) : SukisuCredentialStore {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    override fun read(key: String): String? = preferences.getString(key, null)

    override fun write(key: String, value: String) {
        if (!preferences.edit().putString(key, value).commit()) {
            throw ThemeStoreException(ThemeFailureReason.STORAGE, "Credential commit failed")
        }
    }

    override fun remove(key: String) {
        preferences.edit().remove(key).commit()
    }

    private companion object {
        const val PREFERENCES = "theme_sukisu_access"
    }
}

@Serializable
internal data class SukisuCredential(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val refreshAfter: Long,
    val refreshExpiresAt: Long,
)

/**
 * 每个站点根一份设备凭据。令牌在 refreshAfter 之前直接复用；到期或被拒后刷新，
 * 刷新被拒（401/403）就丢弃凭据重新申请一次，仍被拒则报 ACCESS_DENIED。
 * 轮换用同一把锁串行，避免并发请求各自刷新导致前一个令牌失效。凭据不写日志。
 */
internal class SukisuDeviceAccess(
    private val store: SukisuCredentialStore,
    private val clientName: String = DEFAULT_CLIENT_NAME,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val rotation = Mutex()

    /** 交换函数：执行请求，返回状态码与（有限长度的）响应正文。 */
    fun interface Exchange {
        suspend fun execute(request: Request): Pair<Int, String>
    }

    suspend fun token(base: String, rejectedToken: String? = null, exchange: Exchange): String = rotation.withLock {
        val key = ThemeHash.sha256Hex(base)
        val at = now()
        var saved = store.read(key)?.let { runCatching { ThemeJson.decodeFromString(SukisuCredential.serializer(), it) }.getOrNull() }
        if (saved != null && saved.refreshExpiresAt <= at) saved = null
        if (saved != null && saved.expiresAt > at) {
            val usable = if (rejectedToken != null) {
                // 被拒的令牌如果已被其它请求轮换掉，直接用新的，不再重复轮换。
                saved.accessToken != rejectedToken
            } else {
                saved.refreshAfter > at + 15
            }
            if (usable) return@withLock saved.accessToken
        }
        if (saved != null) {
            val (code, body) = exchange.execute(request(base, REFRESH_PATH, refreshBody(saved.refreshToken)))
            when {
                code in 200..299 -> return@withLock accept(key, body, at)
                code == 401 || code == 403 -> store.remove(key)
                else -> throw ThemeStoreException(ThemeFailureReason.HTTP, "HTTP $code")
            }
        }
        val (code, body) = exchange.execute(request(base, ACCESS_PATH, accessBody()))
        when {
            code in 200..299 -> accept(key, body, at)
            code == 401 || code == 403 -> {
                store.remove(key)
                throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "HTTP $code")
            }
            else -> throw ThemeStoreException(ThemeFailureReason.HTTP, "HTTP $code")
        }
    }

    /** 站点明确拒绝某个刷新后仍无效的令牌时，丢弃凭据，下次重新申请。 */
    suspend fun forget(base: String) = rotation.withLock { store.remove(ThemeHash.sha256Hex(base)) }

    private fun accept(key: String, body: String, at: Long): String {
        val value = runCatching { ThemeJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "Invalid device credential response")
        val accessToken = value.string("accessToken").orEmpty()
        val refreshToken = value.string("refreshToken").orEmpty()
        if (!isPlausibleToken(accessToken) || !isPlausibleToken(refreshToken)) {
            throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "Invalid device credential")
        }
        val expiresAt = value.long("expiresAt") ?: 0L
        val refreshExpiresAt = value.long("refreshExpiresAt") ?: 0L
        val refreshAfter = value.long("refreshAfter") ?: (expiresAt - 120)
        if (expiresAt <= at || refreshExpiresAt < expiresAt || refreshAfter >= expiresAt) {
            throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "Expired device credential")
        }
        val credential = SukisuCredential(accessToken, refreshToken, expiresAt, refreshAfter, refreshExpiresAt)
        store.write(key, ThemeJson.encodeToString(SukisuCredential.serializer(), credential))
        return accessToken
    }

    private fun request(base: String, path: String, body: String): Request = Request.Builder()
        .url(base + path)
        .header("X-Requested-With", "SukiSUThemeAdmin")
        .header("Cache-Control", "no-store")
        .post(body.toRequestBody(JSON_MEDIA_TYPE))
        .build()

    private fun accessBody(): String = JsonObject(mapOf("name" to JsonPrimitive(clientName))).toString()

    private fun refreshBody(refreshToken: String): String =
        JsonObject(mapOf("refreshToken" to JsonPrimitive(refreshToken))).toString()

    companion object {
        const val HEADER = "X-Sukisu-Theme-Token"
        const val ACCESS_PATH = "client/access"
        const val REFRESH_PATH = "client/refresh"
        const val DEFAULT_CLIENT_NAME = "${MapleBrand.APP_NAME} Android"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()

        /** 官方站点为 `sa_` / `sr_` + 64 位十六进制；自定义站点放宽为可安全放进请求头的字符。 */
        fun isPlausibleToken(token: String): Boolean =
            token.length in 16..512 && token.all { it.isLetterOrDigit() && it.code < 128 || it in "-._~+/=" }
    }
}
