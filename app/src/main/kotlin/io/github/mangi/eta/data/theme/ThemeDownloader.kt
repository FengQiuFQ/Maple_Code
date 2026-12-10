package io.github.mangi.eta.data.theme

import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable

/** 断点续传状态：`downloads/<key>.json`，与 `<key>.part` 成对出现。 */
@Serializable
internal data class ThemeDownloadResume(
    val url: String,
    val sha256: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
)

/**
 * 主题包下载：按地址顺序失败转移，支持 Range / If-Range 续传，下载后校验大小与 SHA-256。
 * 续传规则参考 MapleSU ThemeStore.downloadFrom。
 */
internal class ThemeDownloader(
    private val http: ThemeHttp,
    private val directory: File,
    private val usableSpace: () -> Long = { directory.usableSpace },
) {
    /** 进度回调：已下载字节、总字节（未知为 -1）、是否处于校验阶段。 */
    fun interface Progress {
        fun update(done: Long, total: Long, verifying: Boolean)
    }

    fun partialFile(key: String) = File(directory, "$key.part")

    private fun resumeFile(key: String) = File(directory, "$key.json")

    fun discard(key: String) {
        partialFile(key).delete()
        resumeFile(key).delete()
    }

    /** 下载并校验，返回完整的包文件（即 `.part` 文件本身，调用方安装后删除）。 */
    suspend fun download(theme: StoreTheme, maxBytes: Long, progress: Progress): File {
        ThemeFiles.ensureDirectory(directory)
        val previous = readResume(theme.key)?.url
        val urls = theme.downloadUrls.let { urls ->
            if (previous != null && previous in urls) listOf(previous) + urls.filterNot { it == previous } else urls
        }
        if (urls.isEmpty()) throw ThemeStoreException(ThemeFailureReason.NOT_FOUND, "No download URL")
        var failure: ThemeStoreException? = null
        for (url in urls) {
            currentCoroutineContext().ensureActive()
            try {
                return downloadFrom(theme, url, maxBytes, progress, allowRestart = true)
            } catch (error: Throwable) {
                val mapped = error.toNetworkFailure()
                failure = mapped
                // 本地存储问题换地址也没用。
                if (mapped.reason == ThemeFailureReason.STORAGE || mapped.reason == ThemeFailureReason.TOO_LARGE) throw mapped
            }
        }
        throw failure ?: ThemeStoreException(ThemeFailureReason.UNKNOWN)
    }

    private suspend fun downloadFrom(
        theme: StoreTheme,
        url: String,
        maxBytes: Long,
        progress: Progress,
        allowRestart: Boolean,
    ): File {
        val key = theme.key
        val partial = partialFile(key)
        val stateFile = resumeFile(key)
        var resume = readResume(key)
        if (resume?.url != url || resume.sha256 != theme.sha256) {
            discard(key)
            resume = null
        }
        val offset = if (resume != null && partial.isFile) partial.length() else 0L
        val headers = linkedMapOf("Accept-Encoding" to "identity")
        if (offset > 0) {
            headers["Range"] = "bytes=$offset-"
            (resume?.etag?.takeIf { it.isNotBlank() } ?: resume?.lastModified?.takeIf { it.isNotBlank() })
                ?.let { headers["If-Range"] = it }
        }
        val restart = http.get(url, headers) { response ->
            if (response.code == 416) {
                discard(key)
                return@get true
            }
            ThemeHttp.requireSuccess(response)
            if (response.code != 200 && response.code != 206) {
                throw ThemeStoreException(ThemeFailureReason.HTTP, "HTTP ${response.code}")
            }
            val append = response.code == 206 && offset > 0
            val range = response.header("Content-Range")?.let { RANGE.matchEntire(it.trim()) }
            if (response.code == 206) {
                if (range == null || range.groupValues[1].toLong() != offset) {
                    discard(key)
                    throw ThemeStoreException(ThemeFailureReason.HTTP, "Invalid Content-Range")
                }
                val etag = resume?.etag.orEmpty()
                val lastModified = resume?.lastModified.orEmpty()
                if ((etag.isNotEmpty() && response.header("ETag") != etag) ||
                    (etag.isEmpty() && lastModified.isNotEmpty() && response.header("Last-Modified") != lastModified)
                ) {
                    discard(key)
                    throw ThemeStoreException(ThemeFailureReason.HTTP, "Download changed on server")
                }
            }
            val start = if (append) offset else 0L
            val rangeTotal = range?.groupValues?.get(3)?.takeIf { it != "*" }?.toLongOrNull()
            val total = rangeTotal ?: response.body.contentLength().let { if (it < 0) -1L else start + it }
            if (total > maxBytes) throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Package is $total bytes")
            theme.sizeBytes?.let { expected ->
                if (total > 0 && total != expected) {
                    throw ThemeStoreException(ThemeFailureReason.CHECKSUM_MISMATCH, "Size $total, expected $expected")
                }
            }
            if (total > 0) {
                // 包本身 + 解压后的资源，粗估需要两倍半的空间。
                val needed = (total - start) + total * 3 / 2
                // File.usableSpace 在路径无法统计时返回 0，与“已满”无法区分：0 按未知处理，
                // 真的写不进去时 storageStep 仍会报存储错误。
                val available = usableSpace()
                if (available in 1 until needed) {
                    throw ThemeStoreException(
                        ThemeFailureReason.STORAGE,
                        "No space left on device (needs $needed bytes, $available available)",
                    )
                }
            }
            storageStep {
                ThemeFiles.writeTextAtomically(
                    stateFile,
                    ThemeJson.encodeToString(
                        ThemeDownloadResume.serializer(),
                        ThemeDownloadResume(
                            url = url,
                            sha256 = theme.sha256,
                            etag = response.header("ETag"),
                            lastModified = response.header("Last-Modified"),
                        ),
                    ),
                )
            }
            var done = start
            progress.update(done, total, verifying = false)
            response.body.byteStream().use { input ->
                val output = storageStep { FileOutputStream(partial, append) }
                output.use {
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        if (done > maxBytes) {
                            throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Package exceeds $maxBytes bytes")
                        }
                        storageStep { output.write(buffer, 0, read) }
                        progress.update(done, total, verifying = false)
                    }
                    storageStep { output.fd.sync() }
                }
            }
            if (total >= 0 && done != total) {
                throw ThemeStoreException(ThemeFailureReason.NETWORK, "Incomplete download ($done of $total bytes)")
            }
            false
        }
        if (restart) {
            if (!allowRestart) throw ThemeStoreException(ThemeFailureReason.HTTP, "HTTP 416")
            return downloadFrom(theme, url, maxBytes, progress, allowRestart = false)
        }
        progress.update(partial.length(), partial.length(), verifying = true)
        verify(theme, partial)
        return partial
    }

    private suspend fun verify(theme: StoreTheme, file: File) {
        theme.sizeBytes?.let { expected ->
            if (file.length() != expected) {
                discard(theme.key)
                throw ThemeStoreException(ThemeFailureReason.CHECKSUM_MISMATCH, "Size ${file.length()}, expected $expected")
            }
        }
        val expected = theme.sha256 ?: return
        val actual = sha256(file)
        if (!actual.equals(expected, ignoreCase = true)) {
            discard(theme.key)
            throw ThemeStoreException(ThemeFailureReason.CHECKSUM_MISMATCH, "SHA-256 $actual, expected $expected")
        }
    }

    private fun readResume(key: String): ThemeDownloadResume? =
        ThemeFiles.readTextOrNull(resumeFile(key), 64 * 1024)?.let {
            runCatching { ThemeJson.decodeFromString(ThemeDownloadResume.serializer(), it) }.getOrNull()
        }

    /** 清理超过 [maxAgeMillis] 未动的续传文件。 */
    fun pruneStale(maxAgeMillis: Long, now: Long = System.currentTimeMillis()) {
        directory.listFiles()?.forEach { file ->
            if (now - file.lastModified() > maxAgeMillis) file.delete()
        }
    }

    companion object {
        private val RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)")

        suspend fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return with(ThemeHash) { digest.digest().toHex() }
        }
    }
}
