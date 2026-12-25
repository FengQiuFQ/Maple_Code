package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.catalog.AgentContextAppToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentTextSystemToolCatalog
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentScreenObservationContractTest {
    @Test
    fun schemaAndParserExposeIndependentTextAndNodeLimits() {
        val tools = JSONArray()
        AgentContextAppToolCatalog.appendTo(tools)
        AgentTextSystemToolCatalog.appendTo(tools)
        for (name in listOf("observe_screen", "wait_for_text")) {
            val function = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function") }
                .single { it.getString("name") == name }
            val props = function.getJSONObject("parameters").getJSONObject("properties")
            assertEquals(AgentScreenObservationContract.MAX_TEXT_LENGTH, props.getJSONObject("max_text_length").getInt("maximum"))
            assertEquals(0, props.getJSONObject("offset").getInt("minimum"))
            if (name == "observe_screen") assertTrue(props.has("index") && props.has("observation_id"))
        }
        val tree = AgentScreenObservationContract.resolve(JSONObject().put("max_text_length", 800))
        assertEquals(60, tree.maxNodes)
        assertEquals(800, tree.textWindow.limit)
        val args = JSONObject().put("index", 0).put("observation_id", "o1").put("offset", 121)
        val single = AgentScreenObservationContract.resolve(args)
        assertEquals(0, single.index)
        assertEquals(121, single.textWindow.offset)
        assertEquals(AgentScreenObservationContract.MAX_TEXT_LENGTH, single.textWindow.limit)
    }

    @Test
    fun invalidWindowsAreRejectedRatherThanReadingTheWrongPage() {
        for (input in listOf("""{"offset":1}""", """{"index":-1}""", """{"observation_id":"o1"}""",
            """{"index":0,"offset":-1}""", """{"max_text_length":0}""", """{"max_text_length":1.5}""",
            """{"max_text_length":99999999999}""")) {
            assertThrows(input, JSONException::class.java) { AgentScreenObservationContract.resolve(JSONObject(input)) }
        }
    }

    @Test
    fun emptyArgumentsPreferUiTreeWithoutScreenshot() {
        val options = AgentScreenObservationContract.resolve(JSONObject())

        assertFalse(options.includeScreenshot)
        assertTrue(options.includeUiTree)
        assertEquals(60, options.maxNodes)
    }

    @Test
    fun explicitScreenshotKeepsUiTreeEnabledByDefault() {
        val options = AgentScreenObservationContract.resolve(
            JSONObject().put("include_screenshot", true),
        )

        assertTrue(options.includeScreenshot)
        assertTrue(options.includeUiTree)
        assertEquals(60, options.maxNodes)
    }

    @Test
    fun explicitArgumentsOverrideEveryDefault() {
        val options = AgentScreenObservationContract.resolve(
            JSONObject()
                .put("include_screenshot", true)
                .put("include_ui_tree", false)
                .put("max_nodes", 120),
        )

        assertTrue(options.includeScreenshot)
        assertFalse(options.includeUiTree)
        assertEquals(120, options.maxNodes)
    }
}
