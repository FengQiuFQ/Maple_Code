package io.github.mangi.eta.ui.screens.account

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.view.View
import android.view.ViewGroup
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleHumanVerification
import io.github.mangi.eta.data.account.MapleHumanVerificationRequest
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import java.net.URI
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 只承载验证组件；账户字段留在原生表单，回执只能唤醒绑定的操作。 */
@Composable
internal fun MapleHumanVerificationDialog(
    store: MapleAuthStore,
    onCancel: () -> Unit = store::cancelNativeAction,
) {
    val request = store.humanVerification
    val retained = rememberRetained(request)
    val active = request ?: retained ?: return
    val visible = store.humanVerificationVisible
    var progress by remember(active.nonce) { mutableIntStateOf(0) }
    val shownProgress by animateMapleProgress(progress / 100f)
    val webView = if (request != null) key(request.nonce) {
        rememberHumanVerificationWebView(request, store) { progress = it }
    } else null
    LaunchedEffect(request) {
        if (request != null) {
            val remaining = request.createdAtMillis + MapleHumanVerification.MAX_AGE_MILLIS - System.currentTimeMillis()
            delay(remaining.coerceAtLeast(0L))
            store.failHumanVerification(request, MapleHumanVerificationFailure.Expired)
        }
    }
    val failure = store.humanVerificationFailure
    val error = when (failure) {
        MapleHumanVerificationFailure.Expired -> stringResource(R.string.maple_account_native_check_expired)
        MapleHumanVerificationFailure.Rejected -> stringResource(R.string.maple_account_native_check_failed)
        MapleHumanVerificationFailure.Unsupported -> stringResource(R.string.maple_account_native_check_unsupported)
        is MapleHumanVerificationFailure.Loading -> failure.message
        null -> null
    }
    val height = MapleDimens.ButtonHeight * 4
    if (webView != null && !visible) {
        // 保留真实非零视口和同一 DOM；组件要求交互后再把原实例移入原生弹窗。
        val width = (LocalWindowInfo.current.containerDpSize.width - MapleDimens.CardContentPadding * 2)
            .coerceAtMost(MapleDimens.ButtonHeight * 7)
        Box(Modifier.size(0.dp).clipToBounds()) {
            HumanVerificationWebViewHost(webView, Modifier.requiredSize(width, height), interactive = false)
        }
    }
    GlassDialog(
        show = visible,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_native_check_title),
        summary = stringResource(R.string.maple_account_native_check_summary),
        onDismissRequest = onCancel,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().height(height)) {
                MapleCrossfade(
                    state = error,
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) { message ->
                    if (message != null) {
                        MapleErrorState(
                            message = message,
                            title = stringResource(R.string.maple_account_native_check_title),
                        )
                    } else if (webView != null && visible) {
                        HumanVerificationWebViewHost(webView, Modifier.fillMaxSize())
                    }
                }
                MapleExpand(visible = error == null && progress < 100, modifier = Modifier.align(Alignment.TopCenter)) {
                    Column {
                        LinearProgressIndicator(progress = { shownProgress }, modifier = Modifier.fillMaxWidth())
                        MapleLoadingState(text = stringResource(R.string.maple_account_native_check_loading))
                    }
                }
                MapleExpand(visible = store.retryingHumanVerification, modifier = Modifier.align(Alignment.Center)) {
                    MapleLoadingState(text = stringResource(R.string.maple_account_status_loading))
                }
            }
            DialogActions(
                confirmText = stringResource(R.string.action_retry),
                onCancel = onCancel,
                onConfirm = store::retryHumanVerification,
                confirmEnabled = failure != null && !store.retryingHumanVerification,
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun rememberHumanVerificationWebView(
    request: MapleHumanVerificationRequest,
    store: MapleAuthStore,
    onProgress: (Int) -> Unit,
): WebView {
    val currentStore by rememberUpdatedState(store)
    val currentRequest by rememberUpdatedState(request)
    val background = MiuixTheme.colorScheme.surface.toArgb()
    val context = LocalContext.current
    val resources by rememberUpdatedState(LocalResources.current)
    val currentProgress by rememberUpdatedState(onProgress)
    val webView = remember(request.nonce) { WebView(context) }
    DisposableEffect(webView) {
        webView.apply {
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
            fun fail(message: String) = currentStore.failHumanVerification(
                currentRequest, MapleHumanVerificationFailure.Loading(message),
            )
            fun blockNavigation(url: String): Boolean {
                if (isHumanVerificationPage(currentRequest, url)) return false
                currentStore.failHumanVerification(currentRequest, MapleHumanVerificationFailure.Rejected)
                return true
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, resource: WebResourceRequest): Boolean =
                    if (resource.isForMainFrame) blockNavigation(resource.url.toString())
                    else resource.url.scheme != "https" && resource.url.toString() != "about:blank"

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    if (blockNavigation(url)) view.stopLoading()
                }

                override fun onReceivedError(view: WebView, resource: WebResourceRequest, error: WebResourceError) {
                    if (resource.isForMainFrame) fail(
                        resources.getString(
                            R.string.maple_account_native_check_load_failed,
                            error.description?.toString()?.takeIf { it.isNotBlank() } ?: error.errorCode.toString(),
                        ),
                    )
                }

                override fun onReceivedHttpError(
                    view: WebView, resource: WebResourceRequest, response: WebResourceResponse,
                ) {
                    if (resource.isForMainFrame) fail(
                        resources.getString(R.string.maple_account_native_check_http_failed, response.statusCode),
                    )
                }

                @SuppressLint("WebViewClientOnReceivedSslError")
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel()
                    fail(resources.getString(R.string.maple_account_native_check_ssl_failed))
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) {
                    currentProgress(newProgress)
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.addWebMessageListener(
                    this,
                    "MapleHumanVerification",
                    setOf(MapleBrand.ACCOUNT_BASE_URL),
                ) { _, message, origin, mainFrame, _ ->
                    if (message.type == WebMessageCompat.TYPE_STRING) {
                        message.data?.let { value ->
                            currentStore.receiveHumanVerification(currentRequest, origin.toString(), mainFrame, value)
                        }
                    }
                }
                loadUrl(MapleHumanVerification.verificationUrl(request))
            } else {
                currentStore.failHumanVerification(currentRequest, MapleHumanVerificationFailure.Unsupported)
            }
        }
        onDispose {
            webView.stopLoading()
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                WebViewCompat.removeWebMessageListener(webView, "MapleHumanVerification")
            }
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
    }
    return webView
}

/** 后台与弹窗只交换宿主；WebView、挑战和脚本不重建、不重新加载。 */
@Composable
internal fun HumanVerificationWebViewHost(
    webView: WebView,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
) {
    AndroidView(
        factory = {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView
        },
        update = { view ->
            view.importantForAccessibility = if (interactive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            view.isFocusable = interactive
            view.isFocusableInTouchMode = interactive
        },
        // 生命周期由请求持有；交换宿主时不销毁挑战。
        onRelease = {},
        modifier = modifier,
    )
}

internal fun isHumanVerificationPage(request: MapleHumanVerificationRequest, url: String): Boolean =
    runCatching {
        URI(url).rawUserInfo == null &&
            url.toHttpUrlOrNull() == MapleHumanVerification.verificationUrl(request).toHttpUrlOrNull()
    }.getOrDefault(false)
