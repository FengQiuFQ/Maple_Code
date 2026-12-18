package io.github.mangi.eta.agent.widget

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.ByteArrayInputStream
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** 检查完全离线。展示时也只向本卡片已登记的媒体槽返回数据，不把网络请求交给 WebView。 */
internal object InlineWidgetSandbox {
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            blockNetworkLoads = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            textZoom = 100
            mediaPlaybackRequiresUserGesture = true
            setGeolocationEnabled(false)
            cacheMode = WebSettings.LOAD_NO_CACHE
        }
        // Optional rendering preference: some framework/provider pairs advertise it but reject
        // the setter. A theme hint must not prevent the entire offline runtime from starting.
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                WebSettingsCompat.setAlgorithmicDarkeningAllowed(view.settings, false)
            }
        }
        view.setBackgroundColor(Color.TRANSPARENT)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        view.overScrollMode = View.OVER_SCROLL_NEVER
        view.isLongClickable = false
        view.setOnLongClickListener { true }
        view.isHapticFeedbackEnabled = false
    }

    fun load(view: WebView, html: String) {
        view.loadDataWithBaseURL(InlineWidgetDocument.BASE_URL, html, "text/html", "utf-8", null)
    }

    class Client(
        private val onRenderGone: () -> Unit,
        links: Map<String, InlineWidgetMedia.Link> = emptyMap(),
        private val onPageReady: (WebView) -> Unit = {},
    ) : WebViewClient() {
        private val media = links.takeIf { it.isNotEmpty() }?.let { WidgetMediaLoader(it) }

        fun release() {
            media?.close()
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

        override fun onPageFinished(view: WebView, url: String?) = onPageReady(view)

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            // Some providers route loadDataWithBaseURL's inline document through this callback.
            // It is local data, not a network load; blocking it replaces the sandbox with an error page.
            if (request.isForMainFrame && request.url.scheme == "data") return null
            if (media == null || request.isForMainFrame || request.method != "GET") return blocked()
            val range = request.requestHeaders.entries.firstOrNull { it.key.equals("Range", ignoreCase = true) }?.value
            val stream = try {
                media.open(request.url.toString(), range)
            } catch (_: Exception) {
                null
            } ?: return blocked()
            return WebResourceResponse(
                stream.mime, null, stream.status, if (stream.status == 206) "Partial Content" else "OK",
                stream.headers, stream.data,
            )
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
            onRenderGone()
            return true
        }
    }

    private fun blocked() = WebResourceResponse(
        "text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)),
    )
}

/**
 * 用离屏 WebView 预跑图示：与聊天卡片相同的宽度、沙箱和宿主脚本，自动拨动所有控件后收集错误。
 * 同一时间只跑一个检查；本机无法检查（没有 WebView、渲染进程退出、页面没加载）时返回 UNVERIFIED。
 */
internal class WebViewInlineWidgetVerifier(context: Context) : InlineWidgetVerifier {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun verify(code: String, cancelled: () -> Boolean): InlineWidgetCheck = synchronized(lock) {
        runCheck(code, cancelled)
    }

    private fun runCheck(code: String, cancelled: () -> Boolean): InlineWidgetCheck {
        val dark = (appContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val html = InlineWidgetDocument.build(code, InlineWidgetTheme.fallback(dark), InlineWidgetDocument.Mode.Check).html
        val report = CompletableFuture<String>()
        val progress = InlineWidgetCheckProgress(SystemClock.elapsedRealtime())
        val consoleErrors = Collections.synchronizedList(mutableListOf<String>())
        var host: InlineWidgetCheckHost? = null
        mainHandler.post {
            if (report.isDone) return@post
            try {
                val metrics = appContext.resources.displayMetrics
                val stage = InlineWidgetCheckHost(appContext, cardWidthDp(metrics.widthPixels / metrics.density))
                host = stage
                val view = stage.view
                view.addJavascriptInterface(CheckBridge(report, progress), InlineWidgetDocument.BRIDGE_NAME)
                view.webViewClient = InlineWidgetSandbox.Client(
                    onRenderGone = {
                        report.completeExceptionally(IllegalStateException("renderer gone"))
                    },
                    onPageReady = { it.evaluateJavascript("window.__maple&&window.__maple.ready()", null) },
                )
                view.webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR && consoleErrors.size < 16) {
                            consoleErrors += message.message()
                        }
                        return true
                    }
                }
                InlineWidgetSandbox.load(view, html)
            } catch (throwable: Throwable) {
                report.completeExceptionally(throwable)
            }
        }
        try {
            val json = awaitReport(report, progress, cancelled)
                ?: return InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED, detail = "cancelled")
            return InlineWidgetCheck.fromReport(json, synchronized(consoleErrors) { consoleErrors.toList() })
        } catch (_: TimeoutException) {
            AndroidAgentLogger.warn("Inline widget check timed out: stage=${progress.stage}")
            return InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED,
                detail = "WebView check timed out during ${progress.stage}; no script error was established")
        } catch (failure: Exception) {
            val cause = failure.cause ?: failure
            AndroidAgentLogger.warn("Inline widget check unavailable: stage=${progress.stage} type=${cause.safeLogType()}")
            return InlineWidgetCheck(InlineWidgetCheck.Status.UNVERIFIED,
                detail = "WebView did not complete ${progress.stage}: ${cause.safeLogType()}")
        } finally {
            report.cancel(false)
            mainHandler.post {
                host?.close()
                host = null
            }
        }
    }

    /** 等到报告、取消（返回 null）或超时（抛出 [TimeoutException]）。 */
    private fun awaitReport(report: CompletableFuture<String>, progress: InlineWidgetCheckProgress, cancelled: () -> Boolean): String? {
        while (true) {
            if (cancelled()) return null
            val remaining = progress.remainingMillis(SystemClock.elapsedRealtime())
            if (remaining <= 0) throw TimeoutException()
            try {
                return report.get(minOf(remaining, POLL_MS), TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                // 继续等待，期间检查取消。
            }
        }
    }

    /** 只接收报告；尺寸、区域和 sendPrompt 在检查中没有意义。 */
    private class CheckBridge(private val report: CompletableFuture<String>, private val progress: InlineWidgetCheckProgress) {
        @JavascriptInterface fun onReport(json: String) { report.complete(json.take(32_768)) }
        @JavascriptInterface fun onSize(@Suppress("UNUSED_PARAMETER") value: String) = Unit
        @JavascriptInterface fun onRegions(@Suppress("UNUSED_PARAMETER") value: String) = Unit
        @JavascriptInterface fun onError(@Suppress("UNUSED_PARAMETER") value: String) = Unit
        @JavascriptInterface fun onReady(value: String) { progress.ready(value, SystemClock.elapsedRealtime()) }
        @JavascriptInterface fun sendPrompt(@Suppress("UNUSED_PARAMETER") value: String) = Unit
    }

    companion object {
        private val lock = Any()
        private const val POLL_MS = 100L

        /** 与聊天卡片的内容宽度一致：屏宽减去卡片外边距与内边距，平板上限 720dp。 */
        fun cardWidthDp(screenWidthDp: Float): Float =
            (screenWidthDp.coerceAtMost(MAX_CHAT_WIDTH_DP) - CARD_HORIZONTAL_INSET_DP).coerceAtLeast(MIN_CARD_WIDTH_DP)

        const val CARD_HORIZONTAL_INSET_DP = 48f
        private const val MAX_CHAT_WIDTH_DP = 768f
        private const val MIN_CARD_WIDTH_DP = 240f
    }
}
