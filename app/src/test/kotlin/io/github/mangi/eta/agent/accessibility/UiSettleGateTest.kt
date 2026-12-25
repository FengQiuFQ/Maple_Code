package io.github.mangi.eta.agent.accessibility

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiSettleGateTest {
    @Test
    fun settlesPromptlyAfterFastUiEventAndQuietWindow() {
        val startNanos = System.nanoTime()
        val gate = UiSettleGate { (System.nanoTime() - startNanos) / 1_000_000L }
        val anchor = gate.currentSequence()
        val profile = UiSettleProfile(
            minWaitMs = 30L,
            firstEventWaitMs = 200L,
            quietWindowMs = 60L,
            maxWaitMs = 400L,
        )
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        try {
            scheduler.schedule({ gate.recordActivity() }, 20L, TimeUnit.MILLISECONDS)
            val elapsed = gate.awaitSettled(anchor, profile)
            assertTrue("应在首个事件 + 静默窗口后收敛，实际耗时=${elapsed}ms", elapsed in 70L..250L)
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun returnsAtFirstEventDeadlineWhenNoUiEventArrives() {
        val startNanos = System.nanoTime()
        val gate = UiSettleGate { (System.nanoTime() - startNanos) / 1_000_000L }
        val anchor = gate.currentSequence()
        val profile = UiSettleProfile(
            minWaitMs = 30L,
            firstEventWaitMs = 90L,
            quietWindowMs = 60L,
            maxWaitMs = 400L,
        )
        val elapsed = gate.awaitSettled(anchor, profile)
        assertTrue("无事件时应在 firstEventWaitMs 返回而非卡满 maxWaitMs，实际耗时=${elapsed}ms", elapsed in 80L..220L)
    }

    @Test
    fun continuousEventsAreCappedByMaxWaitMs() {
        val startNanos = System.nanoTime()
        val gate = UiSettleGate { (System.nanoTime() - startNanos) / 1_000_000L }
        val anchor = gate.currentSequence()
        val profile = UiSettleProfile(
            minWaitMs = 20L,
            firstEventWaitMs = 100L,
            quietWindowMs = 80L,
            maxWaitMs = 180L,
        )
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        try {
            scheduler.scheduleAtFixedRate({ gate.recordActivity() }, 10L, 25L, TimeUnit.MILLISECONDS)
            val elapsed = gate.awaitSettled(anchor, profile)
            assertTrue("持续动画必须被 maxWaitMs 封顶，实际耗时=${elapsed}ms", elapsed in 170L..320L)
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun ignoresStaleEventRecordedLongBeforeAwaitStarted() {
        val realStart = System.nanoTime()
        val gate = UiSettleGate { 1_300L + (System.nanoTime() - realStart) / 1_000_000L }
        val anchor = gate.currentSequence()
        // 模拟长按中段发生的早期无关刷新（早于进入收敛期 250ms），不应绕过首次事件等待
        gate.recordActivity(nowMs = 1_050L)
        val profile = UiSettleProfile(
            minWaitMs = 20L,
            firstEventWaitMs = 100L,
            quietWindowMs = 40L,
            maxWaitMs = 300L,
        )
        val elapsed = gate.awaitSettled(anchor, profile)
        assertTrue("过早的旧事件不应绕过 firstEventWaitMs，实际耗时=${elapsed}ms", elapsed >= 90L)
    }

    @Test
    fun respectsThreadInterruptionImmediately() {
        val startNanos = System.nanoTime()
        val gate = UiSettleGate { (System.nanoTime() - startNanos) / 1_000_000L }
        val anchor = gate.currentSequence()
        val profile = UiSettleProfile(
            minWaitMs = 50L,
            firstEventWaitMs = 250L,
            quietWindowMs = 100L,
            maxWaitMs = 500L,
        )
        Thread.currentThread().interrupt()
        try {
            val elapsed = gate.awaitSettled(anchor, profile)
            assertTrue("中断状态应立即返回，实际耗时=${elapsed}ms", elapsed < 50L)
            assertTrue("中断标记必须保留", Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun fastActivitySettlesBeforeFirstEventDeadline() {
        val gate = UiSettleGate()
        val anchor = gate.currentSequence()
        val activityAt = System.nanoTime() / 1_000_000L
        gate.recordActivity(nowMs = activityAt)

        // 静默期从事件起算，进入 awaitSettled 前完成的时间也属于这 30 ms。
        gate.awaitSettled(anchor, UiSettleProfile(10L, 800L, 30L, 1_000L))
        val elapsed = System.nanoTime() / 1_000_000L - activityAt

        assertTrue("elapsed=${elapsed}ms", elapsed in 30L..600L)
    }

    @Test
    fun noActivityReturnsAtFirstEventDeadline() {
        val gate = UiSettleGate()

        val elapsed = gate.awaitSettled(0L, UiSettleProfile(10L, 60L, 20L, 500L))

        assertTrue("elapsed=${elapsed}ms", elapsed >= 55L)
        assertTrue("elapsed=${elapsed}ms", elapsed < 400L)
    }

    @Test
    fun continuousActivityIsCapped() {
        val now = AtomicLong(1_000L)
        val waiting = CountDownLatch(2)
        val gate = UiSettleGate {
            waiting.countDown()
            now.get()
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Long> {
                gate.awaitSettled(0L, UiSettleProfile(10L, 100L, 80L, 150L))
            }
            assertTrue(waiting.await(2L, TimeUnit.SECONDS))
            repeat(15) {
                val eventAt = now.addAndGet(10L)
                gate.recordActivity(nowMs = eventAt)
            }

            assertEquals(150L, result.get(2L, TimeUnit.SECONDS).toLong())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun oldActivityDuringLongGestureDoesNotSkipFirstEventWait() {
        val gate = UiSettleGate()
        val anchor = gate.currentSequence()
        gate.recordActivity(nowMs = System.nanoTime() / 1_000_000L - 250L)

        val elapsed = gate.awaitSettled(anchor, UiSettleProfile(10L, 60L, 20L, 500L))

        assertTrue("elapsed=${elapsed}ms", elapsed >= 55L)
    }

    @Test
    fun otherDisplayActivityDoesNotShortenOrExtendTargetSettle() {
        val gate = UiSettleGate()
        val anchor = gate.currentSequence(displayId = 3)
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        try {
            scheduler.scheduleAtFixedRate({ gate.recordActivity(displayId = 0) }, 0L, 10L, TimeUnit.MILLISECONDS)

            val elapsed = gate.awaitSettled(anchor, UiSettleProfile(10L, 70L, 200L, 800L), displayId = 3)

            assertEquals(0L, gate.currentSequence(displayId = 3))
            assertTrue("elapsed=${elapsed}ms", elapsed >= 65L)
            assertTrue("elapsed=${elapsed}ms", elapsed < 600L)
        } finally {
            scheduler.shutdownNow()
        }
    }

    @Test
    fun activityDuringQueryIsNotLostBeforeWaiting() {
        val gate = UiSettleGate()
        val anchor = gate.currentSequence(displayId = 3)
        gate.recordActivity(displayId = 3)

        assertTrue(gate.awaitActivity(anchor, timeoutMs = 100L, displayId = 3))
        assertFalse(gate.awaitActivity(anchor, timeoutMs = 20L, displayId = 0))
    }

    @Test
    fun matchingActivityWakesPendingQueryWait() {
        val waiting = CountDownLatch(2)
        val gate = UiSettleGate {
            waiting.countDown()
            System.nanoTime() / 1_000_000L
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Boolean> { gate.awaitActivity(0L, timeoutMs = 5_000L, displayId = 3) }
            assertTrue(waiting.await(2L, TimeUnit.SECONDS))

            gate.recordActivity(displayId = 3)

            assertTrue(result.get(2L, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun clearingServiceStateReleasesPendingQueryWait() {
        val waiting = CountDownLatch(2)
        val gate = UiSettleGate {
            waiting.countDown()
            System.nanoTime() / 1_000_000L
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Boolean> { gate.awaitActivity(0L, timeoutMs = 5_000L) }
            assertTrue(waiting.await(2L, TimeUnit.SECONDS))

            gate.clear()

            assertFalse(result.get(2L, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun clearingServiceStateReleasesPendingSettle() {
        val waiting = CountDownLatch(2)
        val gate = UiSettleGate {
            waiting.countDown()
            System.nanoTime() / 1_000_000L
        }
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Long> {
                gate.awaitSettled(0L, UiSettleProfile(4_000L, 4_000L, 100L, 5_000L))
            }
            assertTrue(waiting.await(2L, TimeUnit.SECONDS))

            gate.clear()

            assertTrue(result.get(2L, TimeUnit.SECONDS) < 3_000L)
            assertEquals(0L, gate.currentSequence())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun interruptionStopsBothWaitsAndPreservesFlag() {
        val gate = UiSettleGate()
        Thread.currentThread().interrupt()
        try {
            assertFalse(gate.awaitActivity(0L, timeoutMs = 5_000L))
            assertTrue(gate.awaitSettled(0L, UiSettleProfile.TAP) < 100L)
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun disconnectedBeforeAwaitDoesNotEnterEitherWait() {
        val gate = UiSettleGate { 1_000L }

        assertFalse(gate.awaitActivity(0L, timeoutMs = 5_000L, isActive = { false }))
        assertEquals(0L, gate.awaitSettled(0L, UiSettleProfile.TAP, isActive = { false }))
    }

    @Test
    fun textEditingAndSystemPanelUseMatchingProfiles() {
        assertEquals(UiSettleProfile.INPUT, UiSettleProfile.forTool("replace_text"))
        assertEquals(UiSettleProfile.INPUT, UiSettleProfile.forTool("clear_text"))
        assertEquals(UiSettleProfile.INPUT, UiSettleProfile.forTool("paste_text"))
        assertEquals(UiSettleProfile.TAP, UiSettleProfile.forTool("open_system_panel"))
    }
}
