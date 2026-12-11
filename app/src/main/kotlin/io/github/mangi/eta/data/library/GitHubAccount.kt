package io.github.mangi.eta.data.library

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.annotation.StringRes
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.delay
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * GitHub 账号凭据：访问令牌只以 Android Keystore 密文保存在 App 私有偏好里，登录名明文缓存用于展示。
 * 令牌只用于社区库的投稿、跟踪与审核，权限范围是 public_repo。
 */
internal class GitHubCredentialStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun token(): String? = decrypt()?.takeIf { it.isNotBlank() }

    @Synchronized
    fun login(): String? = preferences.getString(KEY_LOGIN, null)?.takeIf { it.isNotBlank() }

    @Synchronized
    fun save(token: String, login: String): Boolean {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        return preferences.edit()
            .putString(KEY_TOKEN, Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP))
            .putString(KEY_LOGIN, login)
            .commit()
    }

    @Synchronized
    fun clear(): Boolean = preferences.edit().remove(KEY_TOKEN).remove(KEY_LOGIN).commit()

    private fun decrypt(): String? {
        val encoded = preferences.getString(KEY_TOKEN, null) ?: return null
        return runCatching {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            require(payload.size > GCM_IV_BYTES)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, payload, 0, GCM_IV_BYTES))
            cipher.doFinal(payload, GCM_IV_BYTES, payload.size - GCM_IV_BYTES).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER).run {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
            generateKey()
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "maple_github_account"
        const val KEY_TOKEN = "token"
        const val KEY_LOGIN = "login"
        const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        const val KEY_ALIAS = "maple_github_credentials_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}

/** 设备授权的验证码：用户在 GitHub 网页上输入 [userCode] 完成授权。 */
internal data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtMs: Long,
    val intervalSeconds: Int,
)

/**
 * GitHub OAuth 设备授权（Device Flow）。Client ID 在构建时通过 MAPLE_GITHUB_CLIENT_ID 注入；
 * 为空时 [configured] 为 false，界面显示未配置，不发起请求。
 */
internal class GitHubDeviceAuth(private val http: GitHubHttp) {
    val clientId: String = BuildConfig.GITHUB_CLIENT_ID.trim()
    val configured: Boolean get() = clientId.isNotEmpty()

    suspend fun start(): GitHubDeviceCode {
        val json = http.loginForm(
            "${GitHubHttp.LOGIN_BASE}/device/code",
            mapOf("client_id" to clientId, "scope" to SCOPE),
        )
        json.errorOrNull()?.let { throw GitHubException(0, it) }
        val deviceCode = json.string("device_code")
        val userCode = json.string("user_code")
        val uri = json.string("verification_uri")
        if (deviceCode.isEmpty() || userCode.isEmpty() || !uri.startsWith("https://github.com/")) {
            throw GitHubException(0, text(R.string.maple_library_err_device_response, "GitHub 返回的授权信息不完整"))
        }
        val expiresIn = json["expires_in"]?.jsonPrimitive?.intOrNull ?: 900
        val interval = json["interval"]?.jsonPrimitive?.intOrNull ?: 5
        return GitHubDeviceCode(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = uri,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
            intervalSeconds = interval.coerceIn(1, 60),
        )
    }

    /** 轮询到用户完成授权，返回访问令牌；用户拒绝、验证码过期时抛出 [GitHubException]。 */
    suspend fun awaitToken(code: GitHubDeviceCode): String {
        var interval = code.intervalSeconds
        while (true) {
            delay(interval * 1000L)
            if (System.currentTimeMillis() > code.expiresAtMs) {
                throw GitHubException(0, text(R.string.maple_library_err_device_expired, "验证码已过期，请重新连接"))
            }
            val json = http.loginForm(
                "${GitHubHttp.LOGIN_BASE}/oauth/access_token",
                mapOf(
                    "client_id" to clientId,
                    "device_code" to code.deviceCode,
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                ),
            )
            val token = json.string("access_token")
            if (token.isNotEmpty()) return token
            when (json.string("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval = (json["interval"]?.jsonPrimitive?.intOrNull ?: (interval + 5)).coerceIn(1, 60)
                "expired_token" -> throw GitHubException(0, text(R.string.maple_library_err_device_expired, "验证码已过期，请重新连接"))
                "access_denied" -> throw GitHubException(0, text(R.string.maple_library_err_device_denied, "已在 GitHub 上取消授权"))
                else -> throw GitHubException(0, json.errorOrNull() ?: text(R.string.maple_library_err_device_response, "GitHub 返回的授权信息不完整"))
            }
        }
    }

    private fun kotlinx.serialization.json.JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun kotlinx.serialization.json.JsonObject.errorOrNull(): String? {
        val error = string("error").ifEmpty { return null }
        val description = string("error_description")
        return when (error) {
            "device_flow_disabled" -> text(R.string.maple_library_err_device_disabled, "GitHub 应用没有开启设备授权（Device Flow）")
            "incorrect_client_credentials" -> text(R.string.maple_library_err_device_client, "GitHub 应用的 Client ID 无效")
            else -> text(R.string.maple_library_err_device_other, "GitHub 授权失败：%1\$s", description.ifEmpty { error })
        }
    }

    private companion object {
        const val SCOPE = "public_repo"
    }
}

/** 已授权令牌对应的登录名。 */
internal suspend fun GitHubHttp.currentLogin(token: String): String {
    val json = apiJson("GET", "/user", token)?.jsonObject
    return json?.get("login")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        ?: throw GitHubException(0, AppStrings.get(R.string.maple_library_err_device_response, "GitHub 返回的授权信息不完整"))
}

private fun text(@StringRes resId: Int, fallback: String, vararg args: Any): String = AppStrings.get(resId, fallback, *args)
