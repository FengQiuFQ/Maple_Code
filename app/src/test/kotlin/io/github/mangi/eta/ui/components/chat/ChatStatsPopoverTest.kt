package io.github.mangi.eta.ui.components.chat

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.app.LocalGlassSceneBackdrop
import io.github.mangi.eta.ui.components.DemandSceneBackdrop
import io.github.mangi.eta.ui.model.AgentContextUsageUi
import io.github.mangi.eta.ui.model.SessionStatsSummaryUi
import io.github.mangi.eta.ui.screenshots.SoftwareRuntimeShaderSupportShadow
import java.time.Duration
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
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33, 36], qualifiers = "en-rUS-w392dp-h850dp", shadows = [SoftwareRuntimeShaderSupportShadow::class])
@LooperMode(LooperMode.Mode.PAUSED)
class ChatStatsPopoverTest {
    @Test
    fun compactActionStaysVisibleWhileUnavailableAndBecomesClickableWhenIdle() = verify(dark = false, fontScale = 1f)

    @Test
    @Config(qualifiers = "en-rUS-w320dp-h480dp")
    fun compactActionStaysAtTheTopWithLongStatisticsAndLargeText() = verify(dark = true, fontScale = 1.4f)

    private fun verify(dark: Boolean, fontScale: Float) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        val events = mutableListOf<String>()
        var canCompact by mutableStateOf(false)
        var open by mutableStateOf(true)
        val stats = SessionStatsSummaryUi(
            hasTokenUsage = true, turns = 10, steps = 30, promptTokens = 260_000,
            cachedTokens = 160_000, uncachedInputTokens = 100_000, cacheWriteTokens = 3_000,
            hasCacheWriteTokens = true, outputTokens = 42_000, reasoningTokens = 20_000,
            compactionCount = 2, compactionPromptTokens = 100_000, compactionOutputTokens = 2_000,
            lastCompactionArchiveId = "archive", lastCompactionPaybackTurns = 3,
            subagentCount = 2, subagentPromptTokens = 20_000, ttlOrPrefixMissTokens = 6_000,
            llmMs = 150_000, toolMs = 60_000, ttftMs = 3_000, ttftSteps = 2,
            decodeTokens = 42_000, decodeMs = 60_000,
        )
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val view = ComposeView(activity).apply {
            setParentCompositionContext(recomposer)
            setContent {
                val density = LocalDensity.current
                val backdrop = remember { DemandSceneBackdrop(null) }
                CompositionLocalProvider(
                    LocalDensity provides Density(density.density, fontScale),
                    LocalGlassSceneBackdrop provides backdrop,
                    LocalSquircleEnabled provides false,
                ) {
                    MiuixTheme(colors = if (dark) darkColorScheme() else lightColorScheme()) {
                        val anchor = rememberGlassPopupAnchor()
                        Box(Modifier.fillMaxSize()) {
                            Box(Modifier.align(Alignment.BottomEnd).padding(16.dp).glassPopupAnchor(anchor, cornerRadius = 8.dp)) {
                                Text("Context")
                            }
                            ContextUsageStatsPopoverPopup(
                                usage = AgentContextUsageUi(null, null, stats),
                                summaryText = "",
                                detailText = "Unknown context window. ".repeat(if (dark) 10 else 1),
                                canCompact = canCompact,
                                onCompact = { events += "compact" },
                                onDismissRequest = { events += "dismiss"; open = false },
                                show = open,
                                anchor = anchor,
                                anchorContent = { Text("Context") },
                            )
                        }
                    }
                }
            }
        }
        activity.setContentView(view)
        fun settle() {
            repeat(60) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                val decor = activity.window.decorView
                fun force(v: View) {
                    v.forceLayout()
                    if (v is ViewGroup) repeat(v.childCount) { force(v.getChildAt(it)) }
                }
                force(decor)
                val metrics = activity.resources.displayMetrics
                decor.measure(View.MeasureSpec.makeMeasureSpec(metrics.widthPixels, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(metrics.heightPixels, View.MeasureSpec.EXACTLY))
                decor.layout(0, 0, metrics.widthPixels, metrics.heightPixels)
            }
        }
        fun action(): SemanticsNode = nodes(activity.window.decorView).single { node ->
            node.config.contains(SemanticsActions.OnClick) &&
                node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == activity.getString(R.string.context_compact_action) }
        }
        fun assertVisible() {
            val bounds = action().boundsInWindow
            assertTrue("The whole compact action is initially visible: $bounds", bounds.height >= activity.resources.displayMetrics.density * 33)
            assertTrue(bounds.top >= 0 && bounds.bottom <= activity.window.decorView.height)
        }
        try {
            settle()
            assertVisible()
            assertTrue(action().config.contains(SemanticsProperties.Disabled))
            assertTrue(events.isEmpty())
            canCompact = true
            settle()
            assertVisible()
            assertFalse(action().config.contains(SemanticsProperties.Disabled))
            assertTrue(action().config[SemanticsActions.OnClick].action!!.invoke())
            settle()
            assertEquals(listOf("dismiss", "compact"), events)
        } finally {
            view.disposeComposition()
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
