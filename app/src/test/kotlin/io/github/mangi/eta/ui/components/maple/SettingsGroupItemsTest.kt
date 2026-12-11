package io.github.mangi.eta.ui.components.maple

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class SettingsGroupItemsTest {
    @Test
    fun firstViewportDoesNotComposeTheWholeGroup() {
        val fixture = Fixture(heightDp = 180)
        val keys = List(30) { "row-$it" }
        val composed = mutableSetOf<String>()
        lateinit var state: LazyListState
        try {
            fixture.mount {
                state = rememberLazyListState()
                LazyColumn(state = state, modifier = Modifier.fillMaxSize()) {
                    settingsGroupItems("settings", rowKeys = keys) { key ->
                        SideEffect { composed += key }
                        Box(Modifier.fillMaxWidth().height(72.dp))
                    }
                }
            }
            fixture.pump()
            assertTrue("The first row is composed", keys.first() in composed)
            assertTrue("Only visible rows and bounded prefetch are composed", composed.size < 10)
            assertFalse(keys.last() in composed)

            fixture.scope.launch { state.scrollToItem(25) }
            fixture.pump()
            assertTrue("Later rows remain reachable", keys[25] in composed)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun rowContentKeepsTheOriginalCardBounds() {
        val fixture = Fixture(heightDp = 500)
        val keys = listOf("first", "middle", "last")
        val bounds = mutableMapOf<String, Rect>()
        var splitRows by mutableStateOf(false)
        val row: @Composable (String) -> Unit = { key ->
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(72.dp)
                    .onGloballyPositioned { bounds[key] = it.boundsInRoot() },
            )
        }
        try {
            fixture.mount {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (splitRows) {
                        settingsGroupItems("settings", rowKeys = keys, content = row)
                    } else {
                        settingsGroup("settings") { keys.forEach { row(it) } }
                    }
                }
            }
            fixture.pump()
            assertEquals(keys.toSet(), bounds.keys)
            val original = bounds.toMap()

            splitRows = true
            fixture.pump()
            assertEquals(original, bounds)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun stableRowKeysKeepRememberedStateWhenOrderChanges() {
        val fixture = Fixture(heightDp = 500)
        var keys by mutableStateOf(listOf("first", "middle", "last"))
        val identities = mutableMapOf<String, Any>()
        try {
            fixture.mount {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    settingsGroupItems("settings", rowKeys = keys) { key ->
                        val identity = remember { Any() }
                        SideEffect { identities[key] = identity }
                        Box(Modifier.fillMaxWidth().height(72.dp))
                    }
                }
            }
            fixture.pump()
            val before = identities.toMap()
            keys = keys.reversed()
            fixture.pump()
            keys.forEach { key -> assertSame("The $key row keeps its state", before[key], identities[key]) }
        } finally {
            fixture.close()
        }
    }

    private class Fixture(heightDp: Int) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frameClock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frameClock)
        private val recomposer = Recomposer(scope.coroutineContext)
        private val density = activity.resources.displayMetrics.density
        private val width = (360 * density).toInt()
        private val height = (heightDp * density).toInt()

        fun mount(content: @Composable () -> Unit) {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent { MiuixTheme(content = content) }
            })
        }

        fun pump() {
            repeat(8) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frameClock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                activity.window.decorView.apply {
                    measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                    )
                    layout(0, 0, width, height)
                }
                shadowOf(Looper.getMainLooper()).idle()
            }
        }

        fun close() {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
