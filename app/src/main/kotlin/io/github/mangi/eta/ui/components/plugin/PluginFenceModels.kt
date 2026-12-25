package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONObject

internal const val PluginFenceContentBytes = 16_384
internal const val PluginFenceAutoExpanded = 4
private val pluginFenceLanguagePattern = Regex("[a-z][a-z0-9.+-]{0,23}")
private val pluginFenceReservedLanguages = setOf(
    "dsh-ui", "dsh-ui-v2", "mermaid", "math", "latex", "tex", "katex", "diff", "patch",
    "json", "yaml", "yml", "toml", "xml", "html", "css", "js", "javascript", "ts", "typescript", "jsx", "tsx",
    "dart", "python", "py", "bash", "sh", "zsh", "shell", "powershell", "pwsh", "sql",
    "rust", "rs", "go", "java", "kotlin", "kt", "swift", "c", "cpp", "cxx", "csharp", "cs", "ruby", "rb", "php",
    "markdown", "md", "text", "txt", "plaintext",
)

internal fun pluginFenceLanguage(language: String?): String? = language?.trim()?.lowercase(Locale.ROOT)
    ?.takeIf { pluginFenceLanguagePattern.matches(it) && it !in pluginFenceReservedLanguages }

internal fun pluginFenceTarget(installed: List<PluginEntry>, language: String, sessionId: String): PluginTarget? {
    if (pluginFenceLanguage(language) != language) return null
    return pluginTargets(installed, "message.fences", sessionId).firstOrNull { target ->
        val languages = target.item.optJSONArray("languages")
        target.entry.generation > 0 && languages != null &&
            (0 until languages.length()).any { languages.opt(it) == language }
    }
}

internal data class PluginFenceKey(
    val name: String,
    val version: String,
    val generation: Long,
    val id: String,
    val language: String,
    val locale: String,
    val sessionId: String,
    val messageId: String,
    val contentHash: String,
    val offset: Int,
)

internal fun pluginFenceKey(target: PluginTarget, language: String, locale: String, source: String, offset: Int = 0) = PluginFenceKey(
    target.entry.name, target.entry.version, target.entry.generation, target.item.optString("id"),
    language, locale, target.sessionId, target.messageId,
    MessageDigest.getInstance("SHA-256").digest(source.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) },
    offset,
)

internal class PluginFenceBudget {
    private val ordinals = mutableMapOf<Int, Int>()
    fun claim(offset: Int): Int = ordinals.getOrPut(offset) { ordinals.size }
}

internal fun pluginFenceUpdateMatches(target: PluginTarget, update: PluginPanelUpdate): Boolean =
    update.target.surface == "message.fences" && update.target.entry.name == target.entry.name &&
        update.target.entry.version == target.entry.version && update.target.entry.generation == target.entry.generation &&
        update.id == target.item.optString("id") && update.target.sessionId == target.sessionId &&
        update.target.messageId == target.messageId &&
        update.target.extra.optString("fenceKey") == target.extra.optString("fenceKey")

internal fun pluginFenceSnapshot(response: JSONObject): PluginPanelSnapshot? {
    if (!pluginJsonWithin(response, 53_248)) return null
    val view = response.optJSONObject("view") ?: return null
    if (response.has("data") && !response.isNull("data") && response.optJSONObject("data") == null) return null
    val data = response.optJSONObject("data") ?: JSONObject()
    if (!pluginJsonWithin(data, 32_768) || pluginViewDocument(view, data, PluginViewProfile.Fence).root == null) return null
    return PluginPanelSnapshot(view, data, null, false)
}
