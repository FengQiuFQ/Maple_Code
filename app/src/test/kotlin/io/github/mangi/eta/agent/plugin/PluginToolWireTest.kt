package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentEventJsonCodec
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PluginToolWireTest {
    @Test
    fun presentationSurvivesRuntimeWireAndDurableEventEncoding() {
        val event = event()
        assertEquals(event, AgentRuntimeWire.eventFromBundle(AgentRuntimeWire.eventToBundle(event)))
        assertEquals(event, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(event)))
    }

    @Test
    fun wireDropsPresentationsFromAnotherOwnerOrCall() {
        val event = event()
        val foreignCall = event.copy(toolCallId = "other-call")
        assertNull((AgentRuntimeWire.eventFromBundle(AgentRuntimeWire.eventToBundle(foreignCall)) as AgentEvent.ToolFinished).presentationJson)
        val foreignTool = event.copy(name = PluginToolRunSnapshot.modelToolName("other-package", "count"))
        assertNull((AgentRuntimeWire.eventFromBundle(AgentRuntimeWire.eventToBundle(foreignTool)) as AgentEvent.ToolFinished).presentationJson)
        val malformed = AgentRuntimeWire.eventToBundle(event).apply { putString("presentation_json", "{broken") }
        assertNull((AgentRuntimeWire.eventFromBundle(malformed) as AgentEvent.ToolFinished).presentationJson)
    }

    private fun event(): AgentEvent.ToolFinished {
        val entry = PluginEntry("counter", "1.0", "Counter", enabled = true, generation = 1)
        val meta = JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("value", 5))
        return AgentEvent.ToolFinished(1, "call-id", PluginToolRunSnapshot.modelToolName(entry.name, "count"), "Count: 5", 0, 0, true,
            presentationJson = PluginToolPresentation.create(entry, "count", "call-id", "Count: 5", false, meta))
    }
}
