package io.github.mangi.eta.ui.components.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginMentionRequestsTest {
    private val entry = mentionEntry()
    private val sources = pluginMentionSources(listOf(entry))
    private val query = pluginMentionQuery("secret draft @memo:key", 22, 22, setOf("memo"))!!
    private fun reply() = JSONObject().put("v", 1).put("items", JSONArray().put(mentionItem()))

    @Test
    fun executesTheActualRequestWithOnlyQueryAndSession() = runBlocking {
        var calls = 0
        val batch = loadPluginMentions(query, "session-A", sources, "en", { requested, op, params ->
            calls++
            assertEquals(entry, requested)
            assertEquals("mentions", op)
            assertEquals("key", params.getString("query"))
            assertEquals("session-A", params.getJSONObject("scope").getString("sessionId"))
            assertTrue(!params.toString().contains("secret"))
            reply()
        }, { true })
        assertEquals(1, calls)
        assertEquals("actual", batch.items.single().insertText)
    }

    @Test
    fun aSessionSwitchOrGenerationChangeDiscardsLateResults() = runBlocking {
        for (change in listOf("session", "generation", "query")) {
            val started = CompletableDeferred<Unit>()
            val result = CompletableDeferred<JSONObject>()
            var session = "session-A"
            var installed = listOf(entry)
            var sameQuery = true
            val pending = async {
                loadPluginMentions(query, session, sources, "en", { _, _, _ ->
                    started.complete(Unit)
                    result.await()
                }, { session == "session-A" && sameQuery && sources.all { pluginMentionSourceCurrent(it, installed) } })
            }
            started.await()
            when (change) {
                "session" -> session = "session-B"
                "generation" -> installed = listOf(entry.copy(generation = 8))
                else -> sameQuery = false
            }
            result.complete(reply())
            assertTrue(change, pending.await().items.isEmpty())
        }
    }

    @Test
    fun aQueryRetiredBeforeLoadingNeverSendsARequest() = runBlocking {
        val batch = loadPluginMentions(query, "session", sources, "en", { _, _, _ -> error("stale request") }, { false })
        assertTrue(batch.items.isEmpty())
    }

    @Test
    fun failuresAndTimeoutsRetainTheirRealOutcome() = runBlocking {
        val failure = loadPluginMentions(query, "session", sources, "en", { _, _, _ -> error("actual plugin error") }, { true })
        assertEquals("actual plugin error", failure.failures.single().reason)
        val timeout = loadPluginMentions(query, "session", sources, "en", { _, _, _ ->
            reply().put("timedOut", JSONArray().put(entry.name))
        }, { true })
        assertTrue(timeout.failures.single().timedOut)
        assertEquals(1, timeout.items.size)
        val invalid = loadPluginMentions(query, "session", sources, "en", { _, _, _ ->
            reply().put("v", 2)
        }, { true })
        assertTrue(invalid.failures.single().invalidResponse)
    }

    @Test(expected = CancellationException::class)
    fun cancellationPropagatesInsteadOfBecomingAnEmptySuccess() = runBlocking {
        loadPluginMentions(query, "session", sources, "en", { _, _, _ -> throw CancellationException("cancelled") }, { true })
        Unit
    }
}
