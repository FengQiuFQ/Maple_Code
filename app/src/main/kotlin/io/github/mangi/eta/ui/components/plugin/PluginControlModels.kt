package io.github.mangi.eta.ui.components.plugin

import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

internal val PluginControlTypes = setOf(
    "textField", "number", "stepper", "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating",
)

internal enum class PluginControlError { Required, Invalid, Number, Bounds, Length, Pattern, Date, Time }

internal data class PluginControlChoice(val label: String, val value: String)

internal data class PluginControlSpec(
    val type: String,
    val label: String,
    val bind: String?,
    val readOnly: Boolean,
    val required: Boolean,
    val min: Double,
    val max: Double,
    val step: Double,
    val minLength: Int,
    val maxLength: Int,
    val lines: Int,
    val range: Boolean,
    val multi: Boolean,
    val options: List<PluginControlChoice>,
    val pattern: String?,
    val minDate: LocalDate?,
    val maxDate: LocalDate?,
) {
    private val numeric get() = type in setOf("number", "stepper", "slider", "rating")

    fun effective(raw: Any?): Any? {
        if (raw != null && raw !== JSONObject.NULL) return raw
        return when {
            type == "toggle" -> false
            multi -> JSONArray()
            range -> JSONArray().put(min).put(max)
            numeric && type != "number" -> 0.0.coerceIn(min, max)
            else -> ""
        }
    }

    fun validate(raw: Any?): PluginControlError? {
        val value = raw.takeUnless { it === JSONObject.NULL }
        val empty = value == null || value is String && value.isBlank() || value is JSONArray && value.length() == 0
        if (empty) return if (required) PluginControlError.Required else null
        if (type == "textField" && value !is String || multi && value !is JSONArray) return PluginControlError.Invalid
        if (numeric) {
            val numbers = if (range) {
                if (value !is JSONArray || value.length() != 2) return PluginControlError.Invalid
                listOf(value.opt(0), value.opt(1))
            } else listOf(value)
            val parsed = numbers.map { pluginControlNumber(it) ?: return PluginControlError.Number }
            if (type == "rating" && parsed.any { it % 1.0 != 0.0 }) return PluginControlError.Invalid
            if (parsed.any { it < min || it > max }) return PluginControlError.Bounds
            if (range && parsed[0] > parsed[1]) return PluginControlError.Invalid
        }
        if (value is String) {
            if (pluginControlLength(value) !in minLength..maxLength) return PluginControlError.Length
            if (pattern != null && !pluginControlMatches(pattern, value)) return PluginControlError.Pattern
        }
        if (type in setOf("select", "segmented", "chips")) {
            val selected = if (multi && value is JSONArray) (0 until value.length()).map(value::opt) else listOf(value)
            if (selected.any { selectedValue -> options.none { it.value == selectedValue } }) return PluginControlError.Invalid
        }
        if (type == "toggle" && value !is Boolean) return PluginControlError.Invalid
        if (type == "date") {
            val date = pluginControlDate(value) ?: return PluginControlError.Date
            if (minDate != null && date < minDate || maxDate != null && date > maxDate) return PluginControlError.Date
        }
        if (type == "time" && pluginControlTime(value) == null) return PluginControlError.Time
        return null
    }

    fun submitted(raw: Any?): Any? = when {
        raw === JSONObject.NULL -> null
        numeric && raw is String -> if (raw.isBlank()) null else pluginControlNumber(raw)
        else -> raw
    }
}

