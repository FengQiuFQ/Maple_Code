package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginHooksTest {
    @Test
    fun onlyEnabledDeclaredPluginsParticipateAndTextPassesInOrder() = runBlocking {
        val disabled = entry("disabled").copy(enabled = false)
        val undeclared = entry("undeclared").copy(native = JSONObject())
        val broken = entry("broken").copy(error = "exited")
        val unregistered = List(4) { entry("unused-$it").copy(registeredBeforeSend = false) }
        val calls = mutableListOf<String>()
        val runner = PluginBeforeSendRunner(
            entries = { unregistered + listOf(disabled, undeclared, broken, entry("first"), entry("second")) },
            request = { plugin, params ->
                calls += "${plugin.name}:${params.getString("sessionId")}:${params.getString("text")}"
                JSONObject().put("allow", true).put("modifiedText", params.getString("text") + "!")
            },
        )

        val result = runner.run("session", "hello", {}, { _, _ -> true })

        assertEquals(listOf("first:session:hello", "second:session:hello!"), calls)
        assertEquals("hello!!", result.text)
        assertTrue(result.allowed)
    }

    @Test
    fun timeoutAndPluginExceptionFailOpenWithinTheBound() = runBlocking {
        val calls = mutableListOf<String>()
        val runner = PluginBeforeSendRunner(
            entries = { listOf(entry("timeout"), entry("throws"), entry("healthy")) },
            request = { plugin, _ ->
                calls += plugin.name
                when (plugin.name) {
                    "timeout" -> delay(5_000)
                    "throws" -> error("plugin failed")
                }
                JSONObject().put("allow", true).put("modifiedText", "healthy result")
            },
        )

        val result = withTimeout(2_000) { runner.run("session", "hello", {}, { _, _ -> true }) }

        assertEquals(listOf("timeout", "throws", "healthy"), calls)
        assertEquals("healthy result", result.text)
        assertTrue(result.allowed)
    }

    @Test
    fun confirmationCancellationStopsFollowingPluginsAndPreservesWarnings() = runBlocking {
        val notices = mutableListOf<String>()
        val confirmations = mutableListOf<String>()
        val calls = mutableListOf<String>()
        val runner = PluginBeforeSendRunner(
            entries = { listOf(entry("first"), entry("second")) },
            request = { plugin, _ ->
                calls += plugin.name
                JSONObject().put("allow", true).put("modifiedText", "changed")
                    .put("warning", "Check this result").put("confirmPrompt", "Send changed text?")
            },
        )

        val result = runner.run("session", "hello", notices::add) { plugin, prompt ->
            confirmations += "${plugin.title}:$prompt"
            false
        }

        assertFalse(result.allowed)
        assertEquals(listOf("first"), calls)
        assertEquals(listOf("Check this result"), notices)
        assertEquals(listOf("first:Send changed text?"), confirmations)
    }

    @Test
    fun sendingWaitsForTheRealConfirmationAnswer() = runBlocking {
        val answer = CompletableDeferred<Boolean>()
        val runner = PluginBeforeSendRunner(
            entries = { listOf(entry("plugin")) },
            request = { _, _ -> JSONObject().put("allow", true).put("confirmPrompt", "Send?") },
        )
        val sending = async(start = CoroutineStart.UNDISPATCHED) {
            runner.run("session", "hello", {}, { _, _ -> answer.await() })
        }

        assertFalse(sending.isCompleted)
        answer.complete(true)

        assertTrue(sending.await().allowed)
    }

    @Test
    fun disabledOrRestartedInstanceCannotModifyTheSubmission() = runBlocking {
        var current = entry("plugin")
        val runner = PluginBeforeSendRunner(
            entries = { listOf(current) },
            request = { _, _ ->
                current = current.copy(generation = current.generation + 1)
                JSONObject().put("allow", false).put("modifiedText", "late result")
            },
        )

        val result = runner.run("session", "hello", {}, { _, _ -> error("stale confirmation") })

        assertTrue(result.allowed)
        assertEquals("hello", result.text)
    }

    @Test
    fun removingAPluginWhileConfirmingDiscardsItsRewriteAndContinues() = runBlocking {
        var current = entry("plugin")
        val runner = PluginBeforeSendRunner(
            entries = { listOf(current) },
            request = { _, _ -> JSONObject().put("allow", true).put("modifiedText", "changed")
                .put("confirmPrompt", "Send?") },
        )

        val result = runner.run("session", "hello", {}) { _, _ ->
            current = current.copy(enabled = false)
            false
        }

        assertTrue(result.allowed)
        assertEquals("hello", result.text)
    }

    @Test
    fun plainTextCannotBecomeASlashCommandAndTheChainHasFourPluginBudget() = runBlocking {
        val calls = mutableListOf<String>()
        val runner = PluginBeforeSendRunner(
            entries = { (1..5).map { entry("plugin-$it") } },
            request = { plugin, _ ->
                calls += plugin.name
                JSONObject().put("allow", true).put("modifiedText", "/terminal run")
            },
        )

        val result = runner.run("session", "hello", {}, { _, _ -> true })

        assertEquals(4, calls.size)
        assertEquals("hello", result.text)
        assertTrue(result.allowed)
    }

    @Test(expected = CancellationException::class)
    fun cancellingTheSubmissionIsNotMistakenForAPluginFailure() = runBlocking {
        PluginBeforeSendRunner(
            entries = { listOf(entry("plugin")) },
            request = { _, _ -> throw CancellationException("session changed") },
        ).run("session", "hello", {}, { _, _ -> true })
        Unit
    }

    @Test
    fun liveTurnAndToolStartsAreMetadataOnlyAndNeverReplayAfterCompletion() {
        val events = mutableListOf<Pair<String, JSONObject>>()
        val hooks = PluginRuntimeHooks { name, data -> events += name to data }
        val start = AgentEvent.RunStarted(1, 25, 2, true)
        val local = AgentEvent.ToolStarted(1, "local", "read_file", "private args", "private command")
        val hosted = AgentEvent.HostedToolStarted(2, "hosted", "web")
        listOf(start, start, local, local, hosted, hosted).forEach { hooks.event("a", "r", it) }
        hooks.completed("a", "r", "completed")
        hooks.event("a", "r", start)
        hooks.event("a", "r", local.copy(toolCallId = "late"))
        hooks.event("b", "r", start)
        assertEquals(listOf("turn.started", "agent.toolStarted", "agent.toolStarted", "turn.completed", "turn.started"),
            events.map { it.first })
        assertEquals(setOf("sessionId", "turnId"), events.first().second.keys().asSequence().toSet())
        assertEquals("r", events.first().second.getString("turnId"))
        assertEquals("local", events[1].second.getString("callId"))
        assertEquals("web", events[2].second.getString("toolName"))
        assertEquals(2, events[2].second.getInt("step"))
        assertEquals("b", events.last().second.getString("sessionId"))
        assertFalse(events.toString().contains("private"))
    }

    @Test
    fun liveRuntimeMapsRealIdsAndDoesNotPublishToolBodiesOrDuplicateResults() {
        val events = mutableListOf<Pair<String, JSONObject>>()
        val hooks = PluginRuntimeHooks { name, data -> events += name to data }
        val tool = AgentEvent.ToolFinished(1, "call", "read_file", "private body", 0, 0, success = true)

        hooks.event("session", "run", tool)
        hooks.event("session", "run", tool)
        hooks.event("other-session", "other-run", AgentEvent.HostedToolFinished(1, "call", "web", false))

        assertEquals(listOf("agent.toolDone", "agent.toolDone"), events.map { it.first })
        assertEquals("session", events[0].second.getJSONObject("scope").getString("sessionId"))
        assertEquals("run", events[0].second.getJSONObject("scope").getString("turnId"))
        assertEquals("call", events[0].second.getJSONObject("scope").getString("callId"))
        assertFalse(events[0].second.getBoolean("isError"))
        assertTrue(events[1].second.getBoolean("isError"))
        assertFalse(events[0].second.toString().contains("private body"))
    }

    @Test
    fun finalCompletionKeepsOtherSessionsUsageSeparateAndIgnoresCompaction() {
        val events = mutableListOf<Pair<String, JSONObject>>()
        val hooks = PluginRuntimeHooks { name, data -> events += name to data }
        hooks.event("a", "run-a", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 10, outputTokens = 2)))
        hooks.event("b", "run-b", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 50, outputTokens = 5)))
        hooks.event("a", "run-a", AgentEvent.UsageReceived(2, AgentTokenUsage(inputTokens = 20, outputTokens = 3)))
        hooks.event("a", "run-a", AgentEvent.UsageReceived(3, AgentTokenUsage(
            inputTokens = 99, outputTokens = 99, requestKind = AgentTokenUsage.REQUEST_KIND_COMPACTION)))
        hooks.event("a", "run-a", AgentEvent.RunFinished(2, 10))
        assertTrue(events.isEmpty())

        hooks.completed("a", "run-a", "completed")
        hooks.completed("a", "run-a", "completed")
        hooks.completed("b", "run-b", "stopped")

        assertEquals(2, events.size)
        assertEquals("turn.completed", events[0].first)
        assertEquals(30L, events[0].second.getJSONObject("usage").getLong("inputTokens"))
        assertEquals(5L, events[0].second.getJSONObject("usage").getLong("outputTokens"))
        assertEquals("stopped", events[1].second.getString("reason"))
        assertEquals(50L, events[1].second.getJSONObject("usage").getLong("inputTokens"))
    }

    @Test
    fun modelUsagePublishesEachRealCallOnceAndKeepsSameNamedTurnsInDifferentSessionsSeparate() {
        val events = mutableListOf<Pair<String, JSONObject>>()
        val hooks = PluginRuntimeHooks { name, data -> events += name to data }
        val first = AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 100, outputTokens = 10),
            requestUsage = AgentTokenUsage(inputTokens = 100, outputTokens = 10, cachedTokens = 60, cacheWriteTokens = 5),
            requestModel = "actual-model", requestProvider = "actual-provider", requestInputIncludesCache = true)
        val second = AgentEvent.UsageReceived(2, AgentTokenUsage(inputTokens = 150, outputTokens = 15),
            requestUsage = AgentTokenUsage(inputTokens = 50, outputTokens = 5), requestModel = "actual-model",
            requestInputIncludesCache = true)

        hooks.event("a", "run", first)
        hooks.event("a", "run", first)
        hooks.event("a", "run", second)
        hooks.event("b", "run", first)
        hooks.completed("a", "run", "completed")
        hooks.completed("b", "run", "completed")
        hooks.event("a", "run", second)

        val usageEvents = events.filter { it.first == "llm.usage" }.map { it.second }
        assertEquals(listOf("a", "a", "b"), usageEvents.map { it.getString("sessionId") })
        assertEquals(listOf("run:1", "run:2", "run:1"), usageEvents.map { it.getJSONObject("llm").getString("id") })
        val llm = usageEvents.first().getJSONObject("llm")
        assertEquals(setOf("id", "model", "provider", "usage"), llm.keys().asSequence().toSet())
        assertEquals("actual-model", llm.getString("model"))
        assertEquals("actual-provider", llm.getString("provider"))
        assertEquals(35, llm.getJSONObject("usage").getInt("inputTokens"))
        assertEquals(60, llm.getJSONObject("usage").getInt("cacheReadTokens"))
        assertEquals(5, llm.getJSONObject("usage").getInt("cacheWriteTokens"))
        val secondUsage = usageEvents[1].getJSONObject("llm").getJSONObject("usage")
        assertEquals(50, secondUsage.getInt("inputTokens"))
        assertEquals(5, secondUsage.getInt("outputTokens"))
        assertFalse(secondUsage.has("cacheReadTokens"))
        assertFalse(secondUsage.has("cacheWriteTokens"))
        val completion = events.filter { it.first == "turn.completed" }.map { it.second }
        assertEquals(150L, completion[0].getJSONObject("usage").getLong("inputTokens"))
        assertEquals(100L, completion[1].getJSONObject("usage").getLong("inputTokens"))
    }

    @Test
    fun uncachedInputIsNotReducedAgainAndMissingUsageNeverBecomesZeroUsage() {
        val events = mutableListOf<Pair<String, JSONObject>>()
        val hooks = PluginRuntimeHooks { name, data -> events += name to data }
        hooks.event("session", "legacy", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 400)))
        hooks.event("session", "timings", AgentEvent.UsageReceived(1, AgentTokenUsage(llmMs = 200),
            requestUsage = AgentTokenUsage(llmMs = 200), requestModel = "actual-model"))
        hooks.event("session", "unknown-model", AgentEvent.UsageReceived(1, AgentTokenUsage(outputTokens = 3),
            requestUsage = AgentTokenUsage(outputTokens = 3)))
        assertTrue(events.isEmpty())

        hooks.event("session", "anthropic", AgentEvent.UsageReceived(1, AgentTokenUsage(inputTokens = 12),
            requestUsage = AgentTokenUsage(inputTokens = 12, cachedTokens = 40), requestModel = "actual-model",
            requestInputIncludesCache = false))
        val usage = events.single().second.getJSONObject("llm").getJSONObject("usage")
        assertEquals(12, usage.getInt("inputTokens"))
        assertEquals(40, usage.getInt("cacheReadTokens"))
        assertFalse(usage.has("outputTokens"))
        assertFalse(usage.has("cacheWriteTokens"))
    }

    private fun entry(name: String) = PluginEntry(
        name = name,
        version = "1.0.0",
        title = name,
        enabled = true,
        generation = 1,
        registeredBeforeSend = true,
        registeredHooks = setOf("session.opened"),
        native = JSONObject().put("capabilities", JSONArray().put("before-send").put("hooks")),
    )
}
