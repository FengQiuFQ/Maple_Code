package io.github.mangi.eta.agent.widget

import android.app.Application
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33, 36])
class InlineWidgetSandboxTest {
    @Test
    fun inlineMainDocumentReachesChromiumInsteadOfBecomingAnErrorPage() {
        val view = WebView(RuntimeEnvironment.getApplication())
        val client = InlineWidgetSandbox.Client(onRenderGone = {})
        try {
            // Observed on the device when loadDataWithBaseURL loads the self-contained document.
            listOf("data:text/html;charset=utf-8;base64,", "data:text/html,<html>demo</html>").forEach { url ->
                assertNull(client.shouldInterceptRequest(view, Request(url, mainFrame = true)))
            }
        } finally {
            client.release()
            view.destroy()
        }
    }

    @Test
    fun localDocumentExceptionDoesNotAllowNetworkLoadsOrNavigation() {
        val view = WebView(RuntimeEnvironment.getApplication())
        val client = InlineWidgetSandbox.Client(onRenderGone = {})
        try {
            listOf(
                Request(InlineWidgetDocument.BASE_URL, mainFrame = true),
                Request("https://example.com/", mainFrame = true),
                Request("file:///sdcard/example.html", mainFrame = true),
                Request("content://example/page", mainFrame = true),
                Request("data:text/html,frame", mainFrame = false),
                Request("https://example.com/script.js", mainFrame = false),
            ).forEach { request ->
                assertEquals(request.url.toString(), 403, client.shouldInterceptRequest(view, request)!!.statusCode)
            }
            assertTrue(client.shouldOverrideUrlLoading(view, Request("data:text/html,next", mainFrame = true)))
            assertTrue(client.shouldOverrideUrlLoading(view, Request("https://example.com/", mainFrame = true)))
        } finally {
            client.release()
            view.destroy()
        }
    }

    private class Request(url: String, private val mainFrame: Boolean) : WebResourceRequest {
        private val uri = Uri.parse(url)
        override fun getUrl(): Uri = uri
        override fun isForMainFrame(): Boolean = mainFrame
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }
}
