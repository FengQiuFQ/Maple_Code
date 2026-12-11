package io.github.mangi.eta.ui.components.maple

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.State
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.components.chat.rememberThinkingSeconds
import io.github.mangi.eta.ui.components.chat.rememberUltraClock
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class MapleVisualClockTest {
    @Test
    fun auxiliaryClocksWaitWhileCovered() {
        val fixture = Fixture(resumed = false)
        try {
            fixture.pump(80)
            assertEquals(0f, fixture.ultra.floatValue, 0f)
            assertEquals(3, fixture.thinking.value)
            fixture.resume()
            fixture.pump(70)
            assertTrue(fixture.ultra.floatValue > 0f)
            assertTrue(fixture.thinking.value >= 5)
            fixture.pause()
            val time = fixture.ultra.floatValue
            val seconds = fixture.thinking.value
            fixture.pump(140)
            assertEquals(time, fixture.ultra.floatValue, 0f)
            assertEquals(seconds, fixture.thinking.value)
            fixture.resume()
            fixture.pump(3)
            assertTrue(fixture.ultra.floatValue > time + 2f)
            assertTrue(fixture.thinking.value >= seconds + 2)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun firstReasoningTextResetsOnlyTheThinkingTimer() {
        val fixture = Fixture(resumed = true)
        try {
            fixture.pump(80)
            assertTrue(fixture.thinking.value >= 4)
            fixture.message.value = fixture.message.value.copy(content = "thinking", elapsedSeconds = 0)
            fixture.pump(4)
            assertEquals(0, fixture.thinking.value)
            fixture.pump(80)
            assertTrue(fixture.thinking.value >= 1)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun collapsedThinkingBodyResumesItsOriginalClockWithoutNewDeltas() {
        val fixture = Fixture(resumed = true)
        try {
            val projector = AgentRunMessageProjector()
            fixture.message.value = projector.appendReasoningDelta(
                "run", 1, 0, "thinking", emptyList(),
            ).single() as ThinkingMessageUi
            fixture.pump(140)
            val beforeCollapse = fixture.thinking.value
            assertTrue(beforeCollapse >= 2)

            fixture.showThinking.value = false
            fixture.pump(140)
            fixture.showThinking.value = true
            fixture.pump(4)

            assertTrue(
                "Recreating the collapsed body must include the time spent hidden",
                fixture.thinking.value >= beforeCollapse + 2,
            )
        } finally {
            fixture.close()
        }
    }

    @Test
    fun replacementThinkingBlockStartsANewClock() {
        val fixture = Fixture(resumed = true)
        try {
            val projector = AgentRunMessageProjector()
            fixture.message.value = projector.appendReasoningDelta(
                "first-run", 1, 0, "thinking", emptyList(),
            ).single() as ThinkingMessageUi
            fixture.pump(140)
            assertTrue(fixture.thinking.value >= 2)

            fixture.message.value = projector.applyEvent(
                "retry-run",
                AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.THINKING, 0),
                emptyList(),
            ).single() as ThinkingMessageUi
            fixture.pump(4)
            assertEquals(0, fixture.thinking.value)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun hiddenLoopsWaitForResume() {
        val fixture = Fixture(resumed = false)
        try {
            fixture.pump(12)
            assertEquals(0f, fixture.loop.value, 0f)
            assertEquals(0f, fixture.pulse.value, 0f)

            fixture.resume()
            fixture.pump(12)
            assertTrue(fixture.loop.value > 0f)
            assertTrue(fixture.pulse.value > 0f)
        } finally {
            fixture.close()
        }
    }

    @Test
    fun coveredLoopsPauseAndResumeWithoutRestarting() {
        val fixture = Fixture(resumed = true)
        try {
            fixture.pump(12)
            fixture.pause()
            val loop = fixture.loop.value
            val pulse = fixture.pulse.value
            val pausedAt = fixture.now
            fixture.pump(20)
            assertEquals("A covered page must not redraw its sweep", loop, fixture.loop.value, 0f)
            assertEquals("A covered page must not redraw its pulse", pulse, fixture.pulse.value, 0f)

            fixture.resume()
            fixture.pump(5)
            val expected = (loop + (fixture.now - pausedAt) / 2_000f) % 1f
            assertEquals("Resume keeps the original sweep phase", expected, fixture.loop.value, 0.02f)
        } finally {
            fixture.close()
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
        lateinit var loop: State<Float>
        lateinit var pulse: State<Float>
        lateinit var ultra: FloatState
        lateinit var thinking: State<Int>
        val showThinking = mutableStateOf(true)
        val message = mutableStateOf(ThinkingMessageUi("thinking", "", true, elapsedSeconds = 3))
        val now: Long get() = SystemClock.uptimeMillis()

        init {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            if (resumed) resume()
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides this@Fixture) {
                        loop = rememberMapleLoopProgress(periodMillis = 2_000)
                        pulse = requireNotNull(rememberMaplePulse(true, 1_000, 0f, 1f))
                        ultra = rememberUltraClock(ultra = true)
                        if (showThinking.value) thinking = rememberThinkingSeconds(message.value)
                    }
                }
            })
        }

        fun pause() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            shadowOf(Looper.getMainLooper()).idle()
        }

        fun resume() {
            registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
            shadowOf(Looper.getMainLooper()).idle()
        }

        fun pump(count: Int) {
            repeat(count) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idle()
                ShadowLooper.idleMainLooper(16, TimeUnit.MILLISECONDS)
                frames.sendFrame(now * 1_000_000L)
                activity.window.decorView.apply {
                    measure(
                        View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
                    )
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
