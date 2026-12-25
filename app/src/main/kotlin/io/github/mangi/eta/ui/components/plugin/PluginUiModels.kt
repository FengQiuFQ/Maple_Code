package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.mangi.eta.agent.plugin.PluginEntry
import java.util.Locale
import org.json.JSONObject

internal data class PluginTarget(
    val entry: PluginEntry,
    val surface: String,
    val item: JSONObject,
    val sessionId: String = "",
    val messageId: String = "",
    val message: String = "",
    val draft: String = "",
    val turnId: String = "",
    val extra: JSONObject = JSONObject(),
)

internal fun pluginTargetIcon(target: PluginTarget, icon: String = target.item.optString("icon")): ImageVector? =
    pluginNativeIcon(icon) ?: pluginNativeIcon(target.entry.native.optString("icon")) ?: pluginNativeIcon(target.entry.icon)

internal val LocalPluginSession = staticCompositionLocalOf { "" }
internal val LocalPluginOpen = staticCompositionLocalOf<(PluginTarget) -> Unit> { {} }

internal fun pluginTargets(
    installed: List<PluginEntry>,
    surface: String,
    sessionId: String = "",
): List<PluginTarget> = installed.flatMap { entry ->
    entry.contributions(surface).map { item -> PluginTarget(entry, surface, item, sessionId) }
}

/** Session-only panels must never be opened with an empty scope from a settings page. */
internal fun pluginPanels(entries: List<PluginEntry>, placement: String, sessionId: String = ""): List<PluginTarget> {
    val scoped = placement == "session.tab" || placement == "chat.panel"
    if (scoped && sessionId.isBlank()) return emptyList()
    return pluginTargets(entries, "panels", if (scoped) sessionId else "").filter { target ->
        val placements = target.item.optJSONArray("placement")
        if (placements == null || placements.length() == 0) placement == "session.tab"
        else (0 until placements.length()).any { placements.optString(it) == placement }
    }.sortedBy { it.entry.name }
}

internal fun pluginLabel(item: JSONObject): String {
    for (key in listOf("label", "title", "name", "id")) {
        when (val value = item.opt(key)) {
            is String -> if (value.isNotBlank()) return value
            is JSONObject -> {
                val locale = Locale.getDefault()
                val script = if (locale.script == "Hant" || locale.country in listOf("TW", "MO", "HK")) "zh-Hant" else "zh-Hans"
                val languages = listOfNotNull(locale.toLanguageTag(), script.takeIf { locale.language == "zh" }, locale.language, "en", "default", "zh")
                (languages.asSequence() + value.keys().asSequence()).mapNotNull { value.opt(it) as? String }
                    .firstOrNull { it.isNotBlank() }?.let { return it }
            }
        }
    }
    return ""
}
