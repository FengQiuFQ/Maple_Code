package io.github.mangi.eta.ui.components.plugin

import org.json.JSONObject

/** Walk only declared child positions, including unmounted tabs and collapsed groups. */
private fun pluginFormTree(root: JSONObject): List<JSONObject> {
    val nodes = mutableListOf<JSONObject>()
    fun walk(node: JSONObject, depth: Int) {
        if (depth > 8 || nodes.size > 120) return
        nodes += node
        val type = node.optString("type")
        if (type in PluginControlTypes) return
        node.optJSONArray("children")?.let { children ->
            for (index in 0 until children.length().coerceAtMost(32)) children.optJSONObject(index)?.let { walk(it, depth + 1) }
        }
        if (type in setOf("tabs", "accordion", "carousel", "timeline")) {
            node.optJSONArray("items")?.let { sections ->
                for (index in 0 until sections.length().coerceAtMost(if (type == "timeline") 24 else 8)) {
                    sections.optJSONObject(index)?.optJSONArray("children")?.let { children ->
                        for (child in 0 until children.length().coerceAtMost(32)) children.optJSONObject(child)?.let { walk(it, depth + 1) }
                    }
                }
            }
        }
    }
    walk(root, 0)
    return nodes
}

internal fun pluginCollectControlNodes(root: JSONObject): List<JSONObject> =
    pluginFormTree(root).filter { it.optString("type") in PluginControlTypes }

internal fun pluginFormHasNestedForm(root: JSONObject): Boolean =
    pluginFormTree(root).drop(1).any { it.optString("type") == "form" }

internal fun pluginFormHasInvalidFields(root: JSONObject): Boolean =
    pluginFormTree(root).any { it.has(PluginViewIssue) || it.optInt(PluginViewHidden) > 0 }
