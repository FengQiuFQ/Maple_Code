package io.github.mangi.eta.agent.plugin

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginModelActionTest {
    private val entry = PluginEntry("dshgo-batch-requirements", "1.0.1", "Batch", installedFrom = "",
        generation = 1L, enabled = true, modelTextEnabled = true,
        native = JSONObject("""{"contributes":{"panels":[{"id":"batch","ready":true}]}}"""))
    private val current = MutableStateFlow(listOf(entry))
    private val route = PluginHostContext("s", provider = "p", modelId = "m")
    private fun tap() = JSONObject("""{"v":1,"surface":"panel","id":"batch","action":"organize",
        "scope":{"sessionId":"s"},"userGesture":true,"value":{"values":{"data.input":"live"}}}""")
        .put("pkg", entry.name).put("hostContext", route.toJson())

    private val rewrite = entry.copy(name = "dsh-prompt-rewriter", version = "1.14.0",
        native = JSONObject("""{"contributes":{"composer.actions":[{"id":"rewrite-draft","ready":true}]}}"""))
    private fun draft() = JSONObject("""{"v":1,"surface":"composer.actions","id":"rewrite-draft",
        "scope":{"sessionId":"s"},"userGesture":true,"context":{"draft":"live"}}""")
        .put("pkg", rewrite.name).put("hostContext", route.toJson())

    @Test
    fun draftGrantAppliesOnlyToARealComposerGesture() = runBlocking {
        current.value = listOf(rewrite)
        for (request in listOf(draft().put("id", "predict-draft"), draft().put("action", "organize"),
            draft().put("value", JSONObject()), draft().put("userGesture", false),
            draft().put("promptId", "other"), draft().put("sessionId", "s"),
            draft().put("context", JSONObject().put("draft", " ")), draft().put("context", JSONObject().put("draft", 42)),
            draft().put("hostContext", route.copy(sessionId = "other").toJson()), tap().put("pkg", rewrite.name))) {
            assertTrue(runCatching {
                runPluginModelAction(rewrite, request, current, { route }) { error("unexpected invoke") }
            }.exceptionOrNull() is IOException)
        }
        val request = draft()
        val result = runPluginModelAction(rewrite, request, current, { route }, { selected, _ ->
            assertTrue(selected == PluginModelRoute("p", "m"))
            JSONObject().put("text", "updated")
        }) { call ->
            assertTrue(request.opt("modelText") == true)
            call(JSONObject())
        }
        assertTrue(result.getString("text") == "updated")
    }

    @Test
    fun draftResultRequiresUnchangedGrantAndRoute() = runBlocking {
        for (change in listOf("grant", "generation", "route")) {
            current.value = listOf(rewrite)
            var model = route
            val failure = runCatching {
                runPluginModelAction(rewrite, draft(), current, { model }, { _, _ ->
                    when (change) {
                        "grant" -> current.value = listOf(rewrite.copy(modelTextEnabled = false))
                        "generation" -> current.value = listOf(rewrite.copy(generation = 2L))
                        else -> model = route.copy(modelId = "other")
                    }
                    JSONObject().put("text", "stale")
                }) { call -> call(JSONObject()) }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
        }
    }

    @Test
    fun gesturesAndLiveRouteAreMandatoryEvenWithForgedPermission() = runBlocking {
        for (request in listOf(tap().put("userGesture", false), tap().put("userGesture", "true"),
            tap().put("surface", "panels"), tap().put("id", "other"), tap().put("action", "run"),
            tap().put("promptId", "other"), tap().put("sessionId", "s"), tap().put("value", JSONObject()),
            tap().put("scope", JSONObject()), tap().put("pkg", "other"),
            tap().put("hostContext", route.copy(modelId = "other").toJson()))) {
            val failure = runCatching {
                runPluginModelAction(entry, request.put("modelText", true), current, { route }) { error("unexpected invoke") }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
        }
        current.value = listOf(entry.copy(modelTextEnabled = false))
        assertTrue(runCatching {
            runPluginModelAction(entry, tap(), current, { route }) { error("unexpected invoke") }
        }.exceptionOrNull() is IOException)
    }

    @Test
    fun routeChangeBeforeInferenceOrDeliveryDiscardsTheCall() = runBlocking {
        for (before in listOf(true, false)) {
            var model = route
            var called = false
            val failure = runCatching {
                runPluginModelAction(entry, tap(), current, { model }, { _, _ ->
                    called = true
                    model = route.copy(provider = "other")
                    JSONObject()
                }) { call ->
                    if (before) model = route.copy(modelId = "other")
                    call(JSONObject())
                }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertTrue(called != before)
        }
    }

    @Test
    fun revokingPermissionOrReplacingInstanceCancelsInFlightInference() = runBlocking {
        for (newEntry in listOf(entry.copy(modelTextEnabled = false), entry.copy(generation = 2L))) {
            current.value = listOf(entry)
            val cancelled = CompletableDeferred<Unit>()
            val failure = runCatching {
                withTimeout(3_000) {
                    runPluginModelAction(entry, tap(), current, { route }, { _, _ ->
                        current.value = listOf(newEntry)
                        try { awaitCancellation() } finally { cancelled.complete(Unit) }
                    }) { call -> call(JSONObject()) }
                }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertFalse(cancelled.isCancelled)
            assertTrue(cancelled.isCompleted)
        }
    }
}
