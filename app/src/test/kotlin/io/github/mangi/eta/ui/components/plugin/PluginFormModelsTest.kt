package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginFormModelsTest {
    private fun field(bind: String) = JSONObject().put("type", "textField").put("label", bind).put("bind", bind)
    private fun children(type: String, vararg nodes: JSONObject) = JSONObject().put("type", type).put("children", JSONArray(nodes.toList()))
    private fun sections(type: String, vararg nodes: JSONObject) = JSONObject().put("type", type)
        .put("items", JSONArray(nodes.map { JSONObject().put("label", "Section").put("children", JSONArray().put(it)) }))

    @Test
    fun formCollectsFieldsFromAllHiddenSectionsWithoutTreatingBoundDataAsNodes() {
        val root = children("form",
            field("data.name"),
            sections("tabs", field("data.first"), children("collapsible", field("data.hidden"))),
            sections("accordion", sections("carousel", sections("timeline", field("data.last")))),
            JSONObject().put("type", "text").put("value", field("data.not_a_node")),
        )
        assertEquals(listOf("data.name", "data.first", "data.hidden", "data.last"), pluginCollectControlNodes(root).map { it.optString("bind") })
        assertFalse(pluginFormHasNestedForm(root))
        assertFalse(pluginFormHasInvalidFields(root))
    }

    @Test
    fun formDetectsNestedFormsInHiddenSections() {
        val root = children("form", sections("tabs", children("collapsible", children("form", field("data.inner")))))
        assertTrue(pluginFormHasNestedForm(root))
    }

    @Test
    fun malformedOrTruncatedDescendantsBlockPartialSubmission() {
        assertTrue(pluginFormHasInvalidFields(children("form", JSONObject().put("type", "__invalid").put(PluginViewIssue, "binding"))))
        assertTrue(pluginFormHasInvalidFields(children("form", children("stack", field("data.a")).put(PluginViewHidden, 1))))
    }

    @Test
    fun fieldCollectorKeepsTheThirtyThirdFieldForBudgetDetection() {
        val first = children("stack", *(0 until 20).map { field("data.a$it") }.toTypedArray())
        val second = children("stack", *(20 until 33).map { field("data.a$it") }.toTypedArray())
        assertEquals(33, pluginCollectControlNodes(children("form", first, second)).size)
    }
}
