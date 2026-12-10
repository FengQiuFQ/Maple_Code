package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.share.MapleAppResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
}
