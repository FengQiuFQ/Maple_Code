package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.provider.openai.ChatReasoningReplay
import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class PluginProviderClientTest {
    private val config = AgentModelClient.ModelConfig(
        authMode = PluginModelCatalog.AUTH_MODE, providerId = "plugin-provider:tokenworks",
        baseUrl = "", apiKey = "", model = "org/model", systemPrompt = "private-config",
        reasoningEffort = ReasoningEffort.HIGH,
        reasoningCapabilities = ModelReasoningCapabilities(supportedEfforts = listOf(ReasoningEffort.HIGH)),
    )
    private val tools = JSONArray(
        """[{"type":"function","private":"private-tool","function":{"name":"lookup","description":"Read",
            "private":"private-function","parameters":{"type":"object","properties":{"key":{"type":"string"}}}}}]""",
    )

    @Test
    fun projectsChatMessagesAndFunctionArgumentsWithoutHostMetadata() {
        assertSame(PluginProviderClient, ProviderClientFactory.getClient(config))
        val messages = JSONArray(
            """[{"role":"system","content":"instructions"},
                {"role":"user","content":[{"type":"input_text","text":"one"},{"type":"text","text":"two"}]},
                {"role":"assistant","content":null,"reasoning_content":"private-other-provider",
                 "tool_calls":[{"type":"function","id":"call_1","private":"private-call",
                   "function":{"name":"lookup","arguments":"{\"key\":\"hello\"}","extra":"private-extra"}}]},
                {"role":"tool","tool_call_id":"call_1","content":"done","_eta_data":"private-result"}]""",
        )
        val request = ProviderRequest(config, messages, tools, sessionId = "private-session")
        val original = messages.toString()
        val params = PluginProviderClient.buildParams(request)
        assertEquals("high", params.getString("reasoningEffort"))
        assertFalse(params.toString().contains("private-"))
        val history = params.getJSONArray("messages")
        assertEquals("instructions", history.getJSONObject(0).getString("content"))
        assertEquals("one\ntwo", history.getJSONObject(1).getString("content"))
        val call = history.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_1", call.getString("id"))
        assertEquals("""{"key":"hello"}""", call.getJSONObject("function").getString("arguments"))
        assertEquals(call.getString("id"), history.getJSONObject(3).getString("tool_call_id"))
        val function = params.getJSONArray("tools").getJSONObject(0).getJSONObject("function")
        assertEquals("lookup", function.getString("name"))
        assertEquals("string", function.getJSONObject("parameters").getJSONObject("properties")
            .getJSONObject("key").getString("type"))
        assertEquals(original, messages.toString())
    }

    @Test
    fun reasoningReplayRequiresTheSameProviderAndModel() {
        val reply = JSONObject().put("role", "assistant").put("content", "answer").put("reasoning_content", "trace")
        ChatReasoningReplay.attach(reply, config, "reasoning_content", JSONArray(), false)
        fun project(route: AgentModelClient.ModelConfig) = PluginProviderClient.buildParams(
            ProviderRequest(route, JSONArray().put(reply), tools),
        ).getJSONArray("messages").getJSONObject(0)
        assertEquals("trace", project(config).getString("reasoning_content"))
        assertFalse(project(config.copy(model = "other")).has("reasoning_content"))
        assertFalse(project(config.copy(providerId = "plugin-provider:modelscope-pool")).has("reasoning_content"))
    }

    @Test
    fun nonChatRequestsOmitToolsAndOnlyForwardExplicitEffortAndLimits() {
        val request = ProviderRequest(
            config.copy(reasoningEffort = ReasoningEffort.DEFAULT), JSONArray(), tools,
            purpose = ProviderRequestPurpose.PLUGIN_TEXT, maxOutputTokens = 321,
        )
        val params = PluginProviderClient.buildParams(request)
        assertEquals(321, params.getInt("maxTokens"))
        assertEquals(0, params.getJSONArray("tools").length())
        assertFalse(params.has("reasoningEffort"))
    }

    @Test
    fun unsupportedImagesAndMalformedFunctionArgumentsFailBeforeSending() {
        val images = JSONArray("""[{"role":"user","content":[{"type":"image_url","image_url":{"url":"file"}}]}]""")
        val badCall = JSONArray(
            """[{"role":"assistant","tool_calls":[{"id":"a","type":"function","function":{"name":"lookup","arguments":{}}}]},
                {"role":"tool","tool_call_id":"a","content":"done"}]""",
        )
        fun failure(messages: JSONArray) = assertThrows(AgentModelFailure::class.java) {
            PluginProviderClient.buildParams(ProviderRequest(config, messages, tools))
        }
        assertEquals("PLUGIN_MODEL_TEXT_ONLY", failure(images).code)
        assertEquals("PLUGIN_MODEL_PROTOCOL", failure(badCall).code)
    }
}
