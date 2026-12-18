package io.github.mangi.eta.agent.widget

import okhttp3.Call
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** 每张卡片只持有自己的请求，复用匿名连接池，不继承浏览器、模型或账户的请求头。 */
internal class WidgetMediaLoader(
    private val links: Map<String, InlineWidgetMedia.Link>,
    private val calls: Call.Factory = client,
) : Closeable {
    data class Media(val mime: String, val status: Int, val headers: Map<String, String>, val data: InputStream)

    private val active = ConcurrentHashMap.newKeySet<Call>()
    @Volatile private var closed = false

    fun open(alias: String, range: String?): Media? {
        val link = links[alias] ?: return null
        if (closed || range != null && !byteRange.matches(range)) return null
        var url = link.url
        repeat(4) {
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
                .apply { if (range != null) header("Range", range) }.build()
            val call = calls.newCall(request)
            active.add(call)
            var response: Response? = null
            var streaming = false
            try {
                if (closed) return null
                val result = call.execute()
                response = result
                if (result.isRedirect) {
                    val next = url.resolve(result.header("Location") ?: return null) ?: return null
                    url = InlineWidgetMedia.publicUrl(next.toString()) ?: return null
                } else {
                    if (result.code != 200 && result.code != 206) return null
                    val type = result.body.contentType() ?: return null
                    if (type.type != (if (link.video) "video" else "image")) return null
                    val limit = if (link.video) MAX_VIDEO_BYTES else MAX_IMAGE_BYTES
                    val length = result.body.contentLength()
                    if (length == 0L || length > limit) return null
                    val headers = mutableMapOf("Cache-Control" to "no-store", "X-Content-Type-Options" to "nosniff")
                    if (length > 0) headers["Content-Length"] = length.toString()
                    if (result.header("Accept-Ranges") == "bytes") headers["Accept-Ranges"] = "bytes"
                    if (result.code == 206) {
                        val contentRange = result.header("Content-Range") ?: return null
                        val match = partialRange.matchEntire(contentRange) ?: return null
                        val (start, end, total) = match.destructured
                        if (range == null || total.toLong() > limit || end.toLong() >= total.toLong() ||
                            end.toLong() < start.toLong() || length > 0 && end.toLong() - start.toLong() + 1 != length) return null
                        headers["Content-Range"] = contentRange
                    }
                    val source = result.body.byteStream()
                    val data = object : InputStream() {
                        var remaining = limit
                        override fun read(): Int = if (remaining <= 0) -1 else source.read().also { if (it >= 0) remaining-- }
                        override fun read(b: ByteArray, off: Int, len: Int): Int =
                            if (remaining <= 0) -1 else source.read(b, off, minOf(len, remaining)).also { if (it > 0) remaining -= it }
                        override fun close() {
                            active.remove(call)
                            result.close()
                        }
                    }
                    streaming = true
                    return Media("${type.type}/${type.subtype}", result.code, headers, data)
                }
            } finally {
                if (!streaming) {
                    active.remove(call)
                    response?.close()
                }
            }
        }
        return null
    }

    override fun close() {
        closed = true
        active.forEach(Call::cancel)
        active.clear()
    }

    companion object {
        private const val MAX_IMAGE_BYTES = 12 * 1024 * 1024
        private const val MAX_VIDEO_BYTES = 128 * 1024 * 1024
        private val byteRange = Regex("""bytes=(?:\d{1,12}-\d{0,12}|-\d{1,12})""")
        private val partialRange = Regex("""bytes (\d{1,12})-(\d{1,12})/(\d{1,12})""")
        private val client by lazy {
            OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .cookieJar(CookieJar.NO_COOKIES)
                .followRedirects(false)
                .retryOnConnectionFailure(false)
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        Dns.SYSTEM.lookup(hostname).filter(InlineWidgetMedia::publicAddress)
                            .ifEmpty { throw UnknownHostException("No public media address") }
                })
                .build()
        }
    }
}
