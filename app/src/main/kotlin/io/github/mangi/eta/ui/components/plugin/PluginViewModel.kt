package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject

internal val PluginViewComponents = listOf(
    "stack", "row", "text", "metric", "chart", "compare", "steps", "callout", "options", "confirm",
    "list", "keyValue", "progress", "table", "actions", "image", "textField", "number", "stepper",
    "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating", "form", "tabs",
    "collapsible", "accordion", "carousel", "timeline", "grid", "badge", "tag", "avatar", "codeBlock",
    "divider", "spacer", "emptyState", "gallery",
)

internal enum class PluginViewProfile(val bytes: Int, val nodes: Int, val depth: Int, val children: Int) {
    Panel(32_768, 120, 8, 32),
    ToolCard(8_192, 40, 6, 16),
    Overview(16_384, 40, 6, 16),
    Dock(12_288, 24, 4, 16),
    Fence(16_384, 60, 6, 32),
}

internal const val PluginViewPath = "__maple_view_path"
internal const val PluginViewIssue = "__maple_view_issue"
internal const val PluginViewHidden = "__maple_view_hidden"
internal const val PluginViewPrimary = "__maple_view_primary"
internal const val PluginViewTextClipped = "__maple_view_text_clipped"
private val pluginActionId = Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}")
private val pluginInputComponents = PluginViewComponents.subList(16, 27).toSet()
private val pluginSectionComponents = setOf("tabs", "accordion", "carousel", "timeline")
private val pluginChildComponents = setOf("stack", "row", "form", "collapsible", "grid")
private val pluginReservedRoles = setOf("system", "approval", "authorization", "dialog", "permission")

internal data class PluginViewDocument(val root: JSONObject?, val version: Int = 1, val issue: String? = null)

/** Checks the original payload before cloning, binding expansion or recursive rendering. */
internal fun pluginJsonWithin(value: Any?, bytes: Int, maxDepth: Int = 64): Boolean {
    var remaining = bytes.toLong()
    fun consume(text: String): Boolean {
        remaining -= text.toByteArray(Charsets.UTF_8).size
        return remaining >= 0
    }
    fun walk(current: Any?, depth: Int): Boolean {
        if (depth > maxDepth || remaining < 0) return false
        return when (current) {
            is JSONObject -> {
                if (!consume("{}")) return false
                var first = true
                current.keys().forEach { key ->
                    if (!consume((if (first) "" else ",") + JSONObject.quote(key) + ":")) return false
                    first = false
                    if (!walk(current.opt(key), depth + 1)) return false
                }
                true
            }
            is JSONArray -> {
                if (!consume("[]")) return false
                for (i in 0 until current.length()) {
                    if (i > 0 && !consume(",")) return false
                    if (!walk(current.opt(i), depth + 1)) return false
                }
                true
            }
            is String -> consume(JSONObject.quote(current))
            is Number -> current.toDouble().isFinite() && consume(current.toString())
            is Boolean -> consume(current.toString())
            null, JSONObject.NULL -> consume("null")
            else -> false
        }
    }
    return walk(value, 0)
}

internal fun pluginViewRoot(view: JSONObject): JSONObject? {
    var current = view
    repeat(4) {
        if (current.opt("type") is String) return current
        current = current.optJSONObject("root") ?: current.optJSONObject("view") ?: return null
    }
    return null
}

internal fun pluginViewDocument(view: JSONObject, data: JSONObject, profile: PluginViewProfile): PluginViewDocument {
    if (!pluginJsonWithin(view, profile.bytes)) return PluginViewDocument(null, issue = "size")
    val template = pluginViewRoot(view) ?: return PluginViewDocument(null, issue = "invalid")
    val version = template.optInt("v", view.optInt("v", 1))
    if (version !in 1..2) return PluginViewDocument(null, issue = "version")
    val resolved = PluginBindingScope(data).resolve(pluginInputBindings(template)) as? JSONObject
        ?: return PluginViewDocument(null, version, "invalid")
    if (resolved.optString("type") !in PluginViewComponents) return PluginViewDocument(null, version, "invalid")
    val plan = PluginViewPlanner(profile, version)
    val root = plan.node(resolved, "view", 1, false)
    return if (root.has(PluginViewIssue)) PluginViewDocument(null, version, root.optString(PluginViewIssue))
    else PluginViewDocument(root, version)
}

