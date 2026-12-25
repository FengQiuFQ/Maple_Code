package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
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
    fun clipboardToolsStayOutOfDiveDiscoveryWithoutChangingOrdinaryTools() {
        fun tools(dive: Boolean, root: Boolean) = AgentToolCatalog.build(false, false,
            capabilities = AgentToolCapabilities(rootAvailable = root, mapleDive = dive))
        for (root in listOf(false, true)) {
            val dive = MapleDiveGuidance.projectTools(tools(true, root), null)
            assertTrue("type_text" in dive.names())
            assertFalse("set_clipboard" in dive.names())
            assertFalse(dive.toString().contains("paste_text"))
            assertFalse(dive.toString().contains("\"PASTE\""))
            val ordinary = tools(false, root)
            assertTrue("paste_text" in ordinary.names())
            assertEquals(root, ordinary.toString().contains("\"PASTE\""))
        }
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
