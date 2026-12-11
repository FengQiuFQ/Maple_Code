package io.github.mangi.eta.ui.screens.lore

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import io.github.mangi.eta.data.lore.ContextExtensionsData
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.QuickMessage
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ContentLazyPagesTest {
    @Test
    fun openingLongQuickMessageListComposesOnlyViewportAndKeepsLastRowReachable() {
        @Suppress("UNCHECKED_CAST")
        val state = ContextExtensionsRepository::class.java.getDeclaredField("mutableState").apply {
            isAccessible = true
        }.get(null) as MutableStateFlow<ContextExtensionsData>
        val previous = state.value
        state.value = ContextExtensionsData(quickMessages = List(100) {
            QuickMessage(id = "message-$it", title = "Message #$it", content = "Content $it")
        })
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent { MiuixTheme { QuickMessagesScreen(onBack = {}) } }
            })
            fun pump() {
                repeat(6) {
                    Snapshot.sendApplyNotifications()
                    shadowOf(Looper.getMainLooper()).idle()
                    ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                    frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                    activity.window.decorView.apply {
                        measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY))
                        layout(0, 0, 1080, 2400)
                    }
                    shadowOf(Looper.getMainLooper()).idle()
                }
            }
            pump()
            fun texts() = nodes(activity.window.decorView).flatMap { node ->
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            }
            val firstTexts = texts()
            assertTrue("First row should be reachable", "Message #0" in firstTexts)
            assertTrue("Long groups should compose only their viewport", firstTexts.count { it.startsWith("Message #") } < 30)
            assertFalse("Last row should not be composed during entry", "Message #99" in firstTexts)
            val scroll = nodes(activity.window.decorView).firstNotNullOf {
                it.config.getOrNull(SemanticsActions.ScrollToIndex)?.action
            }
            assertTrue(scroll(101)) // Intro, heading, then the 100 stable rows.
            pump()
            assertTrue("Last row remains reachable by scrolling", "Message #99" in texts())
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
            state.value = previous
        }
    }

    private fun nodes(root: View): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        fun visit(view: View) {
            if (view is AbstractComposeView) {
                view.getChildAt(0)?.let { child ->
                    val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                    val node = owner.javaClass.getMethod("getUnmergedRootSemanticsNode").invoke(owner) as SemanticsNode
                    fun collect(current: SemanticsNode) {
                        result += current
                        current.children.forEach(::collect)
                    }
                    collect(node)
                }
            }
            if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
        }
        visit(root)
        return result
    }
}
