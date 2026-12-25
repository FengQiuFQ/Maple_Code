package io.github.mangi.eta.agent.plugin

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginHostContextTest {
    @Test
    fun requestsReceiveOnlyTheMatchingSessionsLabelsAndModelIdentifiers() {
        val params = JSONObject().put("scope", JSONObject().put("sessionId", "a"))
            .put("text", "private message").put("hostContext", JSONObject().put("apiKey", "private key"))
        val context = PluginHostContext("a", "Maple_Code", "actual-model", "provider-a")
        val request = pluginRequestWithHostContext(params, context)
        val projected = request.getJSONObject("hostContext")

        assertEquals(setOf("sessionId", "workspace", "model"), projected.keys().asSequence().toSet())
        assertEquals("a", projected.getString("sessionId"))
        assertEquals("Maple_Code", projected.getJSONObject("workspace").getString("label"))
        assertEquals("actual-model", projected.getJSONObject("model").getString("id"))
        assertEquals("provider-a", projected.getJSONObject("model").getString("provider"))
        assertFalse(projected.toString().contains("private"))
        assertEquals("private message", request.getString("text"))
        assertTrue(params.getJSONObject("hostContext").has("apiKey"))
        assertFalse(pluginRequestWithHostContext(params, context.copy(sessionId = "b")).has("hostContext"))
    }

    @Test
    fun sessionPressureUsesTheLatestMeasurementAndOnlyAPositiveModelWindow() {
        val context = PluginHostContext("a", modelId = "m", contextTokens = 0, contextWindow = 8192)
        val request = pluginRequestWithHostContext(JSONObject().put("sessionId", "a"), context)
        val projected = request.getJSONObject("hostContext")
        assertEquals(0, projected.getInt("contextTokens"))
        assertEquals(8192, projected.getJSONObject("model").getInt("contextWindow"))
        val missing = context.copy(contextTokens = -1, contextWindow = 0).toJson()
        assertFalse(missing.has("contextTokens"))
        assertFalse(missing.getJSONObject("model").has("contextWindow"))
        assertFalse(context.copy(modelId = null).toJson().has("model"))
        assertFalse(context.copy(sessionId = "").toJson().has("contextTokens"))
        assertFalse(pluginRequestWithHostContext(JSONObject().put("sessionId", "b"), context).has("hostContext"))
    }

    @Test
    fun aBlankHomepageReceivesTheActualWorkspaceWithoutAnotherSessionsModel() {
        val params = JSONObject().put("scope", JSONObject())
        val request = pluginRequestWithHostContext(params, PluginHostContext("", "CurrentProject"))
        val context = request.getJSONObject("hostContext")

        assertEquals("", context.getString("sessionId"))
        assertEquals("CurrentProject", context.getJSONObject("workspace").getString("label"))
        assertFalse(context.has("model"))
        assertFalse(pluginRequestWithHostContext(params, PluginHostContext("previous-session", "OldProject")).has("hostContext"))
        assertFalse(pluginRequestWithHostContext(request, null).has("hostContext"))
    }

    @Test
    fun eventScopesAreRecognizedButMessageBodiesDoNotSelectAHostSession() {
        assertEquals("direct", pluginRequestSessionId(JSONObject().put("sessionId", "direct")))
        assertEquals("scoped", pluginRequestSessionId(JSONObject().put("scope", JSONObject().put("sessionId", "scoped"))))
        assertEquals("event", pluginRequestSessionId(JSONObject().put("data", JSONObject().put("sessionId", "event")), "event"))
        assertEquals("nested", pluginRequestSessionId(JSONObject().put("data", JSONObject()
            .put("scope", JSONObject().put("sessionId", "nested"))), "event"))
        assertNull(pluginRequestSessionId(JSONObject().put("data", JSONObject().put("sessionId", "unrelated")), "invoke"))
        assertNull(pluginRequestSessionId(JSONObject().put("sessionId", "").put("scope", JSONObject().put("sessionId", "other"))))
        assertNull(pluginRequestSessionId(JSONObject().put("arguments", JSONObject().put("sessionId", "unrelated"))))
        assertNull(pluginRequestSessionId(JSONObject().put("sessionId", JSONObject.NULL)))
    }

    @Test
    fun pathsAndMissingModelDetailsDoNotEnterTheHostContext() {
        for (path in listOf("/storage/emulated/0/Project", "D:\\Project")) {
            val projected = PluginHostContext("session", path, provider = "provider").toJson()
            assertEquals(setOf("sessionId"), projected.keys().asSequence().toSet())
        }
    }

    @Test
    fun replacingTheUiBindingKeepsEachSessionSeparateAndOldCleanupKeepsTheNewBinding() {
        val releaseOld = PluginHooks.bindHostContext { PluginHostContext(it, "OldProject", "old-model") }
        val sessions = mapOf(
            "a" to PluginHostContext("a", "CurrentProject", "model-a"),
            "b" to PluginHostContext("b", "CurrentProject", "model-b"),
        )
        val release = PluginHooks.bindHostContext(sessions::get)
        try {
            releaseOld()
            assertEquals("model-a", PluginHooks.hostContext("a")?.modelId)
            assertEquals("model-b", PluginHooks.hostContext("b")?.modelId)
            assertNull(PluginHooks.hostContext("missing"))
        } finally {
            release()
        }
        assertNull(PluginHooks.hostContext("a"))
    }

    @Test
    fun aStreamSubscriptionReceivesUsageAndDoesNotGrantLifecycleHooks() {
        val sessionOnly = PluginEntry("session", "1", "Session", enabled = true, generation = 1,
            registeredSessionEvents = true)
        val stream = sessionOnly.copy(registeredLlmStream = true)

        val reader = sessionOnly.copy(registeredSessionEvents = false)
        assertFalse(PluginHooks.acceptsEvent(reader, "llm.usage"))
        assertTrue(PluginHooks.acceptsEvent(reader, "llm.usage", observesUsage = true))
        assertFalse(PluginHooks.acceptsEvent(reader, "agent.toolDone", observesUsage = true))
        assertFalse(PluginHooks.acceptsEvent(reader.copy(enabled = false), "llm.usage", observesUsage = true))
        assertTrue(sessionOnly.hasRegistrations())
        assertTrue(stream.hasRegistrations())
        assertTrue(PluginHooks.acceptsEvent(sessionOnly, "llm.usage"))
        assertTrue(PluginHooks.acceptsEvent(sessionOnly, "turn.started"))
        assertTrue(PluginHooks.acceptsEvent(sessionOnly, "agent.toolStarted"))
        assertFalse(PluginHooks.acceptsEvent(reader, "agent.toolStarted", observesUsage = true))
        assertFalse(PluginHooks.acceptsEvent(reader, "turn.started"))
        assertFalse(PluginHooks.acceptsEvent(reader.copy(registeredLlmStream = true), "turn.started"))
        assertTrue(PluginHooks.acceptsEvent(sessionOnly, "turn.completed"))
        assertTrue(PluginHooks.acceptsEvent(sessionOnly, "agent.toolDone"))
        assertFalse(PluginHooks.acceptsEvent(sessionOnly, "app.foreground"))
        assertTrue(PluginHooks.acceptsEvent(stream, "llm.usage"))
        assertFalse(PluginHooks.acceptsEvent(stream, "session.opened"))
        assertFalse(PluginHooks.acceptsEvent(stream.copy(registeredHooks = setOf("session.opened")), "session.opened"))
        assertFalse(PluginHooks.acceptsEvent(stream.copy(enabled = false), "llm.usage"))
        assertFalse(PluginHooks.acceptsEvent(stream.copy(generation = 0), "llm.usage"))
        assertFalse(PluginHooks.acceptsEvent(stream.copy(error = "exited"), "llm.usage"))
    }
}
