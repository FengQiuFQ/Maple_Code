package io.github.mangi.eta.agent.model.provider.gemini

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GeminiToolTurnRegressionTest {
    @Test
    fun reversedParallelResultsStayInCallOrderAndSteeringFollowsTheCompleteBatch() {
        for (explicitStart in listOf(true, false)) {
            val user = JSONObject().put("role", "user").put("content", "search")
            if (explicitStart) GeminiEphemeralState.markRunStart(user)
            val assistant = JSONObject().put("role", "assistant").put("tool_calls", JSONArray()
                .put(call("mapped-a")).put(call("mapped-b")))
            GeminiEphemeralState.attachVertexParts(assistant, JSONArray()
                .put(JSONObject().put("thoughtSignature", "sig-a").put("functionCall", JSONObject().put("name", "first").put("id", "native-a")))
                .put(JSONObject().put("functionCall", JSONObject().put("name", "second"))))
            val messages = JSONArray().put(JSONObject().put("role", "assistant").put("content", "old"))
                .put(user).put(assistant)
                .put(result("mapped-b", "{\"value\":2}"))
                .put(JSONObject().put("role", "user").put("content", "also compare").put("_eta_steering", true))
                .put(result("mapped-a", "{\"value\":1}"))
            val original = messages.toString()
            val turns = VertexContentHistory.contents(messages, mapOf("mapped-b" to listOf(
                AgentModelClient.ModelImage("data:image/png;base64,AA==", "image/png", 1),
            )))
            assertEquals(4, turns.length())
            val model = turns.getJSONObject(1).getJSONArray("parts")
            assertEquals("sig-a", model.getJSONObject(0).getString("thoughtSignature"))
            val responses = turns.getJSONObject(2).getJSONArray("parts")
            assertEquals(2, responses.length())
            val first = responses.getJSONObject(0).getJSONObject("functionResponse")
            val second = responses.getJSONObject(1).getJSONObject("functionResponse")
            assertEquals("first", first.getString("name"))
            assertEquals("native-a", first.getString("id"))
            assertEquals(1, first.getJSONObject("response").getInt("value"))
            assertEquals("second", second.getString("name"))
            assertFalse(second.has("id"))
            assertEquals("AA==", second.getJSONArray("parts").getJSONObject(0).getJSONObject("inlineData").getString("data"))
            assertEquals("also compare", turns.getJSONObject(3).getJSONArray("parts").getJSONObject(0).getString("text"))
            assertEquals(original, messages.toString())
        }
    }

    @Test
    fun implicitRunStartDoesNotMovePastNativeAssistantWhenSteeringArrives() {
        val messages = JSONArray().put(JSONObject().put("role", "user").put("content", "start"))
            .put(JSONObject().put("role", "assistant").also {
                GeminiEphemeralState.attachSteps(it, JSONArray().put(JSONObject().put("type", "function_call")))
            })
            .put(JSONObject().put("role", "user").put("content", "steering"))
        assertEquals(0, GeminiEphemeralState.findRunStartIndex(messages) { GeminiEphemeralState.steps(it) != null })
    }

    private fun call(id: String) = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", "lookup").put("arguments", "{}"))
    private fun result(id: String, content: String) = JSONObject().put("role", "tool").put("tool_call_id", id).put("content", content)
}
