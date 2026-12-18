package io.github.mangi.eta.agent.widget

import android.content.Context
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.webkit.WebView
import io.github.mangi.eta.agent.browser.BrowserLiveSurfaceHost
import java.io.Closeable

/**
 * A short-lived, private rendering surface, not a detached WebView. Using CSS pixels at mdpi keeps
 * the buffer small on high-density phones. Frames are drained immediately; nothing is recorded.
 * Reuses the browser's permission-free, non-focusable Presentation host without touching its page.
 */
internal class InlineWidgetCheckHost(context: Context, widthDp: Float) : Closeable {
    private val stage = BrowserLiveSurfaceHost()
    private val frames = ImageReader.newInstance(widthDp.toInt(), VIEWPORT_HEIGHT, PixelFormat.RGBA_8888, 2)
    private var ownedView: WebView? = null
    val view: WebView get() = checkNotNull(ownedView)

    init {
        check(Looper.myLooper() == Looper.getMainLooper())
        try {
            frames.setOnImageAvailableListener({ reader ->
                if (ownedView != null) runCatching { reader.acquireLatestImage()?.close() }
            }, Handler(Looper.getMainLooper()))
            check(stage.attachSurfaceOnMain(context, frames.surface, frames.width, frames.height,
                DisplayMetrics.DENSITY_DEFAULT, null)) { "The private WebView rendering surface did not start" }
            // Use the actual display context: overriding density on the phone's context alone
            // leaves Chromium's display scale and CSS viewport dependent on the physical screen.
            val webView = WebView(checkNotNull(stage.presentationContext))
            ownedView = webView
            InlineWidgetSandbox.configure(webView)
            check(stage.attachSurfaceOnMain(context, frames.surface, frames.width, frames.height,
                DisplayMetrics.DENSITY_DEFAULT, webView)) { "The private WebView rendering surface did not attach" }
            webView.onResume()
        } catch (failure: Throwable) {
            close()
            throw failure
        }
    }

    override fun close() {
        val webView = ownedView
        ownedView = null
        stage.detachOnMain(webView)
        webView?.let {
            runCatching { it.stopLoading() }
            runCatching { it.removeJavascriptInterface(InlineWidgetDocument.BRIDGE_NAME) }
            runCatching { it.onPause() }
            runCatching { it.destroy() }
        }
        frames.setOnImageAvailableListener(null, null)
        frames.close()
    }

    private companion object {
        const val VIEWPORT_HEIGHT = 720
    }
}
