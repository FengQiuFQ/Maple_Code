package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFenceModelsTest {
    private val item = JSONObject().put("id", "card").put("ready", true)
        .put("languages", JSONArray(listOf("maple-card")))
    private val entry = PluginEntry("fixture", "1.0.0", "Fixture", enabled = true, generation = 7,
        native = JSONObject().put("contributes", JSONObject().put("message.fences", JSONArray().put(item))))
    private val target = PluginTarget(entry, "message.fences", item, sessionId = "session-a", messageId = "message-a")
    private fun key(source: String = "body") = pluginFenceKey(target, "maple-card", "en", source)
    private fun snapshot() = PluginPanelSnapshot(JSONObject().put("type", "text").put("value", "content"), JSONObject(), null, false)

    @Test
    fun onlyDeclaredCustomLanguagesMatchReadyEnabledInstances() {
        assertEquals("maple-card", pluginFenceLanguage(" MAPLE-CARD "))
        listOf("json", "PYTHON", "HTML", "bash", "dsh-ui", "mermaid", "", "maple-card extra").forEach {
            assertNull(pluginFenceLanguage(it))
        }
        assertNotNull(pluginFenceTarget(listOf(entry), "maple-card", "session-a"))
        assertNull(pluginFenceTarget(listOf(entry), "other", "session-a"))
        assertNull(pluginFenceTarget(listOf(entry.copy(enabled = false)), "maple-card", "session-a"))
        assertNull(pluginFenceTarget(listOf(entry.copy(generation = 0)), "maple-card", "session-a"))
        assertNull(pluginFenceTarget(listOf(entry.copy(error = "stopped")), "maple-card", "session-a"))
        item.put("ready", false)
        assertNull(pluginFenceTarget(listOf(entry), "maple-card", "session-a"))
    }

    @Test
    fun cacheIdentityIncludesInstanceMessageLocaleAndExactContent() {
        val original = key()
        assertNotEquals(original, key("body\n"))
        assertNotEquals(original, pluginFenceKey(target.copy(messageId = "message-b"), "maple-card", "en", "body"))
        assertNotEquals(original, pluginFenceKey(target.copy(sessionId = "session-b"), "maple-card", "en", "body"))
        assertNotEquals(original, pluginFenceKey(target.copy(entry = entry.copy(generation = 8)), "maple-card", "en", "body"))
        assertNotEquals(original, pluginFenceKey(target, "maple-card", "zh-Hans", "body"))
        assertNotEquals(original, pluginFenceKey(target, "maple-card", "en", "body", offset = 12))
        assertEquals(64, original.contentHash.length)
    }

    @Test
    fun messageAutoExpandBudgetDoesNotGrowOnRecomposition() {
        val budget = PluginFenceBudget()
        assertEquals(0, budget.claim(12))
        assertEquals(0, budget.claim(12))
        assertEquals(listOf(1, 2, 3, 4), listOf(20, 30, 40, 50).map(budget::claim))
        assertEquals(4, PluginFenceAutoExpanded)
    }

    @Test
    fun patchTargetsKeepMessageAndInstanceBoundaries() {
        fun update(other: PluginTarget = target) = PluginPanelUpdate(other, "card", JSONObject())
        assertTrue(pluginFenceUpdateMatches(target, update()))
        assertFalse(pluginFenceUpdateMatches(target, update(target.copy(messageId = "message-b"))))
        assertFalse(pluginFenceUpdateMatches(target, update(target.copy(sessionId = "session-b"))))
        assertFalse(pluginFenceUpdateMatches(target, update(target.copy(surface = "panels"))))
        assertFalse(pluginFenceUpdateMatches(target, update(target.copy(extra = JSONObject().put("fenceKey", "other-block")))))
        assertFalse(pluginFenceUpdateMatches(target, update(target.copy(entry = entry.copy(generation = 8)))))
    }

    @Test
    fun viewAndDataBudgetsAreCheckedBeforeDisplay() {
        val result = JSONObject().put("view", JSONObject().put("type", "text").put("value", "hello"))
        assertNotNull(pluginFenceSnapshot(result))
        result.getJSONObject("view").put("value", "a".repeat(16_384))
        assertNull(pluginFenceSnapshot(result))
        result.put("view", JSONObject().put("type", "unknown"))
        assertNull(pluginFenceSnapshot(result))
        result.put("view", JSONObject().put("type", "text").put("value", "hello"))
            .put("data", JSONObject().put("large", "x".repeat(32_768)))
        assertNull(pluginFenceSnapshot(result))
    }

    @Test
    fun failuresStayCachedUntilExplicitRetry() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val requests = PluginFenceRequests(owner, capacity = 8)
            var calls = 0
            repeat(3) {
                assertEquals("renderer failed", requests.load(key()) { calls++; error("renderer failed") }.error)
            }
            assertEquals(1, calls)
            requests.invalidate(key())
            assertNotNull(requests.load(key()) { calls++; snapshot() }.snapshot)
            assertEquals(2, calls)
        } finally { owner.cancel() }
    }

    @Test
    fun scrollingAwayDoesNotCancelSharedRendering() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val requests = PluginFenceRequests(owner)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var calls = 0
            val first = async { requests.load(key()) { calls++; started.complete(Unit); release.await(); snapshot() } }
            started.await()
            first.cancel()
            release.complete(Unit)
            assertNotNull(requests.load(key()) { calls++; snapshot() }.snapshot)
            assertEquals(1, calls)
        } finally { owner.cancel() }
    }

    @Test
    fun completedRequestCacheEvictsOldestEntry() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val requests = PluginFenceRequests(owner, capacity = 8)
            var calls = 0
            repeat(9) { i -> requests.load(key("$i")) { calls++; snapshot() } }
            requests.load(key("8")) { calls++; snapshot() }
            assertEquals(9, calls)
            requests.load(key("0")) { calls++; snapshot() }
            assertEquals(10, calls)
        } finally { owner.cancel() }
    }

    @Test
    fun listRenderingHasTwoActiveCallsAndEightPendingRequests() = runBlocking {
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val requests = PluginFenceRequests(owner)
            val release = CompletableDeferred<Unit>()
            val active = AtomicInteger()
            val tasks = (0 until 8).map { index ->
                async {
                    requests.load(key("$index")) {
                        active.incrementAndGet()
                        try { release.await(); snapshot() } finally { active.decrementAndGet() }
                    }
                }
            }
            withTimeout(1_000L) { while (active.get() < 2) delay(1) }
            val overflow = requests.load(key("overflow")) { error("queue overflow must not render") }
            assertEquals("busy", overflow.error)
            assertEquals(2, active.get())
            release.complete(Unit)
            assertTrue(tasks.awaitAll().all { it.snapshot != null })
        } finally { owner.cancel() }
    }
}
