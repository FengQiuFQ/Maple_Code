package io.github.mangi.eta.ui.screens.account

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 账户相关网页（第三方登录、支付网关）的回调。所有判断交给页面：
 * [onNavigate] 对主框架导航返回 true 表示拦下不加载；[onError] 收到的是可直接展示的原因。
 */
internal class MapleWebCallbacks(
    val onNavigate: (view: WebView, url: String) -> Boolean,
    val onError: (message: String) -> Unit,
    val onProgress: (percent: Int) -> Unit,
)

/**
 * 应用内网页：只做账户流程需要的事。不开放文件与内容访问、不允许混合内容、不开新窗口；
 * 主框架的每次导航（含服务端重定向）先交给 [MapleWebCallbacks.onNavigate] 判断，
 * 加载失败、证书错误、HTTP 错误都以真实原因回报，证书错误一律中止，不提供“继续访问”。
 *
 * [onCreated] 在 WebView 创建后调用一次，由页面发起第一次加载。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun MapleAccountWebView(
    callbacks: MapleWebCallbacks,
    progress: Int,
    onCreated: (WebView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val current by rememberUpdatedState(callbacks)
    val background = MiuixTheme.colorScheme.surface.toArgb()
    val shownProgress by animateMapleProgress(progress / FULL_PROGRESS)
    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    // 深色模式下先铺页面底色，网页内容出来之前不闪白。
                    setBackgroundColor(background)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        setSupportMultipleWindows(false)
                        javaScriptCanOpenWindowsAutomatically = false
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return !request.url.isWeb()
                            return current.onNavigate(view, request.url.toString())
                        }

                        // POST 表单之后的跳转不一定经过 shouldOverrideUrlLoading，页面开始加载时再判断一次。
                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                            if (current.onNavigate(view, url)) view.stopLoading()
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (!request.isForMainFrame) return
                            val description = error.description?.toString()?.takeIf { it.isNotBlank() }
                                ?: error.errorCode.toString()
                            current.onError(
                                view.context.getString(
                                    R.string.maple_account_web_load_failed,
                                    request.url.host.orEmpty(),
                                    description,
                                ),
                            )
                        }

                        override fun onReceivedHttpError(
                            view: WebView,
                            request: WebResourceRequest,
                            errorResponse: WebResourceResponse,
                        ) {
                            if (!request.isForMainFrame) return
                            current.onError(
                                view.context.getString(
                                    R.string.maple_account_web_http_failed,
                                    request.url.host.orEmpty(),
                                    errorResponse.statusCode,
                                ),
                            )
                        }

                        @SuppressLint("WebViewClientOnReceivedSslError")
                        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                            handler.cancel()
                            val host = runCatching { Uri.parse(error.url).host }.getOrNull().orEmpty()
                            current.onError(
                                view.context.getString(
                                    R.string.maple_account_web_ssl_failed,
                                    host,
                                    sslReason(view.context, error.primaryError),
                                ),
                            )
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            current.onProgress(newProgress)
                        }
                    }
                    onCreated(this)
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { view ->
                view.stopLoading()
                view.destroy()
            },
        )
        // 加载中在顶部显示真实进度；加载完收起。
        MapleExpand(visible = progress in 1 until FULL_PROGRESS.toInt(), modifier = Modifier.align(Alignment.TopCenter)) {
            LinearProgressIndicator(progress = { shownProgress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun Uri.isWeb(): Boolean = scheme == "https" || scheme == "http"

/** 证书错误类别：系统只给出类别码，这里转成说明。 */
private fun sslReason(context: Context, primaryError: Int): String = context.getString(
    when (primaryError) {
        SslError.SSL_UNTRUSTED -> R.string.maple_account_web_ssl_untrusted
        SslError.SSL_EXPIRED -> R.string.maple_account_web_ssl_expired
        SslError.SSL_IDMISMATCH -> R.string.maple_account_web_ssl_mismatch
        SslError.SSL_NOTYETVALID -> R.string.maple_account_web_ssl_not_yet_valid
        SslError.SSL_DATE_INVALID -> R.string.maple_account_web_ssl_date_invalid
        else -> R.string.maple_account_web_ssl_invalid
    },
)

private const val FULL_PROGRESS = 100f
