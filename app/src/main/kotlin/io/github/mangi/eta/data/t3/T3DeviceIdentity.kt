package io.github.mangi.eta.data.t3

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaDrm
import android.os.Build
import android.provider.Settings
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** Uses the same canonical OAID → Widevine → Android ID derivation and eight-character account ID. */
internal class T3DeviceIdentity(private val context: Context) {
    private val preferences by lazy { context.getSharedPreferences("maple_t3_identity", Context.MODE_PRIVATE) }
    private val drmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val drmId by lazy {
        drmScope.async {
            runCatching {
                MediaDrm(UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")).use {
                    it.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID).toHex()
                }
            }.getOrNull()
        }
    }

    @SuppressLint("HardwareIds")
    suspend fun account(): T3Account {
        val cached = preferences.getString("stable_device_id_v1", null)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) }
        val deviceId = cached ?: run {
            val signals = buildList {
                OaidResolver.resolve(context)?.let { add(IdentitySignal(IdentitySource.OAID, it)) }
                withTimeoutOrNull(1_000) { drmId.await() }?.let { add(IdentitySignal(IdentitySource.DRM_ID, it)) }
                runCatching { Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) }
                    .getOrNull()?.let { add(IdentitySignal(IdentitySource.ANDROID_ID, it)) }
                add(IdentitySignal(IdentitySource.BUILD_FINGERPRINT, Build.FINGERPRINT))
            }
            val identity = runCatching { StableDeviceIdentity.derive(signals) }.getOrElse {
                throw IOException(AppStrings.get(R.string.maple_t3_identity_error, "设备标识读取失败"), it)
            }
            if (!preferences.edit().putString("stable_device_id_v1", identity.id).commit()) {
                throw IOException(AppStrings.get(R.string.maple_t3_identity_error, "设备标识读取失败"))
            }
            identity.id
        }
        return accountFor(deviceId, BuildConfig.T3_APP_KEY)
    }

    companion object {
        fun accountFor(deviceId: String, appKey: String): T3Account {
            val password = MessageDigest.getInstance("SHA-256")
                .digest("MapleCode.T3.Account.v1\u0000$appKey\u0000$deviceId".toByteArray()).toHex().take(16)
            return T3Account(deviceId.take(8), password, deviceId)
        }
    }
}

internal enum class OaidProvider { HEYTAP, OPLUS_STDID, COLOROS_LEGACY, MSA, STANDARD }
internal enum class OaidValueState { VALID, REDACTED, MISSING }
internal data class OaidAttempt(val value: String? = null, val error: String? = null)

internal fun oaidProviderOrder(
    brand: String,
    manufacturer: String,
    hasOplusRom: Boolean,
    hasOppoRom: Boolean,
    hasOxygenRom: Boolean = false,
): List<OaidProvider> = if (hasOplusRom || hasOppoRom || hasOxygenRom ||
    setOf(brand.uppercase(), manufacturer.uppercase()).any { it in setOf("OPPO", "ONEPLUS", "REALME", "OPLUS") }
) listOf(OaidProvider.HEYTAP, OaidProvider.OPLUS_STDID, OaidProvider.COLOROS_LEGACY, OaidProvider.MSA, OaidProvider.STANDARD)
else listOf(OaidProvider.STANDARD)

internal fun classifyOaidValue(value: String?): OaidValueState {
    val normalized = value?.trim().orEmpty()
    return when {
        normalized.isEmpty() -> OaidValueState.MISSING
        normalized.all { it == '0' || it == '-' } && normalized.any { it == '0' } -> OaidValueState.REDACTED
        else -> OaidValueState.VALID
    }
}

internal object PropertyUtil {
    fun get(name: String, fallback: String): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java, String::class.java)
            .invoke(null, name, fallback) as String
    }.getOrDefault(fallback)
}
