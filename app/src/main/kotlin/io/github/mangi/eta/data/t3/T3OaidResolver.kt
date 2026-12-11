package io.github.mangi.eta.data.t3

import android.content.Context
import android.net.Uri
import android.os.Build
import com.github.gzuliyujiang.oaid.DeviceID
import com.github.gzuliyujiang.oaid.IGetter
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 设备标识锚点用的 OAID 同步解析器。
 *
 * OAID 是厂商系统下发的设备级标识，重装后不变，因此是首选锚点；但它需要异步回调或绑定厂商服务，
 * 首次推导设备标识时往往还没就绪。这里做一次有界等待并缓存结果，避免“先到先用、后到不用”
 * 造成同一设备在不同次安装里锚到不同来源。
 */
internal object OaidResolver {
    private const val DEFAULT_TIMEOUT_MS = 4_000L

    private val cached = AtomicReference<String?>(null)
    private val attempted = AtomicReference(false)

    fun cachedValue(): String? = cached.get()

    fun resolve(context: Context, timeoutMs: Long = DEFAULT_TIMEOUT_MS): String? {
        cached.get()?.let { return it }
        if (attempted.getAndSet(true)) return null
        val value = runCatching {
            runBlocking { withTimeoutOrNull(timeoutMs.coerceIn(500L, 15_000L)) { request(context) } }
        }.getOrNull()?.takeIf { classifyOaidValue(it) == OaidValueState.VALID }
        if (value != null) cached.set(value)
        return value
    }

    fun remember(value: String?) {
        val normalized = value?.trim().orEmpty()
        if (classifyOaidValue(normalized) == OaidValueState.VALID) cached.set(normalized)
    }

    private suspend fun request(context: Context): String? {
        val order = oaidProviderOrder(
            Build.BRAND.orEmpty(),
            Build.MANUFACTURER.orEmpty(),
            PropertyUtil.get("ro.build.version.oplusrom", "").isNotBlank(),
            PropertyUtil.get("ro.build.version.opporom", "").isNotBlank(),
            PropertyUtil.get("ro.oxygen.version", "").isNotBlank() ||
                PropertyUtil.get("persist.sys.oppo.region", "").isNotBlank()
        )
        for (provider in order) {
            val value = when (provider) {
                OaidProvider.HEYTAP -> requestOplusOaid(context, OplusOaidEndpoint.HEYTAP).value
                OaidProvider.OPLUS_STDID -> requestOplusOaid(context, OplusOaidEndpoint.OPLUS_STDID).value
                OaidProvider.COLOROS_LEGACY ->
                    requestOplusOaid(context, OplusOaidEndpoint.COLOROS_LEGACY).value
                OaidProvider.MSA -> requestMsaOaid(context).value
                OaidProvider.STANDARD -> requestVivoOaid(context) ?: requestStandardOaid(context)
            }?.trim()
            if (classifyOaidValue(value) == OaidValueState.VALID) return value
        }
        return null
    }

    private fun requestVivoOaid(context: Context): String? {
        if (!Build.MANUFACTURER.equals("vivo", true) && !Build.BRAND.equals("vivo", true)) return null
        return runCatching {
            val cursor = context.contentResolver.query(
                Uri.parse("content://com.vivo.vms.IdProvider/IdentifierId/OAID"), null, null, null, null
            ) ?: return@runCatching null
            cursor.use {
                if (!it.moveToFirst()) return@use null
                val column = listOf("value", "oaid").firstOrNull { name -> it.getColumnIndex(name) >= 0 }
                    ?: return@use null
                it.getString(it.getColumnIndexOrThrow(column))
            }
        }.getOrNull()
    }

    private suspend fun requestStandardOaid(context: Context): String? = withTimeoutOrNull(3_500L) {
        suspendCancellableCoroutine { continuation ->
            val completed = java.util.concurrent.atomic.AtomicBoolean(false)
            fun finish(value: String?) {
                if (completed.compareAndSet(false, true) && continuation.isActive) continuation.resume(value)
            }
            val launched = runCatching {
                DeviceID.getOAID(context, object : IGetter {
                    override fun onOAIDGetComplete(result: String) = finish(result)

                    override fun onOAIDGetError(error: Exception) = finish(null)
                })
            }.isSuccess
            if (!launched) finish(null)
        }
    }
}