/** The caller resolves template properties; bound data never becomes another template. */
internal fun parsePluginControl(node: JSONObject): PluginControlSpec? {
    val type = node.optString("type")
    if (type !in PluginControlTypes) return null
    val label = (node.opt("label") as? String)?.takeIf { it.isNotBlank() } ?: return null
    if (node.optBoolean("password") || node.optBoolean("obscureText") ||
        node.optString("inputType") == "password" || node.optString("keyboardType") == "password"
    ) return null
    val bind = node.opt("bind").takeUnless { it === JSONObject.NULL }
    if (bind != null && (bind !is String || !pluginWritablePath(bind))) return null
    fun bounded(key: String, fallback: Int, low: Int, high: Int): Int {
        val number = node.opt(key) as? Number ?: return fallback
        val value = number.toDouble()
        return if (value.isFinite()) value.coerceIn(low.toDouble(), high.toDouble()).toInt() else fallback
    }
    fun number(key: String, fallback: Double): Double {
        val raw = node.opt(key) as? Number ?: return fallback
        return raw.toDouble().takeIf { it.isFinite() && abs(it) <= 1e12 } ?: fallback
    }
    val numeric = type in setOf("number", "stepper", "slider", "rating")
    val min = if (type == "rating") 0.0 else number("min", if (type in setOf("number", "stepper")) -1e9 else 0.0)
    val max = number("max", when (type) { "number", "stepper" -> 1e9; "rating" -> 5.0; else -> 100.0 })
        .let { if (type == "rating") it.coerceIn(1.0, 10.0).toInt().toDouble() else it }
    val step = number("step", 1.0)
    if (numeric && (max <= min || step < 1e-9)) return null
    if (type == "slider") {
        val divisions = (max - min) / step
        if (!divisions.isFinite() || divisions !in 1.0..1000.0 || abs(divisions - divisions.roundToInt()) > 1e-7) return null
    }
    val options = mutableListOf<PluginControlChoice>()
    if (type in setOf("select", "segmented", "chips")) {
        val raw = node.optJSONArray("options") ?: return null
        val seen = mutableSetOf<String>()
        for (index in 0 until raw.length().coerceAtMost(24)) {
            val option = raw.opt(index)
            val title = if (option is String) option else (option as? JSONObject)?.opt("label") as? String
            val value = if (option is String) option else (option as? JSONObject)?.opt("value") as? String ?: title
            if (!title.isNullOrEmpty() && !value.isNullOrEmpty() && value.length <= 200 && seen.add(value)) {
                options += PluginControlChoice(pluginControlClip(title, 80), value)
            }
        }
        if (options.isEmpty()) return null
    }
    val pattern = node.opt("pattern").takeUnless { it === JSONObject.NULL }
    if (pattern != null && pattern !in setOf("email", "integer", "decimal", "alphanumeric", "slug")) return null
    val minDate = if (node.has("minDate")) pluginControlDate(node.opt("minDate")) ?: return null else null
    val maxDate = if (node.has("maxDate")) pluginControlDate(node.opt("maxDate")) ?: return null else null
    if (minDate != null && maxDate != null && minDate > maxDate) return null
    val maxLength = bounded("maxLength", 256, 1, 2000)
    return PluginControlSpec(
        type = type, label = pluginControlClip(label, 200), bind = bind as? String,
        readOnly = node.optBoolean("readOnly") || bind == null || node.optBoolean("disabled") || node.opt("enabled") == false,
        required = node.optBoolean("required"), min = min, max = max, step = step,
        minLength = bounded("minLength", 0, 0, maxLength), maxLength = maxLength,
        lines = if (node.optBoolean("multiline")) bounded("maxLines", 4, 1, 8) else 1,
        range = type == "slider" && node.optBoolean("range"), multi = type == "chips" && node.optBoolean("multi"),
        options = options, pattern = pattern as? String, minDate = minDate, maxDate = maxDate,
    )
}

internal fun pluginControlNumber(raw: Any?): Double? = when (raw) {
    is Number -> raw.toDouble()
    is String -> raw.trim().takeIf { it.matches(Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")) }?.toDoubleOrNull()
    else -> null
}?.takeIf { it.isFinite() }

internal fun pluginControlLength(value: String): Int = value.codePointCount(0, value.length)

internal fun pluginControlClip(value: String, maxLength: Int): String =
    if (pluginControlLength(value) <= maxLength) value else value.substring(0, value.offsetByCodePoints(0, maxLength))

internal fun pluginControlDate(raw: Any?): LocalDate? {
    if (raw !is String || !raw.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}"))) return null
    return runCatching { LocalDate.parse(raw) }.getOrNull()?.takeIf { it.year in 1900..2100 }
}

internal fun pluginControlTime(raw: Any?): LocalTime? {
    if (raw !is String || !raw.matches(Regex("[0-9]{2}:[0-9]{2}"))) return null
    return runCatching { LocalTime.parse(raw) }.getOrNull()
}

internal fun pluginControlMatches(pattern: String, text: String): Boolean {
    if (text.length > 4000) return false
    val expression = when (pattern) {
        "email" -> "[^\\s@]+@[^\\s@.]+(?:\\.[^\\s@.]+)+"
        "integer" -> "[+-]?[0-9]+"
        "decimal" -> "[+-]?(?:[0-9]+(?:\\.[0-9]+)?|\\.[0-9]+)"
        "alphanumeric" -> "[A-Za-z0-9]+"
        "slug" -> "[a-z0-9]+(?:-[a-z0-9]+)*"
        else -> return false
    }
    return text.matches(Regex(expression))
}

/** Preserve double precision and the declared step; never jump an unrepresentable increment. */
internal fun pluginControlStep(spec: PluginControlSpec, value: Double, up: Boolean): Double? {
    val next = (value + if (up) spec.step else -spec.step).coerceIn(spec.min, spec.max)
    return next.takeIf { it.isFinite() && if (up) it > value else it < value }
}

internal fun pluginControlDisplay(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is Double -> if (value.isFinite() && value % 1.0 == 0.0 && abs(value) < Long.MAX_VALUE) value.toLong().toString() else value.toString()
    else -> value.toString()
}

/** The full merged callback value, including static args, shares the 4 KiB budget. */
internal fun pluginControlPayloadFits(action: Any?, dynamic: JSONObject): Boolean {
    val args = (action as? JSONObject)?.optJSONObject("args")
    if (args != null && args.toString().toByteArray(Charsets.UTF_8).size > 1024) return false
    val payload = JSONObject()
    args?.keys()?.forEach { key -> payload.put(key, args.opt(key)) }
    dynamic.keys().forEach { key -> payload.put(key, dynamic.opt(key)) }
    return payload.toString().toByteArray(Charsets.UTF_8).size <= 4096
}
