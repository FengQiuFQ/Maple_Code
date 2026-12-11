package io.github.mangi.eta.agent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpStdioLifecycleTest {
    @Test
    fun stoppingWhileAnExitIsBeingCleanedUpPreventsItsRestart() {
        val lifecycle = McpStdioLifecycle()
        val exitedGeneration = lifecycle.beginGeneration()

        // 退出回调已移除进程，但尚未完成清理；此时用户停止或删除服务器。
        lifecycle.beginGeneration()

        assertNull(lifecycle.nextRetry(exitedGeneration))
    }

    @Test
    fun aStoppedRetryStaysCancelledWhenTheNextGenerationAlsoReachesAttemptOne() {
        val lifecycle = McpStdioLifecycle()
        val oldGeneration = lifecycle.beginGeneration()
        val oldRetry = lifecycle.nextRetry(oldGeneration)!!

        lifecycle.beginGeneration()
        val nextGeneration = lifecycle.beginGeneration()
        val nextRetry = lifecycle.nextRetry(nextGeneration)!!

        assertEquals(1, oldRetry.attempt)
        assertEquals(1, nextRetry.attempt)
        assertFalse(lifecycle.isCurrent(oldRetry))
        assertTrue(lifecycle.isCurrent(nextRetry))
    }

    @Test
    fun startingANewProcessMakesOlderExitCallbacksObsolete() {
        val lifecycle = McpStdioLifecycle()
        val oldGeneration = lifecycle.beginGeneration()
        val runningGeneration = lifecycle.beginGeneration()

        assertNull(lifecycle.nextRetry(oldGeneration, stableRun = true))
        assertTrue(lifecycle.isCurrent(runningGeneration))
        assertNotNull(lifecycle.nextRetry(runningGeneration))
    }

    @Test
    fun retryFailuresCountUntilTheProcessHasRunStably() {
        val lifecycle = McpStdioLifecycle()
        val generation = lifecycle.beginGeneration()
        val first = lifecycle.nextRetry(generation)!!
        val second = lifecycle.nextRetry(generation)!!

        assertEquals(1, first.attempt)
        assertEquals(2, second.attempt)
        assertFalse(lifecycle.isCurrent(first))
        assertTrue(lifecycle.isCurrent(second))
        assertEquals(1, lifecycle.nextRetry(generation, stableRun = true)!!.attempt)
    }

    @Test
    fun switchingBetweenProotAndChrootRequiresANewSession() {
        val session = McpStdioSessionState(
            configuration = "debian:server",
            rootfsPath = "/data/user/0/dev.mapleai.code/files/proot/debian/rootfs",
            startedAt = 0,
        )

        assertTrue(session.canReuse("debian:server", "/data/user/0/dev.mapleai.code/files/proot/debian/rootfs"))
        assertFalse(session.canReuse("debian:server", "/data/user/0/dev.mapleai.code/files/terminal/debian/rootfs"))
        assertFalse(session.canReuse("debian:other-server", "/data/user/0/dev.mapleai.code/files/proot/debian/rootfs"))
    }

    @Test
    fun usingASessionAfterAnIdleCandidateWasFoundCancelsItsEviction() {
        val session = McpStdioSessionState("server", "/rootfs", startedAt = 0)
        assertTrue(session.isIdle(now = 1_000, timeoutMs = 1_000, inFlight = 0))

        session.beginUse(now = 1_001)
        assertFalse(session.isIdle(now = 1_002, timeoutMs = 1_000, inFlight = 0))
        session.endUse(now = 1_003)

        assertFalse(session.isIdle(now = 1_004, timeoutMs = 1_000, inFlight = 0))
        assertTrue(session.isIdle(now = 2_003, timeoutMs = 1_000, inFlight = 0))
    }

    @Test
    fun anActiveLeaseProtectsTheConnectionBetweenRequests() {
        val session = McpStdioSessionState("server", "/rootfs", startedAt = 0)
        session.beginUse(now = 1)
        session.beginUse(now = 2)
        session.endUse(now = 3)

        assertFalse(session.isIdle(now = 10_000, timeoutMs = 1_000, inFlight = 0))
        session.endUse(now = 10_001)
        assertFalse(session.isIdle(now = 11_001, timeoutMs = 1_000, inFlight = 1))
        assertTrue(session.isIdle(now = 11_001, timeoutMs = 1_000, inFlight = 0))
    }
}
