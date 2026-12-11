package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleAccountUser
import io.github.mangi.eta.data.account.MapleFailureKind
import io.github.mangi.eta.data.account.MapleModelFamily
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleModelAccessStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val groups = listOf(
        MapleAccountGroup("one", "", 1.0),
        MapleAccountGroup("two", "", 0.32),
    )

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun labelRefreshReplacesMetadataWithoutLoadingAgainOrChangingTheDraftSelection() = runBlocking {
        val reads = AtomicInteger()
        val store = MapleModelAccessStore(scope) {
            reads.incrementAndGet()
            MapleResult.Success(listOf("gpt-5"))
        }
        store.prepare(state())
        awaitOffers(store, 2)
        store.selectFamily(MapleModelFamily.OPENAI)
        store.selectGroup("two")

        store.updateGroups(groups.map { it.copy(label = "Codex 92+缓", ratio = 0.28) })

        assertTrue(store.load is MapleGroupOffersLoad.Ready)
        assertEquals(listOf("Codex 92+缓", "Codex 92+缓"), store.groupsFor(MapleModelFamily.OPENAI).map { it.group.displayName })
        assertEquals("two", store.group)
        assertEquals(MapleModelFamily.OPENAI, store.family)
        assertTrue(store.canConfirm)
        assertEquals(2, reads.get())
    }

    @Test
    fun newGroupLoadsInTheBackgroundWhileExistingGroupsStayUsable() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val store = MapleModelAccessStore(scope) { name ->
            if (name == "three") {
                started.complete(Unit)
                release.await()
            }
            MapleResult.Success(listOf("gpt-5"))
        }
        store.prepare(state())
        awaitOffers(store, 2)
        store.selectGroup("two")

        store.updateGroups(groups + MapleAccountGroup("three", "", 0.5))
        withTimeout(5_000) { started.await() }

        assertTrue(store.load is MapleGroupOffersLoad.Ready)
        assertTrue(store.canConfirm)
        store.selectGroup("one")
        release.complete(Unit)
        awaitOffers(store, 3)
        assertEquals("one", store.group)
        assertTrue(store.canConfirm)
    }

    @Test
    fun removedGroupDisappearsWithoutRestoringTheOldSelection() = runBlocking {
        val store = MapleModelAccessStore(scope) { MapleResult.Success(listOf("gpt-5")) }
        store.prepare(state())
        awaitOffers(store, 2)

        store.updateGroups(groups.drop(1))

        assertTrue(store.load is MapleGroupOffersLoad.Ready)
        assertEquals(listOf("two"), store.groupsFor(MapleModelFamily.OPENAI).map { it.group.name })
        assertNull(store.group)
        assertFalse(store.canConfirm)
        store.updateGroups(emptyList())
        assertTrue(store.groupsFor(MapleModelFamily.OPENAI).isEmpty())
        assertFalse(store.canConfirm)
    }

    @Test
    fun labelRefreshDuringInitialLoadingKeepsTheRequestAndUsesTheNewLabel() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reads = AtomicInteger()
        val store = MapleModelAccessStore(scope) {
            reads.incrementAndGet()
            started.complete(Unit)
            release.await()
            MapleResult.Success(listOf("gpt-5"))
        }
        store.prepare(state().copy(groups = groups.take(1)))
        withTimeout(5_000) { started.await() }

        store.updateGroups(groups.take(1).map { it.copy(label = "Codex 92+缓") })
        release.complete(Unit)
        awaitOffers(store, 1)

        assertEquals("Codex 92+缓", store.groupsFor(MapleModelFamily.OPENAI).single().group.displayName)
        assertEquals(1, reads.get())
        assertEquals("one", store.group)
    }

    @Test
    fun failingNewGroupReadKeepsTheVisibleListAndCanBeRetried() = runBlocking {
        val fail = AtomicBoolean(true)
        val store = MapleModelAccessStore(scope) { name ->
            if (name == "three" && fail.get()) MapleResult.Failure(MapleFailureKind.Server, "offline")
            else MapleResult.Success(listOf("gpt-5"))
        }
        store.prepare(state())
        awaitOffers(store, 2)
        store.selectGroup("two")
        store.updateGroups(groups + MapleAccountGroup("three", "", 0.5))
        withTimeout(5_000) { while (store.error == null) delay(5) }

        assertTrue(store.load is MapleGroupOffersLoad.Ready)
        assertEquals("two", store.group)
        assertTrue(store.canConfirm)
        fail.set(false)
        store.retry()
        awaitOffers(store, 3)
        assertNull(store.error)
        assertEquals("two", store.group)
    }

    private suspend fun awaitOffers(store: MapleModelAccessStore, count: Int): Unit = withTimeout(5_000) {
        while ((store.load as? MapleGroupOffersLoad.Ready)?.offers?.size != count) delay(5)
        // 预选在同一轮加载结束时完成。
        while (count > 0 && store.family == null) delay(5)
    }

    private fun state(): MapleAccountState.SignedIn = MapleAccountState.SignedIn(
        user = MapleAccountUser(7, "maple", "Maple", "m@example.com", "one", 0, 0, 0),
        status = MapleServiceStatus.Default,
        groups = groups,
        selectedGroup = "one",
        connection = null,
        connectionError = null,
        refreshing = false,
        refreshError = null,
    )
}
