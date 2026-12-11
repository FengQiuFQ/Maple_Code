package io.github.mangi.eta.data.t3

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import kotlinx.coroutines.suspendCancellableCoroutine
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

internal enum class OplusOaidEndpoint(
    val packageName: String,
    val action: String,
    val serviceClassName: String,
    val descriptor: String
) {
    HEYTAP(
        "com.heytap.openid",
        "action.com.heytap.openid.OPEN_ID_SERVICE",
        "com.heytap.openid.IdentifyService",
        "com.heytap.openid.IOpenID"
    ),
    OPLUS_STDID(
        "com.oplus.stdid",
        "action.com.oplus.stdid.ID_SERVICE",
        "com.oplus.stdid.IdentifyService",
        "com.oplus.stdid.IStdID"
    ),
    COLOROS_LEGACY(
        "com.coloros.mcs",
        "action.com.oplus.stdid.ID_SERVICE",
        "com.oplus.stdid.IdentifyService",
        "com.oplus.stdid.IStdID"
    )
}

internal object MsaOaidContract {
    const val PACKAGE_NAME = "com.mdid.msa"
    const val START_ACTION = "com.bun.msa.action.start.service"
    const val START_SERVICE = "com.mdid.msa.service.MsaKlService"
    const val BIND_ACTION = "com.bun.msa.action.bindto.service"
    const val BIND_SERVICE = "com.mdid.msa.service.MsaIdService"
    const val PACKAGE_EXTRA = "com.bun.msa.param.pkgname"
    const val DESCRIPTOR = "com.bun.lib.MsaIdInterface"
}

private val oaidBinderExecutor = Executors.newFixedThreadPool(3) { runnable ->
    Thread(runnable, "Maple-OAID-Binder").apply { isDaemon = true }
}
private val oaidBinderInFlight = ConcurrentHashMap<String, AtomicBoolean>()

internal fun sha1Hex(value: ByteArray): String = MessageDigest.getInstance("SHA-1")
    .digest(value)
    .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

/**
 * 厂商开放标识接口按签名摘要做调用方校验，各接口对格式要求不同：
 * 官方示例给的是大写十六进制并以冒号分隔，部分 ROM 只认无冒号形态，因此两种都作为候选提交。
 */
internal fun signatureDigestCandidates(value: ByteArray): List<String> {
    val digest = MessageDigest.getInstance("SHA-1").digest(value)
    val lowerNoSeparator = digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    val upperNoSeparator = lowerNoSeparator.uppercase()
    val upperWithSeparator = upperNoSeparator.chunked(2).joinToString(":")
    return listOf(upperWithSeparator, upperNoSeparator, lowerNoSeparator).distinct()
}

internal val oplusIdentifierTypes = listOf("OAID", "OUID")

internal suspend fun requestOplusOaid(
    context: Context,
    endpoint: OplusOaidEndpoint
): OaidAttempt {
    val signers = runCatching {
        val signingInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_SIGNING_CERTIFICATES
        ).signingInfo
        val certificate = if (signingInfo?.hasMultipleSigners() == true) {
            signingInfo.apkContentsSigners.firstOrNull()
        } else {
            signingInfo?.signingCertificateHistory?.firstOrNull()
        }
        certificate?.toByteArray()?.let(::signatureDigestCandidates)
    }.getOrNull() ?: return OaidAttempt(error = "SigningCertificateUnavailable")
    if (signers.isEmpty()) return OaidAttempt(error = "SigningCertificateUnavailable")

    val intent = Intent(endpoint.action).apply {
        component = ComponentName(endpoint.packageName, endpoint.serviceClassName)
    }
    return requestBoundOaid(context, intent) { binder ->
        transactOplusOaid(binder, endpoint, context.packageName, signers)
    }
}

internal suspend fun requestMsaOaid(context: Context): OaidAttempt {
    val applicationContext = context.applicationContext ?: context
    val startIntent = Intent(MsaOaidContract.START_ACTION).apply {
        component = ComponentName(MsaOaidContract.PACKAGE_NAME, MsaOaidContract.START_SERVICE)
        putExtra(MsaOaidContract.PACKAGE_EXTRA, applicationContext.packageName)
    }
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.startForegroundService(startIntent)
        } else {
            applicationContext.startService(startIntent)
        }
    }
    val bindIntent = Intent(MsaOaidContract.BIND_ACTION).apply {
        component = ComponentName(MsaOaidContract.PACKAGE_NAME, MsaOaidContract.BIND_SERVICE)
        putExtra(MsaOaidContract.PACKAGE_EXTRA, applicationContext.packageName)
    }
    return requestBoundOaid(applicationContext, bindIntent, ::transactMsaOaid)
}

