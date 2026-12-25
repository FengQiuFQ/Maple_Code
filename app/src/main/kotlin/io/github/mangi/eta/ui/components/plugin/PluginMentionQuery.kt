package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import org.json.JSONObject
import java.util.Locale

private val MentionPrefix = Regex("[a-z][a-z0-9_-]{0,15}")
private val ReservedMentionPrefixes = setOf("file", "files", "session", "sessions", "agent", "subagent")

internal data class PluginMentionQuery(
    val start: Int,
    val end: Int,
    val token: String,
    val query: String,
    val prefix: String?,
)

internal data class PluginMentionSource(val entry: PluginEntry, val id: String, val prefix: String, val label: String)

internal data class PluginMentionItem(
    val source: PluginMentionSource,
    val label: String,
    val insertText: String,
    val detail: String,
    val wireBytes: Int,
)

internal class PluginMentionResponseException : Exception()

internal fun pluginMentionSources(installed: List<PluginEntry>): List<PluginMentionSource> =
    installed.sortedBy { it.name }.filter { it.generation > 0L }.flatMap { entry ->
        entry.contributions("composer.mentions").take(2).mapNotNull { item ->
            val prefix = item.optString("prefix")
            if (!MentionPrefix.matches(prefix) || prefix in ReservedMentionPrefixes) null
            else PluginMentionSource(entry, item.optString("id"), prefix, pluginLabel(item))
        }
    }

/** Only the active @ word is eligible; quoted paths and built-in prefixes stay with the host. */
internal fun pluginMentionQuery(
    text: CharSequence,
    selectionStart: Int,
    selectionEnd: Int,
    prefixes: Set<String>,
): PluginMentionQuery? {
    if (prefixes.isEmpty() || selectionStart != selectionEnd || selectionEnd !in 1..text.length) return null
    var start = selectionEnd - 1
    while (start >= 0 && !text[start].isWhitespace()) start--
    start++
    if (start >= selectionEnd || text[start] != '@') return null
    val token = text.subSequence(start, selectionEnd).toString()
    val raw = token.substring(1)
    if (raw.startsWith('"')) return null
    val colon = raw.indexOf(':')
    val candidate = raw.take(colon.takeIf { it > 0 } ?: 0)
    if (candidate.lowercase(Locale.ROOT) in ReservedMentionPrefixes) return null
    val prefix = candidate.takeIf { it in prefixes }
    if (prefix == null && '/' in raw) return null
    val query = if (prefix == null) raw else raw.substring(colon + 1)
    if (query.codePointCount(0, query.length) > 128) return null
    return PluginMentionQuery(start, selectionEnd, token, query, prefix)
}

internal fun pluginMentionParams(query: PluginMentionQuery, sessionId: String, locale: String): JSONObject {
    require(sessionId.isNotBlank())
    return JSONObject().put("v", 1).put("query", query.query)
        .put("scope", JSONObject().put("sessionId", sessionId)).put("locale", locale)
        .apply { query.prefix?.let { put("prefix", it) } }
}

/** Result identity comes from the queried source, never from an arbitrary package in its reply. */
internal fun pluginMentionItems(response: JSONObject, sources: List<PluginMentionSource>): List<PluginMentionItem> {
    if (response.optInt("v") != 1 || response.toString().toByteArray(Charsets.UTF_8).size > 16 * 1024 ||
        response.optJSONArray("items") == null
    ) throw PluginMentionResponseException()
    val allowed = sources.associateBy { Triple(it.entry.name, it.id, it.prefix) }
    val counts = mutableMapOf<Triple<String, String, String>, Int>()
    val items = response.getJSONArray("items")
    return buildList {
        for (index in 0 until minOf(items.length(), sources.size * 10)) {
            val item = items.optJSONObject(index) ?: continue
            val key = Triple(item.optString("pkg"), item.optString("id"), item.optString("prefix"))
            val source = allowed[key] ?: continue
            val label = item.opt("label") as? String ?: continue
            val insertion = item.opt("insertText") as? String ?: continue
            if (label.isBlank() || insertion.isEmpty() || insertion.codePointCount(0, insertion.length) > 256 ||
                (counts[key] ?: 0) >= 10
            ) continue
            counts[key] = (counts[key] ?: 0) + 1
            add(PluginMentionItem(source, label, insertion, item.optString("detail"), item.toString().toByteArray(Charsets.UTF_8).size))
        }
    }
}

/** Each process has its own response; keep the original aggregate mention budget in the client. */
internal fun pluginMentionBudget(items: List<PluginMentionItem>): List<PluginMentionItem> = buildList {
    var bytes = "{\"v\":1,\"items\":[]}".toByteArray(Charsets.UTF_8).size
    for (item in items) {
        val cost = item.wireBytes + if (isEmpty()) 0 else 1
        if (bytes + cost > 16 * 1024) break
        bytes += cost
        add(item)
    }
}

/** Return the exact insertion and final caret only while the original query is still selected. */
internal fun pluginMentionInsertion(
    text: CharSequence,
    selectionStart: Int,
    selectionEnd: Int,
    query: PluginMentionQuery,
    insertText: String,
): Pair<String, Int>? {
    if (selectionStart != query.end || selectionEnd != query.end || query.start < 0 || query.end > text.length ||
        text.subSequence(query.start, query.end).toString() != query.token || insertText.isEmpty()
    ) return null
    val hasSpace = query.end < text.length && text[query.end].isWhitespace()
    val insertion = insertText + if (hasSpace) "" else " "
    return insertion to (query.start + insertion.length + if (hasSpace) 1 else 0)
}
