package io.github.mangi.eta.ui.screens.account

import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowWebView
import org.robolectric.util.reflector.Direct
import org.robolectric.util.reflector.ForType
import org.robolectric.util.reflector.Reflector.reflector

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [MapleHumanVerificationWebViewHostTest.LayoutWebViewShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class MapleHumanVerificationWebViewHostTest {
    // Robolectric 的 WebViewProvider 是空代理；仅补上它缺失的 View frame 委托，布局仍由实际宿主驱动。
    @Implements(WebView::class)
    class LayoutWebViewShadow : ShadowWebView() {
        @RealObject private lateinit var view: WebView

        @Implementation
        protected fun setFrame(left: Int, top: Int, right: Int, bottom: Int): Boolean =
            reflector(ViewFrame::class.java, view).setFrame(left, top, right, bottom)
    }

    @ForType(View::class)
    interface ViewFrame {
        @Direct fun setFrame(left: Int, top: Int, right: Int, bottom: Int): Boolean
    }

    @Test
    fun revealingInteractionKeepsTheSameWebViewWithoutReloadingOrDestroyingIt() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val view = object : WebView(activity) {
            var loads = 0
            var destroys = 0
            override fun loadUrl(url: String) { loads++; super.loadUrl(url) }
            override fun destroy() { destroys++; super.destroy() }
        }
        var interactive by mutableStateOf(false)
        val composeView = ComposeView(activity)
        val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        val recomposer = Recomposer(scope.coroutineContext)
        try {
            view.loadUrl("https://example.invalid/app/human-check?nonce=fixture")
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            composeView.setParentCompositionContext(recomposer)
            composeView.setContent {
                if (interactive) {
                    Box(Modifier.size(336.dp, 192.dp)) {
                        HumanVerificationWebViewHost(view, Modifier.size(336.dp, 192.dp))
                    }
                } else {
                    Box(Modifier.size(0.dp).clipToBounds()) {
                        HumanVerificationWebViewHost(view, Modifier.requiredSize(336.dp, 192.dp), interactive = false)
                    }
                }
            }
            activity.setContentView(composeView)
            fun settle() {
                repeat(20) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                    frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    activity.window.decorView.apply {
                        measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY))
                        layout(0, 0, 1080, 1920)
                    }
                }
            }
            settle()
            val background = view.parent as ViewGroup
            assertSame(view, background.getChildAt(0))
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, view.importantForAccessibility)
            assertTrue("Background viewport: view=${view.width}x${view.height}, measured=${view.measuredWidth}x${view.measuredHeight}, " +
                "holder=${background.width}x${background.height}, measured=${background.measuredWidth}x${background.measuredHeight}",
                view.width > 0 && view.height > 0)

            interactive = true
            settle()
            val dialog = view.parent as ViewGroup
            assertNotSame(background, dialog)
            assertSame(view, dialog.getChildAt(0))
            assertTrue("Visible verification needs a real viewport", view.width > 0 && view.height > 0)
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, view.importantForAccessibility)
            assertEquals(0, background.childCount)
            assertEquals(1, view.loads)
            assertEquals(0, view.destroys)
        } finally {
            composeView.disposeComposition()
            recomposer.cancel()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
            view.destroy()
        }
    }
}
