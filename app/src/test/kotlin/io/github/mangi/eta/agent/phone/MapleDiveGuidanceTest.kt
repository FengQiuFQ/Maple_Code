package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.model.AgentToolDiscovery
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleDiveGuidanceTest {
    private val phone = listOf("observe_screen", "tap_element", "type_text")

    private fun catalog(names: List<String>) = JSONArray().apply {
        for (name in names) put(JSONObject().put("type", "function")
            .put("function", JSONObject().put("name", name)))
    }

    private fun JSONArray.names() = (0 until length()).map {
        getJSONObject(it).getJSONObject("function").getString("name")
    }

    @Test
    fun planIsDirectOnlyWhenProjectedAndRevokedWithAnyBaseCapability() {
        val base = catalog(phone)
        val discovery = AgentToolDiscovery(base, task = "[tool:phone_plan]")
        assertFalse(MapleDivePlan.NAME in discovery.update(base).names())
        val dive = MapleDiveGuidance.withPlanIfAvailable(catalog(phone))
        assertTrue(MapleDivePlan.NAME in discovery.update(dive).names())
        assertEquals(1, MapleDiveGuidance.withPlanIfAvailable(dive).names().count { it == MapleDivePlan.NAME })
        for (missing in phone) {
            val restricted = MapleDiveGuidance.withPlanIfAvailable(catalog(phone - missing))
            assertFalse(MapleDivePlan.NAME in discovery.update(restricted).names())
        }
    }
}
