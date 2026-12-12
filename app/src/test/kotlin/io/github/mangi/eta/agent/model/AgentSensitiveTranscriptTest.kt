package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSensitiveTranscriptTest {
    private fun invocation(raw: String) = AgentConversationCodec.assistantHistoryMessage(
        JSONObject(), listOf(AgentModelClient.ToolCall("wrapped", "tool_invoke", raw)),
    )

    @Test
    fun interruptedOrMalformedInvocationRemovesArgumentsBeforeRecoveryWithoutRewritingLiveCalls() {
        for (raw in listOf(
            """{"name":"memory_write","arguments":{"content":"private-note"}}""",
            """{"arguments":{"content":"private-note"},"name":"memory_""",
            """{"arguments":"private-note","name":"memory_write"}""",
        )) {
            val live = invocation(raw)
            val transcript = AgentConversationCodec.transcript(JSONArray().put(live), 0)
            val interrupted = AgentToolBatchRecovery.completeInterrupted(transcript)
            val stored = AgentConversationCodec.encodeConversationCheckpoint(interrupted)
            assertFalse(stored.contains("private-note"))
            assertTrue(stored.contains("redacted"))
            assertTrue(stored.contains("TOOL_INTERRUPTED"))
            assertEquals(raw, AgentConversationCodec.parseToolCalls(live).single().argumentsJson)
        }
    }

    @Test
    fun wrappedSensitiveCallsRedactTheirResultsEvenWithoutAnExecutorFlag() {
        val assistant = invocation("""{"name":"memory_write","arguments":{"content":"private-note"}}""")
        val result = JSONObject().put("role", "tool").put("tool_call_id", "wrapped").put("content", "private-result")
        val transcript = AgentConversationCodec.transcript(JSONArray().put(assistant).put(result), 0)
        val checkpoint = AgentConversationCodec.encodeConversationCheckpoint(
            listOf(assistant, result).map(AgentConversationCodec::fromJsonObject),
        )
        assertEquals(transcript, AgentConversationCodec.decodeTranscript(checkpoint))
        assertFalse(checkpoint.contains("private-"))
        assertTrue(transcript.last().content.contains("未写入持久会话"))
        assertEquals("wrapped", transcript.last().toolCallId)
    }

    @Test
    fun wrappedImagesUseDirectImageRulesAndOrdinaryArgumentsRemainIntact() {
        val args = """{"reference_images":["data:image/png;base64,abcd","/a.jpg","file:///b.png","https://example.org/c.png"]}"""
        val raw = """{"name":"generate_image","arguments":$args}"""
        val stored = AgentConversationCodec.durableMessage(invocation(raw))
        val call = AgentConversationCodec.parseToolCalls(AgentConversationCodec.toJsonObject(stored)).single()
        val refs = JSONObject(call.argumentsJson).getJSONObject("arguments").getJSONArray("reference_images")
        assertEquals("<redacted_inline_image>", refs.getString(0))
        assertEquals("<redacted_local_path>", refs.getString(1))
        assertEquals("<redacted_local_path>", refs.getString(2))
        assertEquals("https://example.org/c.png", refs.getString(3))

        val ordinary = invocation("""{ "name":"read_file", "arguments":{"path":"a.txt"} }""")
        assertEquals(AgentConversationCodec.fromJsonObject(ordinary), AgentConversationCodec.durableMessage(ordinary))
    }

    @Test
    fun memoryToolArgumentsAndResultsAreAlwaysSensitive() {
        assertTrue(AgentSensitiveToolPolicy.isSensitive("memory_get"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("memory_write"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("search_coloros_memories"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("search_notification_history"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("recent_app_activity"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("get_health_summary"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("search_personal_orders"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("search_bills"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("mcp_server_search_deadbeef"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("rea_search_tools"))
        assertTrue(AgentSensitiveToolPolicy.isSensitive("rea_call_tool"))
        assertFalse(AgentSensitiveToolPolicy.isSensitive("rea_unregistered"))
    }

    @Test
    fun sensitiveToolArgumentsAndResultAreRemovedTogether() {
        val callId = "call_sensitive"
        val messages = JSONArray()
            .put(
                JSONObject()
                    .put("role", "assistant")
                    .put("content", JSONObject.NULL)
                    .put(
                        "tool_calls",
                        JSONArray().put(
                            JSONObject()
                                .put("id", callId)
                                .put("type", "function")
                                .put(
                                    "function",
                                    JSONObject()
                                        .put("name", "set_setting")
                                        .put(
                                            "arguments",
                                            """{"namespace":"global","key":"demo","value":"敏感值"}""",
                                        ),
                                ),
                        ),
                    ),
            )
            .put(
                JSONObject()
                    .put("role", "tool")
                    .put("tool_call_id", callId)
                    .put("content", """{"ok":true,"password":"secret-value"}"""),
            )

        val encoded = AgentConversationCodec.transcript(
            messages = messages,
            startIndex = 0,
            sensitiveToolCallIds = setOf(callId),
        ).joinToString { it.content + it.toolCallsJson }

        assertFalse(encoded.contains("敏感值"))
        assertFalse(encoded.contains("secret-value"))
        assertTrue(encoded.contains("redacted"))
        assertTrue(encoded.contains("未写入持久会话"))
    }
}
