package io.github.mangi.eta.data.account

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** 账户接口测试用的本地服务端：按 "方法 路径" 注册响应，并记录每个请求的关键请求头与请求体。 */
internal class MapleAccountServerFixture : AutoCloseable {
    data class Seen(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val authorization: String?,
        val userId: String?,
        val sessionId: String?,
        val userAgent: String?,
        val origin: String?,
        val cookie: String?,
        val body: String,
        val securityProof: String? = null,
        val turnstileToken: String? = null,
        val capToken: String? = null,
        val attestationToken: String? = null,
    )

    data class Reply(val status: Int, val body: String, val headers: List<Pair<String, String>> = emptyList())

    val requests: MutableList<Seen> = Collections.synchronizedList(mutableListOf())
    private val routes = ConcurrentHashMap<String, (Seen) -> Reply>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val executor = Executors.newCachedThreadPool()

    val url: HttpUrl

    init {
        server.executor = executor
        server.createContext("/") { exchange ->
            val seen = Seen(
                method = exchange.requestMethod,
                path = exchange.requestURI.path,
                query = parseQuery(exchange.requestURI.rawQuery),
                authorization = exchange.requestHeaders.getFirst("Authorization"),
                userId = exchange.requestHeaders.getFirst("New-Api-User"),
                sessionId = exchange.requestHeaders.getFirst("X-Auth-Session"),
                userAgent = exchange.requestHeaders.getFirst("User-Agent"),
                origin = exchange.requestHeaders.getFirst("Origin"),
                cookie = exchange.requestHeaders.getFirst("Cookie"),
                body = exchange.requestBody.readBytes().toString(Charsets.UTF_8),
                securityProof = exchange.requestHeaders.getFirst("X-Security-Proof"),
                turnstileToken = exchange.requestHeaders.getFirst("X-Turnstile-Token"),
                capToken = exchange.requestHeaders.getFirst("X-Cap-Token"),
                attestationToken = exchange.requestHeaders.getFirst("X-Maple-Attestation"),
            )
            requests += seen
            val reply = routes["${seen.method} ${seen.path}"]?.invoke(seen)
                ?: Reply(404, """{"success":false,"message":"no route"}""")
            reply.headers.forEach { (name, value) -> exchange.responseHeaders.add(name, value) }
            exchange.responseHeaders.add("Content-Type", "application/json")
            val bytes = reply.body.toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(reply.status, if (bytes.isEmpty()) -1L else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        url = "http://127.0.0.1:${server.address.port}/".toHttpUrl()
    }

    fun on(method: String, path: String, reply: (Seen) -> Reply) {
        routes["$method $path"] = reply
    }

    fun ok(method: String, path: String, data: String) = on(method, path) { success(data) }

    fun seen(method: String, path: String): List<Seen> =
        synchronized(requests) { requests.filter { it.method == method && it.path == path } }

    fun api(cookieJar: MapleCookieJar = MapleCookieJar()): MapleAccountApi =
        MapleAccountApi(baseUrl = url, cookieJar = cookieJar, baseClient = OkHttpClient())

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    companion object {
        fun success(data: String) = Reply(200, """{"success":true,"message":"","data":$data}""")

        fun rejected(message: String) = Reply(200, """{"success":false,"message":"$message"}""")

        const val STATUS = """{"quota_per_unit":500000,"quota_display_type":"USD","display_in_currency":true,
            "usd_exchange_rate":1,"checkin_enabled":true,"default_use_auto_group":true,"turnstile_check":false,
            "email_verification":true,"register_enabled":true,"password_register_enabled":true,
            "password_login_encryption_enabled":false}"""

        const val USER = """{"id":7,"username":"maple","display_name":"Maple","email":"m@example.com",
            "group":"default","quota":1000000,"used_quota":250000,"request_count":12}"""

        const val GROUPS = """{"default":{"desc":"Default","ratio":1},"auto":{"desc":"Auto","ratio":"自动"}}"""

        fun signed(token: String, sid: String = "sid-1") =
            """{"user":{"id":7,"username":"maple"},"access_token":"$token","access_expires_at":4102444800,
            "session":{"sid":"$sid"}}"""

        private fun parseQuery(raw: String?): Map<String, String> =
            raw.orEmpty().split('&').filter { it.isNotEmpty() }.associate { pair ->
                val name = pair.substringBefore('=')
                val value = pair.substringAfter('=', "")
                URLDecoder.decode(name, Charsets.UTF_8) to URLDecoder.decode(value, Charsets.UTF_8)
            }
    }
}
