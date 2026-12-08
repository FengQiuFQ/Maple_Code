package io.github.mangi.eta.data.update

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 下载安装包到应用私有目录，按字节报告真实进度，下载完按清单校验大小与 SHA-256。
 *
 * - 先写 `.part`，校验通过才改名为正式文件：中途失败或取消不会留下看起来完整的安装包；
 * - 取消：调用方协程被取消时立即中断网络读取（取消 OkHttp 调用），并删掉半成品；
 * - 所有失败都是 [IOException]，消息可以直接展示：HTTP 状态码、网络或磁盘的系统原因、校验差异。
 */
internal class AppUpdateDownloader(
    private val client: OkHttpClient = defaultClient,
) {
    /**
     * [onProgress] 在下载线程上调用：已下载字节与总字节（服务端没给长度且清单也没给时为 0）。
     * 返回校验通过的文件 [target]。
     */
    suspend fun download(
        url: String,
        target: File,
        expectedSize: Long?,
        expectedSha256: String?,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): File = coroutineScope {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", MapleBrand.USER_AGENT)
            .build()
        val call = client.newCall(request)
        // 读取是阻塞的：协程取消时由这个观察者取消调用，让阻塞的读取立刻抛出。
        val watcher = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        val partial = File(target.parentFile, target.name + PARTIAL_SUFFIX)
        try {
            withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                partial.delete()
                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException(
                            AppStrings.get(R.string.maple_update_err_http, "下载更新失败（HTTP %1\$d）", response.code),
                        )
                    }
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    // 清单的 url 指向网页而不是安装包时，下载下来的是 HTML，安装必然失败，直接说明。
                    if (contentType.startsWith("text/html")) {
                        throw IOException(
                            AppStrings.get(R.string.maple_update_err_not_package, "更新地址返回的是网页，不是安装包"),
                        )
                    }
                    val total = response.body.contentLength().takeIf { it > 0L } ?: expectedSize ?: 0L
                    onProgress(0L, total)
                    try {
                        partial.outputStream().use { output ->
                            response.body.byteStream().use { input ->
                                val buffer = ByteArray(BUFFER_SIZE)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    output.write(buffer, 0, read)
                                    digest.update(buffer, 0, read)
                                    downloaded += read
                                    onProgress(downloaded, total)
                                }
                            }
                        }
                    } catch (failure: IOException) {
                        currentCoroutineContext().ensureActive()
                        throw IOException(
                            AppStrings.get(R.string.maple_update_err_network, "下载中断：%1\$s", failure.reason()),
                            failure,
                        )
                    }
                }
                if (expectedSize != null && downloaded != expectedSize) {
                    throw IOException(
                        AppStrings.get(
                            R.string.maple_update_err_size,
                            "安装包大小为 %1\$d 字节，清单为 %2\$d 字节",
                            downloaded,
                            expectedSize,
                        ),
                    )
                }
                if (expectedSha256 != null) {
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expectedSha256, ignoreCase = true)) {
                        throw IOException(
                            AppStrings.get(R.string.maple_update_err_sha256, "安装包 SHA-256 与清单不一致：%1\$s", actual),
                        )
                    }
                }
                target.delete()
                if (!partial.renameTo(target)) {
                    throw IOException(
                        AppStrings.get(R.string.maple_update_err_storage, "无法保存安装包：%1\$s", target.name),
                    )
                }
            }
            target
        } catch (failure: Throwable) {
            partial.delete()
            if (failure is CancellationException) throw failure
            currentCoroutineContext().ensureActive()
            if (failure is IOException) throw failure
            throw IOException(failure.reason(), failure)
        } finally {
            watcher.cancel()
        }
    }

    private fun Throwable.reason(): String = message?.takeIf { it.isNotBlank() } ?: javaClass.simpleName

    companion object {
        private const val PARTIAL_SUFFIX = ".part"
        private const val BUFFER_SIZE = 64 * 1024

        // 安装包可能有几十 MB：连接超时短，读取超时按单次读取计，不限制总时长。
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
