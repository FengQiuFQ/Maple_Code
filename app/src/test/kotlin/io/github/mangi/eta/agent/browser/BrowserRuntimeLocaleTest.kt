package io.github.mangi.eta.agent.browser

import android.app.Application
import android.content.res.Configuration
import android.net.Uri
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.TestWebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.lang.reflect.InvocationTargetException
import java.util.Locale
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 36], application = Application::class, qualifiers = "en-rUS")
class BrowserRuntimeLocaleTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        AppStrings.init(context)
    }

    @After
    fun tearDown() {
        AppStrings.resetForTest()
    }

    @Test
    fun actionLabelsUseEnglishResourcesAndKeepTechnicalObjects() {
        val session = AgentBrowserSession()
        val expected = mapOf(
            "snapshot" to "Scan page elements", "get_readable" to "Extract article",
            "get_text" to "Read text", "find_elements" to "Find elements",
            "click" to "Click webpage", "type" to "Enter content", "fill" to "Enter content",
            "select_option" to "Select option", "set_checked" to "Toggle checkbox",
            "swipe" to "Swipe webpage", "wait_for" to "Wait for page state",
            "handle_dialog" to "Handle webpage dialog", "go_back" to "Go back",
            "go_forward" to "Go forward", "reload" to "Reload webpage",
        )
        for ((action, label) in expected) assertEquals(action, label, actionLabel(session, action))
        assertEquals("Open example.test", actionLabel(session, "navigate", JSONObject().put("url", "https://example.test/a")))
        assertEquals("Press Enter", actionLabel(session, "press_key", JSONObject().put("key", "Enter")))
        assertEquals("Scroll up", actionLabel(session, "scroll", JSONObject().put("direction", "up")))
        assertEquals("Scroll down", actionLabel(session, "scroll"))
        assertEquals("Annotate screenshot", actionLabel(session, "screenshot", JSONObject().put("annotate", true)))
        assertEquals("Switch to desktop view", actionLabel(session, "set_viewport_mode", JSONObject().put("mode", "desktop")))
    }

    @Test
    fun anExistingSessionResolvesNewActionLabelsAfterLanguageChanges() {
        val session = AgentBrowserSession()
        assertEquals("Scroll down", actionLabel(session, "scroll"))
        applyLocale("zh-CN")
        assertEquals("向下滚动", actionLabel(session, "scroll"))
        applyLocale("zh-TW")
        assertEquals("向下捲動", actionLabel(session, "scroll"))
        applyLocale("en-US")
        assertEquals("Scroll down", actionLabel(session, "scroll"))
    }

    @Test
    fun actualReceiptKeepsTheLocalizedLabelWithoutExposingSensitiveContent() = withView { session, _, _ ->
        val label = actionLabel(session, "navigate", JSONObject().put("url", "https://example.test"))
        invoke(session, "recordReceipt", "navigate", label, null, null, true)
        val receipt = session.receipts.value.single()
        assertEquals("Open example.test", receipt.label)
        assertTrue(receipt.sensitiveSkipped)
        assertEquals(null, receipt.thumbnail)
    }

    @Test
    fun networkAndHttpCallbacksPublishEnglishErrorsWithTheOriginalCause() = withView { session, view, client ->
        val request = request()
        client.onReceivedError(view, request,
            TestWebResourceError(WebViewClient.ERROR_CONNECT, "net::ERR_CONNECTION_REFUSED"))
        assertEquals("The page failed to load: net::ERR_CONNECTION_REFUSED", session.snapshots.value.error)
        client.onReceivedHttpError(view, request,
            WebResourceResponse("text/html", "UTF-8", 503, "Service Unavailable", emptyMap(), null))
        assertEquals("The webpage returned HTTP 503.", session.snapshots.value.error)
        assertFalse(session.snapshots.value.isLoading)
    }

    @Test
    fun rendererExitPublishesTheLocalizedReopenMessage() = withView { session, view, client ->
        assertTrue(client.onRenderProcessGone(view, object : RenderProcessGoneDetail() {
            override fun didCrash(): Boolean = true
            override fun rendererPriorityAtExit(): Int = 0
        }))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(context.getString(R.string.browser_runtime_renderer_gone_reopen), session.snapshots.value.error)
        assertEquals("The webpage renderer exited. Reopen the page.", session.snapshots.value.error)
    }

    @Test
    fun elementFailureUsesTheSameLocalizedDetailInTheToolAndVisibleSnapshot() {
        val session = AgentBrowserSession()
        val error = try {
            invoke(session, "decodeEvaluation", JSONObject().put("ok", false).put("code", "TARGET_DISABLED").toString())
            error("Expected the fixture element to be disabled")
        } catch (error: InvocationTargetException) {
            requireNotNull(error.cause)
        }
        val result = invoke(session, "failureResult", "click", error) as BrowserToolResult
        val payload = JSONObject(result.content)
        assertEquals("TARGET_DISABLED", payload.getString("code"))
        assertEquals("The target element is currently disabled.", payload.getString("message"))
        assertEquals(payload.getString("message"), session.snapshots.value.error)
    }

    private fun actionLabel(session: AgentBrowserSession, action: String, args: JSONObject = JSONObject()): String =
        invoke(session, "defaultActionLabel", action, args) as String

    private fun invoke(session: AgentBrowserSession, method: String, vararg args: Any?): Any? =
        AgentBrowserSession::class.java.declaredMethods.single { it.name == method }
            .apply { isAccessible = true }.invoke(session, *args)

    private fun withView(block: (AgentBrowserSession, WebView, WebViewClient) -> Unit) {
        val session = AgentBrowserSession().apply { initialize(context) }
        val view = WebView(context)
        AgentBrowserSession::class.java.getDeclaredField("webView").apply { isAccessible = true }.set(session, view)
        val client = AgentBrowserSession::class.java.declaredClasses.single { it.simpleName == "BrowserClient" }
            .getDeclaredConstructor(AgentBrowserSession::class.java).apply { isAccessible = true }.newInstance(session) as WebViewClient
        try {
            block(session, view, client)
        } finally {
            session.releaseIdlePage(dispose = true)
        }
    }

    private fun request(): WebResourceRequest = object : WebResourceRequest {
        override fun getUrl(): Uri = Uri.parse("https://example.test")
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): Map<String, String> = emptyMap()
    }

    @Suppress("DEPRECATION")
    private fun applyLocale(languageTag: String) {
        val resources = context.resources
        val configuration = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(languageTag)) }
        resources.updateConfiguration(configuration, resources.displayMetrics)
    }
}
