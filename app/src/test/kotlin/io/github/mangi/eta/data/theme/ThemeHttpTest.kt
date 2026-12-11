package io.github.mangi.eta.data.theme

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThemeHttpTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private class MemoryStore : SukisuCredentialStore {
        val values = mutableMapOf<String, String>()

        override fun read(key: String): String? = values[key]

        override fun write(key: String, value: String) {
            values[key] = value
        }

        override fun remove(key: String) {
            values.remove(key)
        }
    }

    private fun token(prefix: String, n: Int) = prefix + n.toString(16).padStart(64, '0')

    private fun credentialJson(n: Int, expiresAt: Long, refreshAfter: Long = expiresAt - 120) =
        """{"accessToken":"${token("sa_", n)}","refreshToken":"${token("sr_", n)}","expiresAt":$expiresAt,
            "refreshAfter":$refreshAfter,"refreshExpiresAt":${expiresAt + 100_000}}"""

    /** 拦截所有请求、按顺序回放响应的假网络。 */
    private class FakeServer(val handler: (Request) -> Response) : Interceptor {
        val requests = CopyOnWriteArrayList<Request>()

        override fun intercept(chain: Interceptor.Chain): Response {
            requests += chain.request()
            return handler(chain.request())
        }
    }

    private fun response(request: Request, code: Int, body: ByteArray = ByteArray(0), headers: Map<String, String> = emptyMap()) =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("x")
            .apply { headers.forEach { (name, value) -> header(name, value) } }
            .body(body.toResponseBody("application/octet-stream".toMediaType()))
            .build()

    private fun client(server: FakeServer) = OkHttpClient.Builder()
        .addInterceptor(server)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val base = "https://themes.oddnexus.top/"

    @Test
    fun deviceAccessRegistersReusesRefreshesAndReregisters() = runBlocking {
        var now = 1_000L
        val store = MemoryStore()
        val access = SukisuDeviceAccess(store, now = { now })
        val calls = mutableListOf<String>()
        var next = 1
        var refreshCode = 200
        val exchange = SukisuDeviceAccess.Exchange { request ->
            val path = request.url.encodedPath
            calls += path
            if (path.endsWith("refresh") && refreshCode != 200) return@Exchange refreshCode to "{}"
            200 to credentialJson(next++, expiresAt = now + 900)
        }

        val first = access.token(base, exchange = exchange)
        assertEquals(token("sa_", 1), first)
        assertEquals(listOf("/client/access"), calls)

        // 未到 refreshAfter：直接复用。
        assertEquals(first, access.token(base, exchange = exchange))
        assertEquals(1, calls.size)

        // 过了 refreshAfter：刷新。
        now += 800
        val refreshed = access.token(base, exchange = exchange)
        assertEquals(token("sa_", 2), refreshed)
        assertEquals("/client/refresh", calls.last())

        // 被拒的旧令牌已被轮换：直接返回新令牌，不再请求。
        assertEquals(refreshed, access.token(base, rejectedToken = first, exchange = exchange))
        assertEquals(2, calls.size)

        // 当前令牌被拒：刷新；刷新 401 → 丢弃凭据重新申请。
        refreshCode = 401
        val reissued = access.token(base, rejectedToken = refreshed, exchange = exchange)
        assertEquals(token("sa_", 3), reissued)
        assertEquals(listOf("/client/refresh", "/client/access"), calls.takeLast(2))
        assertTrue(store.values.values.single().contains(token("sa_", 3)))
    }

    @Test
    fun deviceAccessDeniedIsReported() = runBlocking {
        val access = SukisuDeviceAccess(MemoryStore())
        try {
            access.token(base) { 403 to """{"ok":false}""" }
            fail("expected ACCESS_DENIED")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.ACCESS_DENIED, error.reason)
            assertEquals("HTTP 403", error.detail)
        }
    }

    private fun httpWith(server: FakeServer, now: () -> Long = { 1_000L }): ThemeHttp {
        val access = SukisuDeviceAccess(MemoryStore(), now = now)
        val origin = base.toHttpUrl()
        return ThemeHttp(client(server), access) { url: HttpUrl ->
            base.takeIf { ThemeCatalogParser.sameOrigin(origin, url) }
        }
    }

    @Test
    fun tokenIsSentOnlyToSameOriginAndNotAcrossRedirects() = runBlocking {
        var issued = 0
        val server = FakeServer { request ->
            when {
                request.url.encodedPath == "/client/access" ->
                    response(request, 200, credentialJson(++issued, expiresAt = 1_900).toByteArray())
                request.url.host == "themes.oddnexus.top" && request.url.encodedPath == "/themes/a.sukisu" ->
                    response(request, 302, headers = mapOf("Location" to "https://cnb.cool/files/a.sukisu"))
                request.url.host == "cnb.cool" -> response(request, 200, "PAYLOAD".toByteArray())
                else -> response(request, 404)
            }
        }
        val http = httpWith(server)

        val body = http.get("${base}themes/a.sukisu") { it.body.string() }

        assertEquals("PAYLOAD", body)
        val content = server.requests.filter { it.url.encodedPath != "/client/access" }
        assertEquals(token("sa_", 1), content[0].header(SukisuDeviceAccess.HEADER))
        assertEquals("cnb.cool", content[1].url.host)
        assertNull(content[1].header(SukisuDeviceAccess.HEADER))
        // 设备访问请求本身带固定头。
        val accessRequest = server.requests.first { it.url.encodedPath == "/client/access" }
        assertEquals("SukiSUThemeAdmin", accessRequest.header("X-Requested-With"))
        assertEquals("no-store", accessRequest.header("Cache-Control"))
        assertNull(accessRequest.header(SukisuDeviceAccess.HEADER))
    }

    @Test
    fun otherHostsNeverReceiveToken() = runBlocking {
        val server = FakeServer { request -> response(request, 200, "[]".toByteArray()) }
        val http = httpWith(server)

        http.get("https://folk.mysqil.com/api/themes") { it.body.string() }

        assertEquals(1, server.requests.size)
        assertNull(server.requests.single().header(SukisuDeviceAccess.HEADER))
    }

    @Test
    fun unauthorizedRefreshesOnceThenFails() = runBlocking {
        var issued = 0
        val server = FakeServer { request ->
            when (request.url.encodedPath) {
                "/client/access", "/client/refresh" ->
                    response(request, 200, credentialJson(++issued, expiresAt = 1_900).toByteArray())
                else -> response(request, 401)
            }
        }
        val http = httpWith(server)

        try {
            http.get("${base}catalog.json") { it.code }
            fail("expected ACCESS_DENIED")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.ACCESS_DENIED, error.reason)
        }
        val tokens = server.requests.filter { it.url.encodedPath == "/catalog.json" }.map { it.header(SukisuDeviceAccess.HEADER) }
        assertEquals(listOf(token("sa_", 1), token("sa_", 2)), tokens)
    }

    @Test
    fun redirectsAreLimitedAndMustStayHttps() = runBlocking {
        val loop = FakeServer { request ->
            response(request, 302, headers = mapOf("Location" to "https://example.com/next${request.url.encodedPath.length}"))
        }
        try {
            httpWith(loop).get("https://example.com/start") { it.code }
            fail("expected redirect failure")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.NETWORK, error.reason)
        }
        assertEquals(ThemeHttp.MAX_REDIRECTS + 1, loop.requests.size)

        val downgrade = FakeServer { request -> response(request, 301, headers = mapOf("Location" to "http://example.com/x")) }
        try {
            httpWith(downgrade).get("https://example.com/start") { it.code }
            fail("expected redirect failure")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.NETWORK, error.reason)
        }
    }

    @Test
    fun downloaderResumesWithRangeAndVerifiesChecksum() = runBlocking {
        val payload = ByteArray(10_000) { (it % 251).toByte() }
        val sha = with(ThemeHash) { java.security.MessageDigest.getInstance("SHA-256").digest(payload).toHex() }
        val server = FakeServer { request ->
            val range = request.header("Range")
            if (range == null) {
                response(request, 200, payload, mapOf("ETag" to "\"v1\""))
            } else {
                val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
                response(
                    request,
                    206,
                    payload.copyOfRange(start, payload.size),
                    mapOf("ETag" to "\"v1\"", "Content-Range" to "bytes $start-${payload.size - 1}/${payload.size}"),
                )
            }
        }
        val directory = temporaryFolder.newFolder("downloads")
        val downloader = ThemeDownloader(httpWith(server), directory)
        val theme = StoreTheme(
            key = "k1",
            sourceId = "finasu",
            id = "1",
            name = "T",
            author = "",
            version = "1",
            description = "",
            downloadUrls = listOf("https://example.com/t.fpt"),
            sha256 = sha,
            sizeBytes = payload.size.toLong(),
        )
        // 先留下前 4000 字节与续传状态，模拟上次中断。
        File(directory, "k1.part").writeBytes(payload.copyOf(4000))
        File(directory, "k1.json").writeText("""{"url":"https://example.com/t.fpt","sha256":"$sha","etag":"\"v1\""}""")
        var verifying = false

        val file = downloader.download(theme, maxBytes = 1_000_000) { _, _, isVerifying -> if (isVerifying) verifying = true }

        assertArrayEquals(payload, file.readBytes())
        assertEquals("bytes=4000-", server.requests.single().header("Range"))
        assertEquals("\"v1\"", server.requests.single().header("If-Range"))
        assertTrue(verifying)

        val bad = theme.copy(key = "k2", sha256 = "0".repeat(64))
        try {
            downloader.download(bad, maxBytes = 1_000_000) { _, _, _ -> }
            fail("expected checksum mismatch")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.CHECKSUM_MISMATCH, error.reason)
        }
        assertTrue(!File(directory, "k2.part").exists())

        try {
            downloader.download(theme.copy(key = "k3", sizeBytes = null, sha256 = null), maxBytes = 100) { _, _, _ -> }
            fail("expected too large")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.TOO_LARGE, error.reason)
        }
    }
}
