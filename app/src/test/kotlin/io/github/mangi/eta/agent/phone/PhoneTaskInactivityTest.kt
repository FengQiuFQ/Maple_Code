package io.github.mangi.eta.agent.phone

import android.os.Looper
import io.github.mangi.eta.agent.approval.PhoneActionKind
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplaySnapshot
import java.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class PhoneTaskInactivityTest {
    @Test
    fun idleVirtualDisplayDoesNotCancelRunsOrDisableMainScreenTimeout() {
        val context = RuntimeEnvironment.getApplication()
        val displays = ReflectionHelpers.getField<MutableStateFlow<VirtualDisplaySnapshot>>(
            VirtualDisplayController, "mutableSnapshots",
        )
        val main = AgentRunController()
        val parent = AgentRunController()
        val child = AgentRunController()
        val looper = shadowOf(Looper.getMainLooper())
        try {
            PhoneTaskMonitor.ensureStarted(context, "main", main)
            PhoneTaskMonitor.ensureStarted(context, "parent", parent)
            // The first action itself can create the virtual display.
            displays.value = VirtualDisplaySnapshot(active = true, displayId = 7)
            PhoneTaskMonitor.recordStep(context, "parent", PhoneActionKind.TAP, null, PhoneStepOutcome.DONE)
            PhoneTaskMonitor.ensureStarted(context, "child", child)
            looper.idleFor(Duration.ofMinutes(4))
            assertFalse(parent.isCancelled)
            assertFalse(child.isCancelled)
            assertNull(PhoneTaskMonitor.pendingEnd("parent"))
            assertTrue(main.isCancelled)
            assertEquals(PhoneTaskEnd.INACTIVE, PhoneTaskMonitor.pendingEnd("main"))
            PhoneTaskMonitor.stop("child", PhoneTaskEnd.USER_STOPPED)
            assertTrue(child.isCancelled)
            assertFalse(parent.isCancelled)
            displays.value = VirtualDisplaySnapshot.Inactive
            PhoneTaskMonitor.recordStep(context, "parent", PhoneActionKind.TAP, null, PhoneStepOutcome.DONE)
            looper.idleFor(Duration.ofMinutes(4))
            assertTrue(parent.isCancelled)
        } finally {
            displays.value = VirtualDisplaySnapshot.Inactive
            for (id in listOf("main", "parent", "child")) PhoneTaskMonitor.finish(id, ok = false, cancelled = true)
            PhoneTaskMonitor.clearEnded()
            looper.idle()
        }
    }
}
