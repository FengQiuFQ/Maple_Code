package io.github.mangi.eta.agent.terminal.linux

import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.MapleBrand
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 安装链路的健壮性：同源重试、换源、失败原因、本机代理直连兜底、apt 更新策略、PRoot 堆上限与日志清洗。 */
class InstallerRobustnessTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val abcArtifact = VerifiedArtifact(
        id = "fixture",
        version = "1",
        fileName = "fixture.bin",
        url = "https://official.invalid/fixture.bin",
        sha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
        sizeBytes = 3,
    )

    @Test
    fun forbiddenMirrorImmediatelyFallsBackToOfficialBeforeOtherMirrors() = runBlocking {
        val requested = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requested += request
            if (request.url.host == "mirror.invalid") {
                response(request, 403, "Forbidden".toResponseBody())
            } else {
                response(request, 200, "abc".toResponseBody())
            }
        }.build()
        val artifact = abcArtifact.copy(preferredUrls = listOf("https://mirror.invalid/a", "https://slow.invalid/a"))
        val target = File(temporaryFolder.root, "forbidden.bin")

        assertEquals(ArtifactDownloadResult.Verified, VerifiedArtifactDownloader(client, NoopLogger).fetch(artifact, target, InstallLogSink.None))
        assertEquals(listOf("mirror.invalid", "official.invalid"), requested.map { it.url.host })
        requested.forEach {
            assertEquals(MapleBrand.USER_AGENT, it.header("User-Agent"))
            assertEquals("identity", it.header("Accept-Encoding"))
            assertEquals("application/octet-stream", it.header("Accept"))
            assertEquals("no-cache", it.header("Cache-Control"))
        }
    }

    @Test
    fun interruptedTransferResumesSameSourceWithValidatedContentRange() = runBlocking {
        val requested = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requested += chain.request()
            if (requested.size == 1) {
                response(chain.request(), 200, InterruptedBody("a".encodeToByteArray()))
            } else {
                response(chain.request(), 206, "bc".toResponseBody()).newBuilder()
                    .header("Content-Range", "bytes 1-2/3").build()
            }
        }.build()
        val target = File(temporaryFolder.root, "resume.bin")

        assertEquals(ArtifactDownloadResult.Verified, VerifiedArtifactDownloader(client, NoopLogger, 0).fetch(abcArtifact, target, InstallLogSink.None))
        assertEquals(listOf(null, "bytes=1-"), requested.map { it.header("Range") })
        assertEquals("abc", target.readText())
    }

    @Test
    fun ignoredRangeRestartsFromZeroInsteadOfAppendingFullBody() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls++
            if (calls == 1) response(chain.request(), 200, InterruptedBody("a".encodeToByteArray()))
            else response(chain.request(), 200, "abc".toResponseBody())
        }.build()
        val target = File(temporaryFolder.root, "restart.bin")

        assertEquals(ArtifactDownloadResult.Verified, VerifiedArtifactDownloader(client, NoopLogger, 0).fetch(abcArtifact, target, InstallLogSink.None))
        assertEquals("abc", target.readText())
        assertEquals(3L, target.length())
    }

    @Test
    fun invalidResumedRangesFallBackWithNoCrossSourcePrefix() = runBlocking {
        for ((index, range) in listOf("bytes 0-1/3", "bytes 1-2/4", "bytes 1-1/3", "garbage").withIndex()) {
            val requests = mutableListOf<Request>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                requests += request
                when (requests.size) {
                    1 -> response(request, 200, InterruptedBody("a".encodeToByteArray()))
                    2 -> response(request, 206, "bc".toResponseBody()).newBuilder().header("Content-Range", range).build()
                    else -> response(request, 200, "abc".toResponseBody())
                }
            }.build()
            val target = File(temporaryFolder.root, "invalid-range-$index.bin")
            val artifact = abcArtifact.copy(fallbackUrls = listOf("https://fallback.invalid/a"))

            assertEquals(ArtifactDownloadResult.Verified, VerifiedArtifactDownloader(client, NoopLogger, 0).fetch(artifact, target, InstallLogSink.None))
            assertEquals(listOf(null, "bytes=1-", null), requests.map { it.header("Range") })
            assertEquals("abc", target.readText())
        }
    }

    @Test
    fun resumedContentStillRequiresWholeFileDigest() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (++calls == 1) response(chain.request(), 200, InterruptedBody("x".encodeToByteArray()))
            else response(chain.request(), 206, "bc".toResponseBody()).newBuilder().header("Content-Range", "bytes 1-2/3").build()
        }.build()
        val target = File(temporaryFolder.root, "bad-resume.bin")

        assertEquals(ArtifactDownloadResult.Failed(InstallFailure.ChecksumMismatch(abcArtifact.url)),
            VerifiedArtifactDownloader(client, NoopLogger, 0).fetch(abcArtifact, target, InstallLogSink.None))
        assertFalse(target.exists())
    }

    @Test
    fun unsolicitedPartialResponseIsRejected() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            response(chain.request(), 206, "abc".toResponseBody()).newBuilder().header("Content-Range", "bytes 0-2/3").build()
        }.build()
        val target = File(temporaryFolder.root, "unsolicited.bin")

        assertTrue(VerifiedArtifactDownloader(client, NoopLogger, 0).fetch(abcArtifact, target, InstallLogSink.None) is ArtifactDownloadResult.Failed)
        assertFalse(target.exists())
    }

    @Test
    fun packageManagersBoundNetworkWaitAndLogMirrorSelection() {
        val apt = DebianEnvironmentInstaller.aptMirrorScript()
        val apk = AlpineEnvironmentInstaller.apkMirrorScript()
        assertTrue(apt.contains("Acquire::http::Timeout=20"))
        assertTrue(apt.contains("Acquire::https::Timeout=20"))
        assertTrue(apt.contains("APT mirror:"))
        assertTrue(apk.contains("apk --timeout 20"))
        assertTrue(apk.contains("APK mirror:"))
    }

    @Test
    fun midTransferDisconnectRetriesSameSourceOnce() = runBlocking {
        val requested = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requested += request.url.host
                if (requested.size == 1) {
                    response(request, 200, InterruptedBody("a".encodeToByteArray()))
                } else {
                    response(request, 200, "abc".encodeToByteArray().toResponseBody())
                }
            }
            .build()
        val log = RecordingSink()
        val target = File(temporaryFolder.root, abcArtifact.fileName)

        val result = VerifiedArtifactDownloader(client, NoopLogger, retryDelayMillis = 0).fetch(abcArtifact, target, log)

        assertEquals(ArtifactDownloadResult.Verified, result)
        assertEquals(listOf("official.invalid", "official.invalid"), requested)
        assertEquals("abc", target.readText())
        assertTrue(log.lines.any { it.contains("retrying the same source once") })
    }

    @Test
    fun connectFailureMovesToNextSourceWithoutRetrying() = runBlocking {
        val requested = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                requested += request.url.host
                if (request.url.host == "official.invalid") throw IOException("connection refused")
                response(request, 200, "abc".encodeToByteArray().toResponseBody())
            }
            .build()
        val artifact = abcArtifact.copy(fallbackUrls = listOf("https://fallback.invalid/fixture.bin"))
        val target = File(temporaryFolder.root, artifact.fileName)

        val result = VerifiedArtifactDownloader(client, NoopLogger, retryDelayMillis = 0)
            .fetch(artifact, target, InstallLogSink.None)

        assertEquals(ArtifactDownloadResult.Verified, result)
        assertEquals(listOf("official.invalid", "fallback.invalid"), requested)
    }

    @Test
    fun allSourcesFailingReportsCountAndLastRealCause() = runBlocking {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain -> response(chain.request(), 502, ByteArray(0).toResponseBody()) }
            .build()
        val artifact = abcArtifact.copy(
            preferredUrls = listOf("https://mirror.invalid/fixture.bin"),
            fallbackUrls = listOf("https://fallback.invalid/fixture.bin"),
        )
        val log = RecordingSink()
        val target = File(temporaryFolder.root, artifact.fileName)

        val result = VerifiedArtifactDownloader(client, NoopLogger, retryDelayMillis = 0).fetch(artifact, target, log)

        assertEquals(
            ArtifactDownloadResult.Failed(
                InstallFailure.AllSourcesFailed(3, InstallFailure.Http(502, "https://fallback.invalid/fixture.bin")),
            ),
            result,
        )
        assertFalse(target.exists())
        assertEquals(3, log.lines.count { it.startsWith("GET ") })
        assertEquals(3, log.lines.count { it.contains("HTTP 502") })
    }

    @Test
    fun checksumMismatchIsReportedAndNotRetriedOnSameSource() = runBlocking {
        var calls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls++
                response(chain.request(), 200, "abd".encodeToByteArray().toResponseBody())
            }
            .build()
        val target = File(temporaryFolder.root, abcArtifact.fileName)

        val result = VerifiedArtifactDownloader(client, NoopLogger, retryDelayMillis = 0)
            .fetch(abcArtifact, target, InstallLogSink.None)

        assertEquals(1, calls)
        assertEquals(
            ArtifactDownloadResult.Failed(InstallFailure.ChecksumMismatch(abcArtifact.url)),
            result,
        )
    }

    @Test
    fun githubMirrorsKeepOfficialUrlAsSuffixInOrder() {
        val official = "https://github.com/owner/repo/releases/download/v1/file.tar.xz"
        val candidates = GithubReleaseMirrors.candidates(official)

        assertEquals(GithubReleaseMirrors.PREFIXES.size, candidates.size)
        assertTrue(GithubReleaseMirrors.PREFIXES.size > 1)
        assertTrue(candidates.all { it.endsWith(official) && it.startsWith("https://") })
        assertEquals(GithubReleaseMirrors.PREFIXES.first() + official, candidates.first())
    }

    @Test
    fun loopbackProxyGetsDirectFallback() {
        val loopback = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 7890))
        val selector = LoopbackProxyFallbackSelector(FixedSelector(listOf(loopback)))

        assertEquals(listOf(loopback, Proxy.NO_PROXY), selector.select(URI("https://example.invalid/")))
    }

    @Test
    fun remoteProxyIsLeftUnchanged() {
        val remote = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.example.invalid", 8080))
        val selector = LoopbackProxyFallbackSelector(FixedSelector(listOf(remote)))

        assertEquals(listOf(remote), selector.select(URI("https://example.invalid/")))
    }

    @Test
    fun missingDelegateMeansDirect() {
        assertEquals(listOf(Proxy.NO_PROXY), LoopbackProxyFallbackSelector(null).select(URI("https://example.invalid/")))
        assertEquals(
            listOf(Proxy.NO_PROXY),
            LoopbackProxyFallbackSelector(FixedSelector(emptyList())).select(URI("https://example.invalid/")),
        )
    }

    @Test
    fun aptUpdateToleratesUnreachableSecurityIndex() {
        val script = DebianEnvironmentInstaller.aptMirrorScript()

        assertTrue(script.contains("eta_apt update || continue"))
        assertFalse(script.contains("eta_apt --error-on=any update"))
    }

    @Test
    fun installOutputIsCleanedForTheLog() {
        assertEquals("ok done", InstallOutputText.sanitize("\u001B[32mok\u001B[0m done\r"))
        assertEquals("a    b", InstallOutputText.sanitize("a\tb\u0007"))
        val long = InstallOutputText.sanitize("x".repeat(1_000))
        assertEquals(402, long.length)
        assertTrue(long.endsWith(" …"))
    }

    private fun response(request: Request, code: Int, body: ResponseBody): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 200) "OK" else "Failed")
            .body(body)
            .build()

    /** 先给出一段字节，再像连接被重置那样抛出 IOException。 */
    private class InterruptedBody(private val prefix: ByteArray) : ResponseBody() {
        override fun contentType(): MediaType? = null
        override fun contentLength(): Long = -1L
        override fun source(): BufferedSource = object : Source {
            private var sent = false

            override fun read(sink: Buffer, byteCount: Long): Long {
                if (!sent) {
                    sent = true
                    sink.write(prefix)
                    return prefix.size.toLong()
                }
                throw IOException("connection reset")
            }

            override fun timeout(): Timeout = Timeout.NONE
            override fun close() = Unit
        }.buffer()
    }

    private class RecordingSink : InstallLogSink {
        val lines = mutableListOf<String>()
        override fun line(text: String) {
            lines += text
        }
    }

    private class FixedSelector(private val proxies: List<Proxy>) : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> = proxies
        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    private object NoopLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
