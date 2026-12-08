package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.io.IOException
import java.net.ProxySelector
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class VerifiedArtifact(
    val id: String,
    val version: String,
    val fileName: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    /** 在官方地址前尝试的镜像；镜像只改变传输路径，完整大小和摘要校验仍以制品清单为准。 */
    val preferredUrls: List<String> = emptyList(),
    val fallbackUrls: List<String> = emptyList(),
)

internal sealed interface ArtifactDownloadResult {
    data object Verified : ArtifactDownloadResult
    data class Failed(val failure: InstallFailure) : ArtifactDownloadResult
}

internal class VerifiedArtifactDownloader(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val logger: AgentLogger = AndroidAgentLogger,
    private val retryDelayMillis: Long = RETRY_DELAY_MILLIS,
) {
    suspend fun download(
        artifact: VerifiedArtifact,
        target: File,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Boolean = fetch(artifact, target, InstallLogSink.None, onProgress) == ArtifactDownloadResult.Verified

    /**
     * 按“镜像 → 官方 → 兜底”的顺序逐个尝试，每个地址的结果都写进 [log]；
     * 全部失败时返回最后一个地址的真实原因，而不是只给出“下载失败”。
     */
    suspend fun fetch(
        artifact: VerifiedArtifact,
        target: File,
        log: InstallLogSink,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): ArtifactDownloadResult {
        coroutineContext.ensureActive()
        target.parentFile?.mkdirs()
        if (verify(artifact, target)) {
            log.line("${artifact.fileName}: cached copy verified (sha256)")
            onProgress(artifact.sizeBytes, artifact.sizeBytes)
            return ArtifactDownloadResult.Verified
        }
        val candidates = (artifact.preferredUrls + artifact.url + artifact.fallbackUrls).distinct()
        var lastFailure: InstallFailure? = null
        return try {
            for ((index, url) in candidates.withIndex()) {
                var retried = false
                while (true) {
                    coroutineContext.ensureActive()
                    target.delete()
                    log.line("GET $url")
                    val failure = downloadOnce(artifact, target, url, index + 1, onProgress)
                        ?: run {
                            log.line("${artifact.fileName}: ${artifact.sizeBytes} bytes, sha256 verified")
                            return ArtifactDownloadResult.Verified
                        }
                    log.line("  ${failure.failure.logText()}")
                    lastFailure = failure.failure
                    // 传输中途断开多半是瞬时网络抖动：同一地址再试一次，比直接换到可能更慢的下一个源更快。
                    // 连不上、HTTP 错误或校验不符换源处理，不在同一地址上重复等待。
                    if (failure.interruptedMidTransfer && !retried) {
                        retried = true
                        delay(retryDelayMillis)
                        log.line("  retrying the same source once")
                        continue
                    }
                    break
                }
            }
            target.delete()
            val last = lastFailure ?: InstallFailure.Error("no download source")
            ArtifactDownloadResult.Failed(
                if (candidates.size > 1) InstallFailure.AllSourcesFailed(candidates.size, last) else last,
            )
        } catch (cancellation: CancellationException) {
            target.delete()
            throw cancellation
        }
    }

    private class AttemptFailure(val failure: InstallFailure, val interruptedMidTransfer: Boolean = false)

    private suspend fun downloadOnce(
        artifact: VerifiedArtifact,
        target: File,
        url: String,
        attempt: Int,
        onProgress: suspend (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): AttemptFailure? = coroutineScope {
        val request = Request.Builder().url(url).get().build()
        val call = httpClient.newCall(request)
        // 同时覆盖等待响应头与阻塞读取正文，停止安装时立即关闭网络调用。
        val cancellationWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        var bytesRead = 0L
        try {
            coroutineContext.ensureActive()
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    logger.warn(
                        "Verified artifact action=download id=${artifact.id} attempt=$attempt " +
                            "outcome=failed httpCode=${response.code}",
                    )
                    return@use AttemptFailure(InstallFailure.Http(response.code, url))
                }
                val declaredLength = response.body.contentLength()
                if (declaredLength > artifact.sizeBytes) {
                    return@use AttemptFailure(InstallFailure.SizeMismatch(url, declaredLength, artifact.sizeBytes))
                }
                val digest = MessageDigest.getInstance("SHA-256")
                var lastReportedBytes = 0L
                var lastReportedAt = System.nanoTime()
                var tooLarge = false
                target.outputStream().buffered().use { output ->
                    response.body.byteStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytesRead += count.toLong()
                            if (bytesRead > artifact.sizeBytes) {
                                tooLarge = true
                                break
                            }
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            // 按字节或按时间节流：慢速网络下进度条也能持续前进，而不是每 256 KB 才跳一次。
                            val now = System.nanoTime()
                            if (bytesRead - lastReportedBytes >= PROGRESS_INTERVAL_BYTES ||
                                now - lastReportedAt >= PROGRESS_INTERVAL_NANOS
                            ) {
                                lastReportedBytes = bytesRead
                                lastReportedAt = now
                                onProgress(bytesRead, artifact.sizeBytes)
                            }
                        }
                    }
                }
                if (tooLarge) return@use AttemptFailure(InstallFailure.SizeMismatch(url, bytesRead, artifact.sizeBytes))
                onProgress(bytesRead, artifact.sizeBytes)
                val actualSha256 = digest.digest().toHexString()
                val failure = when {
                    bytesRead != artifact.sizeBytes -> InstallFailure.SizeMismatch(url, bytesRead, artifact.sizeBytes)
                    actualSha256 != artifact.sha256 -> InstallFailure.ChecksumMismatch(url)
                    else -> null
                }
                logger.info(
                    "Verified artifact action=download id=${artifact.id} attempt=$attempt " +
                        "outcome=${if (failure == null) "succeeded" else "rejected"} bytes=$bytesRead",
                )
                failure?.let { AttemptFailure(it) }
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (throwable: Throwable) {
            coroutineContext.ensureActive()
            logger.warn(
                "Verified artifact action=download id=${artifact.id} attempt=$attempt outcome=failed " +
                    "errorType=${throwable.safeLogType()}",
            )
            AttemptFailure(
                InstallFailure.Network(url, throwable.asInstallFailure().message),
                interruptedMidTransfer = throwable is IOException && bytesRead > 0L,
            )
        } finally {
            cancellationWatcher.cancel()
        }
    }

    fun verify(artifact: VerifiedArtifact, file: File): Boolean {
        if (!file.isFile || file.length() != artifact.sizeBytes) return false
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            digest.digest().toHexString() == artifact.sha256
        }.getOrDefault(false)
    }

    companion object {
        private const val PROGRESS_INTERVAL_BYTES = 256L * 1024L
        private const val PROGRESS_INTERVAL_NANOS = 250_000_000L
        private const val RETRY_DELAY_MILLIS = 1_500L

        fun defaultHttpClient(): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.MINUTES)
                .proxySelector(LoopbackProxyFallbackSelector(ProxySelector.getDefault()))
                .build()
    }
}

/** 日志里的单行说明：只放事实（状态码、字节数、异常），便于对照服务端或系统给出的原因。 */
internal fun InstallFailure.logText(): String = when (this) {
    is InstallFailure.Http -> "HTTP $status"
    is InstallFailure.Network -> error
    is InstallFailure.SizeMismatch -> "size mismatch: received $receivedBytes bytes, expected $expectedBytes"
    is InstallFailure.ChecksumMismatch -> "sha256 mismatch"
    is InstallFailure.AllSourcesFailed -> "all $attempts sources failed; last: ${last.logText()}"
    is InstallFailure.Exit -> "exit $code"
    is InstallFailure.Timeout -> "timed out after ${seconds}s"
    InstallFailure.StartFailed -> "command could not start"
    is InstallFailure.NoSpace -> "not enough storage: need $requiredBytes bytes, $availableBytes available"
    is InstallFailure.Error -> message
}

private fun ByteArray.toHexString(): String =
    joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
