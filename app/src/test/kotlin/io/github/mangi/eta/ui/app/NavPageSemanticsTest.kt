package io.github.mangi.eta.ui.app

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.navigation.AppRoute
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class NavPageSemanticsTest {
    @Test
    fun pushAndPopExposeOnlyTheLogicalPageIncludingDuringAnimation() {
        val f = Fixture()
        try {
            f.pump(4)
            assertEquals(setOf("Home"), f.labels())
            val home = f.tokens.getValue(AppRoute.Home)

            f.stack.add(AppRoute.Settings)
            f.awaitMovingPage(AppRoute.Settings)
            assertEquals(setOf("Settings"), f.labels())
            assertTrue(f.click("Settings"))
            assertEquals(listOf("Settings"), f.clicks)
            f.pump(70)
            assertEquals(setOf("Settings"), f.labels())

            f.stack.removeLastOrNull()
            f.awaitMovingPage(AppRoute.Home)
            assertEquals(setOf("Home"), f.labels())
            assertTrue(f.click("Home"))
            assertSame(home, f.tokens.getValue(AppRoute.Home))
            f.pump(70)
            assertEquals(setOf("Home"), f.labels())
        } finally {
            f.close()
        }
    }

    @Test
    fun reversingAnUnfinishedPushDoesNotLeaveBothPagesHidden() {
        val f = Fixture()
        try {
            f.pump(4)
            val home = f.tokens.getValue(AppRoute.Home)
            f.stack.add(AppRoute.Settings)
            f.awaitMovingPage(AppRoute.Settings)
            assertEquals(setOf("Settings"), f.labels())
            f.stack.removeLastOrNull()
            f.awaitMovingPage(AppRoute.Home)
            assertEquals(setOf("Home"), f.labels())
            assertSame(home, f.tokens.getValue(AppRoute.Home))
            f.pump(70)
            assertEquals(setOf("Home"), f.labels())
        } finally {
            f.close()
        }
    }

    @Test
    fun standaloneHostWithoutARouteProviderRetainsItsSemantics() {
        val f = Fixture(provideRoute = false)
        try {
            f.pump(4)
            assertEquals(setOf("Home"), f.labels())
            assertTrue(f.click("Home"))
        } finally {
            f.close()
        }
    }

    private class Fixture(private val provideRoute: Boolean = true) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        private val view = ComposeView(activity)
        lateinit var stack: NavBackStack
        val tokens = mutableMapOf<AppRoute, Any>()
        val moving = mutableMapOf<AppRoute, Boolean>()
        val clicks = mutableListOf<String>()

        init {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            view.setContent {
                MiuixTheme {
                    stack = rememberNavBackStack<AppRoute>(AppRoute.Home)
                    CompositionLocalProvider(
                        LocalNavAccessibleRoute provides stack.lastOrNull().takeIf { provideRoute },
                    ) {
                        NavDisplay(backStack = stack, onBack = {}) {
                            glassEntry<AppRoute.Home> { route ->
                                val token = remember { Any() }
                                val isRunning = LocalNavTransitionScope.current.isRunning
                                SideEffect { tokens[route] = token; moving[route] = isRunning }
                                Box(Modifier.size(100.dp).clickable { clicks += "Home" }) { BasicText("Home") }
                            }
                            glassEntry<AppRoute.Settings> { route ->
                                val token = remember { Any() }
                                val isRunning = LocalNavTransitionScope.current.isRunning
                                SideEffect { tokens[route] = token; moving[route] = isRunning }
                                Box(Modifier.size(100.dp).clickable { clicks += "Settings" }) { BasicText("Settings") }
                            }
                        }
                    }
                }
            }
            activity.setContentView(view)
        }

        fun pump(count: Int) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
                    layout(0, 0, 300, 600)
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun awaitMovingPage(route: AppRoute) {
            // The navigator mounts the incoming page after its animation starts moving.
            // Observe that phase rather than assuming it is composed after two frames.
            repeat(12) {
                pump(1)
                if (moving[route] == true && labels() == setOf(routeLabel(route))) return
            }
            assertTrue("Expected $route during transition; moving=$moving, labels=${labels()}", false)
        }

        private fun routeLabel(route: AppRoute): String = when (route) {
            AppRoute.Home -> "Home"
            AppRoute.Settings -> "Settings"
            else -> error("Unexpected route: $route")
        }

        fun labels(): Set<String> = nodes().flatMap { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        }.toSet()

        fun click(label: String): Boolean = nodes(merged = true).first { node ->
            node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        }.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true

        private fun nodes(merged: Boolean = false): List<SemanticsNode> {
            val owner = view.getChildAt(0).javaClass.getMethod("getSemanticsOwner").invoke(view.getChildAt(0))
            val method = if (merged) "getRootSemanticsNode" else "getUnmergedRootSemanticsNode"
            val root = owner.javaClass.getMethod(method).invoke(owner) as SemanticsNode
            return buildList {
                fun collect(node: SemanticsNode) {
                    // Unmerged semantics keeps descendants for test inspection even when
                    // Android accessibility correctly skips their hidden page ancestor.
                    if (node.config.contains(SemanticsProperties.HideFromAccessibility)) return
                    add(node)
                    node.children.forEach(::collect)
                }
                collect(root)
            }
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            view.disposeComposition()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
