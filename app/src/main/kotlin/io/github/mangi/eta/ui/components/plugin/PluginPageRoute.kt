package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.navigation.SettingsCategory
import org.json.JSONObject

/** Only open known app pages, preserving validated input for the existing native screens. */
internal fun pluginPageRoute(page: String, params: JSONObject): AppRoute? = when (page) {
    "plugins", "features" -> AppRoute.Plugins
    "tools" -> AppRoute.Tools
    "skills" -> AppRoute.Skills
    "help" -> AppRoute.About
    "models", "providers" -> AppRoute.ModelProviders
    "mcp" -> AppRoute.McpServers
    "memory" -> AppRoute.Memory
    "subagents" -> AppRoute.Subagents
    "tasks" -> AppRoute.ScheduledTasks
    "terminal" -> {
        val cwd = params.opt("cwd")
        val input = params.opt("initialInput")
        if (!pluginOpenParams(params, setOf("cwd", "initialInput")) ||
            (params.has("cwd") && !pluginOpenText(cwd, 512)) ||
            (params.has("initialInput") && !pluginOpenText(input, 500, terminal = true))) {
            null
        } else {
            AppRoute.Terminal(cwd = cwd as? String, initialInput = input as? String)
        }
    }
    "files", "artifacts" -> {
        val path = params.opt("path")
        if (!pluginOpenParams(params, setOf("sessionId", "path")) ||
            (params.has("sessionId") && !pluginOpenText(params.opt("sessionId"), 256)) ||
            (params.has("path") && !pluginOpenRelativePath(path))) {
            null
        } else {
            AppRoute.Workspace(openPath = path as? String)
        }
    }
    "settings" -> when (params.optString("section")) {
        "ai" -> AppRoute.ModelProviders
        "abilities" -> AppRoute.SettingsCategoryPage(SettingsCategory.Extensions)
        "appearance" -> AppRoute.AppearanceSettings
        "hosts" -> AppRoute.LinuxEnvironment
        "help" -> AppRoute.About
        "plugins" -> AppRoute.Plugins
        "general", "" -> AppRoute.Settings
        else -> null
    }
    "session-detail" -> when (params.optString("tab")) {
        "plugins" -> AppRoute.Plugins
        "subagents" -> AppRoute.Subagents
        "files" -> AppRoute.Workspace()
        else -> null
    }
    else -> null
}

private fun pluginOpenParams(params: JSONObject, allowed: Set<String>): Boolean =
    params.toString().toByteArray(Charsets.UTF_8).size <= 2_048 &&
        params.keys().asSequence().all { it in allowed }

private fun pluginOpenText(value: Any?, max: Int, terminal: Boolean = false): Boolean =
    value is String && value.isNotEmpty() &&
        (if (terminal) value.codePointCount(0, value.length) else value.length) <= max && value.none {
        it.code < 0x20 || it.code == 0x7f ||
            (terminal && (it.code in 0x80..0x9f || it == '\u2028' || it == '\u2029'))
    }

private fun pluginOpenRelativePath(value: Any?): Boolean =
    pluginOpenText(value, 512) && (value as String).let { path ->
        !path.startsWith('/') && !path.contains('\\') &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
