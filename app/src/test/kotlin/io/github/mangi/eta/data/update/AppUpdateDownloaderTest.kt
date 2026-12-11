package io.github.mangi.eta.data.update

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 安装包下载：真实字节进度、大小与 SHA-256 校验、失败与取消不留下半成品。 */
class AppUpdateDownloaderTest {
    private val payload = ByteArray(300_000) { (it % 251).toByte() }
    private val payloadSha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
    private val directory: File = Files.createTempDirectory("maple-update-test").toFile()
    private val target = File(directory, "Maple_Code-1.0.1.apk")
    private val partial = File(directory, "Maple_Code-1.0.1.apk.part")
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val downloader = AppUpdateDownloader(OkHttpClient())

    init {
        server.createContext("/app.apk") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/vnd.android.package-archive")
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.createContext("/page") { exchange ->
            val body = "<html>download page</html>".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/missing") { exchange ->
            exchange.sendResponseHeaders(404, -1)
            exchange.close()
        }
        server.start()
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    @After
    fun tearDown() {
        server.stop(0)
        directory.deleteRecursively()
    }

    @Test
    fun downloadReportsByteProgressAndVerifiesTheManifest() = runBlocking {
        val progress = mutableListOf<Pair<Long, Long>>()

        val file = downloader.download(url("/app.apk"), target, payload.size.toLong(), payloadSha.uppercase()) { done, total ->
            progress += done to total
        }

        assertEquals(target, file)
        assertArrayEquals(payload, file.readBytes())
        assertFalse(partial.exists())
        assertEquals(0L to payload.size.toLong(), progress.first())
        assertEquals(payload.size.toLong() to payload.size.toLong(), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b.first >= a.first })
    }

    @Test
    fun checksumMismatchFailsAndLeavesNoFile() {
        val wrong = "0".repeat(64)

        val failure = assertThrows(IOException::class.java) {
            runBlocking { downloader.download(url("/app.apk"), target, null, wrong) { _, _ -> } }
        }

        assertTrue(failure.message!!.contains(payloadSha))
        assertFalse(target.exists())
        assertFalse(partial.exists())
    }

    @Test
    fun sizeMismatchFails() {
        assertThrows(IOException::class.java) {
            runBlocking { downloader.download(url("/app.apk"), target, payload.size + 1L, null) { _, _ -> } }
        }
        assertFalse(target.exists())
    }

    @Test
    fun httpErrorAndWebPageAreReported() {
        val missing = assertThrows(IOException::class.java) {
            runBlocking { downloader.download(url("/missing"), target, null, null) { _, _ -> } }
        }
        assertTrue(missing.message!!.contains("404"))
        assertThrows(IOException::class.java) {
            runBlocking { downloader.download(url("/page"), target, null, null) { _, _ -> } }
        }
        assertFalse(target.exists())
    }

    @Test
    fun cancellingStopsTheDownloadAndRemovesThePartialFile() = runBlocking {
        val release = CountDownLatch(1)
        server.createContext("/slow.apk") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            try {
                exchange.responseBody.use { output ->
                    output.write(payload, 0, 1024)
                    output.flush()
                    // 停在半路，直到客户端取消（或测试结束）。
                    release.await(5, TimeUnit.SECONDS)
                    output.write(payload, 1024, payload.size - 1024)
                }
            } catch (_: IOException) {
                // 客户端已断开。
            }
        }
        val started = CountDownLatch(1)
        var result: File? = null
        val job = launch(Dispatchers.IO) {
            result = downloader.download(url("/slow.apk"), target, null, null) { done, _ ->
                if (done > 0L) started.countDown()
            }
        }
        if (!started.await(5, TimeUnit.SECONDS)) fail("download did not start")

        job.cancelAndJoin()
        release.countDown()

        assertNull(result)
        assertFalse(target.exists())
        assertFalse(partial.exists())
    }

    @Test
    fun manifestSizeAndChecksumAreOptionalButValidated() {
        val release = AppUpdateChecker.parseManifest(
            """{"version":"1.0.1","url":"https://example.invalid/a.apk","size":1048576,"sha256":"${payloadSha.uppercase()}"}""",
        )
        assertEquals(1_048_576L, release.size)
        assertEquals(payloadSha, release.sha256)

        val plain = AppUpdateChecker.parseManifest("""{"version":"1.0.1","url":"https://example.invalid/a.apk"}""")
        assertNull(plain.size)
        assertNull(plain.sha256)

        assertThrows(IOException::class.java) {
            AppUpdateChecker.parseManifest("""{"version":"1.0.1","url":"https://example.invalid/a.apk","size":-1}""")
        }
        assertThrows(IOException::class.java) {
            AppUpdateChecker.parseManifest("""{"version":"1.0.1","url":"https://example.invalid/a.apk","size":"big"}""")
        }
        assertThrows(IOException::class.java) {
            AppUpdateChecker.parseManifest("""{"version":"1.0.1","url":"https://example.invalid/a.apk","sha256":"abc"}""")
        }
    }

    @Test
    fun downloadFileNameKeepsOnlyPathSafeCharacters() {
        assertEquals(
            "Maple_Code-1.0.1-beta_2_.._x.apk",
            AppUpdateStore.fileNameFor(AppLatestRelease(version = "1.0.1-beta/2/../x", url = "https://example.invalid/a.apk")),
        )
    }
}
