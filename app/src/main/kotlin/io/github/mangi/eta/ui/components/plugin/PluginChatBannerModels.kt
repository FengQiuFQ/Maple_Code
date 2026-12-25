package io.github.mangi.eta.ui.components.plugin

import org.json.JSONObject

internal data class PluginChatBannerAction(val id: String, val label: String)
internal data class PluginChatBanner(
    val text: String,
    val note: String,
    val icon: String,
    val tone: String,
    val actions: List<PluginChatBannerAction>,
)

/** A null or empty live banner is hidden; its two lines are separate from compact strips. */
internal fun pluginChatBanner(item: JSONObject, data: JSONObject?): PluginChatBanner? {
    val text = (data?.opt("text") as? String)?.trim().orEmpty()
    if (text.isEmpty()) return null
    val actions = data?.optJSONArray("actions")
    return PluginChatBanner(
        text = text,
        note = (data?.opt("note") as? String)?.trim().orEmpty(),
        icon = data?.opt("icon") as? String ?: item.optString("icon"),
        tone = data?.opt("tone") as? String ?: "",
        actions = (0 until (actions?.length() ?: 0)).mapNotNull { index ->
            val action = actions?.optJSONObject(index) ?: return@mapNotNull null
            val id = action.opt("id") as? String ?: return@mapNotNull null
            val label = (action.opt("label") as? String)?.trim().orEmpty()
            if (!id.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,39}")) || label.isEmpty()) null
            else PluginChatBannerAction(id, label)
        }.distinctBy { it.id }.take(4),
    )
}
