package io.github.mangi.eta.ui.components.plugin

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONObject

internal const val PluginFormulaLength = 256
internal const val PluginFormulaTokens = 128
internal const val PluginFormulaDepth = 16

private val pluginFormulaNumber = Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
private val pluginFormulaNumericText = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
private val pluginFormulaPath = Regex("data(?:\\.[A-Za-z_][A-Za-z0-9_]*|\\[[0-9]{1,6}])+")
private val pluginFormulaName = Regex("[A-Za-z]+")

/** The plugin SDK arithmetic language; no host calls, assignments or executable script. */
internal fun evaluatePluginFormula(source: String?, data: Any?): Double? {
    if (source.isNullOrEmpty() || source.length > PluginFormulaLength) return null
    return try {
        PluginFormulaParser(source, data).evaluate()
    } catch (_: PluginFormulaException) {
        null
    }
}

private class PluginFormulaException : RuntimeException()
private fun pluginFormulaFail(): Nothing = throw PluginFormulaException()
private fun pluginFormulaFinite(value: Double): Double = value.takeIf { it.isFinite() } ?: pluginFormulaFail()

private class PluginFormulaParser(private val source: String, private val data: Any?) {
    private var at = 0
    private var tokens = 0
    private var depth = 0

    fun evaluate(): Double? {
        val value = expression()
        space()
        return value.takeIf { at == source.length && it.isFinite() }
    }

    private fun token() {
        if (++tokens > PluginFormulaTokens) pluginFormulaFail()
    }

    private fun space() {
        while (at < source.length && source[at] in " \t\n\r") at++
    }

    private fun take(text: String): Boolean {
        space()
        if (!source.startsWith(text, at)) return false
        token()
        at += text.length
        return true
    }

    private fun expression(): Double {
        if (++depth > PluginFormulaDepth) pluginFormulaFail()
        var value = term()
        while (true) {
            value = when {
                take("+") -> pluginFormulaFinite(value + term())
                take("-") -> pluginFormulaFinite(value - term())
                else -> break
            }
        }
        depth--
        return value
    }

    private fun term(): Double {
        var value = factor()
        while (true) {
            value = when {
                take("*") -> pluginFormulaFinite(value * factor())
                take("/") -> pluginFormulaFinite(value / factor())
                take("%") -> {
                    val divisor = abs(factor())
                    if (divisor == 0.0) pluginFormulaFail()
                    val remainder = value % divisor
                    pluginFormulaFinite(if (remainder < 0.0) remainder + divisor else remainder)
                }
                else -> break
            }
        }
        return value
    }

    private fun factor(): Double {
        if (++depth > PluginFormulaDepth) pluginFormulaFail()
        val value = atom()
        depth--
        return value
    }

    private fun atom(): Double {
        if (take("+")) return factor()
        if (take("-")) return -factor()
        if (take("(")) {
            val value = expression()
            if (!take(")")) pluginFormulaFail()
            return value
        }
        space()
        pluginFormulaNumber.find(source, at)?.takeIf { it.range.first == at }?.let { match ->
            token()
            at += match.value.length
            return pluginFormulaFinite(match.value.toDoubleOrNull() ?: pluginFormulaFail())
        }
        pluginFormulaPath.find(source, at)?.takeIf { it.range.first == at }?.let { match ->
            token()
            at += match.value.length
            return number(pluginLookup(data, parsePluginBindingPath(match.value) ?: pluginFormulaFail()))
        }
        val name = pluginFormulaName.find(source, at)?.takeIf { it.range.first == at } ?: pluginFormulaFail()
        token()
        at += name.value.length
        if (name.value !in setOf("abs", "min", "max", "clamp") || !take("(")) pluginFormulaFail()
        val args = mutableListOf(expression())
        while (take(",")) {
            if (args.size == 3) pluginFormulaFail()
            args.add(expression())
        }
        if (!take(")")) pluginFormulaFail()
        return when {
            name.value == "abs" && args.size == 1 -> abs(args[0])
            name.value == "min" && args.size == 2 -> min(args[0], args[1])
            name.value == "max" && args.size == 2 -> max(args[0], args[1])
            name.value == "clamp" && args.size == 3 && args[1] <= args[2] -> max(args[1], min(args[2], args[0]))
            else -> pluginFormulaFail()
        }
    }

    private fun number(value: Any?): Double = pluginFormulaFinite(when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().takeIf { pluginFormulaNumericText.matches(it) }?.toDoubleOrNull() ?: pluginFormulaFail()
        else -> pluginFormulaFail()
    })
}

/** Resolves formulas before bindings, so formulas in plugin-owned data remain plain data. */
internal fun resolvePluginFormulas(value: Any?, data: Any?, invalid: (String) -> Unit = {}): Any? {
    fun walk(current: Any?, path: String, depth: Int): Any? {
        if (depth > 64) return null
        if (pluginBindingPath(current) != null) return current
        return when (current) {
            is JSONObject -> {
                if (current.length() == 1 && current.has("=")) {
                    val result = evaluatePluginFormula(current.opt("=") as? String, data)
                    if (result == null) invalid(path)
                    result
                } else JSONObject().also { result ->
                    current.keys().forEach { key ->
                        val child = current.opt(key)
                        val resolved = if (key == "type" && child is JSONObject && child.has("=")) null
                        else walk(child, "$path.$key", depth + 1)
                        result.put(key, resolved ?: JSONObject.NULL)
                    }
                }
            }
            is JSONArray -> JSONArray().also { result ->
                for (i in 0 until current.length()) result.put(walk(current.opt(i), "$path[$i]", depth + 1) ?: JSONObject.NULL)
            }
            else -> pluginNonNull(current)
        }
    }
    return walk(value, "view", 0)
}
