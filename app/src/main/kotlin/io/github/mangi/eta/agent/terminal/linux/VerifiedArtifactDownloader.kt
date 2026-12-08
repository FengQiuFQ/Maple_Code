package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.io.FileOutputStream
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
    /** 首个镜像在官方地址前尝试，其余留作兜底；完整大小和摘要校验仍以制品清单为准。 */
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
     * 先试首选镜像，再试官方，最后才尝试其他镜像与兜底，避免慢镜像拖住可用的官方地址。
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
        val candidates = (artifact.preferredUrls.take(1) + artifact.url +
            artifact.preferredUrls.drop(1) + artifact.fallbackUrls).distinct()
        var lastFailure: InstallFailure? = null
        return try {
            for ((index, url) in candidates.withIndex()) {
                target.delete()
                var retried = false
                while (true) {
                    coroutineContext.ensureActive()
                    log.line("GET $url")
                    if (target.length() in 1 until artifact.sizeBytes) {
                        log.line("  resume at ${target.length()} of ${artifact.sizeBytes} bytes")
                    }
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
        val resumeAt = target.length().takeIf { it in 1 until artifact.sizeBytes } ?: 0L
        val request = Request.Builder().url(url)
            .header("User-Agent", MapleBrand.USER_AGENT)
            .header("Accept", "application/octet-stream")
            .header("Accept-Encoding", "identity")
            .header("Cache-Control", "no-cache")
            .apply { if (resumeAt > 0) header("Range", "bytes=$resumeAt-") }
            .get().build()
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
                val append = response.code == 206 && resumeAt > 0
                if (response.code == 206) {
                    val range = CONTENT_RANGE.matchEntire(response.header("Content-Range").orEmpty())
                    if (!append || range == null ||
                        range.groupValues[1].toLongOrNull() != resumeAt ||
                        range.groupValues[2].toLongOrNull() != artifact.sizeBytes - 1 ||
                        range.groupValues[3].toLongOrNull() != artifact.sizeBytes
                    ) {
                        return@use AttemptFailure(InstallFailure.Error("invalid Content-Range from $url"))
                    }
                }
                val declaredLength = response.body.contentLength()
                val expectedLength = artifact.sizeBytes - if (append) resumeAt else 0L
                if (declaredLength > expectedLength) {
                    return@use AttemptFailure(InstallFailure.SizeMismatch(url, declaredLength, expectedLength))
                }
                val digest = MessageDigest.getInstance("SHA-256")
                if (append) {
                    target.inputStream().buffered().use { prefix ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = prefix.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                        }
                    }
                    bytesRead = resumeAt
                }
                var lastReportedBytes = bytesRead
                var lastReportedAt = System.nanoTime()
                var tooLarge = false
                // 不支持 Range 的服务器会返回 200：明确截断文件，从头读取，避免把完整文件附加到旧前缀。
                FileOutputStream(target, append).buffered().use { output ->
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
        private val CONTENT_RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

        fun defaultHttpClient(context: Context? = null): OkHttpClient =
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(10, TimeUnit.MINUTES)
                .proxySelector(LoopbackProxyFallbackSelector(ProxySelector.getDefault()))
                .apply { if (context != null) dns(ActiveNetworkInstallerDns(context)) }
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
