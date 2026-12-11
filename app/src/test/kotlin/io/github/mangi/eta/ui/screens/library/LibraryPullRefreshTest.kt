package io.github.mangi.eta.ui.screens.library

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36], qualifiers = "w360dp-h640dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
class LibraryPullRefreshTest {
    @Test
    fun automaticRefreshStaysSilentAndPullGestureStartsOneManualRefresh() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        val decor = activity.window.decorView
        var refreshing by mutableStateOf(false)
        var requests = 0
        var firstRowY = Float.NaN
        val listState = LazyListState()
        fun pump(count: Int = 12) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                decor.measure(
                    View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(640, View.MeasureSpec.EXACTLY),
                )
                decor.layout(0, 0, 360, 640)
                shadowOf(Looper.getMainLooper()).idle()
            }
        }
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    MiuixTheme {
                        LibraryLazyList(
                            state = listState,
                            contentPadding = PaddingValues(0.dp),
                            scrollBehavior = MiuixScrollBehavior(),
                            sidePadding = 0.dp,
                            refreshing = refreshing,
                            onRefresh = { requests++; refreshing = true },
                        ) {
                            items((0..19).toList(), key = { it }) { row ->
                                Box(Modifier.fillMaxWidth().height(72.dp).onGloballyPositioned {
                                    if (row == 0) firstRowY = it.boundsInRoot().top
                                })
                            }
                        }
                    }
                }
            })
            pump()
            assertTrue(firstRowY.isFinite())
            val initialY = firstRowY
            refreshing = true
            pump(60)
            assertEquals("Background loading does not open the pull indicator", initialY, firstRowY, 0.01f)
            assertEquals(0, requests)
            refreshing = false
            pump()

            val down = SystemClock.uptimeMillis()
            fun touch(action: Int, y: Float) {
                MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 180f, y, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                    decor.dispatchTouchEvent(this)
                    recycle()
                }
                pump(1)
            }
            touch(MotionEvent.ACTION_DOWN, 120f)
            repeat(20) { touch(MotionEvent.ACTION_MOVE, 120f + (it + 1) * 18f) }
            touch(MotionEvent.ACTION_UP, 480f)
            pump(90)
            assertEquals("A real pull gesture requests a refresh", 1, requests)
            assertTrue(refreshing)

            refreshing = false
            pump(90)
            assertEquals("Finishing a refresh does not start another", 1, requests)
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
