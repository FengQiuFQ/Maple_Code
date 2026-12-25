package io.github.mangi.eta.agent.artseek

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object ArtseekProtocol {
    const val VIEW_TIMEOUT_MS = 1_200L
    const val SELF_CHECK_TIMEOUT_MS = 12_000L
    const val MAX_OBSERVATION_AGE_MS = 3_000L
    private val packagePattern = Regex("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")

    fun pingRequest(): JSONObject = request("ping", 1_000L)

    fun selfCheckRequest(ownPid: Int): JSONObject {
        require(ownPid > 0)
        return request("selfcheck", SELF_CHECK_TIMEOUT_MS).put("pid", ownPid)
    }

    fun treeRequest(observedPackage: String): JSONObject {
        require(packagePattern.matches(observedPackage))
        return request("tree", VIEW_TIMEOUT_MS).put("pkg", observedPackage)
            .put("params", JSONObject().put("onlyFocused", true).put("maxDepth", 12))
    }

    private fun request(operation: String, timeoutMs: Long): JSONObject = JSONObject()
        .put("id", UUID.randomUUID().toString()).put("op", operation)
        .put("freeze", false).put("madvise", false).put("timeoutMs", timeoutMs)

    data class WindowStamp(
        val packageName: String,
        val windowId: Int,
        val displayId: Int,
        val serviceToken: Long,
        val contentGeneration: Long,
        val capturedAtElapsedMs: Long,
    ) {
        fun matches(other: WindowStamp, nowElapsedMs: Long): Boolean =
            packageName == other.packageName && windowId == other.windowId &&
                displayId == 0 && other.displayId == displayId &&
                serviceToken == other.serviceToken && contentGeneration == other.contentGeneration &&
                nowElapsedMs - capturedAtElapsedMs in 0L..MAX_OBSERVATION_AGE_MS
    }

    /**
     * v0.1.2 tree includes untransformed mText and tags without password metadata. Keep only
     * visible structure; strings, native references and unknown fields never leave this boundary.
     */
    fun visibleTree(data: JSONObject, screenWidth: Int, screenHeight: Int, maxNodes: Int): JSONObject {
        require(screenWidth > 0 && screenHeight > 0)
        val nodes = JSONArray()
        val limit = maxNodes.coerceIn(1, 120)
        var truncated = false
        var visited = 0
        fun visit(node: JSONObject, depth: Int) {
            if (++visited > 2_000 || depth > 12 || nodes.length() >= limit) {
                truncated = true
                return
            }
            if (!node.optBoolean("effectiveVisible") || node.optString("visibility") != "VISIBLE") return
            if (node.optBoolean("inViewport")) {
                val bounds = node.optJSONObject("visibleBounds")
                if (bounds != null) {
                    val raw = listOf("left", "top", "right", "bottom").map { bounds.optDouble(it, Double.NaN) }
                    val left = raw[0].coerceAtLeast(0.0)
                    val top = raw[1].coerceAtLeast(0.0)
                    val right = raw[2].coerceAtMost(screenWidth.toDouble())
                    val bottom = raw[3].coerceAtMost(screenHeight.toDouble())
                    if (raw.all { it.isFinite() } && right > left && bottom > top) {
                        nodes.put(JSONObject().put("depth", depth)
                            .put("class_name", node.optString("className").take(200))
                            .put("bounds", JSONObject().put("left", left).put("top", top).put("right", right).put("bottom", bottom))
                            .put("enabled", node.optBoolean("enabled"))
                            .put("clickable", node.optBoolean("clickable"))
                            .put("scrollable", node.optBoolean("scrollable")))
                    }
                }
            }
            val children = node.optJSONArray("children") ?: return
            for (index in 0 until children.length()) {
                children.optJSONObject(index)?.let { visit(it, depth + 1) }
                if (visited >= 2_000 || nodes.length() >= limit) {
                    if (index < children.length() - 1) truncated = true
                    break
                }
            }
        }
        val roots = data.optJSONArray("roots") ?: JSONArray()
        for (index in 0 until roots.length()) {
            val root = roots.optJSONObject(index) ?: continue
            if (!root.optBoolean("hasWindowFocus")) continue
            root.optJSONObject("tree")?.let { visit(it, 0) }
        }
        return JSONObject().put("native_views", nodes).put("truncated", truncated)
            .put("coordinate_space", "screen").put("accessibility_node_ids", false)
    }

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
