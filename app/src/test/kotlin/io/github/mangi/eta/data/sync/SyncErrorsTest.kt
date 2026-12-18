package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.share.MapleAppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncErrorsTest {
    @Test
    fun knownServerCodesUseLocalMessages() {
        listOf(
            "sync_invalid_request", "sync_forbidden", "sync_not_enabled", "sync_item_too_large",
            "sync_quota_exceeded", "sync_conflict", "sync_cursor_expired", "sync_unavailable",
        ).forEach { code ->
            val failure = MapleAppResult.Failure(400, "invalid cloud sync parameters", code = code)
            assertNotEquals(failure.message, SyncErrors.failure(failure))
        }
    }

    @Test
    fun unclassifiedServerReasonsRemainAvailable() {
        val failure = MapleAppResult.Failure(502, "request ended before a response")
        assertEquals(failure.message, SyncErrors.failure(failure))
    }

    @Test
    fun missingCodeAndCaseDifferencesOnlyAffectPresentation() {
        val failure = MapleAppResult.Failure(403, " SYNC_QUOTA_EXCEEDED ")
        val mixedCase = MapleAppResult.Failure(403, "remote error", code = "Sync_Quota_Exceeded")
        assertTrue(SyncErrors.failure(failure).contains("空间已满"))
        assertEquals(SyncErrors.failure(failure), SyncErrors.failure(mixedCase))
        assertEquals("Sync_Quota_Exceeded", mixedCase.code)
    }
}
