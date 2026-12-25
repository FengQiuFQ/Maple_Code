package io.github.mangi.eta.agent.plugin

import org.json.JSONArray
import org.json.JSONObject

/** 工具卡是本次真实返回值的快照；与模型文本分开保存，回放不再调用插件。 */
internal object PluginToolPresentation {
    const val MAX_BYTES = 64 * 1024
    private const val MAX_TEXT_CHARS = 16_000

    fun create(
        entry: PluginEntry,
        toolName: String,
        callId: String,
        text: String,
        isError: Boolean,
        meta: JSONObject?,
    ): String? {
        if (meta == null) return null
        val raw = JSONObject().put("kind", "plugin_tool").put("v", 1)
            .put("plugin", JSONObject().put("name", entry.name).put("title", entry.title)
                .put("version", entry.version).put("generation", entry.generation)
                .put("installedFrom", entry.installedFrom?.takeIf { it.isEmpty() && toolName == "suggest_actions" }))
            .put("tool", toolName).put("callId", callId).put("text", text.take(MAX_TEXT_CHARS))
            .put("textTruncated", text.length > MAX_TEXT_CHARS).put("isError", isError)
            .put("meta", meta).toString()
        return raw.takeIf { decode(it) != null }
    }

    fun decode(raw: String?): JSONObject? {
        if (raw.isNullOrBlank() || raw.length > MAX_BYTES || raw.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.opt("kind") != "plugin_tool" || json.opt("v") != 1) return null
        val owner = json.optJSONObject("plugin") ?: return null
        if ((owner.opt("name") as? String).isNullOrBlank() || owner.opt("title") !is String || owner.opt("version") !is String) return null
        val generation = owner.opt("generation") as? Number ?: return null
        if (generation.toLong() < 0 || generation.toDouble() != generation.toLong().toDouble()) return null
        if ((json.opt("tool") as? String).isNullOrBlank() || (json.opt("callId") as? String).isNullOrBlank()) return null
        if (json.opt("text") !is String || json.opt("isError") !is Boolean || json.opt("textTruncated") !is Boolean) return null
        if (json.optJSONObject("meta")?.optJSONObject("dsh-go/view") == null && suggestionActions(json) == null) return null
        return json
    }

    /** Only this verified package's saved successful output has a native suggestion projection. */
    fun suggestionActions(snapshot: JSONObject): JSONArray? {
        val owner = snapshot.optJSONObject("plugin") ?: return null
        if (owner.opt("name") != "dsh-suggestion-chips" || owner.opt("version") != "0.3.4" ||
            owner.opt("installedFrom") != "" || snapshot.opt("tool") != "suggest_actions" || snapshot.opt("isError") != false) return null
        val meta = snapshot.optJSONObject("meta") ?: return null
        if (meta.opt("rev") != "0.3.4" || meta.opt("displayMode") !in setOf("both", "chips")) return null
        val actions = meta.optJSONArray("actions") ?: return null
        if (actions.length() !in 1..6) return null
        for (index in 0 until actions.length()) {
            val action = actions.optJSONObject(index) ?: return null
            if ((action.opt("label") as? String).isNullOrBlank() ||
                action.has("prompt") && action.opt("prompt") !is String) return null
        }
        return actions
    }

    fun matchesToolName(snapshot: JSONObject, globalName: String): Boolean =
        globalName == PluginToolRunSnapshot.modelToolName(snapshot.getJSONObject("plugin").getString("name"), snapshot.getString("tool"))
}
