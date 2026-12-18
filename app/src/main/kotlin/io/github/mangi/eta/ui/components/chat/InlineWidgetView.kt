package io.github.mangi.eta.ui.components.chat

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import io.github.mangi.eta.agent.widget.InlineWidgetDocument
import io.github.mangi.eta.agent.widget.InlineWidgetSandbox
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil

/**
 * 聊天卡片里的图示 WebView。高度由页面上报后交给 Compose 布局，自身不滚动；
 * 在滑块、可拖动元素上按下时请求父级不拦截，竖向滑动其余区域仍然滚动聊天列表。
 */
@SuppressLint("ViewConstructor")
internal class InlineWidgetView(context: Context) : WebView(context) {
    interface Listener {
        fun onContentHeight(heightPx: Int)
        fun onFirstFrame()
        fun onScriptError(message: String)
        fun onMediaError()
        fun onRendererGone()
        fun onSendPrompt(text: String)
    }

    var listener: Listener? = null
    /** 未显示（检查中）或选择消息时不接收触摸。 */
    var interactive: Boolean = false
    private var client: InlineWidgetSandbox.Client? = null

    private var dragRegions: List<RectF> = emptyList()
    private var lastTouchUpAt = 0L
    private var lastPromptAt = 0L
    private var released = false
    private var frameRequested = false

    init {
        InlineWidgetSandbox.configure(this)
        webChromeClient = WebChromeClient()
        addJavascriptInterface(Bridge(), InlineWidgetDocument.BRIDGE_NAME)
    }

    fun loadWidget(document: InlineWidgetDocument.Built) {
        val sandbox = InlineWidgetSandbox.Client(
            onRenderGone = { post { if (!released) listener?.onRendererGone() } },
            links = document.links,
        )
        client = sandbox
        webViewClient = sandbox
        // 部分 WebView 在进入 shouldInterceptRequest 前检查此开关。只有已登记媒体的展示页需要请求内部地址。
        settings.blockNetworkLoads = document.links.isEmpty()
        InlineWidgetSandbox.load(this, document.html)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!interactive || released) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchUpAt = 0L
                if (inDragRegion(event.x, event.y)) parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_UP -> lastTouchUpAt = SystemClock.uptimeMillis()
        }
        return super.dispatchTouchEvent(event)
    }

    private fun inDragRegion(x: Float, y: Float): Boolean {
        val density = resources.displayMetrics.density
        val slop = DRAG_REGION_SLOP_DP * density
        val cssX = x / density
        val cssY = (y + scrollY) / density
        val slopCss = slop / density
        return dragRegions.any { region ->
            cssX >= region.left - slopCss && cssX <= region.right + slopCss &&
                cssY >= region.top - slopCss && cssY <= region.bottom + slopCss
        }
    }

    fun release() {
        if (released) return
        released = true
        listener = null
        client?.release()
        client = null
        (parent as? ViewGroup)?.removeView(this)
        runCatching { stopLoading() }
        runCatching { removeJavascriptInterface(InlineWidgetDocument.BRIDGE_NAME) }
        runCatching { destroy() }
    }

    /** 页面回调运行在 JavaBridge 线程；统一切回主线程，释放后忽略。 */
    private inner class Bridge {
        @JavascriptInterface
        fun onSize(value: String) {
            post {
                if (released) return@post
                // CSS pixels and Compose dp can differ when WebView scales its viewport.
                val physicalHeight = widgetContentHeightPx(value, width, resources.displayMetrics.density) ?: return@post
                listener?.onContentHeight(physicalHeight)
                // JS 知道布局高度时合成器未必已有画面。首帧可绘制后才让原生层撤下筹备提示。
                if (!frameRequested) {
                    frameRequested = true
                    postVisualStateCallback(1L, object : VisualStateCallback() {
                        override fun onComplete(requestId: Long) {
                            if (!released) listener?.onFirstFrame()
                        }
                    })
                }
            }
        }

        @JavascriptInterface
        fun onRegions(value: String) {
            val regions = parseRegions(value)
            post { if (!released) dragRegions = regions }
        }

        @JavascriptInterface
        fun onError(value: String) {
            val entry = runCatching { JSONObject(value) }.getOrNull() ?: return
            val message = entry.optString("message").trim().take(300).takeIf(String::isNotEmpty) ?: return
            val line = entry.optInt("line", 0)
            val text = if (line > 0) "$message (line $line)" else message
            post { if (!released) listener?.onScriptError(text) }
        }

        @JavascriptInterface
        fun onMediaError(@Suppress("UNUSED_PARAMETER") value: String) {
            post { if (!released) listener?.onMediaError() }
        }

        @JavascriptInterface
        fun onReady(@Suppress("UNUSED_PARAMETER") value: String) = Unit

        @JavascriptInterface
        fun onReport(@Suppress("UNUSED_PARAMETER") value: String) = Unit

        /** 只接受用户刚刚点按后的调用，页面不能自行替用户发消息。 */
        @JavascriptInterface
        fun sendPrompt(value: String) {
            val text = value.trim().take(MAX_PROMPT_CHARS).takeIf(String::isNotEmpty) ?: return
            post {
                val now = SystemClock.uptimeMillis()
                if (released || !interactive) return@post
                if (lastTouchUpAt == 0L || now - lastTouchUpAt > PROMPT_GESTURE_WINDOW_MS || now - lastPromptAt < PROMPT_COOLDOWN_MS) return@post
                lastTouchUpAt = 0L
                lastPromptAt = now
                listener?.onSendPrompt(text)
            }
        }
    }

    companion object {
        const val MAX_CONTENT_CSS_PX = 2_400
        private const val MAX_PROMPT_CHARS = 2_000
        private const val PROMPT_GESTURE_WINDOW_MS = 1_500L
        private const val PROMPT_COOLDOWN_MS = 2_000L
        private const val DRAG_REGION_SLOP_DP = 8f

        internal fun parseRegions(json: String): List<RectF> {
            val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return (0 until minOf(array.length(), 64)).mapNotNull { index ->
                val rect = array.optJSONArray(index) ?: return@mapNotNull null
                if (rect.length() != 4) return@mapNotNull null
                val values = (0 until 4).map { rect.optDouble(it, Double.NaN).toFloat() }
                if (values.any { it.isNaN() || it.isInfinite() }) return@mapNotNull null
                RectF(values[0], values[1], values[2], values[3]).takeIf { it.width() > 0f && it.height() > 0f }
            }
        }
    }
}

/** Bridge dimensions are CSS pixels; report physical pixels so Compose can apply its own UI scale. */
internal fun widgetContentHeightPx(report: String, viewWidthPx: Int, fallbackDensity: Float): Int? {
    val size = runCatching { JSONObject(report) }.getOrNull()
    val height = (size?.optInt("height") ?: report.toIntOrNull())
        ?.takeIf { it in 2..InlineWidgetView.MAX_CONTENT_CSS_PX * 4 } ?: return null
    val viewportWidth = size?.optDouble("width", 0.0) ?: 0.0
    val scale = if (viewportWidth.isFinite() && viewportWidth > 0 && viewWidthPx > 0) {
        viewWidthPx / viewportWidth
    } else fallbackDensity.toDouble()
    return ceil(height * scale).toInt().takeIf { it > 0 }
}
