package io.github.mangi.eta.ui.components.maple

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.os.SystemClock
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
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
class MapleHapticsTest {
    @Test
    fun ordinaryFeedbackDoesNotResolveHardwareAndUltraResolvesOnlyOnce() {
        val feedback = RecordingFeedback()
        var resolutions = 0
        val haptics = MapleHaptics(feedback) { resolutions++; null }
        assertEquals(0, resolutions)
        haptics.click()
        haptics.toggle(true)
        haptics.toggle(false)
        haptics.step()
        haptics.tick()
        haptics.confirm()
        haptics.reject()
        haptics.longPress()
        haptics.threshold()
        assertEquals(0, resolutions)
        assertEquals(
            listOf(HapticFeedbackType.ContextClick, HapticFeedbackType.ToggleOn, HapticFeedbackType.ToggleOff,
                HapticFeedbackType.SegmentTick, HapticFeedbackType.SegmentFrequentTick, HapticFeedbackType.Confirm,
                HapticFeedbackType.Reject, HapticFeedbackType.LongPress, HapticFeedbackType.GestureThresholdActivate),
            feedback.events,
        )
        haptics.ultra()
        haptics.ultra()
        assertEquals(1, resolutions)
        assertEquals(listOf(HapticFeedbackType.LongPress, HapticFeedbackType.LongPress), feedback.events.takeLast(2))
    }

    @Test
    fun silentUltraDoesNotResolveHardware() {
        var resolutions = 0
        MapleHaptics(SilentHapticFeedback) { resolutions++; null }.ultra()
        assertEquals(0, resolutions)
    }

    @Test
    fun composingClickableRowsDoesNotQueryTheVibratorService() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        val context = CountingContext(activity)
        val feedback = RecordingFeedback()
        val clicks = mutableListOf<() -> Unit>()
        var actions = 0
        try {
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            activity.setContentView(ComposeView(activity).apply {
                setParentCompositionContext(recomposer)
                setContent {
                    CompositionLocalProvider(LocalContext provides context, LocalHapticFeedback provides feedback) {
                        val callbacks = List(30) { rememberHapticClick { actions++ } }
                        SideEffect { clicks.clear(); clicks.addAll(callbacks) }
                    }
                }
            })
            repeat(4) {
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
            assertEquals(30, clicks.size)
            assertEquals(0, context.vibratorQueries)
            clicks.forEach { it() }
            assertEquals(30, actions)
            assertEquals(0, context.vibratorQueries)
            assertTrue(feedback.events.all { it == HapticFeedbackType.ContextClick })
            assertEquals(30, feedback.events.size)
        } finally {
            recomposer.cancel()
            scope.cancel()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private class CountingContext(base: Context) : ContextWrapper(base) {
        var vibratorQueries = 0
        override fun getSystemService(name: String): Any? {
            if (name == Context.VIBRATOR_MANAGER_SERVICE) {
                vibratorQueries++
                return null
            }
            return super.getSystemService(name)
        }
    }

    private class RecordingFeedback : HapticFeedback {
        val events = mutableListOf<HapticFeedbackType>()
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            events += hapticFeedbackType
        }
    }
}
