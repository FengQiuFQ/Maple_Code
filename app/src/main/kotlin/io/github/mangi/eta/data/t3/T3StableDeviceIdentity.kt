package io.github.mangi.eta.data.t3

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

internal enum class IdentitySource(
    val storageKey: String,
    val label: String,
    val priority: Int
) {
    OAID("oaid", "OAID", 0),
    DRM_ID("drm_id", "DRM ID", 1),
    ANDROID_ID("android_id", "Android ID", 2),
    DEVICE_MAC("device_mac", "设备 MAC", 3),
    BLUETOOTH_MAC("bluetooth_mac", "蓝牙 MAC", 4),
    BUILD_FINGERPRINT("build_fingerprint", "系统设备指纹", 10),
    IP_ADDRESS("ip", "IP 地址", 11)
}

internal data class IdentitySignal(val source: IdentitySource, val value: String)

internal data class StoredDeviceIdentity(
    val id: String,
    val signalTokens: Set<String>,
    val anchorKey: String? = null
)

internal data class DerivedDeviceIdentity(
    val id: String,
    val matchedSource: IdentitySource?,
    val reused: Boolean,
    val signalTokens: Set<String>,
    val anchorKey: String?
)

internal object StableDeviceIdentity {
    private const val DOMAIN = "MapleDetect.DeviceIdentity.v1"
    private val validId = Regex("^[0-9a-f]{32}$")
    private val hex = Regex("^[0-9a-f]+$")
    private val alphaNumeric = Regex("^[0-9a-z]+$")
    private val allZeros = Regex("^0+$")

    /**
     * 锚点按设备唯一性强度排序：OAID → DRM ID → Android ID → MAC。
     *
     * 稳定性由两点保证：
     *  1. 首次推导前由调用方等待 OAID 就绪（见 core/OaidResolver），使可用性不再是随机因素；
     *  2. 已存 ID 一律沿用，永不因信号变化而重算——覆盖安装/版本升级必须保持同一个 ID，
     *     只有清数据或卸载重装后才会按同一锚点阶梯重新推导出同一个值。
     */
    private val anchorPreference = listOf(
        IdentitySource.OAID,
        IdentitySource.DRM_ID,
        IdentitySource.ANDROID_ID,
        IdentitySource.DEVICE_MAC,
        IdentitySource.BLUETOOTH_MAC
    )

    fun derive(
        signals: List<IdentitySignal>,
        previous: StoredDeviceIdentity? = null
    ): DerivedDeviceIdentity {
        val current = signals
            .mapNotNull { signal -> normalize(signal)?.let { NormalizedSignal(signal.source, it) } }
            .distinct()
            .sortedWith(compareBy<NormalizedSignal>({ it.source.priority }, { it.value }))
            .map { signal -> HashedSignal(signal, signalToken(signal)) }

        require(current.isNotEmpty()) { "At least one usable identity signal is required" }

        val currentTokens = current.mapTo(linkedSetOf()) { it.token }
        val previousId = previous?.id?.lowercase(Locale.ROOT)?.takeIf(validId::matches)
        val previousAnchor = previous?.anchorKey
            ?.let { key -> IdentitySource.values().firstOrNull { it.storageKey == key } }
        if (previousId != null) {
            return DerivedDeviceIdentity(
                id = previousId,
                matchedSource = previousAnchor,
                reused = true,
                signalTokens = currentTokens,
                anchorKey = previous.anchorKey
            )
        }

        val anchor = anchorPreference
            .firstNotNullOfOrNull { source -> current.firstOrNull { it.signal.source == source } }
            ?: error("No unique canonical identity source is available")
        return DerivedDeviceIdentity(
            id = digest("$DOMAIN\u0000canonical\u0000${anchor.signal.source.storageKey}\u0000${anchor.signal.value}"),
            matchedSource = anchor.signal.source,
            reused = false,
            signalTokens = currentTokens,
            anchorKey = anchor.signal.source.storageKey
        )
    }

    fun rankingIdentifiers(signals: List<IdentitySignal>): Map<String, String> = signals
        .filter { it.source in setOf(IdentitySource.OAID, IdentitySource.DRM_ID, IdentitySource.ANDROID_ID) }
        .mapNotNull { signal -> normalize(signal)?.let { signal.source.storageKey to it } }
        .toMap()

    private fun normalize(signal: IdentitySignal): String? {
        val raw = signal.value.trim().lowercase(Locale.ROOT)
        if (raw.isBlank() || raw == "null" || raw == "unknown" || raw.startsWith("获取失败") || raw.startsWith("不可用")) {
            return null
        }
        return when (signal.source) {
            IdentitySource.ANDROID_ID -> raw
                .takeIf { it != "9774d56d682e549c" && it.length in 8..64 && hex.matches(it) && !allZeros.matches(it) }

            IdentitySource.DRM_ID -> raw.filter { it in '0'..'9' || it in 'a'..'f' }
                .takeIf { it.length in 16..256 && hex.matches(it) && !allZeros.matches(it) }

            IdentitySource.OAID -> raw.filter { it in '0'..'9' || it in 'a'..'z' }
                .takeIf { it.length in 8..128 && alphaNumeric.matches(it) && !allZeros.matches(it) }

            IdentitySource.DEVICE_MAC,
            IdentitySource.BLUETOOTH_MAC -> raw.filter { it in '0'..'9' || it in 'a'..'f' }
                .takeIf { it.length == 12 && hex.matches(it) && it != "020000000000" && !allZeros.matches(it) }

            IdentitySource.IP_ADDRESS -> raw.substringBefore('%')
                .takeIf { it.length in 3..64 && it.all { char -> char.isDigit() || char in 'a'..'f' || char == '.' || char == ':' } }

            IdentitySource.BUILD_FINGERPRINT -> raw.takeIf { it.length in 2..512 }
        }
    }

    private fun signalToken(signal: NormalizedSignal): String =
        digest("$DOMAIN\u0000signal\u0000${signal.source.storageKey}\u0000${signal.value}")

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .take(16)
        .joinToString("") { "%02x".format(it) }

    private data class NormalizedSignal(val source: IdentitySource, val value: String)
    private data class HashedSignal(val signal: NormalizedSignal, val token: String)
}
