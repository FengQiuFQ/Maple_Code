package io.github.mangi.eta.ui.components.plugin

import org.json.JSONArray
import org.json.JSONObject

private const val PluginBindingDepth = 64
private const val PluginBindingSegments = 16
private val pluginWritableSegment = Regex("[A-Za-z_][A-Za-z0-9_-]{0,63}")
private val pluginReservedSegments = setOf("__proto__", "prototype", "constructor")
private val pluginInputTypes = setOf(
    "textField", "number", "stepper", "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating"
)

/** Bindings read JSON data once; a bound object is never interpreted as another template. */
internal class PluginBindingScope(
    val data: JSONObject,
    val item: Any? = null,
    val index: Int? = null
) {
    fun resolve(value: Any?): Any? = resolvePluginBindings(resolvePluginFormulas(value, data), data, view = true)
}

internal fun pluginBindingPath(value: Any?): String? =
    (value as? JSONObject)?.takeIf { it.length() == 1 }?.opt("$") as? String

/** Read paths follow the SDK: data, .object-key and [array-index], at most 16 segments. */
internal fun parsePluginBindingPath(path: String): List<Any>? {
    if (!path.startsWith("data")) return null
    val parts = mutableListOf<Any>()
    var at = 4
    while (at < path.length) {
        when (path[at]) {
            '.' -> {
                val start = ++at
                while (at < path.length && path[at] != '.' && path[at] != '[' && path[at] != ']') at++
                if (start == at) return null
                parts.add(path.substring(start, at))
            }
            '[' -> {
                val start = ++at
                while (at < path.length && path[at] in '0'..'9') at++
                if (start == at || at >= path.length || path[at] != ']') return null
                parts.add(path.substring(start, at).toIntOrNull() ?: return null)
                at++
            }
            else -> return null
        }
        if (parts.size > PluginBindingSegments) return null
    }
    return parts
}

@Suppress("UNUSED_PARAMETER")
internal fun pluginBindingRead(data: JSONObject, path: String, item: Any? = null, index: Int? = null): Any? =
    parsePluginBindingPath(path)?.let { pluginLookup(data, it) }

internal fun pluginLookup(data: Any?, parts: List<Any>): Any? {
    var current = pluginNonNull(data)
    for (part in parts) {
        current = pluginNonNull(when (val container = current) {
            is JSONObject -> container.opt(part.toString())
            is JSONArray -> {
                val index = if (part is Int) part else (part as? String)?.toIntOrNull()
                if (index == null || index < 0 || index >= container.length()) return null
                container.opt(index)
            }
            is Map<*, *> -> container[part.toString()]
            is List<*> -> {
                val index = if (part is Int) part else (part as? String)?.toIntOrNull()
                if (index == null || index < 0 || index >= container.size) return null
                container[index]
            }
            else -> return null
        })
    }
    return current
}

internal fun pluginWritablePath(path: String): Boolean = pluginWritableParts(path) != null

private fun pluginWritableParts(path: String): List<String>? {
    if (path.length > 256 || !path.startsWith("data.")) return null
    val parts = path.substring(5).split('.')
    return parts.takeIf {
        it.size in 1..PluginBindingSegments && it.all { part ->
            pluginWritableSegment.matches(part) && part !in pluginReservedSegments
        }
    }
}

/** Writes into a caller-owned data copy, copying traversed objects before changing them. */
internal fun pluginBindingWrite(data: JSONObject, path: String, value: Any?): Boolean {
    val parts = pluginWritableParts(path) ?: return false
    if (value is Number && !value.toDouble().isFinite()) return false
    var current = data
    for (part in parts.dropLast(1)) {
        val child = JSONObject()
        (current.opt(part) as? JSONObject)?.let { existing ->
            existing.keys().forEach { key -> child.put(key, existing.opt(key)) }
        }
        current.put(part, child)
        current = child
    }
    current.put(parts.last(), value ?: JSONObject.NULL)
    return true
}

internal fun resolvePluginBinding(value: Any?, data: JSONObject): Any? {
    val path = pluginBindingPath(value) ?: return pluginNonNull(value)
    return pluginBindingRead(data, path)
}

internal fun resolvePluginBindings(value: Any?, data: JSONObject, view: Boolean = false): Any? {
    fun walk(current: Any?, depth: Int): Any? {
        if (depth > PluginBindingDepth) return null
        if (pluginBindingPath(current) != null) return resolvePluginBinding(current, data)
        return when (current) {
            is JSONObject -> JSONObject().also { result ->
                current.keys().forEach { key ->
                    val child = current.opt(key)
                    val resolved = if (view && key == "type" && pluginBindingPath(child) != null) null else walk(child, depth + 1)
                    result.put(key, resolved ?: JSONObject.NULL)
                }
            }
            is JSONArray -> JSONArray().also { result ->
                for (i in 0 until current.length()) result.put(walk(current.opt(i), depth + 1) ?: JSONObject.NULL)
            }
            else -> pluginNonNull(current)
        }
    }
    return walk(value, 0)
}

/** An input's writable bind takes precedence over a literal value, including a missing path. */
internal fun pluginInputBindings(value: Any?): Any? {
    fun walk(current: Any?, depth: Int): Any? {
        if (depth > PluginBindingDepth) return null
        if (pluginBindingPath(current) != null) return current
        return when (current) {
            is JSONObject -> JSONObject().also { result ->
                current.keys().forEach { key -> result.put(key, walk(current.opt(key), depth + 1) ?: JSONObject.NULL) }
                val bind = result.opt("bind") as? String
                if (result.optString("type") in pluginInputTypes && bind != null && pluginWritablePath(bind)) {
                    result.put("value", JSONObject().put("$", bind))
                }
            }
            is JSONArray -> JSONArray().also { result ->
                for (i in 0 until current.length()) result.put(walk(current.opt(i), depth + 1) ?: JSONObject.NULL)
            }
            else -> pluginNonNull(current)
        }
    }
    return walk(value, 0)
}

internal fun pluginNonNull(value: Any?): Any? = if (value === JSONObject.NULL) null else value
