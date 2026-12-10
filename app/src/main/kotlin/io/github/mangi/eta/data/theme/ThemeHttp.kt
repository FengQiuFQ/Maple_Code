package io.github.mangi.eta.data.theme

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * 主题商店的 HTTP 访问。
 *
 * - 客户端不自动跟随重定向；这里手动跟随，只接受 HTTPS，最多 5 跳。
 * - SukiSU 设备令牌只加在与令牌站点同源的首个请求上，重定向后的请求一律不带令牌
 *   （站点会把包下载 302 到其它域名）。
 * - 首个请求被 401 拒绝时刷新令牌重试一次，仍被拒报 ACCESS_DENIED。
 * - 协程取消时取消 OkHttp Call，阻塞中的读取随之中断。
 */
internal class ThemeHttp(
    private val client: OkHttpClient,
    private val access: SukisuDeviceAccess,
    /** 返回该地址需要令牌的站点根；不需要令牌时为 null。 */
    private val tokenBaseFor: (HttpUrl) -> String?,
) {
    /** 不带令牌也不跟随重定向的原始请求（设备访问的申请 / 刷新）。 */
    val exchange = SukisuDeviceAccess.Exchange { request ->
        executeCancellable(request) { response ->
            response.code to ThemeFiles.readLimited(response.body.byteStream(), 64L * 1024).toString(Charsets.UTF_8)
        }
    }

    /**
     * GET [url]。[block] 收到最终响应（可能是非 2xx，由调用方判断），在其返回前响应保持打开。
     * [tokenBase] 指定令牌站点根；为 null 时 [autoToken] 决定是否按已知令牌站点自动匹配
     * （自定义来源首次探测时关闭）。
     */
    suspend fun <T> get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        autoToken: Boolean = true,
        tokenBase: String? = null,
        block: suspend (Response) -> T,
    ): T {
        var current = url.toHttpUrlOrNull()
            ?: throw ThemeStoreException(ThemeFailureReason.NETWORK, "Invalid URL")
        if (!current.isHttps) throw ThemeStoreException(ThemeFailureReason.NETWORK, "HTTPS required")
        val base = tokenBase ?: if (autoToken) tokenBaseFor(current) else null
        var token = base?.let { access.token(it, exchange = exchange) }
        var retried = false
        var hops = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val builder = Request.Builder().url(current)
            headers.forEach { (name, value) -> builder.header(name, value) }
            if (token != null) builder.header(SukisuDeviceAccess.HEADER, token)
            val outcome = executeCancellable<HopOutcome<T>>(builder.build()) { response ->
                val location = response.header("Location")
                when {
                    response.code in REDIRECT_CODES && location != null -> {
                        val next = current.resolve(location)
                            ?: throw ThemeStoreException(ThemeFailureReason.NETWORK, "Invalid redirect")
                        HopOutcome.Redirect<T>(next)
                    }
                    response.code == 401 && token != null && !retried -> HopOutcome.Retry<T>()
                    response.code == 401 && token != null -> {
                        throw ThemeStoreException(ThemeFailureReason.ACCESS_DENIED, "HTTP 401")
                    }
                    else -> HopOutcome.Done<T>(block(response))
                }
            }
            when (outcome) {
                is HopOutcome.Done -> return outcome.value
                is HopOutcome.Retry -> {
                    retried = true
                    token = access.token(base!!, rejectedToken = token, exchange = exchange)
                }
                is HopOutcome.Redirect -> {
                    hops++
                    if (hops > MAX_REDIRECTS) throw ThemeStoreException(ThemeFailureReason.NETWORK, "Too many redirects")
                    if (!outcome.url.isHttps) throw ThemeStoreException(ThemeFailureReason.NETWORK, "Redirect to non-HTTPS URL")
                    current = outcome.url
                    // 重定向后的请求不带令牌，即使回到同一站点。
                    token = null
                }
            }
        }
    }

    private sealed interface HopOutcome<T> {
        class Done<T>(val value: T) : HopOutcome<T>

        class Redirect<T>(val url: HttpUrl) : HopOutcome<T>

        class Retry<T> : HopOutcome<T>
    }

    /** 执行请求并在 [block] 中处理响应；协程取消时取消 Call，网络异常归类为 ThemeStoreException。 */
    suspend fun <T> executeCancellable(request: Request, block: suspend (Response) -> T): T = coroutineScope {
        val call = client.newCall(request)
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            call.execute().use { response -> block(response) }
        } catch (error: Throwable) {
            // 取消导致的 IOException 还原为取消。
            currentCoroutineContext().ensureActive()
            throw error.toNetworkFailure()
        } finally {
            watcher.cancel()
        }
    }

    companion object {
        const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)

        /** 非 2xx 响应转为 HTTP 失败（detail 为 "HTTP 503" 之类）。 */
        fun requireSuccess(response: Response) {
            if (!response.isSuccessful) {
                throw ThemeStoreException(ThemeFailureReason.HTTP, "HTTP ${response.code}")
            }
        }
    }
}
