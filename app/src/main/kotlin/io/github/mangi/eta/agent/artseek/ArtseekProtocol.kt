package io.github.mangi.eta.agent.artseek

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object ArtseekProtocol {
    const val TOOL = "runtime_inspect"
    val actions = listOf("ping", "selfcheck", "calibrate", "roots", "tree", "instances", "dumpobj", "whorefs", "strsearch", "query", "batch")

    fun request(args: JSONObject): JSONObject {
        val action = args.getString("action")
        require(action in actions) { "Unknown runtime inspection action" }
        val pkg = args.optString("package_name").trim()
        val pid = args.optInt("pid", 0)
        require(pkg.isEmpty() || pkg.matches(Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+(?:[:][A-Za-z0-9_.]+)?"))) { "Invalid package_name" }
        require(pid >= 0) { "pid must be positive" }
        require(action in setOf("ping", "calibrate") || pkg.isNotBlank() || pid > 0) { "package_name or pid is required" }
        val params = JSONObject((args.optJSONObject("params") ?: JSONObject()).toString())
        if (action == "tree") params.put("maxDepth", params.optInt("maxDepth", 16).coerceIn(1, 32))
        if (action in setOf("instances", "strsearch", "whorefs")) params.put("limit", params.optInt("limit", 64).coerceIn(1, 256))
        return JSONObject().put("id", UUID.randomUUID().toString()).put("op", action)
            .put("freeze", false).put("madvise", false)
            .put("timeoutMs", args.optInt("timeout_ms", 8_000).coerceIn(500, 25_000)).put("params", params)
            .also { if (pkg.isNotBlank()) it.put("pkg", pkg); if (pid > 0) it.put("pid", pid) }
    }

    /** Native addresses are references for read queries, never accessibility node IDs. */
    fun compactTree(data: JSONObject, maxNodes: Int): JSONObject {
        val limit = maxNodes.coerceIn(1, 500)
        val nodes = JSONArray()
        var truncated = false
        fun visit(node: JSONObject, depth: Int) {
            if (nodes.length() >= limit) { truncated = true; return }
            if (depth > 32) { truncated = true; return }
            if (node.optBoolean("effectiveVisible", true)) {
                val item = JSONObject().put("depth", depth)
                for (key in listOf("addr", "className", "a11yViewId", "resourceIdInt", "text", "desc", "enabled", "clickable", "scrollable", "screenBounds", "visibleBounds", "inViewport", "transform", "transformSource")) {
                    if (node.has(key)) item.put(key, node.get(key))
                }
                nodes.put(item)
            }
            val children = node.optJSONArray("children") ?: return
            for (index in 0 until children.length()) children.optJSONObject(index)?.let { visit(it, depth + 1) }
        }
        val roots = data.optJSONArray("roots") ?: JSONArray()
        for (index in 0 until roots.length()) roots.optJSONObject(index)?.optJSONObject("tree")?.let { visit(it, 0) }
        return JSONObject().put("native_views", nodes).put("truncated", truncated)
            .put("coordinate_space", "screen").put("accessibility_node_ids", false)
    }
}
