package io.github.mangi.eta.data.account

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * 账户接口专用的 Cookie 存储。
 *
 * 服务端可能只靠 Cookie 维持会话（旧式会话、待两步验证状态、续期 Cookie），所以要随会话一起加密保存；
 * 客户端只发往账户站点，Cookie 也就只在这里出现，不进入推理链路。
 */
internal class MapleCookieJar(private val clock: () -> Long = System::currentTimeMillis) : CookieJar {
    private val cookies = mutableListOf<Cookie>()
    @Volatile
    var epoch = 0L
        private set

    /** 每次内容变化递增，账户层据此判断是否需要重新落盘。 */
    @Volatile
    var revision: Long = 0L
        private set

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val now = clock()
        synchronized(this) {
            cookies.forEach { incoming ->
                this.cookies.removeAll { it.sameSlot(incoming) }
                // 服务端用过期时间删除 Cookie，过期的不再保留。
                if (incoming.expiresAt > now) this.cookies += incoming
            }
            revision++
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = clock()
        return synchronized(this) {
            cookies.removeAll { it.expiresAt <= now }
            cookies.filter { it.matches(url) }
        }
    }

    /** 以 Set-Cookie 格式导出未过期的 Cookie，随会话加密保存。 */
    fun snapshot(): List<String> {
        val now = clock()
        return synchronized(this) { cookies.filter { it.expiresAt > now }.map(Cookie::toString) }
    }

    /** 从 [snapshot] 的结果恢复；无法解析的条目直接丢弃。 */
    fun restore(url: HttpUrl, values: List<String>) {
        val restored = values.mapNotNull { Cookie.parse(url, it) }
        synchronized(this) {
            epoch++
            cookies.clear()
            cookies += restored
            revision++
        }
    }

    fun hasCookies(): Boolean {
        val now = clock()
        return synchronized(this) { cookies.any { it.expiresAt > now } }
    }

    fun clear() {
        synchronized(this) {
            epoch++
            if (cookies.isEmpty()) return
            cookies.clear()
            revision++
        }
    }

    /** 旧登录请求晚到的 Set-Cookie 不进入新登录的 Cookie 集合。 */
    fun forRequest(expectedEpoch: Long? = null): CookieJar {
        val expected = synchronized(this) { expectedEpoch ?: epoch }
        return object : CookieJar {
            override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(this@MapleCookieJar) {
                if (epoch == expected) this@MapleCookieJar.loadForRequest(url) else emptyList()
            }

            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = synchronized(this@MapleCookieJar) {
                if (epoch == expected) this@MapleCookieJar.saveFromResponse(url, cookies)
            }
        }
    }

    override fun toString(): String = "MapleCookieJar(redacted)"

    private fun Cookie.sameSlot(other: Cookie): Boolean =
        name == other.name && domain == other.domain && path == other.path
}
