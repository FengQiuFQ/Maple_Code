package io.github.mangi.eta.ui.components.plugin

import org.json.JSONObject

internal const val PluginPickerChunkBytes = 24 * 1024
internal const val PluginPickerFileBytes = 8L * 1024 * 1024
internal const val PluginPickerTotalBytes = 16L * 1024 * 1024
internal val PluginPickerToken = Regex("[A-Za-z0-9_-]{32}")

internal data class PluginPickerChoice(val label: String, val value: String)

internal data class PluginPickerField(
    val name: String,
    val type: String,
    val label: String,
    val required: Boolean,
    val placeholder: String,
    val maxLength: Int,
    val min: Double?,
    val max: Double?,
    val choices: List<PluginPickerChoice>,
    val initial: Any?,
)

internal enum class PluginPickerInputReason { Required, Length, Number, Bounds, Option }

internal class PluginPickerInputError(val label: String, val reason: PluginPickerInputReason) :
    IllegalArgumentException(reason.name)

internal data class PluginPickerPrompt(
    val token: String,
    val title: String,
    val description: String,
    val submitLabel: String,
    val fields: List<PluginPickerField>,
)

internal fun parsePluginPickerPrompt(effect: JSONObject): PluginPickerPrompt? {
    val token = effect.optString("promptId")
    if (!PluginPickerToken.matches(token) || effect.toString().toByteArray(Charsets.UTF_8).size > 8192) return null
    val title = effect.opt("title") as? String ?: return null
    if (title.isBlank() || title.codePointCount(0, title.length) > 24) return null
    val rawFields = effect.optJSONArray("fields") ?: return null
    if (rawFields.length() !in 1..3) return null
    val seen = mutableSetOf<String>()
    val fields = (0 until rawFields.length()).map { index ->
        val field = rawFields.optJSONObject(index) ?: return null
        val name = field.optString("name")
        val type = field.optString("type")
        val label = field.optString("label")
        if (!Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,31}").matches(name) ||
            name in setOf("__proto__", "prototype", "constructor") || !seen.add(name) ||
            type !in setOf("text", "number", "toggle", "select") || label.isBlank()
        ) return null
        val choices = mutableListOf<PluginPickerChoice>()
        if (type == "select") {
            val options = field.optJSONArray("options") ?: return null
            if (options.length() !in 1..12) return null
            val values = mutableSetOf<String>()
            for (optionIndex in 0 until options.length()) {
                val option = options.optJSONObject(optionIndex) ?: return null
                val value = option.opt("value") as? String ?: return null
                val optionLabel = option.opt("label") as? String ?: return null
                if (value.isEmpty() || value.length > 64 || optionLabel.isBlank() || !values.add(value)) return null
                choices += PluginPickerChoice(optionLabel, value)
            }
        }
        fun bound(key: String): Double? {
            if (!field.has(key)) return null
            return (field.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }
        }
        val min = bound("min")
        val max = bound("max")
        if (field.has("min") && min == null || field.has("max") && max == null || min != null && max != null && min > max) return null
        val maxLength = field.optInt("maxLength", 500)
        if (maxLength !in 1..500) return null
        val initial = field.opt("default").takeUnless { it == JSONObject.NULL }
        val parsed = PluginPickerField(name, type, label, field.optBoolean("required"),
            field.optString("placeholder"), maxLength, min, max, choices, initial)
        if (initial != null) {
            val validType = when (type) {
                "text" -> initial is String
                "number" -> initial is Number && initial.toDouble().isFinite()
                "toggle" -> initial is Boolean
                else -> initial is String && choices.any { it.value == initial }
            }
            if (!validType) return null
        }
        parsed
    }
    return PluginPickerPrompt(token, title, effect.optString("description"), effect.optString("submitLabel"), fields)
}

internal fun pluginPickerPromptValues(fields: List<PluginPickerField>, input: Map<String, Any?>): JSONObject =
    JSONObject().apply {
        fields.forEach { field ->
            val value = input[field.name].takeUnless { it == JSONObject.NULL }
            fun invalid(reason: PluginPickerInputReason): Nothing = throw PluginPickerInputError(field.label, reason)
            val cleaned = if (field.type == "text" && value is String) {
                value.replace("\r\n", "\n").replace('\r', '\n').replace(Regex("[\\u0000-\\u0008\\u000b-\\u001f\\u007f]"), "")
            } else value
            if (cleaned == null || cleaned is String && cleaned.isBlank()) {
                if (field.required) invalid(PluginPickerInputReason.Required)
                return@forEach
            }
            when (field.type) {
                "text" -> {
                    val text = cleaned as? String ?: invalid(PluginPickerInputReason.Length)
                    if (text.codePointCount(0, text.length) > field.maxLength) invalid(PluginPickerInputReason.Length)
                    put(field.name, text)
                }
                "number" -> {
                    val number = when (cleaned) {
                        is Number -> cleaned.toDouble()
                        is String -> cleaned.trim().toDoubleOrNull()
                        else -> null
                    }?.takeIf { it.isFinite() } ?: invalid(PluginPickerInputReason.Number)
                    if (field.min != null && number < field.min || field.max != null && number > field.max) invalid(PluginPickerInputReason.Bounds)
                    put(field.name, number)
                }
                "toggle" -> put(field.name, cleaned as? Boolean ?: invalid(PluginPickerInputReason.Option))
                "select" -> {
                    if (cleaned !is String || field.choices.none { it.value == cleaned }) invalid(PluginPickerInputReason.Option)
                    put(field.name, cleaned)
                }
            }
        }
    }

internal fun pluginPickerFileName(raw: String): String {
    val name = raw.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[\\u0000-\\u001f\\u007f]"), "").trim()
    return if (name.codePointCount(0, name.length) <= 128) name else name.substring(0, name.offsetByCodePoints(0, 128))
}
