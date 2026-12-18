package io.github.mangi.eta.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.graphics.Rect
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorSpace
import android.hardware.HardwareBuffer
import android.os.Build
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34, 36], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class AccessibilityScreenshotRoutingTest {
    @Test
    fun displayCapturePreservesConvertedPixelsAndClosesTheSourceBuffer() {
        withCapture(converter = { screenshot ->
            screenshot.hardwareBuffer.use {
                Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
            }
        }) { service, capturer ->
            service.successfulScreenshot = true
            val result = captureOnWorker { capturer.captureDisplayScreenshot(0) }
            val bitmap = requireNotNull(result.bitmap)
            try {
                assertTrue(result.complete)
                assertEquals(4, bitmap.width)
                assertEquals(3, bitmap.height)
                assertEquals(Color.GREEN, bitmap.getPixel(2, 1))
                assertTrue(requireNotNull(service.lastBuffer).isClosed)
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun bitmapConversionExceptionIsReturnedAsAnErrorWithoutEscapingTheCallback() {
        withCapture(converter = { screenshot ->
            screenshot.hardwareBuffer.use { throw IllegalArgumentException("fixture conversion failure") }
        }) { service, capturer ->
            service.successfulScreenshot = true
            val result = captureOnWorker { capturer.captureDisplayScreenshot(0) }

            assertNull(result.bitmap)
            assertFalse(result.complete)
            assertFalse(result.timedOut)
            assertTrue(result.criticalWindowMissing)
            assertEquals(mapOf(0 to AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR), result.failureCodes)
            assertTrue(requireNotNull(service.lastBuffer).isClosed)
        }
    }

    @Test
    fun missingConvertedBitmapIsReportedAsAnInternalCaptureError() {
        withCapture(converter = { screenshot -> screenshot.hardwareBuffer.use { null } }) { service, capturer ->
            service.successfulScreenshot = true

            val result = captureOnWorker { capturer.captureDisplayScreenshot(0) }

            assertNull(result.bitmap)
            assertFalse(result.complete)
            assertFalse(result.timedOut)
            assertTrue(result.criticalWindowMissing)
            assertEquals(mapOf(0 to AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR), result.failureCodes)
            assertTrue(requireNotNull(service.lastBuffer).isClosed)
        }
    }

    @Test
    fun successArrivingAfterCancellationRecyclesItsBitmapInsteadOfChangingTheResult() {
        val converted = AtomicReference<Bitmap>()
        withCapture(converter = { screenshot ->
            screenshot.hardwareBuffer.use {
                Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888).also(converted::set)
            }
        }) { service, capturer ->
            service.deferScreenshot = true
            val returned = AtomicReference<AgentAccessibilityService.ScreenshotCaptureResult>()
            val worker = Thread { returned.set(capturer.captureDisplayScreenshot(0)) }
            worker.start()
            try {
                assertTrue(service.submitted.await(1, TimeUnit.SECONDS))
                worker.interrupt()
                worker.join(1_000)
                assertFalse(worker.isAlive)
                assertNotNull(returned.get())
                assertNull(returned.get().bitmap)

                service.deliverPendingSuccess()

                assertTrue(requireNotNull(converted.get()).isRecycled)
                assertTrue(requireNotNull(service.lastBuffer).isClosed)
                assertNull(returned.get().bitmap)
            } finally {
                worker.interrupt()
                worker.join(1_000)
            }
        }
    }

    @Test
    fun screenCaptureUsesTheAvailablePlatformApiAndPreservesCaptureErrors() {
        withCapture { service, capturer ->
            shadowOf(service).setWindows(listOf(window(17, "fixture.target")))
            val submissions = AtomicInteger()

            val result = captureOnWorker { capturer.captureScreenshotExcludingOverlays { submissions.incrementAndGet() } }

            assertNull(result.bitmap)
            assertTrue(result.criticalWindowMissing)
            assertFalse(result.timedOut)
            assertEquals(1, submissions.get())
            if (Build.VERSION.SDK_INT == 33) {
                assertEquals(listOf(0), service.displayRequests)
                assertEquals(emptyList<Int>(), service.windowRequests)
                assertEquals(mapOf(0 to AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS), result.failureCodes)
            } else {
                assertEquals(emptyList<Int>(), service.displayRequests)
                assertEquals(listOf(17), service.windowRequests)
                assertEquals(mapOf(17 to AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS), result.failureCodes)
            }
        }
    }

    @Test
    @Config(sdk = [33])
    fun excludedEntryWindowIsNotCapturedWhileItIsStillVisible() {
        withCapture { service, capturer ->
            shadowOf(service).setWindows(listOf(window(17, "fixture.target"), window(23, "fixture.entry")))
            val result = captureOnWorker { capturer.captureScreenshotExcludingOverlays(setOf("fixture.entry")) }

            assertNull(result.bitmap)
            assertTrue(result.criticalWindowMissing)
            assertEquals(listOf(23), result.missingWindowIds)
            assertEquals(emptyList<Int>(), service.displayRequests)
            assertEquals(emptyList<Int>(), service.windowRequests)
        }
    }

    private fun window(id: Int, packageName: String): AccessibilityWindowInfo = AccessibilityWindowInfo.obtain().also {
        val root = AccessibilityNodeInfo().apply { this.packageName = packageName }
        shadowOf(it).setId(id)
        shadowOf(it).setType(AccessibilityWindowInfo.TYPE_APPLICATION)
        shadowOf(it).setRoot(root)
        shadowOf(it).setBoundsInScreen(Rect(0, 0, 100, 100))
    }

    private fun withCapture(
        converter: ((AccessibilityService.ScreenshotResult) -> Bitmap?)? = null,
        block: (RecordingService, AccessibilityScreenshotCapturer) -> Unit,
    ) {
        val owner = Robolectric.buildService(RecordingService::class.java).create()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val capturer = if (converter == null) AccessibilityScreenshotCapturer(owner.get(), executor)
                else AccessibilityScreenshotCapturer(owner.get(), executor, converter)
            block(owner.get(), capturer)
        } finally {
            owner.destroy()
            executor.shutdownNow()
        }
    }

    private fun <T> captureOnWorker(block: () -> T): T {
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

    class RecordingService : AccessibilityService() {
        val displayRequests = CopyOnWriteArrayList<Int>()
        val windowRequests = CopyOnWriteArrayList<Int>()
        var successfulScreenshot = false
        var deferScreenshot = false
        var lastBuffer: HardwareBuffer? = null
        val submitted = CountDownLatch(1)
        private lateinit var pending: Pair<Executor, TakeScreenshotCallback>
        override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
        override fun onInterrupt() = Unit
        override fun takeScreenshot(displayId: Int, executor: Executor, callback: TakeScreenshotCallback) {
            displayRequests += displayId
            pending = executor to callback
            submitted.countDown()
            if (!deferScreenshot) executor.execute {
                if (successfulScreenshot) callback.onSuccess(screenshot())
                else callback.onFailure(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
            }
        }
        override fun takeScreenshotOfWindow(windowId: Int, executor: Executor, callback: TakeScreenshotCallback) {
            windowRequests += windowId
            executor.execute { callback.onFailure(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS) }
        }

        fun deliverPendingSuccess() {
            val delivered = CountDownLatch(1)
            pending.first.execute {
                try { pending.second.onSuccess(screenshot()) } finally { delivered.countDown() }
            }
            check(delivered.await(1, TimeUnit.SECONDS))
        }

        private fun screenshot(): ScreenshotResult {
            val buffer = HardwareBuffer.create(4, 3, HardwareBuffer.RGBA_8888, 1, 0L)
            lastBuffer = buffer
            return ReflectionHelpers.callConstructor(
                ScreenshotResult::class.java,
                ReflectionHelpers.ClassParameter.from(HardwareBuffer::class.java, buffer),
                ReflectionHelpers.ClassParameter.from(ColorSpace::class.java, ColorSpace.get(ColorSpace.Named.SRGB)),
                ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType!!, 1L),
            )
        }
    }
}
