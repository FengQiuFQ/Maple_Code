package io.github.mangi.eta.agent.plugin

import org.json.JSONArray
import org.json.JSONObject

internal fun PluginEntry.hasTextRedaction(): Boolean =
    name == "dsh-privacy" && version == "1.0.0" && installedFrom == "" && enabled && generation > 0 &&
        error == null && commands.any { it.optString("name") == "privacy-proxy-status" }

/** Project the release's literal redaction rules locally. Do not send chat or tool text to Node. */
internal class PluginTextRedaction(config: JSONObject) {
    private val users = config.optBoolean("redactUserMessages", true)
    private val caseSensitive = config.optBoolean("redactCaseSensitive", true)
    private val labels = linkedMapOf<String, String>()
    private val pattern: Regex?

    init {
        val minimum = config.optInt("redactMinLength", 4).coerceAtLeast(1)
        val labelled = Regex("""([A-Za-z0-9_.-]{1,32})=(.+)""")
        val rules = config.optJSONArray("redactStrings").strings() + config.optString("redactList")
        for (rule in rules.flatMap { it.lines() }) {
            val trimmed = rule.trim()
            val parts = labelled.matchEntire(trimmed)?.groupValues
            val value = parts?.get(2) ?: trimmed
            if (value.length < minimum) continue
            labels.putIfAbsent(key(value), if (parts == null) "[redacted]" else "[redacted:${parts[1]}]")
        }
        pattern = if (labels.isEmpty()) null else Regex(
            labels.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) },
            if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE),
        )
    }

    private fun key(value: String) = if (caseSensitive) value else value.lowercase()
    private fun scrub(text: String) = pattern!!.replace(text) { labels[key(it.value)] ?: "[redacted]" }
    private fun JSONObject.with(key: String, value: Any) = JSONObject().also { copy ->
        keys().forEach { copy.put(it, get(it)) }
        copy.put(key, value)
    }

    fun project(messages: JSONArray): JSONArray {
        if (pattern == null) return messages
        val out = JSONArray()
        for (index in 0 until messages.length()) {
            val row = messages.optJSONObject(index)
            val role = row?.optString("role")
            if (row == null || role != "tool" && !(users && role == "user")) {
                out.put(messages.get(index))
                continue
            }
            when (val body = row.opt("content")) {
                is String -> out.put(row.with("content", scrub(body)))
                is JSONArray -> {
                    val blocks = JSONArray()
                    for (i in 0 until body.length()) {
                        val block = body.optJSONObject(i)
                        val text = block?.opt("text") as? String
                        blocks.put(if (block != null && text != null && block.optString("type") in setOf("text", "reasoning"))
                            block.with("text", scrub(text)) else body.get(i))
                    }
                    out.put(row.with("content", blocks))
                }
                else -> out.put(row)
            }
        }
        return out
    }
}
