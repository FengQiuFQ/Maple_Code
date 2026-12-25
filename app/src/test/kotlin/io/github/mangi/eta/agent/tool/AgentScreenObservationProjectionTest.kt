package io.github.mangi.eta.agent.tool

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentScreenObservationProjectionTest {
    @Test
    fun sixtyNodesReduceObservationAndRequestJsonBytesWithoutDroppingNodes() {
        val raw = observation(JSONArray().apply { repeat(60) { put(node(it)) } }).toString()
        val projected = AgentScreenObservationProjection.compact(raw)
        val beforeBytes = raw.toByteArray(Charsets.UTF_8).size
        val afterBytes = projected.toByteArray(Charsets.UTF_8).size
        val beforeRequestBytes = requestBytes(raw)
        val afterRequestBytes = requestBytes(projected)
        val nodes = JSONObject(projected).getJSONArray("ui_nodes")

        println("observe_screen 60 nodes UTF-8 bytes: $beforeBytes -> $afterBytes")
        println("tool message request UTF-8 bytes: $beforeRequestBytes -> $afterRequestBytes")
        assertTrue("$beforeBytes -> $afterBytes", afterBytes * 100L < beforeBytes * 65L)
        assertTrue("$beforeRequestBytes -> $afterRequestBytes", afterRequestBytes * 100L < beforeRequestBytes * 65L)
        assertEquals(60, nodes.length())
        repeat(60) { index ->
            assertEquals(index, nodes.getJSONObject(index).getInt("index"))
            assertEquals("Item $index", nodes.getJSONObject(index).getString("text"))
        }
    }

    @Test
    fun compactNodesKeepCoordinatesActionsStatesHintsAndOtherPackages() {
        val active = node(7).put("package", "com.android.systemui")
            .put("desc", "More actions").put("hint", "Search")
            .put("clickable", true).put("long_clickable", true).put("scrollable", true)
            .put("editable", true).put("focused", true).put("password", true)
            .put("enabled", false).put("checked", false).put("selected", true)
        val default = node(42).put("checked", true).put("hint", " ")
        val nodes = project(observation(JSONArray().put(active).put(default))).getJSONArray("ui_nodes")
        val compact = nodes.getJSONObject(0)

        assertEquals(7, compact.getInt("index"))
        assertEquals(active.getString("bounds"), compact.getString("bounds"))
        assertEquals(active.getJSONObject("center").toString(), compact.getJSONObject("center").toString())
        assertEquals("TextView", compact.getString("class"))
        assertEquals("item_7", compact.getString("view_id"))
        assertEquals("com.android.systemui", compact.getString("package"))
        listOf("clickable", "long_clickable", "scrollable", "editable", "focused", "password", "selected")
            .forEach { assertTrue(it, compact.getBoolean(it)) }
        assertFalse(compact.getBoolean("enabled"))
        assertFalse(compact.getBoolean("checked"))
        assertEquals("More actions", compact.getString("desc"))
        assertEquals("Search", compact.getString("hint"))
        val omitted = nodes.getJSONObject(1)
        listOf("package", "desc", "clickable", "long_clickable", "scrollable", "editable", "focused", "password", "enabled")
            .forEach { assertFalse(it, omitted.has(it)) }
        assertTrue(omitted.getBoolean("checked"))
        assertEquals(" ", omitted.getString("hint"))
    }

    @Test
    fun metadataTruncationGenerationAndArtseekSupplementRemainIntact() {
        val raw = observation(JSONArray().put(node(9)))
            .put("ui_tree_truncated", true).put("ui_tree_note", "Raise max_nodes")
            .put("generation", 73).put("content_generation", 104)
            .put("coordinate_contract", JSONObject().put("note", "Use screen coordinates"))
            .put("runtime_view", JSONObject().put("observation_id", "o1").put("available", true)
                .put("nodes", JSONArray().put(JSONObject().put("class", "custom.View").put("hint", "Keep")))
                .put("expires_after_ms", 700).put("note", "Supplement only"))
            .put("extension", JSONObject().put("empty", "").put("flag", false))
        val projected = project(raw)

        raw.keys().asSequence().filter { it != "ui_nodes" }.forEach { key ->
            assertEquals(key, raw.get(key).toString(), projected.get(key).toString())
        }
    }

    @Test
    fun heterogeneousNodesAndExtensionFieldTypesRemainIntact() {
        val node = JSONObject().put("index", "external").put("text", 27).put("desc", JSONObject.NULL)
            .put("class", JSONObject().put("custom", "View"))
            .put("view_id", JSONArray().put("id/custom")).put("package", JSONArray().put(PACKAGE))
            .put("enabled", "true").put("clickable", "false").put("checked", JSONObject.NULL)
            .put("bounds", JSONObject().put("left", 0)).put("center", "unknown")
            .put("custom_flag", false).put("custom_empty", "").put("custom_null", JSONObject.NULL)
        val nodes = JSONArray().put(node).put("extension").put(JSONObject.NULL)
            .put(JSONArray().put(JSONObject().put("clickable", false))).put(25)
        val projected = project(observation(nodes)).getJSONArray("ui_nodes")

        assertEquals(nodes.toString(), projected.toString())
    }

    @Test
    fun unknownMainPackageDoesNotHideNodePackages() {
        val raw = observation(JSONArray().put(node(0)))
        raw.remove("focus")
        assertEquals(PACKAGE, project(raw).getJSONArray("ui_nodes").getJSONObject(0).getString("package"))
    }

    @Test
    fun failedMalformedOrNonArrayObservationsKeepTheirOriginalContent() {
        val error = observation(JSONArray().put(node(0))).put("ok", false).put("code", "QUERY_FAILED").toString(2)
        val noNodes = JSONObject().put("ok", true).put("ui_nodes", "extension").toString(2)
        listOf("not json", "[]", error, noNodes).forEach { raw ->
            assertEquals(raw, AgentScreenObservationProjection.compact(raw))
        }
    }

    private fun project(raw: JSONObject) = JSONObject(AgentScreenObservationProjection.compact(raw.toString()))

    private fun requestBytes(content: String) = JSONObject().put("messages", JSONArray().put(JSONObject()
        .put("role", "tool").put("tool_call_id", "observe-1").put("content", content)))
        .toString().toByteArray(Charsets.UTF_8).size

    private fun observation(nodes: JSONArray) = JSONObject().put("ok", true).put("tool", "observe_screen")
        .put("canvas", "main_display").put("display_id", 0)
        .put("screen", JSONObject().put("width", 1080).put("height", 2400))
        .put("focus", JSONObject().put("package", PACKAGE).put("window_id", 4).put("focused", true))
        .put("observation_id", "o1").put("observation_source", "accessibility").put("window_id", 4)
        .put("node_limit", 60).put("ui_tree_status", "available").put("ui_tree_truncated", false)
        .put("screenshot", JSONObject().put("requested", false).put("attached", false))
        .put("ui_nodes", nodes)

    private fun node(index: Int) = JSONObject().put("index", index).put("text", "Item $index").put("desc", "")
        .put("class", "android.widget.TextView").put("package", PACKAGE).put("view_id", "$PACKAGE:id/item_$index")
        .put("bounds", "[0,${index * 30}][1080,${index * 30 + 30}]")
        .put("center", JSONObject().put("x", 540).put("y", index * 30 + 15))
        .put("clickable", false).put("long_clickable", false).put("scrollable", false)
        .put("focused", false).put("editable", false).put("password", false).put("enabled", true)

    private companion object {
        const val PACKAGE = "com.example.catalog"
    }
}
