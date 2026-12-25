package io.github.mangi.eta.ui.model

import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginToolPresentation
import io.github.mangi.eta.agent.plugin.isPluginToolName
import org.json.JSONObject

internal data class PluginToolCardUi(
    val entry: PluginEntry,
    val view: JSONObject,
    val data: JSONObject,
    val text: String,
    val textTruncated: Boolean,
    val suggestions: List<PluginToolSuggestionUi> = emptyList(),
)

internal data class PluginToolSuggestionUi(val label: String, val prompt: String?) {
    val composerText: String get() = prompt?.takeIf(String::isNotEmpty) ?: label
}

/** 身份只取宿主保存的工具快照，不根据视图里的 pkg 或当前已安装插件推断。 */
internal fun pluginToolPresentation(
    raw: String?,
    toolName: String,
    callId: String? = null,
): JSONObject? {
    if (!isPluginToolName(toolName) || raw.isNullOrBlank() || raw == "[]") return null
    return PluginToolPresentation.decode(raw)?.takeIf { snapshot ->
        PluginToolPresentation.matchesToolName(snapshot, toolName) &&
            (callId == null || snapshot.optString("callId") == callId)
    }
}

internal fun ToolActivityMessageUi.pluginToolCard(): PluginToolCardUi? {
    val snapshot = pluginToolPresentation(presentationJson, toolName) ?: return null
    val plugin = snapshot.getJSONObject("plugin")
    val meta = snapshot.getJSONObject("meta")
    val suggestions = PluginToolPresentation.suggestionActions(snapshot)
    if (suggestions != null && status != ToolActivityStatusUi.Success) return null
    val view = meta.optJSONObject("dsh-go/view") ?: JSONObject()
    // 这是历史身份，不绑定 PluginStore 的当前实例；卸载、重装和切换插件都不改变卡片归属。
    val entry = PluginEntry(
        name = plugin.getString("name"),
        version = plugin.getString("version"),
        title = plugin.getString("title").ifBlank { plugin.getString("name") },
        generation = plugin.getLong("generation"),
        installedFrom = plugin.opt("installedFrom") as? String,
    )
    return PluginToolCardUi(
        entry = entry,
        view = view,
        data = view.optJSONObject("data") ?: meta.optJSONObject("data") ?: JSONObject(),
        text = snapshot.getString("text"),
        textTruncated = snapshot.getBoolean("textTruncated"),
        suggestions = suggestions?.let { actions ->
            (0 until actions.length()).map { index ->
                val action = actions.getJSONObject(index)
                PluginToolSuggestionUi(action.getString("label"), action.opt("prompt") as? String)
            }
        }.orEmpty(),
    )
}
