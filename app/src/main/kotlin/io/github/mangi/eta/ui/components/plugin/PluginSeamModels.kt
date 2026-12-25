package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import java.util.Locale
import org.json.JSONObject

internal fun pluginFileActionTargets(
    installed: List<PluginEntry>,
    sessionId: String,
    path: String,
    isDirectory: Boolean = false,
    artifactId: String = "",
    messageId: String = "",
    turnId: String = "",
    diffPreview: String? = null,
): List<PluginTarget> {
    if (path.isBlank()) return emptyList()
    val call = AgentRunMessageProjector.toolActivityRunAndCall(messageId)
    val scope = JSONObject().put("path", path).apply {
        if (!isDirectory && artifactId.isNotBlank()) put("artifactId", artifactId)
        call?.second?.let { put("callId", it) }
    }
    return buildList {
        addAll(pluginTargets(installed, "files.actions", sessionId))
        if (!isDirectory && artifactId.isNotBlank()) addAll(pluginTargets(installed, "artifacts.actions", sessionId))
        if (!isDirectory && !diffPreview.isNullOrBlank()) addAll(pluginTargets(installed, "diff.actions", sessionId))
    }.filter { it.matchesPath(path, isDirectory) }.map { target ->
        target.copy(
            messageId = messageId,
            turnId = turnId.ifBlank { call?.first.orEmpty() },
            extra = JSONObject().put("scope", scope).apply {
                if (target.surface == "diff.actions") {
                    put("context", JSONObject().put("diff", diffPreview))
                }
            },
        )
    }
}

internal fun pluginSessionActionTargets(installed: List<PluginEntry>, sessionId: String): List<PluginTarget> =
    if (sessionId.isBlank()) emptyList() else pluginTargets(installed, "session.actions", sessionId)

internal fun pluginDrawerActionTargets(installed: List<PluginEntry>): List<PluginTarget> =
    pluginTargets(installed, "quickPanel.entries").take(8) + pluginTargets(installed, "drawer.shortcuts").take(3)

private fun PluginTarget.matchesPath(path: String, isDirectory: Boolean): Boolean {
    val extensions = item.optJSONArray("extensions") ?: return true
    if (extensions.length() == 0) return true
    if (isDirectory) return false
    val name = path.substringAfterLast('/').lowercase(Locale.ROOT)
    return (0 until extensions.length()).any { index ->
        val extension = extensions.optString(index).trim().lowercase(Locale.ROOT).removePrefix(".")
        extension.isNotEmpty() && name.endsWith(".$extension")
    }
}
