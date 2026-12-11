package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.account.MapleSessionIdentity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSessionScopeTest {
    @Test
    fun changingAccountLocksTheKeyAndCancelsAnActiveOperation() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val initial = MapleSessionIdentity(7, 1)
            val identities = MutableStateFlow<MapleSessionIdentity?>(initial)
            val session = SyncSessionScope(identities, scope) {}
            val key = SyncCrypto.SyncKey(ByteArray(32))
            session.setKey(initial, key)
            val entered = CompletableDeferred<Unit>()
            val active = launch {
                session.run(initial) { entered.complete(Unit); awaitCancellation() }
            }
            entered.await()

            identities.value = MapleSessionIdentity(8, 2)
            active.join()

            assertTrue(active.isCancelled)
            assertNull(session.keyFor(initial))
            assertNull(session.keyFor(identities.value!!))
            assertTrue(coroutineContext[kotlinx.coroutines.Job]!!.isActive)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loggingInAgainRequiresUnlockButAnUnchangedIdentityKeepsTheKey() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val initial = MapleSessionIdentity(7, 1)
            val identities = MutableStateFlow<MapleSessionIdentity?>(initial)
            val session = SyncSessionScope(identities, scope) {}
            val key = SyncCrypto.SyncKey(ByteArray(32))
            session.setKey(initial, key)
            identities.value = initial.copy()
            assertSame(key, session.keyFor(initial))

            identities.value = initial.copy(generation = 2)

            assertNull(session.keyFor(initial))
            assertNull(session.keyFor(identities.value!!))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun signingOutDiscardsTheKey() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val initial = MapleSessionIdentity(7, 1)
            val identities = MutableStateFlow<MapleSessionIdentity?>(initial)
            var notified = false
            val session = SyncSessionScope(identities, scope) { notified = true }
            session.setKey(initial, SyncCrypto.SyncKey(ByteArray(32)))
            assertFalse(notified)

            identities.value = null

            assertTrue(notified)
            assertNull(session.keyFor(initial))
        } finally {
            scope.cancel()
        }
    }
}
