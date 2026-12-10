package io.github.mangi.eta.ui.screens.phone

import android.app.Application
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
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
class PhoneSettingsWriterTest {
    @Test
    fun slowCommitLeavesMainFreeAndLaterWritesKeepTheirOrder() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val events = CopyOnWriteArrayList<String>()
        try {
            val writer = PhoneSettingsWriter(RuntimeEnvironment.getApplication(), scope)
            writer.submit(
                write = {
                    assertFalse(Looper.myLooper() == Looper.getMainLooper())
                    firstStarted.countDown()
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS))
                    events += "first"
                },
                afterWrite = {
                    assertEquals(Looper.getMainLooper(), Looper.myLooper())
                    events += "first_saved"
                },
            )
            writer.submit(write = { events += "second" }, afterWrite = { events += "second_saved" })
            pumpUntil { firstStarted.count == 0L }
            var mainResponded = false
            android.os.Handler(Looper.getMainLooper()).post { mainResponded = true }
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(mainResponded)
            assertTrue(events.isEmpty())
            releaseFirst.countDown()
            pumpUntil { events.size == 4 }
            assertEquals(listOf("first", "first_saved", "second", "second_saved"), events.toList())
        } finally {
            releaseFirst.countDown()
            scope.cancel()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun pumpUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(1)
        }
        assertTrue("Background write did not complete", condition())
    }
}
