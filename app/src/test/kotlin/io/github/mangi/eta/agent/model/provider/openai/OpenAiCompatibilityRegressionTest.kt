package io.github.mangi.eta.agent.model.provider.openai

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class OpenAiCompatibilityRegressionTest {
    private val config = AgentModelClient.ModelConfig(baseUrl = "https://api.mistral.ai/v1", apiKey = "fixture", model = "test", systemPrompt = "")

    @Test
    fun mistralProjectsPairedNineCharacterIdsWithoutMutatingHistory() {
        val calls = JSONArray().put(call("call_with-invalid-id")).put(call("VALID1234"))
        val messages = JSONArray().put(JSONObject().put("role", "assistant").put("content", "")
            .put("reasoning_content", "foreign reasoning").put("_eta_vertex_parts", JSONArray()).put("tool_calls", calls))
            .put(result("VALID1234")).put(result("call_with-invalid-id"))
        val original = messages.toString()
        val body = OpenAiChatCompletionsProvider.buildRequestJson(config, messages, JSONArray())
        assertFalse(body.has("stream_options"))
        val sent = body.getJSONArray("messages")
        val assistant = sent.getJSONObject(0)
        assertFalse(assistant.has("reasoning_content"))
        assertFalse(assistant.has("_eta_vertex_parts"))
        val sentCalls = assistant.getJSONArray("tool_calls")
        val id = sentCalls.getJSONObject(0).getString("id")
        assertTrue(id.matches(Regex("[a-zA-Z0-9]{9}")))
        assertEquals("VALID1234", sentCalls.getJSONObject(1).getString("id"))
        assertEquals(id, sent.getJSONObject(2).getString("tool_call_id"))
        assertEquals(original, messages.toString())
    }

    @Test
    fun nativeReasoningOnlyReplaysToTheSameProviderUrlAndModel() {
        val message = JSONObject().put("role", "assistant").put("content", "answer").put("reasoning_content", "thought")
        ChatReasoningReplay.attach(message, config, "reasoning", JSONArray(), false)
        val source = JSONArray().put(message)
        val same = OpenAiRequestMessages.forChatCompletions(source, config).getJSONObject(0)
        assertEquals("thought", same.getString("reasoning"))
        assertFalse(same.has("reasoning_content"))
        for (other in listOf(config.copy(model = "other"), config.copy(baseUrl = "https://other.example/v1"), config.copy(providerId = "other"))) {
            val projected = OpenAiRequestMessages.forChatCompletions(source, other).getJSONObject(0)
            assertFalse(projected.has("reasoning"))
            assertFalse(projected.has("reasoning_content"))
            assertEquals("answer", projected.getString("content"))
        }
        val deepseekConfig = config.copy(
            baseUrl = "https://api.deepseek.com/v1", providerSourceType = ProviderSourceTypes.DEEPSEEK,
            reasoningEffort = ReasoningEffort.DEFAULT,
        )
        val deepseek = OpenAiRequestMessages.forChatCompletions(source, deepseekConfig).getJSONObject(0)
        assertEquals("", deepseek.getString("reasoning_content"))
        assertFalse(deepseek.has("reasoning"))
        val thinkingOff = OpenAiRequestMessages.forChatCompletions(
            source, deepseekConfig.copy(reasoningEffort = ReasoningEffort.OFF),
        ).getJSONObject(0)
        assertFalse(thinkingOff.has("reasoning_content"))
        assertEquals("thought", source.getJSONObject(0).getString("reasoning_content"))
    }

    @Test
    fun chatAndResponsesNormalizeExternalShorthandUnionsAtTheSendingBoundary() {
        val parameters = JSONObject("""{"type":"object","properties":{"url":{"type":"string"},"document_id":{"type":"string"}},"oneOf":[{"required":["url"]},{"required":["document_id"]}]}""")
        val tools = JSONArray().put(JSONObject().put("type", "function").put("function", JSONObject()
            .put("name", "mcp_fixture").put("parameters", parameters)))
        val original = tools.toString()
        val chat = OpenAiChatCompletionsProvider.buildRequestJson(config, JSONArray(), tools)
        val chatSchema = chat.getJSONArray("tools").getJSONObject(0).getJSONObject("function").getJSONObject("parameters")
        val responses = ResponsesRequestBuilder.build(config, JSONArray(), tools)
        val responseSchema = responses.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters")
        for (schema in listOf(chatSchema, responseSchema)) {
            val branches = schema.getJSONArray("oneOf")
            assertEquals("object", branches.getJSONObject(0).getString("type"))
            assertTrue(branches.getJSONObject(1).has("properties"))
        }
        assertEquals(original, tools.toString())
    }

    private fun call(id: String) = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", "lookup").put("arguments", "{}"))
    private fun result(id: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("content", "ok")
}
