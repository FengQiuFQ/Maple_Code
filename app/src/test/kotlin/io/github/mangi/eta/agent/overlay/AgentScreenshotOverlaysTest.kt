package io.github.mangi.eta.agent.overlay

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Looper
import android.view.View
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34, 36], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AgentScreenshotOverlaysTest {
    @Test
    fun displayCaptureHidesOnlyOnAndroid13AndRestoresTheOriginalAlpha() = fixture { view ->
        val duringCapture = onWorker { AgentScreenshotOverlays.withoutOverlays { view.alpha } }
        assertEquals(if (Build.VERSION.SDK_INT == 33) 0f else 0.65f, duringCapture, 0.001f)
        assertEquals(0.65f, view.alpha, 0.001f)
    }

    @Test
    fun failedCaptureRestoresTheOverlayAndAllowsTheNextCapture() = fixture { view ->
        val failed = onWorker {
            runCatching { AgentScreenshotOverlays.withoutOverlays<Unit> { error("capture failed") } }
        }
        assertTrue(failed.isFailure)
        assertEquals(0.65f, view.alpha, 0.001f)
        assertEquals("next capture", onWorker { AgentScreenshotOverlays.withoutOverlays { "next capture" } })
        assertEquals(0.65f, view.alpha, 0.001f)
    }

    @Test
    @Config(sdk = [33])
    fun preparationTimeoutSkipsCaptureAndReleasesTheOverlayForTheNextCapture() = fixture { view ->
        val captured = AtomicBoolean(false)
        val worker = Executors.newSingleThreadExecutor()
        try {
            // Keep the main looper paused until the worker's real readiness timeout expires.
            val result = worker.submit<Result<Unit>> {
                runCatching { AgentScreenshotOverlays.withoutOverlays { captured.set(true) } }
            }
            assertTrue(result.get(3, TimeUnit.SECONDS).exceptionOrNull() is TimeoutException)
            assertFalse(captured.get())
        } finally {
            worker.shutdownNow()
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(0.65f, view.alpha, 0.001f)
        assertEquals("next capture", onWorker { AgentScreenshotOverlays.withoutOverlays { "next capture" } })
        assertEquals(0.65f, view.alpha, 0.001f)
    }

    @Test
    @Config(sdk = [33])
    fun interruptedPreparationSkipsCapturePreservesCancellationAndRestoresTheOverlay() = fixture { view ->
        val captured = AtomicBoolean(false)
        val interrupted = AtomicBoolean(false)
        val failure = AtomicReference<Throwable>()
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val worker = Thread {
            started.countDown()
            try {
                AgentScreenshotOverlays.withoutOverlays { captured.set(true) }
            } catch (error: Throwable) {
                failure.set(error)
                interrupted.set(Thread.currentThread().isInterrupted)
            } finally {
                finished.countDown()
            }
        }
        worker.start()
        try {
            assertTrue(started.await(1, TimeUnit.SECONDS))
            worker.interrupt()
            assertTrue(finished.await(2, TimeUnit.SECONDS))
            assertTrue(failure.get() is InterruptedException)
            assertTrue(interrupted.get())
            assertFalse(captured.get())
        } finally {
            worker.interrupt()
            worker.join(1_000)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(0.65f, view.alpha, 0.001f)
        assertEquals("next capture", onWorker { AgentScreenshotOverlays.withoutOverlays { "next capture" } })
        assertEquals(0.65f, view.alpha, 0.001f)
    }

    private fun fixture(block: (View) -> Unit) {
        val owner = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val view = AgentScreenshotOverlays.register(View(owner.get()).apply { alpha = 0.65f })
        owner.get().setContentView(view)
        try {
            block(view)
        } finally {
            owner.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun <T> onWorker(block: () -> T): T {
        val worker = Executors.newSingleThreadExecutor()
        try {
            val result = worker.submit<T>(block)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!result.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
                Thread.yield()
            }
            return result.get(1, TimeUnit.SECONDS)
        } finally {
            shadowOf(Looper.getMainLooper()).idle()
            worker.shutdownNow()
        }
    }
}
