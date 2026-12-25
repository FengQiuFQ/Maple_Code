package io.github.mangi.eta.agent.runtime.ipc

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentUiHandoffPayloadTest {
    @Test
    fun mapleDiveRoundTripsWithoutChangingConversationOrSupplements() {
        val payload = AgentUiHandoffPayload(
            conversationId = "conversation-1",
            promptSupplement = AgentUiHandoffPayload.Supplement(2, "second prompt", 123L),
            supplements = listOf(AgentUiHandoffPayload.Supplement(3, "continue", 456L)),
            mapleDive = true,
        )
        assertEquals(payload, AgentUiHandoffPayload.from(payload.toJson()))
        assertEquals("user-run-1-supplement-2", payload.promptMessageId("run-1"))
        assertEquals(3, payload.lastSupplementIndex)
        val updated = payload.copy(supplements = payload.supplements + AgentUiHandoffPayload.Supplement(4, "more", 789L))
        assertTrue(AgentUiHandoffPayload.from(updated.toJson()).mapleDive)
    }

    @Test
    fun legacyIdsAndOldStructuredPayloadsKeepOrdinaryChatMode() {
        assertEquals("conversation-old", AgentUiHandoffPayload.from("conversation-old").conversationId)
        assertFalse(AgentUiHandoffPayload.from("conversation-old").mapleDive)
        val old = JSONObject(AgentUiHandoffPayload("conversation-old").toJson())
        assertFalse(old.has("mapleDive"))
        assertEquals(AgentUiHandoffPayload("conversation-old"), AgentUiHandoffPayload.from(old.toString()))
    }

    @Test
    fun onlyABooleanTrueEnablesMapleDive() {
        val payload = JSONObject(AgentUiHandoffPayload("conversation").toJson())
        for (value in listOf(false, "true", 1, JSONObject.NULL)) {
            assertFalse(AgentUiHandoffPayload.from(payload.put("mapleDive", value).toString()).mapleDive)
        }
        assertTrue(AgentUiHandoffPayload.from(payload.put("mapleDive", true).toString()).mapleDive)
    }
}
