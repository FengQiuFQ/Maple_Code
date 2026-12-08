package io.github.mangi.eta.data.model

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/**
 * 一个模型服务商的额外 API Key。主密钥仍保存在 [ProviderSetting.apiKey]，这里只放轮换用的备用密钥。
 * [id] 是密钥的稳定指纹，界面与健康状态都按它对应，不暴露明文。
 */
@Serializable
data class ProviderKeyEntry(
    val id: String,
    val key: String,
    val label: String = "",
    val addedAt: Long = 0L,
)

@Serializable
enum class ProviderKeyStatus {
    /** 还没有用过，或上次请求成功。 */
    OK,

    /** 认证失败或被限流，[ProviderKeyHealth.reason] 是失败原因。 */
    FAILING,

    /** 额度或余额用尽。 */
    EXHAUSTED,
}

@Serializable
data class ProviderKeyHealth(
    val status: ProviderKeyStatus = ProviderKeyStatus.OK,
    val reason: String = "",
    val updatedAt: Long = 0L,
    val lastSuccessAt: Long = 0L,
)

@Serializable
data class ProviderKeyRingFile(
    val version: Int = 1,
    /** providerId → 备用密钥（不含主密钥）。 */
    val keys: Map<String, List<ProviderKeyEntry>> = emptyMap(),
    /** 密钥指纹 → 最近一次请求的健康状态（主密钥也记录在这里）。 */
    val health: Map<String, ProviderKeyHealth> = emptyMap(),
)

object ProviderKeyFingerprint {
    /** SHA-256 前 16 个十六进制字符：足够区分同一服务商下的密钥，不可反推明文。 */
    fun of(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.trim().toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** 界面显示用的脱敏值：保留前 4 位与后 4 位。 */
    fun masked(key: String): String {
        val trimmed = key.trim()
        if (trimmed.length <= 10) return "••••"
        return trimmed.take(4) + "••••" + trimmed.takeLast(4)
    }
}
