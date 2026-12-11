package io.github.mangi.eta.ui.screens.prompts

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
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
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class PromptBodySectionTest {
    @Test
    fun longBodyFoldsAndAnimatesWithoutPushingActionsOffscreen() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val decor = activity.window.decorView
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        var body by mutableStateOf("正文\n".repeat(2_000) + "完整结尾")
        var promptId by mutableStateOf("first")
        var actionBounds = Rect.Zero
        var applied: String? = null
        val expand = activity.getString(R.string.maple_prompts_expand_body)
        val collapse = activity.getString(R.string.maple_prompts_collapse_body)
        fun pump(count: Int = 1) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                fun forceLayout(view: View) {
                    view.forceLayout()
                    if (view is ViewGroup) repeat(view.childCount) { forceLayout(view.getChildAt(it)) }
                }
                forceLayout(decor)
                decor.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, 360, 640)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
        fun textNodes(text: String) = nodes(decor).filter { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }
        }
        fun click(text: String) {
            val action = textNodes(text).firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }
            assertTrue(action())
        }
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    MiuixTheme {
                        Column {
                            PromptBodySection(body = body, stateKey = promptId, maxHeight = 280.dp) { Text(body) }
                            MapleActionRow(text = "Confirm", icon = null, onClick = { applied = body },
                                modifier = Modifier.onGloballyPositioned { actionBounds = it.boundsInRoot() })
                        }
                    }
                }
            })
            pump(30)
            assertTrue(textNodes(expand).isNotEmpty())
            assertTrue(textNodes(body).isEmpty())
            val collapsedTop = actionBounds.top
            assertTrue(actionBounds.bottom <= 640)
            click("Confirm")
            assertEquals("Applying a collapsed prompt keeps the full body", body, applied)

            click(expand)
            val positions = mutableListOf<Float>()
            repeat(90) { pump(); positions += actionBounds.top; assertTrue(actionBounds.bottom <= 640) }
            val expandedTop = actionBounds.top
            assertTrue("Expanded action top $expandedTop follows collapsed top $collapsedTop", expandedTop > collapsedTop + 100)
            assertTrue("Expansion has intermediate frames", positions.any { it > collapsedTop + 1 && it < expandedTop - 1 })
            assertTrue(textNodes(body).isNotEmpty())
            body += "新增正文"
            pump(20)
            assertTrue("Editing keeps the body expanded", textNodes(collapse).isNotEmpty())

            click(collapse)
            pump(90)
            assertEquals(collapsedTop, actionBounds.top, 0.5f)
            assertTrue(textNodes(body).isEmpty())
            click(expand)
            pump(90)
            promptId = "second"
            pump(90)
            assertTrue("Opening another long prompt resets folding", textNodes(expand).isNotEmpty())

            body = "字".repeat(1_000)
            promptId = "boundary"
            pump(90)
            assertTrue(textNodes(body).isNotEmpty())
            assertTrue(textNodes(expand).isEmpty())
            body += "字"
            pump(20)
            assertTrue("Typing across the threshold keeps input open", textNodes(collapse).isNotEmpty())
            promptId = "over-boundary"
            pump(90)
            assertTrue(textNodes(expand).isNotEmpty())
            assertFalse(textNodes(body).isNotEmpty())
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun nodes(root: View): List<SemanticsNode> = buildList {
        fun visit(view: View) {
            if (view is AbstractComposeView) view.getChildAt(0)?.let { child ->
                val owner = child.javaClass.getMethod("getSemanticsOwner").invoke(child)
                val rootNode = owner.javaClass.getMethod("getRootSemanticsNode").invoke(owner) as SemanticsNode
                fun collect(node: SemanticsNode) { add(node); node.children.forEach(::collect) }
                collect(rootNode)
            }
            if (view is ViewGroup) repeat(view.childCount) { visit(view.getChildAt(it)) }
        }
        visit(root)
    }
}
