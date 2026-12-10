package io.github.mangi.eta.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class SyncQuotaTest {
    @Test
    fun clientQuotaIsEightMiBOrTheServersSmallerQuota() {
        assertEquals(8L * MIB, state(100 * MIB).effectiveQuotaBytes)
        assertEquals(2L * MIB, state(2 * MIB).effectiveQuotaBytes)
        assertEquals(0L, state(0).effectiveQuotaBytes)
    }

    @Test
    fun successfulChangesConsumeTheSharedBudget() {
        val quota = SyncQuota(state(100 * MIB, used = 7 * MIB))
        quota.checkChange(0, MIB)
        quota.applyChange(0, MIB)
        assertEquals(8 * MIB, quota.usedBytes)
        expectFull { quota.checkChange(0, 1) }
    }

    @Test
    fun rejectedChecksLeaveTheBudgetUnchanged() {
        val quota = SyncQuota(state(8 * MIB, used = 8 * MIB))
        expectFull { quota.checkChange(0, 1) }
        assertEquals(8 * MIB, quota.usedBytes)
        quota.checkChange(MIB, 0)
        quota.applyChange(MIB, 0)
        assertEquals(7 * MIB, quota.usedBytes)
    }

    @Test
    fun existingOversizeDataCanBeCompressedOrDeletedWithoutBeingDiscarded() {
        val quota = SyncQuota(state(8 * MIB, used = 10 * MIB))
        quota.checkChange(4 * MIB, 4 * MIB)
        expectFull { quota.checkChange(4 * MIB, 4 * MIB + 1) }
        quota.checkChange(4 * MIB, 2 * MIB)
        quota.applyChange(4 * MIB, 2 * MIB)
        assertEquals(8 * MIB, quota.usedBytes)
    }

    private fun state(quota: Long, used: Long = 0) = SyncServerState(true, quota, used, "check")
    private fun expectFull(block: () -> Unit) {
        try {
            block()
            fail("expected the sync quota to be enforced")
        } catch (_: IllegalStateException) {
        }
    }

    private companion object { const val MIB = 1024L * 1024 }
}
