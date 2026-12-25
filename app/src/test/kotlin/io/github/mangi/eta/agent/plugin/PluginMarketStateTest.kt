package io.github.mangi.eta.agent.plugin

import java.io.File
import java.io.IOException
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginMarketStateTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun sourceSwitchImmediatelyClearsOffersAndDiscardsLateResultsAndFailures() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pending = mutableListOf<Continuation<PluginMarketResult>>()
        val state = PluginMarketState(scope) { suspendCoroutine { pending += it } }
        try {
            state.refreshMarket()
            pending[0].resume(PluginMarketResult(listOf(offer(""))))
            assertEquals(1, state.market.value.size)
            state.selectMarketSource("https://first.example/")
            assertTrue(state.market.value.isEmpty())
            assertTrue(state.marketLoading.value)
            state.selectMarketSource("https://second.example/")
            pending[1].resumeWithException(IOException("late first failure"))
            assertTrue(state.marketLoading.value)
            assertEquals(null, state.marketError.value)
            pending[2].resume(PluginMarketResult(listOf(offer("https://second.example/"))))
            assertFalse(state.marketLoading.value)
            assertEquals("https://second.example/", state.market.value.single().marketSource)
            state.selectMarketSource("https://third.example/")
            state.selectMarketSource("https://fourth.example/")
            pending[4].resume(PluginMarketResult(listOf(offer("https://fourth.example/"))))
            pending[3].resume(PluginMarketResult(listOf(offer("https://third.example/"))))
            assertEquals("https://fourth.example/", state.market.value.single().marketSource)
            assertFalse(state.marketLoading.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun sourceSelectionAndCustomHistoryPersistAndRemovingCurrentReturnsToDefault() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File(temporary.newFolder(), "sources.json")
        fun state() = PluginMarketState(scope) { PluginMarketResult(emptyList()) }.also { it.initialize(file) }
        try {
            val original = state()
            original.selectMarketSource("https://first.example/index.json")
            original.selectMarketSource("https://second.example/dsh-go.json")
            original.selectMarketSource("")
            original.selectMarketSource("https://second.example/")
            val restored = state()
            assertEquals("https://second.example/", restored.marketSource.value)
            assertEquals(listOf("https://first.example/", "https://second.example/"), restored.marketSources.value)
            restored.removeMarketSource("https://first.example/")
            assertEquals("https://second.example/", restored.marketSource.value)
            restored.removeMarketSource("https://second.example/")
            assertEquals("", restored.marketSource.value)
            assertTrue(restored.marketSources.value.isEmpty())
            assertEquals("", state().marketSource.value)
            assertTrue(state().marketSources.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun anOfferFromAPreviousSourceOrReplacedListingCannotBeInstalled() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var version = "1.2.3"
        val state = PluginMarketState(scope) { source -> PluginMarketResult(listOf(offer(source).copy(version = version))) }
        try {
            state.refreshMarket()
            val initial = state.market.value.single()
            assertTrue(state.withCurrentOffer(initial) { true })
            state.selectMarketSource("https://custom.example/")
            assertThrows(IOException::class.java) { state.withCurrentOffer(initial) {} }
            val custom = state.market.value.single()
            assertTrue(state.withCurrentOffer(custom) { true })
            version = "1.2.4"
            state.refreshMarket()
            assertThrows(IOException::class.java) { state.withCurrentOffer(custom) {} }
            assertTrue(state.withCurrentOffer(null) { true })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedReadsExposeTheirReasonAndCanBeRetried() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var reads = 0
        val state = PluginMarketState(scope) {
            if (++reads == 1) throw IOException("connection interrupted")
            PluginMarketResult(listOf(offer("")))
        }
        try {
            state.refreshMarket()
            assertFalse(state.marketLoading.value)
            assertEquals("connection interrupted", state.marketError.value)
            state.refreshMarket()
            assertFalse(state.marketLoading.value)
            assertEquals(null, state.marketError.value)
            assertEquals(1, state.market.value.size)
            assertEquals(2, reads)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedSettingsWritesKeepTheSelectedSourceAndReportTheFailureUntilSaved() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val parent = temporary.newFile()
        val state = PluginMarketState(scope) { source -> PluginMarketResult(listOf(offer(source))) }
        state.initialize(File(parent, "sources.json"))
        try {
            state.selectMarketSource("https://custom.example/")
            assertEquals("https://custom.example/", state.marketSource.value)
            assertEquals(1, state.market.value.size)
            assertTrue(state.marketError.value.orEmpty().contains("could not be saved"))
            assertTrue(parent.delete())
            assertTrue(parent.mkdir())
            state.selectMarketSource("https://custom.example/")
            assertEquals(null, state.marketError.value)
            assertTrue(File(parent, "sources.json").isFile)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun builtinCommunitySelectionPersistsWithoutPollutingCustomHistoryOrBecomingRemovable() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File(temporary.newFolder(), "sources.json")
        fun state() = PluginMarketState(scope) { PluginMarketResult(emptyList()) }.also { it.initialize(file) }
        try {
            val original = state()
            val pro = PluginMarketCatalog.communitySources[0]
            val find = PluginMarketCatalog.communitySources[1]
            original.selectMarketSource(pro.indexes.last())
            assertEquals(pro.source, original.marketSource.value)
            assertTrue(original.marketSources.value.isEmpty())
            original.selectMarketSource("https://custom.example/")
            original.selectMarketSource(find.indexes.single())
            val restored = state()
            assertEquals(find.source, restored.marketSource.value)
            assertEquals(listOf("https://custom.example/"), restored.marketSources.value)
            restored.removeMarketSource(find.source)
            assertEquals(find.source, restored.marketSource.value)
            restored.removeMarketSource("https://custom.example/")
            assertTrue(restored.marketSources.value.isEmpty())
            assertEquals(find.source, restored.marketSource.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun legacyOfficialMirrorSelectionsMigrateToTheSameDefaultWithoutDuplicatingBuiltins() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val file = File(temporary.newFolder(), "sources.json")
        file.writeText("""{"source":"https://go.chimneys.ai/market/","sources":["https://dl.chimneys.ai/market/","https://dsh-market-pro.com/index.json","https://custom.example/"]}""")
        try {
            val state = PluginMarketState(scope) { PluginMarketResult(emptyList()) }
            state.initialize(file)
            assertEquals("", state.marketSource.value)
            assertEquals(listOf("https://custom.example/"), state.marketSources.value)
        } finally {
            scope.cancel()
        }
    }

    private fun offer(source: String) = PluginOffer("@test/plugin", "1.2.3", "Test", "", "", "", "", marketSource = source)
}