private suspend fun requestBoundOaid(
    context: Context,
    intent: Intent,
    transact: (IBinder) -> OaidAttempt
): OaidAttempt = suspendCancellableCoroutine { continuation ->
        val applicationContext = context.applicationContext ?: context
        val completed = AtomicBoolean(false)
        val bindingLock = Any()
        var bound = false
        lateinit var connection: ServiceConnection

        fun unbind() {
            val shouldUnbind = synchronized(bindingLock) {
                if (bound) {
                    bound = false
                    true
                } else false
            }
            if (shouldUnbind) {
                runCatching { applicationContext.unbindService(connection) }
            }
        }

        fun finish(attempt: OaidAttempt) {
            if (!completed.compareAndSet(false, true)) return
            unbind()
            continuation.resume(attempt)
        }

        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                if (completed.get()) return
                val endpointKey = intent.component?.flattenToShortString() ?: intent.action.orEmpty()
                val inFlight = oaidBinderInFlight.computeIfAbsent(endpointKey) { AtomicBoolean(false) }
                if (!inFlight.compareAndSet(false, true)) {
                    finish(OaidAttempt(error = "BinderBusy"))
                    return
                }
                runCatching {
                    oaidBinderExecutor.execute {
                        try {
                            finish(transact(service))
                        } finally {
                            inFlight.set(false)
                        }
                    }
                }.onFailure { error ->
                    inFlight.set(false)
                    finish(OaidAttempt(error = error.javaClass.simpleName))
                }
            }

            override fun onServiceDisconnected(name: ComponentName) {
                finish(OaidAttempt(error = "ServiceDisconnected"))
            }

            override fun onNullBinding(name: ComponentName) {
                finish(OaidAttempt(error = "NullBinding"))
            }

            override fun onBindingDied(name: ComponentName) {
                finish(OaidAttempt(error = "BindingDied"))
            }
        }

        continuation.invokeOnCancellation {
            if (completed.compareAndSet(false, true)) unbind()
        }

        var bindError: String? = null
        val didBind = synchronized(bindingLock) {
            if (completed.get() || !continuation.isActive) return@suspendCancellableCoroutine
            try {
                applicationContext.bindService(intent, connection, Context.BIND_AUTO_CREATE).also {
                    bound = it
                }
            } catch (error: Exception) {
                bindError = error.javaClass.simpleName
                false
            }
        }
        if (!didBind) {
            finish(OaidAttempt(error = bindError ?: "ServiceUnavailable"))
        }
    }

private fun transactOplusOaid(
    binder: IBinder,
    endpoint: OplusOaidEndpoint,
    packageName: String,
    signers: List<String>
): OaidAttempt {
    var lastError: String? = null
    for (signer in signers) {
        for (type in oplusIdentifierTypes) {
            val attempt = transactOplusIdentifier(binder, endpoint, packageName, signer, type)
            val value = attempt.value?.trim()
            if (!value.isNullOrEmpty()) return OaidAttempt(value = value)
            lastError = attempt.error ?: lastError
        }
    }
    return OaidAttempt(error = lastError ?: "EmptyResult")
}

private fun transactOplusIdentifier(
    binder: IBinder,
    endpoint: OplusOaidEndpoint,
    packageName: String,
    signer: String,
    type: String
): OaidAttempt {
    val request = Parcel.obtain()
    val response = Parcel.obtain()
    return try {
        request.writeInterfaceToken(endpoint.descriptor)
        request.writeString(packageName)
        request.writeString(signer)
        request.writeString(type)
        if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION, request, response, 0)) {
            OaidAttempt(error = "TransactionRejected")
        } else {
            response.readException()
            val value = response.readString()?.trim()
            if (value != null && (value.length > 256 || value.any(Char::isISOControl))) {
                OaidAttempt(error = "InvalidResponse")
            } else {
                OaidAttempt(value = value)
            }
        }
    } catch (error: Exception) {
        OaidAttempt(error = error.javaClass.simpleName)
    } finally {
        response.recycle()
        request.recycle()
    }
}

private fun transactMsaOaid(binder: IBinder): OaidAttempt {
    val supportRequest = Parcel.obtain()
    val supportResponse = Parcel.obtain()
    return try {
        supportRequest.writeInterfaceToken(MsaOaidContract.DESCRIPTOR)
        if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION, supportRequest, supportResponse, 0)) {
            return OaidAttempt(error = "TransactionRejected")
        }
        supportResponse.readException()
        if (supportResponse.readInt() == 0) return OaidAttempt(error = "MsaUnsupported")

        val idRequest = Parcel.obtain()
        val idResponse = Parcel.obtain()
        try {
            idRequest.writeInterfaceToken(MsaOaidContract.DESCRIPTOR)
            if (!binder.transact(IBinder.FIRST_CALL_TRANSACTION + 2, idRequest, idResponse, 0)) {
                OaidAttempt(error = "TransactionRejected")
            } else {
                idResponse.readException()
                val value = idResponse.readString()?.trim()
                if (value != null && (value.length > 256 || value.any(Char::isISOControl))) {
                    OaidAttempt(error = "InvalidResponse")
                } else {
                    OaidAttempt(value = value)
                }
            }
        } finally {
            idResponse.recycle()
            idRequest.recycle()
        }
    } catch (error: Exception) {
        OaidAttempt(error = error.javaClass.simpleName)
    } finally {
        supportResponse.recycle()
        supportRequest.recycle()
    }
}