private class PluginViewPlanner(private val profile: PluginViewProfile, private val version: Int) {
    private var nodes = 0
    private var fields = 0
    private var spans = 0
    private var primaryUsed = false
    private val binds = mutableSetOf<String>()

    private fun broken(path: String, reason: String): JSONObject = JSONObject()
        .put("type", "__invalid").put(PluginViewPath, path).put(PluginViewIssue, reason)

    fun node(raw: Any?, path: String, depth: Int, inForm: Boolean): JSONObject {
        if (depth > profile.depth || nodes >= profile.nodes) return broken(path, "limit")
        nodes++
        val source = raw as? JSONObject ?: return broken(path, "invalid")
        val type = source.optString("type")
        if (type !in PluginViewComponents || source.optString("role") in pluginReservedRoles) return broken(path, "invalid")
        // Some native panels negotiate gallery via caps.components without declaring a v2 root.
        // Keep v1 action styling and the usual view/asset limits, not a blanket v2 upgrade.
        if (version < 2 && type != "gallery" && type in PluginViewComponents.drop(16)) return broken(path, "version")
        if (type == "form" && inForm) return broken(path, "form")
        if (type in pluginInputComponents) {
            if (++fields > 32) return broken(path, "fields")
            val bind = source.opt("bind") as? String
            if (bind != null) {
                if (!pluginWritablePath(bind) || binds.any { it == bind || it.startsWith("$bind.") || bind.startsWith("$it.") }) {
                    return broken(path, "binding")
                }
                binds += bind
            }
        }
        val result = JSONObject().also { out -> source.keys().forEach { out.put(it, source.opt(it)) } }
        result.remove(PluginViewIssue)
        result.remove(PluginViewHidden)
        result.remove(PluginViewPrimary)
        result.remove(PluginViewTextClipped)
        result.put(PluginViewPath, path)
        fun children(value: Any?, at: String): JSONArray {
            val values = pluginViewArray(value) ?: return JSONArray()
            val out = JSONArray()
            var index = 0
            while (index < values.length() && index < profile.children && nodes < profile.nodes) {
                out.put(node(values.opt(index), "$at[$index]", depth + 1, inForm || type == "form"))
                index++
            }
            if (index < values.length()) result.put(PluginViewHidden, result.optInt(PluginViewHidden) + values.length() - index)
            return out
        }
        if (type in pluginChildComponents) {
            if (pluginViewArray(source.opt("children")) == null) return broken(path, "children")
            result.put("children", children(source.opt("children"), "$path.children"))
        }
        if (type in pluginSectionComponents) {
            val values = pluginViewArray(source.opt("items")) ?: return broken(path, "items")
            val out = JSONArray()
            val maxItems = if (type == "timeline") 24 else 8
            var index = 0
            while (index < values.length() && index < maxItems && nodes < profile.nodes) {
                val section = values.optJSONObject(index)
                if (section != null && section.opt("label") is String) {
                    nodes++
                    out.put(JSONObject().put("label", section.optString("label").take(200))
                        .put("children", children(section.opt("children") ?: JSONArray(), "$path.items[$index].children")))
                }
                index++
            }
            result.put("items", out)
            if (index < values.length()) result.put(PluginViewHidden, result.optInt(PluginViewHidden) + values.length() - index)
        }
        if (type == "confirm") {
            result.put(PluginViewPrimary, !primaryUsed && version == 1)
            primaryUsed = true
        }
        if (type == "actions") {
            val values = pluginViewArray(source.opt("items"))
            val items = JSONArray()
            for (i in 0 until minOf(values?.length() ?: 0, 4)) {
                val item = values?.optJSONObject(i) ?: continue
                val copy = JSONObject().also { out -> item.keys().forEach { out.put(it, item.opt(it)) } }
                val primary = !primaryUsed && version == 1 && item.optString("style") == "primary"
                copy.put(PluginViewPrimary, primary)
                if (primary) primaryUsed = true
                items.put(copy)
            }
            result.put("items", items)
            if ((values?.length() ?: 0) > 4) result.put(PluginViewHidden, values!!.length() - 4)
        }
        if (type == "text") {
            val input = pluginViewArray(source.opt("spans"))
            val output = JSONArray()
            var remaining = 2_000
            for (i in 0 until minOf(input?.length() ?: 0, 32)) {
                if (spans >= if (profile == PluginViewProfile.ToolCard) 64 else 256) break
                val span = input?.optJSONObject(i) ?: continue
                val text = span.opt("text") as? String ?: continue
                if (remaining <= 0) break
                output.put(JSONObject().also { out -> span.keys().forEach { out.put(it, span.opt(it)) } }.put("text", text.take(remaining)))
                remaining -= text.length
                spans++
            }
            result.put("spans", output)
            if ((input?.length() ?: 0) > output.length() || remaining < 0) result.put(PluginViewTextClipped, true)
        }
        listOf("text", "label", "title", "caption").forEach { key ->
            val text = source.opt(key) as? String ?: return@forEach
            val limit = if (key == "text") 2_000 else 200
            if (text.length > limit) {
                result.put(key, text.take(limit) + "…")
                result.put(PluginViewTextClipped, true)
            }
        }
        return result
    }
}

