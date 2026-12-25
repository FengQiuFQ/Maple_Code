package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolAgentLoopTest {
    @Test
    fun existingAgentLoopDiscoversExecutesAndReceivesRealOutputWhileMetadataStaysInUiEvent() {
        val definition = JSONObject("""{"type":"function","function":{"name":"count","description":"Count Unicode characters","parameters":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}}""")
        val entry = PluginEntry("counter", "1.0", "Counter", enabled = true, generation = 1, tools = listOf(definition))
        val snapshot = PluginToolRunSnapshot.capture(listOf(entry))
        val modelName = snapshot.tools.single().modelName
        val events = mutableListOf<AgentEvent>()
        var calls = 0
        var requests = 0
        val provider = object : AgentProviderClient {
            override val id = "plugin-tool-loop-fixture"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, true)
            override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse {
                val message = when (requests++) {
                    0 -> toolCall("search-id", "tool_search", JSONObject().put("names", JSONArray().put(modelName)))
                    1 -> {
                        val search = JSONObject(request.messages.getJSONObject(request.messages.length() - 1).getString("content"))
                        assertEquals(modelName, search.getJSONArray("tools").getJSONObject(0).getString("name"))
                        assertEquals(definition.getJSONObject("function").getJSONObject("parameters").toString(), search.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters").toString())
                        toolCall("count-id", "tool_invoke", JSONObject().put("name", modelName).put("arguments", JSONObject().put("text", "中文😀")))
                    }
                    else -> {
                        val output = request.messages.getJSONObject(request.messages.length() - 1)
                        assertEquals("count-id", output.getString("tool_call_id"))
                        assertEquals(3, JSONObject(output.getString("content")).getInt("count"))
                        assertFalse(request.messages.toString().contains("dsh-go/view"))
                        JSONObject().put("role", "assistant").put("content", "3 characters").put("finish_reason", "stop")
                    }
                }
                return ProviderResponse(message)
            }
        }
        val result = PluginToolExecutor(snapshot, "session-id", { listOf(entry) }) { _, op, params ->
            calls++
            assertEquals("tool", op)
            assertEquals("count", params.getString("name"))
            assertEquals("count-id", params.getString("callId"))
            val source = params.getJSONObject("arguments").getString("text")
            val count = source.codePointCount(0, source.length)
            JSONObject().put("text", JSONObject().put("count", count).toString())
                .put("meta", JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("value", count)))
        }.use { executor ->
            AgentModelClient.complete(
                config = AgentModelClient.ModelConfig(baseUrl = "https://fixture.invalid/v1", apiKey = "fixture", model = "fixture", systemPrompt = "", browserTools = false, terminalTools = false),
                prompt = "Count Unicode characters",
                provider = provider,
                additionalTools = JSONArray().also(snapshot::appendModelTools),
                toolExecutor = executor,
                onEvent = { events += it },
            )
        }
        assertEquals("3 characters", result.content)
        assertEquals(1, calls)
        assertEquals(3, requests)
        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single { it.name == modelName }
        assertEquals("count-id", finished.toolCallId)
        assertEquals(true, finished.success)
        assertTrue(PluginToolPresentation.matchesToolName(PluginToolPresentation.decode(finished.presentationJson)!!, modelName))
    }

    private fun toolCall(id: String, name: String, args: JSONObject) = JSONObject().put("role", "assistant").put("finish_reason", "tool_calls")
        .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", name).put("arguments", args.toString()))))
}
