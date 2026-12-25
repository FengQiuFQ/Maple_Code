package io.github.mangi.eta.agent.tool

import org.json.JSONArray
import org.json.JSONObject

/** Model-only projection; the published observation and all observation metadata stay intact. */
internal object AgentScreenObservationProjection {
    fun compact(content: String): String {
        val result = runCatching { JSONObject(content) }.getOrNull() ?: return content
        if (result.opt("ok") != true) return content
        val nodes = result.opt("ui_nodes") as? JSONArray ?: return content
        val mainPackage = (result.optJSONObject("focus")?.opt("package") as? String)
            ?.takeIf(String::isNotBlank)
            ?: (result.opt("package") as? String)?.takeIf(String::isNotBlank)
        result.put("ui_nodes", JSONArray().apply {
            for (index in 0 until nodes.length()) {
                val node = nodes.opt(index)
                put(if (node is JSONObject) compactNode(node, mainPackage) else node)
            }
        })
        return result.toString()
    }

    private fun compactNode(node: JSONObject, mainPackage: String?): JSONObject = JSONObject().apply {
        node.keys().forEach { key ->
            val value = node.opt(key)
            when {
                key in FALSE_DEFAULTS && value == false -> Unit
                key == "enabled" && value == true -> Unit
                key in EMPTY_DEFAULTS && value == "" -> Unit
                key == "package" && mainPackage != null && value == mainPackage -> Unit
                key == "class" && value is String -> put(key, value.substringAfterLast('.'))
                key == "view_id" && value is String -> put(key, value.substringAfterLast('/'))
                else -> put(key, value)
            }
        }
    }

    private val FALSE_DEFAULTS = setOf(
        "clickable", "long_clickable", "scrollable", "focused", "editable", "password", "selected",
    )
    private val EMPTY_DEFAULTS = setOf("text", "desc", "view_id", "hint")
}
