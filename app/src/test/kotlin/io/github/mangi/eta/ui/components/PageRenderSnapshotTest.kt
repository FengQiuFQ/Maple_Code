package io.github.mangi.eta.ui.components

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class PageRenderSnapshotTest {
    @Test
    fun coveredPageStopsReadingLiveState() {
        val f = Fixture(resumed = true)
        try {
            f.pump()
            f.source.intValue = 1
            f.pump()
            assertEquals(1, f.rendered)
            val pageState = f.pageState
            f.pause()
            f.pump()
            val reads = f.reads
            repeat(20) {
                f.source.intValue = it + 2
                f.pump()
            }
            assertEquals(reads, f.reads)
            assertEquals(1, f.rendered)
            // Even an unrelated recomposition must not read the live model behind the page.
            f.other.intValue++
            f.pump()
            assertEquals(reads, f.reads)
            assertEquals(1, f.rendered)
            f.resume()
            f.pump()
            assertEquals(21, f.rendered)
            assertSame(pageState, f.pageState)
        } finally {
            f.close()
        }
    }

    @Test
    fun initiallyCoveredPageReadsOnceThenCatchesUp() {
        val f = Fixture(resumed = false)
        try {
            f.pump()
            val reads = f.reads
            f.source.intValue = 9
            f.other.intValue++
            f.pump()
            assertEquals(reads, f.reads)
            assertEquals(0, f.rendered)
            f.resume()
            f.pump()
            assertEquals(9, f.rendered)
        } finally {
            f.close()
        }
    }

    private class Fixture(resumed: Boolean) : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        private val activity = controller.get()
        private val frames = BroadcastFrameClock()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        private val recomposer = Recomposer(scope.coroutineContext)
        val source = mutableIntStateOf(0)
        val other = mutableIntStateOf(0)
        var reads = 0
        var rendered = -1
        lateinit var pageState: Any

        init {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            if (resumed) resume()
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides this@Fixture) {
                        val value = rememberPageRenderSnapshot { reads++; source.intValue }
                        pageState = remember { Any() }
                        val extra = other.intValue
                        SideEffect { rendered = value + extra * 0 }
                    }
                }
            })
        }

        fun pause() { registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE) }
        fun resume() { registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME) }

        fun pump() {
            repeat(3) {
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

        fun close() {
            recomposer.cancel()
            scope.cancel()
            registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
