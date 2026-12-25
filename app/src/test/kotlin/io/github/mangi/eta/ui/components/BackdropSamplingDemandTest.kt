package io.github.mangi.eta.ui.components

import android.app.Application
import android.os.Looper
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class BackdropSamplingDemandTest {
    @Before
    fun useManualVsync() {
        // 同一测试进程跑过 Compose 后，写入 isActive 会触发帧请求，自动 vsync 会额外推进虚拟时钟。
        ShadowChoreographer.setPaused(true)
    }

    @Test
    fun samplingActivatesOutsideDrawAndExpiresAfterIdle() {
        val demand = BackdropSamplingDemand()
        try {
            repeat(20) { demand.sample() }
            assertFalse(demand.isActive)

            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(demand.isActive)

            idleFor(349L)
            assertTrue(demand.isActive)
            idleFor(1L)
            assertFalse(demand.isActive)
        } finally {
            demand.dispose()
        }
    }

    @Test
    fun continuousSamplingExtendsTheExistingLeaseUntilDrawingStops() {
        val demand = BackdropSamplingDemand()
        try {
            demand.sample()
            shadowOf(Looper.getMainLooper()).idle()
            repeat(10) {
                idleFor(100L)
                demand.sample()
                assertTrue(demand.isActive)
            }

            idleFor(349L)
            assertTrue(demand.isActive)
            idleFor(1L)
            assertFalse(demand.isActive)
        } finally {
            demand.dispose()
        }
    }

    @Test
    fun delayedActivationStillReceivesTimeToAttachCapture() {
        val demand = BackdropSamplingDemand()
        try {
            demand.sample()
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(demand.isActive)

            idleFor(349L)
            assertTrue(demand.isActive)
            idleFor(1L)
            assertFalse(demand.isActive)
        } finally {
            demand.dispose()
        }
    }

    @Test
    fun overlayRetainsCaptureUntilItClosesEvenWithoutNewDraws() {
        val demand = BackdropSamplingDemand()
        try {
            demand.holdActive(true)
            demand.sample()
            shadowOf(Looper.getMainLooper()).idle()

            idleFor(5_000L)
            assertTrue(demand.isActive)

            demand.holdActive(false)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(demand.isActive)
        } finally {
            demand.dispose()
        }
    }

    @Test
    fun stoppedDrawingCanResumeAfterTheCaptureLeaseExpires() {
        val demand = BackdropSamplingDemand()
        try {
            demand.sample()
            shadowOf(Looper.getMainLooper()).idle()
            idleFor(10_000L)
            assertFalse(demand.isActive)

            demand.sample()
            assertFalse(demand.isActive)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(demand.isActive)
        } finally {
            demand.dispose()
        }
    }

    @Test
    fun disposeCancelsPendingActivationAndIgnoresLateSamples() {
        val demand = BackdropSamplingDemand()
        demand.sample()
        demand.dispose()

        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(demand.isActive)

        demand.sample()
        demand.holdActive(true)
        idleFor(1_000L)
        assertFalse(demand.isActive)
    }

    @Test
    fun disposeReleasesAnActiveLeaseAndItsExpiryCallback() {
        val demand = BackdropSamplingDemand()
        demand.sample()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(demand.isActive)

        demand.dispose()
        assertFalse(demand.isActive)
        idleFor(1_000L)
        assertFalse(demand.isActive)
    }

    private fun idleFor(millis: Long) {
        // 在指定边界一次性推进时钟，再处理到期任务，避免逐个执行无关帧回调时额外推进时间。
        ShadowSystemClock.advanceBy(Duration.ofMillis(millis))
        shadowOf(Looper.getMainLooper()).idle()
    }
}
