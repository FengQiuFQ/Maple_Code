package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginViewModelTest {
    @Test
    fun catalogsAllFortyTwoSdkComponentsOnce() {
        assertEquals(42, PluginViewComponents.size)
        assertEquals(42, PluginViewComponents.toSet().size)
    }

    @Test
    fun acceptsNodeAndEnvelopeWithoutInterpretingReturnedBindingData() {
        val root = JSONObject("""{"v":2,"type":"stack","children":[{"type":"metric","label":"total","value":{"=":"data.count*2"}},{"type":"text","text":{"$":"data.label"}}]}""")
        val data = JSONObject("""{"count":3,"label":{"=":"1+1"}}""")
        val document = pluginViewDocument(JSONObject().put("view", root), data, PluginViewProfile.Panel)
        assertNull(document.issue)
        assertEquals(2, document.version)
        val children = document.root!!.getJSONArray("children")
        assertEquals(6.0, children.getJSONObject(0).getDouble("value"), 0.0)
        assertEquals("1+1", children.getJSONObject(1).getJSONObject("text").getString("="))
    }

    @Test
    fun negotiatedGalleryWorksWithinAnUnversionedPanelWithoutUpgradingControls() {
        val view = JSONObject("""{"type":"stack","children":[
            {"type":"gallery","columns":2,"items":[{"src":"asset:preview/figure.png"}]},
            {"type":"textField","bind":"data.secret"},
            {"type":"actions","items":[{"label":"Files","style":"primary","action":"files"}]}
        ]}""")
        val doc = pluginViewDocument(view, JSONObject(), PluginViewProfile.Panel)
        assertEquals(1, doc.version)
        val children = doc.root!!.getJSONArray("children")
        assertEquals("gallery", children.getJSONObject(0).getString("type"))
        assertEquals("version", children.getJSONObject(1).getString(PluginViewIssue))
        assertTrue(children.getJSONObject(2).getJSONArray("items").getJSONObject(0).getBoolean(PluginViewPrimary))
    }

    @Test
    fun treatsDynamicTypeAsAnInvalidNode() {
        val root = JSONObject("""{"v":2,"type":"stack","children":[{"type":{"$":"data.kind"},"text":"hello"},{"type":"text","text":"kept"}]}""")
        val document = pluginViewDocument(root, JSONObject().put("kind", "text"), PluginViewProfile.Panel)
        assertTrue(document.root!!.getJSONArray("children").getJSONObject(0).has(PluginViewIssue))
        assertEquals("kept", document.root.getJSONArray("children").getJSONObject(1).getString("text"))
    }

    @Test
    fun rejectsInvalidVersionAndCountsHiddenInputs() {
        assertEquals("version", pluginViewDocument(JSONObject("""{"v":3,"type":"text","text":"x"}"""), JSONObject(), PluginViewProfile.Panel).issue)
        val shared = "data.profile"
        val root = JSONObject().put("v", 2).put("type", "tabs").put("items", JSONArray()
            .put(JSONObject().put("label", "Visible").put("children", JSONArray().put(field(shared))))
            .put(JSONObject().put("label", "Hidden").put("children", JSONArray().put(field("$shared.name")))))
        val planned = pluginViewDocument(root, JSONObject(), PluginViewProfile.Panel).root!!
        assertEquals("binding", planned.getJSONArray("items").getJSONObject(1).getJSONArray("children").getJSONObject(0).getString(PluginViewIssue))
    }

    @Test
    fun inputBindingReadsDataInsteadOfItsLiteralFallback() {
        val root = field("data.name").put("v", 2).put("value", "old")
        val planned = pluginViewDocument(root, JSONObject().put("name", "new"), PluginViewProfile.Panel).root!!
        assertEquals("new", planned.getString("value"))
    }

    @Test
    fun truncatesChildrenAndCountsSectionHeadersInBudget() {
        val children = JSONArray()
        repeat(50) { children.put(JSONObject().put("type", "text").put("text", "item $it")) }
        val root = JSONObject().put("type", "stack").put("children", children)
        val planned = pluginViewDocument(root, JSONObject(), PluginViewProfile.ToolCard).root!!
        assertEquals(16, planned.getJSONArray("children").length())
        assertEquals(34, planned.getInt(PluginViewHidden))
    }

    @Test
    fun inputLimitAppliesAcrossSiblingContainers() {
        val groups = JSONArray()
        repeat(4) { group ->
            val children = JSONArray()
            repeat(9) { index -> children.put(field("data.group${group}_$index")) }
            groups.put(JSONObject().put("type", "stack").put("children", children))
        }
        val root = JSONObject().put("v", 2).put("type", "stack").put("children", groups)
        val planned = pluginViewDocument(root, JSONObject(), PluginViewProfile.Panel).root!!
        var fields = 0
        var limited = 0
        for (group in 0 until 4) {
            val children = planned.getJSONArray("children").getJSONObject(group).getJSONArray("children")
            for (index in 0 until children.length()) {
                val child = children.getJSONObject(index)
                if (child.optString("type") == "textField") fields++
                if (child.optString(PluginViewIssue) == "fields") limited++
            }
        }
        assertEquals(32, fields)
        assertEquals(4, limited)
    }

    @Test
    fun displayOnlyTextClippingDoesNotPretendFieldsWereRemoved() {
        val root = JSONObject().put("type", "text").put("text", "x".repeat(2_001))
        val planned = pluginViewDocument(root, JSONObject(), PluginViewProfile.Panel).root!!
        assertTrue(planned.getBoolean(PluginViewTextClipped))
        assertEquals(0, planned.optInt(PluginViewHidden))
    }

    @Test
    fun enforcesUtf8AndDepthBeforeSerializing() {
        assertFalse(pluginJsonWithin(JSONObject().put("text", "汉".repeat(50)), 100))
        var root = JSONObject().put("type", "text")
        repeat(70) { root = JSONObject().put("next", root) }
        assertFalse(pluginJsonWithin(root, 32_768))
        assertEquals("size", pluginViewDocument(root, JSONObject(), PluginViewProfile.Panel).issue)
    }

    @Test
    fun actionsMergeStaticArgumentsWithEffectiveFieldsAndKeepJsonNull() {
        val action = JSONObject("""{"id":"save","args":{"row":3,"value":"old"}}""")
        val result = pluginViewAction(action, JSONObject().put("bind", "data.name").put("value", JSONObject.NULL))!!
        assertEquals("save", result.first)
        assertEquals(3, result.second.getInt("row"))
        assertTrue(result.second.isNull("value"))
        assertEquals("data.name", result.second.getString("bind"))
        assertEquals("old", action.getJSONObject("args").getString("value"))
    }

    @Test
    fun invalidAndOversizedActionArgumentsNeverDispatch() {
        assertNull(pluginViewAction("../open"))
        assertNull(pluginViewAction(JSONObject().put("id", "open").put("args", JSONArray())))
        assertNull(pluginViewAction(JSONObject().put("id", "open").put("args", JSONObject().put("text", "x".repeat(1_100)))))
        assertNotNull(pluginViewAction("save", JSONObject().put("values", JSONObject().put("data.name", "x".repeat(2_000)))))
        assertNull(pluginViewAction("save", JSONObject().put("values", JSONObject().put("data.name", "x".repeat(4_100)))))
    }

    @Test
    fun nestedPaddingAndColumnsPreserveReadableWidth() {
        assertEquals(0f, pluginViewPadding(100f, 2f, 16f), 0f)
        assertEquals(12f, pluginViewPadding(160f, 1f, 16f), 0f)
        assertEquals(1, pluginViewColumnCount(320f, 2f, 12f, emptyList(), 4))
        assertEquals(2, pluginViewColumnCount(320f, 1f, 12f, emptyList(), 4))
        assertEquals(1, pluginViewColumnCount(320f, 1f, 12f, listOf(1, 12), 2))
        assertEquals(4, pluginViewColumnCount(960f, 1f, 12f, emptyList(), 4))
    }

    private fun field(bind: String): JSONObject = JSONObject().put("type", "textField").put("label", "Name").put("bind", bind)
}
