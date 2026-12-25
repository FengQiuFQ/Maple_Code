package io.github.mangi.eta.agent.overlay

import android.app.Application
import android.graphics.Rect
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AgentOverlayClearanceTest {
    private class Capsule(val bounds: Rect) : AgentOverlayClearance.Host {
        var yielded = 0
        var restored = 0
        override fun capsuleTouchBounds() = bounds
        override fun yieldCapsule() { yielded++ }
        override fun scheduleCapsuleRestore(delayMs: Long) { restored++ }
        override fun cancelRestore() = Unit
    }

    @Test
    fun interruptedGestureRestoresOnlyIntersectingCapsulesAndLeavesOtherHostsRegistered() {
        val top = Capsule(Rect(10, 10, 100, 80))
        val bottom = Capsule(Rect(10, 900, 100, 980))
        val entered = CountDownLatch(1)
        val main = shadowOf(Looper.getMainLooper())
        AgentOverlayClearance.attach(bottom)
        AgentOverlayClearance.attach(top)
        val worker = Thread {
            try {
                AgentOverlayClearance.around(Rect(40, 30, 41, 31)) {
                    entered.countDown()
                    Thread.sleep(30_000)
                }
            } catch (_: InterruptedException) {
                // 停止当前任务。
            }
        }
        try {
            worker.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (entered.count > 0 && System.nanoTime() < deadline) {
                main.idle()
                Thread.sleep(2)
            }
            assertTrue(entered.count == 0L)
            assertEquals(1, top.yielded)
            assertEquals(0, top.restored)
            worker.interrupt()
            worker.join(1000)
            assertFalse(worker.isAlive)
            main.idle()
            assertEquals(1, top.restored)
            assertEquals(0, bottom.yielded)
            assertEquals(0, bottom.restored)
        } finally {
            worker.interrupt()
            AgentOverlayClearance.detach(top)
            AgentOverlayClearance.detach(bottom)
        }
    }
}
