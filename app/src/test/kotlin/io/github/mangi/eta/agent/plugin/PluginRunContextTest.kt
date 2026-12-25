package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.agent.skill.SkillResourceReadResult
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PluginRunContextTest {
    @Test fun privacyProjectsTextLocallyWithoutSendingOrMutatingHistory() {
        val input = JSONArray("""[{"role":"user","content":[{"type":"text","text":"aBc-123 abC"}]},
            {"role":"tool","tool_call_id":"abc","content":"abc-123 ABC"},
            {"role":"assistant","content":"aBc-123"}]""")
        val before = input.toString()
        val owner = PluginEntry("dsh-privacy", "1.0.0", "privacy", installedFrom = "", enabled = true,
            generation = 3, commands = listOf(JSONObject().put("name", "privacy-proxy-status")),
            config = JSONObject().put("redactList", "short=abc\nlong=abc-123").put("redactCaseSensitive", false))
        var installed = listOf(owner)
        val context = PluginRunContext("test", { installed }, { _, _, _ -> error("Unexpected IPC") })
        val projected = context.project(input, 1, false)
        assertEquals("[redacted:long] abC", projected.getJSONObject(0).getJSONArray("content").getJSONObject(0).getString("text"))
        assertEquals("[redacted:long] ABC", projected.getJSONObject(1).getString("content"))
        assertEquals("abc", projected.getJSONObject(1).getString("tool_call_id"))
        assertSame(input.getJSONObject(2), projected.getJSONObject(2))
        assertEquals(before, input.toString())
        installed = emptyList()
        assertSame(input, context.project(input, 2, true))
    }

    private fun entry(name: String) = PluginEntry(name, "1", name, enabled = true, generation = 7,
        registeredPrompts = 1, registeredSkills = 1)
    private val messages = JSONArray("""[{"role":"system","content":"original"},{"role":"user","_eta_message_id":"m","content":"hello"}]""")

    @Test fun modelSelectionUsesAnExplicitAllowlistAndIsAbsentFromSkillRequests() {
        for (route in listOf(PluginModelRoute("provider-id", "model-id"), PluginModelRoute("provider-id", "model-id", "high"))) {
            val calls = mutableListOf<String>()
            val context = PluginRunContext("session-route", { listOf(entry("route")) }, { _, op, params ->
                calls += op
                when (op) {
                    "prompts" -> {
                        assertEquals(setOf("scope", "toolStep", "modelSelection"), params.keys().asSequence().toSet())
                        assertEquals(setOf("sessionId", "turnId"), params.getJSONObject("scope").keys().asSequence().toSet())
                        assertEquals("session-route", params.getJSONObject("scope").getString("sessionId"))
                        assertEquals("turn-route", params.getJSONObject("scope").getString("turnId"))
                        assertEquals(3, params.getInt("toolStep"))
                        val selection = params.getJSONObject("modelSelection")
                        assertEquals(setOf("provider", "model") + if (route.reasoningEffort == null) emptySet() else setOf("reasoningEffort"),
                            selection.keys().asSequence().toSet())
                        assertEquals(route.provider, selection.getString("provider"))
                        assertEquals(route.model, selection.getString("model"))
                        if (route.reasoningEffort != null) assertEquals(route.reasoningEffort, selection.getString("reasoningEffort"))
                        JSONObject()
                    }
                    "skills.list" -> {
                        assertEquals(emptySet<String>(), params.keys().asSequence().toSet())
                        JSONObject("""{"skills":[{"name":"route-skill"}]}""")
                    }
                    "skills.get" -> {
                        assertEquals(setOf("name"), params.keys().asSequence().toSet())
                        JSONObject().put("name", params.getString("name")).put("content", "BODY")
                    }
                    "skills.resource" -> {
                        assertEquals(setOf("name", "path"), params.keys().asSequence().toSet())
                        JSONObject().put("name", params.getString("name")).put("path", params.getString("path")).put("content", "RESOURCE")
                    }
                    else -> error(op)
                }
            }, { _, op -> error(op) }, runId = "turn-route", recordResponse = { _, _, _ -> error("No model response") })

            assertSame(messages, context.project(messages, 3, false, route))
            context.discover(emptyList())
            val skill = context.available().single()
            assertEquals("BODY", context.load(skill, user = false)?.bodyMarkdown)
            assertEquals("RESOURCE", (context.resource(skill, "references/a.txt") as SkillResourceReadResult.Success).text)
            assertEquals(listOf("prompts", "skills.list", "skills.get", "skills.resource"), calls)
        }
    }

    @Test fun responseRecordingRequiresSuccessfulPromptsAndRechecksCurrentOwners() {
        val names = listOf("ok", "failed", "slow", "revoked", "replaced", "stopped", "removed", "unregistered", "errored")
        val original = names.map(::entry) + listOf(
            entry("disabled-prompt").copy(disabledSurfaces = setOf("systemPrompt")),
            entry("skills-only").copy(registeredPrompts = 0),
        )
        var live = original
        val queried = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val failures = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val records = mutableListOf<Triple<PluginEntry, String, PluginModelRoute>>()
        val route = PluginModelRoute("provider-id", "model-id", "high")
        val context = PluginRunContext("session-record", { live }, { owner, op, _ ->
            assertEquals("prompts", op)
            queried += owner.name
            when (owner.name) {
                "failed" -> error("request-failed")
                "slow" -> delay(5000)
            }
            JSONObject()
        }, { owner, _ -> failures += owner.name }, recordResponse = { owner, session, actual ->
            records += Triple(owner, session, actual)
        })

        context.onModelResponse(route)
        assertTrue(records.isEmpty())
        assertSame(messages, context.project(messages, 0, false, route))
        assertTrue(records.isEmpty())
        live = live.filterNot { it.name == "removed" }.map {
            when (it.name) {
                "revoked" -> it.copy(disabledSurfaces = setOf("systemPrompt"))
                "replaced" -> it.copy(generation = it.generation + 1)
                "stopped" -> it.copy(enabled = false)
                "unregistered" -> it.copy(registeredPrompts = 0)
                "errored" -> it.copy(error = "host-exited")
                "disabled-prompt" -> it.copy(disabledSurfaces = emptySet())
                "skills-only" -> it.copy(registeredPrompts = 1)
                else -> it
            }
        } + entry("new-owner")
        context.onModelResponse(route)

        assertEquals(names.toSet(), queried)
        assertEquals(setOf("failed", "slow"), failures)
        assertEquals(listOf(Triple(original.first(), "session-record", route)), records)
    }

    @Test fun responseRecordingClearsPreviousParticipantsAndIgnoresMissingRoutes() {
        val plugin = entry("rounds")
        val records = mutableListOf<PluginModelRoute>()
        var fail = false
        val context = PluginRunContext("session-rounds", { listOf(plugin) }, { _, _, params ->
            assertEquals(params.getInt("toolStep") != 2, params.has("modelSelection"))
            if (fail) error("request-failed")
            JSONObject()
        }, { _, _ -> }, recordResponse = { _, _, route -> records += route })
        val first = PluginModelRoute("provider-id", "first-model")
        val second = PluginModelRoute("provider-id", "second-model")

        context.project(messages, 0, false, first)
        context.onModelResponse(null)
        assertTrue(records.isEmpty())
        context.onModelResponse(first)
        assertEquals(listOf(first), records)
        fail = true
        context.project(messages, 1, false, second)
        context.onModelResponse(second)
        assertEquals(listOf(first), records)
        fail = false
        context.project(messages, 2, false)
        context.onModelResponse(null)
        assertEquals(listOf(first), records)
    }

    @Test fun registrationsAreIndependentOfNativeSurfacesAndUseExistingPreferences() {
        val plugin = entry("a")
        assertTrue(plugin.registeredSurfaces().isEmpty())
        assertEquals(listOf("systemPrompt", "skills"), plugin.registeredSwitches())
        assertTrue(plugin.copy(registeredSkills = 0).hasRegistrations())
        assertTrue(plugin.copy(registeredPrompts = 0).hasRegistrations())
        assertFalse(plugin.copy(registeredSkills = 0, registeredPrompts = 0).hasRegistrations())
        val saved = PluginRecord(plugin.copy(disabledSurfaces = setOf("systemPrompt")),
            java.util.UUID.randomUUID().toString(), true, true, JSONObject()).encode()
        val restored = PluginRecord.decode(saved).entry
        assertFalse(restored.isSurfaceEnabled("systemPrompt"))
        assertTrue(restored.isSurfaceEnabled("skills"))
        assertFalse(restored.hasRegistrations())
    }

    @Test fun promptsAreSortedByPositionAndOrderAndNeverMutateHistoryOrReuseAnOldInstance() {
        var live = listOf(entry("b"), entry("a"))
        val before = messages.toString()
        val context = PluginRunContext("s", { live }, { owner, _, params ->
            val step = params.getInt("toolStep")
            val order = if (owner.name == "a") 8 else 2
            JSONObject("""{"sections":[{"name":"one","text":"${owner.name}-$step","order":$order}],
                "context":[{"name":"extra","text":"runtime","order":0}]}""")
        }, { _, op -> error(op) })
        val result = context.project(messages, 0, false)
        val text = result.getJSONObject(1).getString("content")
        assertTrue(text.indexOf("b-0") in 0 until text.indexOf("a-0"))
        assertTrue(text.indexOf("runtime") > text.indexOf("a-0"))
        assertEquals(messages.getJSONObject(1), result.getJSONObject(2))
        assertEquals(before, messages.toString())
        assertEquals(result.toString(), context.project(messages, 1, true).toString())
        assertTrue(context.project(messages, 1, false).toString().contains("a-1"))
        live = live.map { it.copy(generation = 8) }
        assertSame(messages, context.project(messages, 2, true))
        assertSame(messages, context.project(messages, 2, false))
    }

    @Test fun userGuidanceDoesNotReplaceTheUserOrSplitAToolExchange() {
        val history = JSONArray("""[{"role":"system"},{"role":"user","content":"previous"},{"role":"assistant"},
            {"role":"user","content":"current"},{"role":"assistant","tool_calls":[{}]},{"role":"tool"}]""")
        val context = PluginRunContext("s", { listOf(entry("style")) }, { _, _, _ ->
            JSONObject("""{"user":[{"name":"style","order":0,"text":"STYLE-TEXT"}]}""")
        }, { _, op -> error(op) }, runId = "run")
        val result = context.project(history, 1, false)
        assertEquals(7, result.length())
        assertTrue(result.getJSONObject(3).getString("content").contains("STYLE-TEXT"))
        assertEquals("user", result.getJSONObject(3).getString("role"))
        assertEquals("current", result.getJSONObject(4).getString("content"))
        assertEquals("assistant", result.getJSONObject(5).getString("role"))
        assertEquals("tool", result.getJSONObject(6).getString("role"))
        assertEquals(6, history.length())
        assertEquals(result.toString(), context.project(history, 2, true).toString())
    }

    @Test fun errorsAndTimeoutDoNotDiscardOtherContributorsOrApplyStaleResults() {
        var live = listOf(entry("bad"), entry("slow"), entry("stale"), entry("ok"))
        val failures = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val run = PluginRunContext("s", { live }, { owner, _, _ ->
            when (owner.name) {
                "slow" -> delay(5000)
                "bad" -> error("private")
                "stale" -> live = live.filterNot { it.name == "stale" }
            }
            JSONObject("""{"sections":[{"name":"part","order":1,"text":"test-${owner.name}"}]}""")
        }, { owner, _ -> failures.add(owner.name) })
        val output = run.project(messages, 0, false).toString()
        assertTrue(output.contains("test-ok"))
        assertFalse(output.contains("test-stale"))
        assertFalse(output.contains("private"))
        assertEquals(setOf("bad", "slow"), failures)
    }

    @Test fun skillsUseMetadataOnlyThenReadBodyAndResourcesWithSeparateUserAndModelVisibility() {
        var plugin = entry("example")
        val calls = mutableListOf<String>()
        val context = PluginRunContext("s", { listOf(plugin) }, { _, op, params ->
            calls += op
            when (op) {
                "skills.list" -> JSONObject("""{"skills":[{"name":"user-only","invocation":{"modelInvocable":false}},
                    {"name":"model-only","invocation":{"userInvocable":false}},{"name":"demo","description":"Example"},
                    {"name":"local-skill"},{"name":"../outside"}]}""")
                "skills.get" -> JSONObject().put("name", params.getString("name"))
                    .put("content", "---\nname: demo\n---\nBODY").put("resources", JSONArray().put("references/a.txt"))
                "skills.resource" -> JSONObject().put("name", params.getString("name")).put("path", params.getString("path")).put("content", "TEXT")
                else -> error(op)
            }
        }, { _, op -> error(op) })
        context.discover(listOf(SkillIndexEntry("localskill", "local", "", rootPath = "", skillFilePath = "",
            hasScripts = false, hasReferences = false, hasEvals = false, hasAssets = false, enabled = false)))
        assertEquals(listOf("model-only", "demo"), context.available().map { it.id })
        assertEquals(listOf("user-only", "demo"), context.available(true).map { it.id })
        assertEquals(listOf("skills.list"), calls)
        val demo = context.available().last()
        val projection = SkillReferenceProjection(SkillContext(context.available(true)), context::stillAvailable) {
            context.load(it, user = true)
        }
        projection.bind("m", "[skill:demo]")
        assertTrue(projection.project(messages).toString().contains("BODY"))
        assertFalse(messages.toString().contains("BODY"))
        val resource = context.resource(demo, "references/a.txt") as SkillResourceReadResult.Success
        assertEquals("TEXT", resource.text)
        plugin = plugin.copy(disabledSurfaces = setOf("skills"))
        assertTrue(context.available().isEmpty())
        assertNull(context.load(demo, user = false))
        assertFalse(projection.project(messages).toString().contains("BODY"))
        assertEquals(listOf("skills.list", "skills.get", "skills.resource"), calls)
    }
}