internal fun pluginViewArray(value: Any?): JSONArray? = when (value) {
    is JSONArray -> value
    is JSONObject -> value.optJSONArray("item")
    else -> null
}

internal fun pluginViewAction(action: Any?, value: Any? = null): Pair<String, JSONObject>? {
    val id = when (action) {
        is String -> action
        is JSONObject -> action.opt("id") as? String
        else -> null
    } ?: return null
    if (!pluginActionId.matches(id)) return null
    val args = if (action is JSONObject) action.opt("args") else null
    if (pluginNonNull(args) != null && args !is JSONObject) return null
    if (args != null && !pluginJsonWithin(args, 1_024, 16)) return null
    val result = JSONObject()
    (args as? JSONObject)?.keys()?.forEach { key -> result.put(key, args.opt(key)) }
    when (value) {
        is JSONObject -> value.keys().forEach { key -> result.put(key, value.opt(key)) }
        null, JSONObject.NULL -> Unit
        else -> result.put("value", value)
    }
    val dynamic = value is JSONObject && (value.has("bind") || value.has("values"))
    return (id to result).takeIf { pluginJsonWithin(result, if (dynamic) 4_096 else 1_024, 16) }
}

/** Keeps complete columns readable as the host width or system font scale changes. */
internal fun pluginViewColumnCount(width: Float, fontScale: Float, gap: Float, weights: List<Int>, requested: Int, minWidth: Float = 136f): Int {
    val minimum = minWidth * fontScale.coerceIn(1f, 2f)
    var columns = requested.coerceIn(1, 8)
    while (columns > 1) {
        val current = List(columns) { weights.getOrElse(it) { 1 }.coerceIn(1, 12) }
        val available = width - gap * (columns - 1)
        if (current.all { available * it / current.sum() >= minimum }) break
        columns--
    }
    return columns
}

internal fun pluginViewPadding(width: Float, fontScale: Float, requested: Float): Float =
    minOf(requested, ((width - 136f * fontScale.coerceIn(1f, 2f)) / 2f).coerceAtLeast(0f))
