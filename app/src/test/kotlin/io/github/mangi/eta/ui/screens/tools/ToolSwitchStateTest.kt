package io.github.mangi.eta.ui.screens.tools

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import io.github.mangi.eta.config.Prefs
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ToolSwitchStateTest {
    @Test
    fun blockedInitialReadDoesNotBlockMainOrOverwriteANewerSwitch() {
        val context = RuntimeEnvironment.getApplication()
        val backing = context.getSharedPreferences("tool_switch_async_test", Context.MODE_PRIVATE)
        backing.edit().putString(Prefs.Keys.AGENT_DISABLED_TOOLS_JSON, "[\"read_sms_code\"]").commit()
        val started = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val mainRead = AtomicBoolean(false)
        val blockFirst = AtomicBoolean(true)
        val preferences = object : SharedPreferences by backing {
            override fun getString(key: String?, defValue: String?): String? {
                val result = backing.getString(key, defValue)
                if (key == Prefs.Keys.AGENT_DISABLED_TOOLS_JSON) {
                    if (Looper.myLooper() == Looper.getMainLooper()) mainRead.set(true)
                    if (blockFirst.compareAndSet(true, false)) {
                        started.countDown()
                        check(releaseRead.await(5, TimeUnit.SECONDS))
                    }
                }
                return result
            }
        }
        val localField = Prefs::class.java.getDeclaredField("localAgent").apply { isAccessible = true }
        val original = localField.get(null)
        val cacheField = Class.forName("io.github.mangi.eta.ui.screens.tools.ToolSwitchStateKt")
            .getDeclaredField("cachedDisabledTools").apply { isAccessible = true }
        val originalCache = cacheField.get(null)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            localField.set(null, preferences)
            cacheField.set(null, null)
            val state = ToolSwitchState(context, scope)
            pumpUntil { started.count == 0L }
            assertFalse(state.loaded)
            state.setEnabled(listOf("tap"), false)
            assertTrue("tap_area" in state.disabledTools)
            assertFalse(Prefs.isToolEnabledInSet("tap", state.disabledTools))
            assertFalse(Prefs.isToolEnabledInSet("tap_area", state.disabledTools))
            assertFalse(mainRead.get())
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("tap_area" in state.disabledTools)
            releaseRead.countDown()
            pumpUntil { "tap_area" in state.disabledTools && "read_sms_code" in state.disabledTools }
            assertTrue(state.loaded)
            assertFalse(mainRead.get())
            assertTrue("tap_area" in Prefs.disabledTools(backing))

            state.setEnabled(listOf("tap_area"), true)
            pumpUntil { "tap_area" !in Prefs.disabledTools(backing) && "tap_area" !in state.disabledTools }
            assertTrue(Prefs.isToolEnabledInSet("tap", state.disabledTools))
            assertTrue(Prefs.isToolEnabledInSet("tap_area", state.disabledTools))
            state.setEnabled(listOf("tap_area"), false)
            pumpUntil { "tap_area" in Prefs.disabledTools(backing) && "tap_area" in state.disabledTools }
            assertFalse(Prefs.isToolEnabledInSet("tap", state.disabledTools))
            assertFalse(Prefs.isToolEnabledInSet("tap_area", state.disabledTools))
            assertTrue("read_sms_code" in state.disabledTools)
            assertFalse(mainRead.get())
        } finally {
            releaseRead.countDown()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
            localField.set(null, original)
            cacheField.set(null, originalCache)
        }
    }

    private fun pumpUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        assertTrue("Background preference update did not complete", condition())
    }
}
