package io.github.mangi.eta.agent.widget

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.parser.Parser
import java.net.InetAddress

/** 只有原始 HTML 中声明的媒体能出网。保留 JS、SVG 大小写、空白和行号，不序列化整个 DOM。 */
internal object InlineWidgetMedia {
    const val MAX_LINKS = 8
    private const val PREVIEW_IMAGE = "data:image/svg+xml,%3Csvg%20xmlns=%27http://www.w3.org/2000/svg%27%20width=%27320%27%20height=%27180%27/%3E"
    private val mediaTag = Regex("""(?i)<(?:img|image|video|source)\b""")
    private val publicName = Regex("""[a-z0-9.-]+\.[a-z][a-z0-9-]*""")

    data class Link(val url: HttpUrl, val video: Boolean)
    data class Prepared(val html: String, val links: Map<String, Link>)

    fun prepare(code: String, preview: Boolean = false): Prepared? {
        if (!mediaTag.containsMatchIn(code)) return Prepared(code, emptyMap())
        val doc = Parser.htmlParser().setTrackPosition(true).parseInput(code, "")
        val links = linkedMapOf<String, Link>()
        val edits = mutableListOf<Triple<Int, Int, String>>()
        for (element in doc.select("img[src], svg image, video, video > source[src]")) {
            val tag = element.normalName()
            val attributes = when (tag) {
                "video" -> listOf("src", "poster")
                "image" -> listOf("href", "xlink:href")
                else -> listOf("src")
            }
            for (attribute in attributes) {
                val value = element.attr(attribute).trim()
                if (value.isEmpty() || value.startsWith("data:", true) || value.startsWith("blob:", true)) continue
                if (tag == "image" && value.startsWith('#')) continue
                if (links.size >= MAX_LINKS) return null
                val url = publicUrl(value) ?: return null
                val video = (tag == "video" || tag == "source") && attribute == "src"
                val path = (if (video) "video/" else "image/") + links.size
                val range = element.attributes().sourceRange(attribute)
                if (!range.isTracked) return null
                val start = if (preview && video) range.nameRange().startPos() else range.valueRange().startPos()
                val end = range.valueRange().endPos()
                if (start !in 0 until end || end > code.length) return null
                if (preview && video) {
                    // 禁用视频地址，保留属性间空白，维持后续脚本的行号。
                    edits += Triple(start, range.nameRange().endPos(), "data-maple-preview")
                    edits += Triple(range.valueRange().startPos(), end, "offline")
                } else {
                    edits += Triple(start, end, if (preview) PREVIEW_IMAGE else "/$path")
                }
                links[InlineWidgetDocument.BASE_URL + path] = Link(url, video)
            }
        }
        val html = StringBuilder(code)
        for ((start, end, replacement) in edits.sortedByDescending { it.first }) html.replace(start, end, replacement)
        return Prepared(html.toString(), if (preview) emptyMap() else links)
    }

    /** 仅接受有域名的 HTTPS 直链；IP 字面量会跳过 OkHttp 的 DNS 回调，故不接纳。 */
    fun publicUrl(raw: String): HttpUrl? {
        if (!raw.startsWith("https://", true) || raw.length > 8192 || raw.any(Char::isISOControl)) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if (url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
        if (!publicName.matches(url.host) || url.host.endsWith(".local") || url.host.endsWith(".localhost") ||
            url.host.endsWith(".invalid") || url.host.endsWith(".internal")) return null
        return url.newBuilder().fragment(null).build()
    }

    /** 在实际建连所用的 DNS 回调中过滤，避免校验后再解析到内网。 */
    fun publicAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isAnyLocalAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address.map { it.toInt() and 255 }
        val a = bytes[0]
        val b = bytes[1]
        if (bytes.size == 16) {
            return a in 0x20..0x3f && !(a == 0x20 && b == 2) &&
                !(a == 0x20 && b == 1 && (bytes[2] < 2 || (bytes[2] == 0x0d && bytes[3] == 0xb8)))
        }
        return a in 1..223 && !(a == 100 && b in 64..127) &&
            !(a == 192 && (b == 0 || b == 88 && bytes[2] == 99)) &&
            !(a == 198 && (b in 18..19 || b == 51 && bytes[2] == 100)) &&
            !(a == 203 && b == 0 && bytes[2] == 113)
    }
}
