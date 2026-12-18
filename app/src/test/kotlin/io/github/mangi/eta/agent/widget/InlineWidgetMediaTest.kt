package io.github.mangi.eta.agent.widget

import java.net.InetAddress
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineWidgetMediaTest {
    private val code = """
        <IMG ALT="a > b" SRC="https://media.example.com/img.png?a=1&amp;b=2">
        <video controls poster='https://media.example.com/cover.jpg'>
          <source src=https://media.example.com/movie.mp4 type="video/mp4">
        </video>
        <script>const title = 'duration';</script>
    """.trimIndent()
    private val theme = InlineWidgetTheme.fallback(false)

    @Test
    fun mediaIsScopedToTheDisplayDocumentAndTheSnapshotKeepsOriginalCode() {
        val raw = JSONObject().put("title", "Movie").put("widget_code", code).toString()
        val snapshot = InlineWidgetSnapshot.initial(raw)!!
        assertEquals(code, InlineWidgetSnapshot.decode(snapshot.encode())!!.code)
        val display = InlineWidgetDocument.build(code, theme, InlineWidgetDocument.Mode.Display)
        assertEquals(listOf(false, false, true), display.links.values.map { it.video })
        assertEquals("a=1&b=2", display.links.values.first().url.query)
        assertFalse("media.example.com" in display.html)
        display.links.keys.forEach { assertTrue("/" + it.removePrefix(InlineWidgetDocument.BASE_URL) in display.html) }
        val csp = display.html.substringAfter("Content-Security-Policy\" content=\"").substringBefore('"')
        assertTrue("connect-src 'none'" in csp && "frame-src 'none'" in csp)
        assertFalse(" https:;" in csp)
        assertTrue("img-src data: blob: https://widget.maple.invalid/image/" in csp)
        assertTrue("media-src data: blob: https://widget.maple.invalid/video/" in csp)

        val check = InlineWidgetDocument.build(code, theme, InlineWidgetDocument.Mode.Check)
        assertTrue(check.links.isEmpty())
        assertFalse("media.example.com" in check.html)
        assertTrue("data-maple-preview" in check.html)
        assertFalse("https://widget.maple.invalid/" in check.html)
        listOf(display, check).forEach {
            assertEquals(code.lines().last(), it.html.lines()[it.codeStartLine - 1 + code.lines().lastIndex])
        }
    }

    @Test
    fun svgImageReferencesAndAccessibleTitlesSurviveFullDocumentOrMarkdownWrapping() {
        val svg = """<svg viewBox="0 0 320 180"><title>轨迹</title><image href="https://example.com/a.png"/></svg>"""
        val raw = JSONObject().put("title", "轨迹").put("widget_code", "```html\n$svg\n```").toString()
        val snapshot = InlineWidgetSnapshot.initial(raw)!!
        assertEquals(svg, snapshot.code)
        val display = InlineWidgetDocument.build(snapshot.code, theme, InlineWidgetDocument.Mode.Display)
        assertEquals(1, display.links.size)
        assertTrue("""<image href="/image/0"/>""" in display.html)
        val legacy = InlineWidgetMedia.prepare(svg.replace("href", "xlink:href"))!!
        assertTrue("""xlink:href="/image/0"""" in legacy.html)
    }

    @Test
    fun dnsRejectsNonPublicAnswersAndNumericOrPrivateHostsAreNotAccepted() {
        listOf("0.0.0.0", "127.0.0.1", "10.10.10.10", "169.254.169.254", "172.16.1.1", "192.168.1.1",
            "100.65.1.1", "224.0.0.1", "::", "::1", "fe80::1", "fc00::1", "::ffff:127.0.0.1", "2001:db8::1"
        ).forEach { assertFalse(it, InlineWidgetMedia.publicAddress(InetAddress.getByName(it))) }
        listOf("1.1.1.1", "2606:4700:4700::1111").forEach {
            assertTrue(it, InlineWidgetMedia.publicAddress(InetAddress.getByName(it)))
        }
        listOf("localhost", "localhost.local", "test.localhost", "127.1", "2130706433", "[::1]", "a.example:8443")
            .forEach { assertNull(it, InlineWidgetMedia.publicUrl("https://$it/x")) }
    }

    @Test
    fun onlyKnownSlotsAreFetchedAndVideoSeeksStreamAsPartialContent() {
        val requests = mutableListOf<Request>()
        val links = InlineWidgetMedia.prepare(code)!!.links
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(206).message("Partial Content")
                .header("Content-Range", "bytes 2-4/10").header("Accept-Ranges", "bytes")
                .header("Set-Cookie", "test=true")
                .body("abc".toResponseBody("video/mp4".toMediaType())).build()
        }.build()
        val loader = WidgetMediaLoader(links, client)
        val video = links.keys.last()
        assertNull(loader.open("https://media.example.com/movie.mp4", null))
        assertNull(loader.open("$video?extra=abc", null))
        assertNull(loader.open(video, "bytes=1-2,5-8"))
        assertTrue(requests.isEmpty())
        val result = loader.open(video, "bytes=2-4")!!
        assertEquals(206, result.status)
        assertEquals("bytes 2-4/10", result.headers["Content-Range"])
        assertFalse(result.headers.containsKey("Set-Cookie"))
        assertEquals("abc", result.data.use { it.readBytes().decodeToString() })
        assertEquals("bytes=2-4", requests.single().header("Range"))
        assertNull(requests.single().header("Cookie"))
        assertNull(loader.open(links.keys.first(), "bytes=2-4"))
        loader.close()
        assertNull(loader.open(video, "bytes=2-4"))
    }

    @Test
    fun redirectedImagesAreRevalidatedAndHtmlIsRejected() {
        val links = InlineWidgetMedia.prepare(code)!!.links
        val alias = links.keys.first()
        var destination = "https://cdn.example.com/ok.png"
        var mime = "image/png"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1)
                .body("abc".toResponseBody(mime.toMediaType()))
            if (req.url.host == "media.example.com") {
                response.code(302).message("Found").header("Location", destination)
            } else {
                assertEquals("cdn.example.com", req.url.host)
                response.code(200).message("OK")
            }
            response.build()
        }.build()
        WidgetMediaLoader(links, client).use { loader ->
            assertEquals("abc", loader.open(alias, null)!!.data.use { it.readBytes().decodeToString() })
            mime = "text/html"
            assertNull(loader.open(alias, null))
            mime = "image/png"
            destination = "http://cdn.example.com/insecure"
            assertNull(loader.open(alias, null))
            destination = "https://127.0.0.1/private"
            assertNull(loader.open(alias, null))
        }
    }
}
