package io.github.mangi.eta.ui.screens.account

import io.github.mangi.eta.data.account.MapleAccountGroup
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleAccountUser
import io.github.mangi.eta.data.account.MapleAccountWire
import io.github.mangi.eta.data.account.MapleModelFamily
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleServiceStatus
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleGroupPlatformStoreTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mixedModels = listOf("gpt-5", "gpt-5-mini", "claude-opus-5", "qwen3", "gemini-3", "grok-4")

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun explicitOtherKeepsAwsMixedModelsOnlyInOther() = runBlocking {
        val groups = groups("""{"AWS":{"label":"AWS","platform":"other","ratio":0.2,"desc":"AWS渠道 智商自测","hidden":false}}""")
        val store = MapleModelAccessStore(scope) { MapleResult.Success(mixedModels) }
        store.prepare(state(groups))
        awaitOffers(store, 1)

        assertOnlyFamily(store, "AWS", MapleModelFamily.OTHER)
        assertEquals(mixedModels.size, store.groupsFor(MapleModelFamily.OTHER).single().count(MapleModelFamily.OTHER))
        assertEquals(MapleModelFamily.OTHER, store.family)
        assertEquals("AWS", store.group)
        assertTrue(store.canConfirm)
    }

    @Test
    fun knownPlatformsTakePriorityOverMixedModelFamilies() = runBlocking {
        val platforms = mapOf(
            "anthropic" to MapleModelFamily.ANTHROPIC,
            "openai" to MapleModelFamily.OPENAI,
            "domestic" to MapleModelFamily.DOMESTIC,
            "deepseek" to MapleModelFamily.DOMESTIC,
            "zhipu" to MapleModelFamily.DOMESTIC,
            "kimi" to MapleModelFamily.DOMESTIC,
            "qwen" to MapleModelFamily.DOMESTIC,
            "minimax" to MapleModelFamily.DOMESTIC,
            "gemini" to MapleModelFamily.OTHER,
            "grok" to MapleModelFamily.OTHER,
            "other" to MapleModelFamily.OTHER,
        )
        val groups = groups(platforms.keys.joinToString(prefix = "{", postfix = "}") { "\"$it\":{\"platform\":\"$it\",\"ratio\":1}" })
        val store = MapleModelAccessStore(scope) { MapleResult.Success(mixedModels) }
        store.prepare(state(groups))
        awaitOffers(store, groups.size)

        platforms.forEach { (name, family) ->
            assertOnlyFamily(store, name, family)
            assertEquals(mixedModels.size, store.groupsFor(family).single { it.group.name == name }.count(family))
        }
    }

    @Test
    fun missingBlankAndUnknownPlatformsKeepModelInference() = runBlocking {
        val groups = groups("""{"legacy":{"ratio":1},"blank":{"platform":"  ","ratio":1},"future":{"platform":"future-platform","ratio":1}}""")
        val store = MapleModelAccessStore(scope) { MapleResult.Success(mixedModels) }
        store.prepare(state(groups))
        awaitOffers(store, groups.size)

        MapleModelFamily.countsOf(mixedModels).forEach { (family, count) ->
            assertEquals(groups, store.groupsFor(family).map { it.group })
            assertTrue(store.groupsFor(family).all { it.count(family) == count })
        }
    }

    @Test
    fun missingPlatformKeepsOriginalPreselectionWhenModelCountsAreEqual() = runBlocking {
        val store = MapleModelAccessStore(scope) {
            MapleResult.Success(listOf("gpt-5", "claude-opus-5", "qwen3", "gemini-3"))
        }
        store.prepare(state(groups("""{"legacy":{"ratio":1}}""")))
        awaitOffers(store, 1)

        assertEquals(MapleModelFamily.OPENAI, store.family)
        assertEquals("legacy", store.group)
        assertTrue(store.canConfirm)
    }

    @Test
    fun silentPlatformRefreshReclassifiesCachedModelsAndKeepsRoute() = runBlocking {
        val reads = AtomicInteger()
        val store = MapleModelAccessStore(scope) {
            reads.incrementAndGet()
            MapleResult.Success(mixedModels)
        }
        store.prepare(state(groups("""{"AWS":{"label":"Old AWS","ratio":1}}""")))
        awaitOffers(store, 1)
        store.selectFamily(MapleModelFamily.OPENAI)
        store.selectGroup("AWS")
        val updated = groups("""{"AWS":{"label":"AWS","platform":"other","desc":"AWS渠道 智商自测","ratio":0.2}}""")

        store.updateGroups(updated)

        assertTrue(store.load is MapleGroupOffersLoad.Ready)
        assertOnlyFamily(store, "AWS", MapleModelFamily.OTHER)
        assertEquals(updated.single(), store.groupsFor(MapleModelFamily.OTHER).single().group)
        assertEquals(mixedModels.size, store.groupsFor(MapleModelFamily.OTHER).single().count(MapleModelFamily.OTHER))
        assertEquals(MapleModelFamily.OTHER, store.family)
        assertEquals("AWS", store.group)
        assertTrue(store.canConfirm)
        assertEquals(1, reads.get())
    }

    @Test
    fun platformRefreshDuringInitialReadUsesLatestMetadataWithoutAnotherRequest() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reads = AtomicInteger()
        val store = MapleModelAccessStore(scope) {
            reads.incrementAndGet()
            started.complete(Unit)
            release.await()
            MapleResult.Success(mixedModels)
        }
        store.prepare(state(groups("""{"AWS":{"ratio":1}}""")))
        withTimeout(5_000) { started.await() }

        store.updateGroups(groups("""{"AWS":{"platform":"other","ratio":0.2}}"""))
        release.complete(Unit)
        awaitOffers(store, 1)

        assertOnlyFamily(store, "AWS", MapleModelFamily.OTHER)
        assertEquals(MapleModelFamily.OTHER, store.family)
        assertEquals("AWS", store.group)
        assertEquals(1, reads.get())
    }

    @Test
    fun platformRefreshAlongsideNewGroupReclassifiesCachedOfferImmediately() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val awsReads = AtomicInteger()
        val store = MapleModelAccessStore(scope) { name ->
            if (name == "new") {
                started.complete(Unit)
                release.await()
            } else {
                awsReads.incrementAndGet()
            }
            MapleResult.Success(mixedModels)
        }
        store.prepare(state(groups("""{"AWS":{"ratio":1}}""")))
        awaitOffers(store, 1)
        store.selectFamily(MapleModelFamily.OPENAI)
        store.selectGroup("AWS")

        store.updateGroups(groups("""{"AWS":{"platform":"other","ratio":0.2},"new":{"platform":"openai","ratio":1}}"""))
        withTimeout(5_000) { started.await() }

        assertOnlyFamily(store, "AWS", MapleModelFamily.OTHER)
        assertEquals(MapleModelFamily.OTHER, store.family)
        assertEquals("AWS", store.group)
        assertTrue(store.canConfirm)
        release.complete(Unit)
        awaitOffers(store, 2)
        assertOnlyFamily(store, "AWS", MapleModelFamily.OTHER)
        assertEquals(1, awsReads.get())
    }

    private fun assertOnlyFamily(store: MapleModelAccessStore, name: String, expected: MapleModelFamily) {
        assertEquals(listOf(expected), MapleModelFamily.entries.filter { family -> store.groupsFor(family).any { it.group.name == name } })
    }

    private fun groups(json: String) = MapleAccountWire.groups(Json.parseToJsonElement(json))

    private suspend fun awaitOffers(store: MapleModelAccessStore, count: Int) = withTimeout(5_000) {
        while ((store.load as? MapleGroupOffersLoad.Ready)?.offers?.size != count || store.family == null) delay(5)
    }

    private fun state(groups: List<MapleAccountGroup>) = MapleAccountState.SignedIn(
        user = MapleAccountUser(7, "maple", "Maple", "m@example.com", groups.first().name, 0, 0, 0),
        status = MapleServiceStatus.Default,
        groups = groups,
        selectedGroup = groups.first().name,
        connection = null,
        connectionError = null,
        refreshing = false,
        refreshError = null,
    )
}
