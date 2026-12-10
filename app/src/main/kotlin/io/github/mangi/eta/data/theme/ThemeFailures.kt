package io.github.mangi.eta.data.theme

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.zip.ZipException
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.IllegalBlockSizeException
import javax.net.ssl.SSLException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.SerializationException

/*
 * 把底层异常归到 ThemeFailureReason。detail 保留原始原因（异常消息、HTTP 状态），
 * 界面在本地文案后原样附上，便于用户判断是网络、服务器还是本地存储的问题。
 */

internal fun Throwable.detailText(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

/** 网络阶段（连接、读响应）的异常。 */
internal fun Throwable.toNetworkFailure(): ThemeStoreException = when (this) {
    is CancellationException -> throw this
    is ThemeStoreException -> this
    is SocketTimeoutException -> ThemeStoreException(ThemeFailureReason.TIMEOUT, detailText(), this)
    is UnknownHostException,
    is ConnectException,
    is NoRouteToHostException,
    is PortUnreachableException,
    is SSLException,
    is SocketException,
    is ProtocolException,
    -> ThemeStoreException(ThemeFailureReason.NETWORK, detailText(), this)
    is InterruptedIOException ->
        if (message?.contains("timeout", ignoreCase = true) == true) {
            ThemeStoreException(ThemeFailureReason.TIMEOUT, detailText(), this)
        } else {
            ThemeStoreException(ThemeFailureReason.NETWORK, detailText(), this)
        }
    is IOException -> if (isNoSpace()) {
        ThemeStoreException(ThemeFailureReason.STORAGE, detailText(), this)
    } else {
        ThemeStoreException(ThemeFailureReason.NETWORK, detailText(), this)
    }
    else -> ThemeStoreException(ThemeFailureReason.UNKNOWN, detailText(), this)
}

/** 解包、解析阶段的异常。 */
internal fun Throwable.toPackageFailure(): ThemeStoreException = when (this) {
    is CancellationException -> throw this
    is ThemeStoreException -> this
    is AEADBadTagException,
    is BadPaddingException,
    is IllegalBlockSizeException,
    is ZipException,
    is SerializationException,
    is IllegalArgumentException,
    is IllegalStateException,
    -> ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, detailText(), this)
    is IOException -> if (isNoSpace() || this is FileNotFoundException) {
        ThemeStoreException(ThemeFailureReason.STORAGE, detailText(), this)
    } else {
        ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, detailText(), this)
    }
    else -> ThemeStoreException(ThemeFailureReason.UNKNOWN, detailText(), this)
}

/** 本地写入阶段的异常。 */
internal fun Throwable.toStorageFailure(): ThemeStoreException = when (this) {
    is CancellationException -> throw this
    is ThemeStoreException -> this
    is IOException, is SecurityException -> ThemeStoreException(ThemeFailureReason.STORAGE, detailText(), this)
    else -> ThemeStoreException(ThemeFailureReason.UNKNOWN, detailText(), this)
}

internal fun Throwable.toThemeFailure(): ThemeStoreException = when (this) {
    is CancellationException -> throw this
    is ThemeStoreException -> this
    else -> ThemeStoreException(ThemeFailureReason.UNKNOWN, detailText(), this)
}

private fun Throwable.isNoSpace(): Boolean {
    var current: Throwable? = this
    while (current != null) {
        val text = current.message.orEmpty()
        if ("ENOSPC" in text || text.contains("No space left", ignoreCase = true)) return true
        current = current.cause
    }
    return false
}

internal fun themeFailure(reason: ThemeFailureReason, detail: String? = null): Nothing =
    throw ThemeStoreException(reason, detail)

/** 在本地写入块里把 IOException 归为 STORAGE。 */
internal inline fun <T> storageStep(block: () -> T): T = try {
    block()
} catch (error: Throwable) {
    throw error.toStorageFailure()
}
