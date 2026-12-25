package io.github.mangi.eta.agent.phone

import android.graphics.Rect
import io.github.mangi.eta.agent.device.RootShellDeviceController.ElementObservation
import io.github.mangi.eta.agent.device.RootShellDeviceController.ElementSource
import io.github.mangi.eta.agent.device.RootShellDeviceController.Observation
import io.github.mangi.eta.agent.device.RootShellDeviceController.UiNode
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.AgentAfterActionSummary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MapleDivePlanObservationFormatTest {
    @Test
    fun fullInitialNodesAndRealCompactAfterKeepTheSameEditorIdentity() {
        val pkg = "com.example.app"
        val focus = JSONObject().put("package", pkg).put("display_id", 3)
        val field = UiNode(
            index = 5, text = "old", desc = "Query", className = "android.widget.EditText", packageName = pkg,
            viewId = "$pkg:id/query", bounds = Rect(0, 0, 100, 50), clickable = true, longClickable = false,
            scrollable = false, focused = true, editable = true, password = false, enabled = true, hint = "Search",
        )
        val before = ElementObservation("o1", ElementSource.ACCESSIBILITY, pkg, 7, listOf(field), 120, false)
        val after = before.copy(id = "o2", nodes = listOf(field.copy(index = 11, text = "new")))
        val actualAfter = AgentAfterActionSummary.build(before, Observation(
            JSONObject().put("ok", true).put("ui_tree_status", "available").put("focus", focus).toString(),
            null, after, null,
        ))
        val compact = actualAfter.getJSONArray("ui_nodes").getJSONObject(0)
        assertEquals("EditText", compact.getString("class"))
        assertEquals("query", compact.getString("view_id"))
        assertFalse(compact.has("package"))
        assertFalse(compact.has("enabled"))
        assertFalse(compact.has("password"))

        val initial = JSONObject().put("ok", true).put("observation_id", before.id)
            .put("observation_source", "accessibility").put("display_id", 3).put("focus", focus)
            .put("ui_tree_status", "available").put("ui_tree_truncated", false)
            .put("ui_nodes", JSONArray().put(JSONObject().put("index", field.index)
                .put("text", field.text).put("desc", field.desc).put("class", field.className)
                .put("package", field.packageName).put("view_id", field.viewId).put("hint", field.hint)
                .put("clickable", field.clickable).put("editable", field.editable)
                .put("enabled", field.enabled).put("password", field.password)))
        val calls = mutableListOf<AgentModelClient.ToolCall>()
        val delegate = AgentModelClient.ToolExecutor { call ->
            calls += call
            AgentModelClient.ToolResult(if (call.name == "observe_screen") initial.toString()
                else JSONObject().put("ok", true).put("verified", true).put("after", actualAfter).toString())
        }
        val call = AgentModelClient.ToolCall("real-format", MapleDivePlan.NAME,
            """{"package_name":"com.example.app","steps":[{"action":"type_text","text":"new"}]}""")
        val result = JSONObject(MapleDivePlan.execute(call, delegate) {}.content)
        assertTrue(result.getBoolean("ok"))
        assertEquals("o2", result.getString("observation_id"))
        assertEquals(listOf("observe_screen", "type_text"), calls.map { it.name })
        assertEquals(5, JSONObject(calls[1].argumentsJson).getInt("index"))
    }
}
