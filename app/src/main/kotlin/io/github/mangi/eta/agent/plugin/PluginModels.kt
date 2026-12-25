package io.github.mangi.eta.agent.plugin

import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** Only a successfully started host has a nonzero generation. Configuration here is the public projection. */
internal data class PluginEntry(
    val name: String,
    val version: String,
    val title: String,
    val description: String = "",
    val enabled: Boolean = false,
    val generation: Long = 0L,
    val native: JSONObject = JSONObject(),
    val tools: List<JSONObject> = emptyList(),
    val error: String? = null,
    val issues: List<String> = emptyList(),
    val web: Boolean = false,
    val icon: String = "",
    val config: JSONObject = JSONObject(),
    val schema: JSONObject = JSONObject(),
    val commands: List<JSONObject> = emptyList(),
    val features: Set<String> = emptySet(),
    val registeredHooks: Set<String> = emptySet(),
    val registeredBeforeSend: Boolean = false,
    val registeredSessionEvents: Boolean = false,
    val registeredLlmStream: Boolean = false,
    val registeredPrompts: Int = 0,
    val registeredSkills: Int = 0,
    val needsConfig: Boolean = false,
    val disabledSurfaces: Set<String> = emptySet(),
    val packageIcon: File? = null,
    val installedFrom: String? = null,
    val projectPath: String? = null,
    val registeredToolGuards: Int = 0,
    val fileGuardEnabled: Boolean = false,
    val modelTextEnabled: Boolean = false,
    val sessionDirectoryEnabled: Boolean = false,
    val transcriptImportEnabled: Boolean = false,
    val pluginCatalogEnabled: Boolean = false,
    val modelRoutes: List<JSONObject> = emptyList(),
) {
    // Only verified official archives have these native workspace contracts.
    val supportsHistoryImport: Boolean
        get() = installedFrom == "" && name == "dsh-local-history" && version == "0.1.5"

    val supportsProject: Boolean
        get() = supportsTranscriptPreview ||
            name == "dsh-ddj-go" && installedFrom == "" && version == "0.2.4"

    val supportsTranscriptPreview: Boolean
        get() = installedFrom == "" &&
            (name == "dsh-transcript-import" && version == "0.1.0" ||
                name == "dshgo-transcript-import" && version == "0.1.11")

    val supportsDraftRewrite: Boolean
        get() = name == "dsh-prompt-rewriter" && installedFrom == "" && version == "1.14.0"

    val supportsModelText: Boolean
        get() = supportsDraftRewrite ||
            name == "dshgo-batch-requirements" && installedFrom == "" && version == "1.0.1"

    val supportsSessionDirectory: Boolean
        get() = name == "dshgo-session-admin" && installedFrom == "" && version == "0.2.1"

    val supportsPluginCatalog: Boolean
        get() = name == "dsh-go-plugin-alias" && installedFrom == "" && version == "1.0.2"

    private val hasPluginCatalogEntries: Boolean
        get() = commands.singleOrNull()?.optString("name") == "alias" &&
            registeredContributions("panels").singleOrNull()?.optString("id") == "aliases"

    private val hasSessionDirectoryTool: Boolean
        get() {
            val tool = tools.singleOrNull() ?: return false
            val function = tool.optJSONObject("function") ?: return false
            return tool.optString("type") == "function" && function.optString("name") == "session_list" &&
                function.optJSONObject("parameters") != null
        }

    private val hasTranscriptImportTool: Boolean
        get() {
            val tool = tools.singleOrNull { it.optJSONObject("function")?.optString("name") == "transcript_import" }
                ?: return false
            return tool.optString("type") == "function" &&
                tool.optJSONObject("function")?.optJSONObject("parameters") != null
        }

    val webOnlyIssues: Boolean
        get() = web && registeredSurfaces().isNotEmpty() && issues.isNotEmpty() && issues.all {
            it == "Unsupported injected services: webServer" || it == "Web client contributions require the original web host"
        }

    fun contributions(surface: String): List<JSONObject> {
        if (!enabled || error != null || !isSurfaceEnabled(surface)) return emptyList()
        return registeredContributions(surface)
    }

    fun isSurfaceEnabled(surface: String): Boolean = when (surface) {
        "fileGuard" -> fileGuardEnabled
        "modelText" -> modelTextEnabled
        "sessionDirectory" -> sessionDirectoryEnabled
        "pluginCatalog" -> pluginCatalogEnabled
        "transcriptImport" -> transcriptImportEnabled
        else -> surface !in disabledSurfaces
    }

    fun matchesFileGuard(expected: PluginEntry): Boolean =
        enabled && error == null && generation > 0 && generation == expected.generation &&
            name == expected.name && version == expected.version && installedFrom == expected.installedFrom &&
            fileGuardEnabled && expected.fileGuardEnabled && registeredToolGuards > 0 &&
            registeredToolGuards == expected.registeredToolGuards

    fun matchesModelText(expected: PluginEntry): Boolean =
        supportsModelText && enabled && error == null && generation > 0 && generation == expected.generation &&
            name == expected.name && version == expected.version && installedFrom == expected.installedFrom &&
            modelTextEnabled && if (supportsDraftRewrite) {
                contributions("composer.actions").any { it.optString("id") == "rewrite-draft" }
            } else {
                contributions("panels").any { it.optString("id") == "batch" }
            }

    fun matchesSessionDirectory(expected: PluginEntry): Boolean =
        supportsSessionDirectory && enabled && error == null && expected.enabled && expected.error == null &&
            generation > 0 && generation == expected.generation && name == expected.name &&
            version == expected.version && installedFrom == expected.installedFrom &&
            sessionDirectoryEnabled && expected.sessionDirectoryEnabled &&
            hasSessionDirectoryTool && expected.hasSessionDirectoryTool

    fun matchesPluginCatalog(expected: PluginEntry): Boolean =
        supportsPluginCatalog && enabled && error == null && expected.enabled && expected.error == null &&
            generation > 0 && generation == expected.generation && name == expected.name &&
            version == expected.version && installedFrom == expected.installedFrom &&
            pluginCatalogEnabled && expected.pluginCatalogEnabled && hasPluginCatalogEntries && expected.hasPluginCatalogEntries

    fun matchesTranscriptImport(expected: PluginEntry): Boolean =
        supportsTranscriptPreview && enabled && error == null && expected.enabled && expected.error == null &&
            generation > 0 && generation == expected.generation && name == expected.name &&
            version == expected.version && installedFrom == expected.installedFrom &&
            projectPath != null && File(projectPath).isAbsolute && projectPath == expected.projectPath &&
            transcriptImportEnabled && expected.transcriptImportEnabled &&
            hasTranscriptImportTool && expected.hasTranscriptImportTool

    /** The host's ready registrations before the person's per-surface display settings. */
    fun registeredContributions(surface: String): List<JSONObject> {
        if (native.optString("state", "ok") != "ok") return emptyList()
        return native.optJSONObject("contributes")?.optJSONArray(surface).objects().filter { item ->
            val backends = item.optJSONArray("backends").strings()
            item.optBoolean("ready") && item.optString("id").isNotBlank() &&
                (backends.isEmpty() || "dsh" in backends || "*" in backends) &&
                item.optJSONArray("requires").strings().all { it in features }
        }
    }

    fun registeredSurfaces(): List<String> = pluginSurfaceOrder.filter { registeredContributions(it).isNotEmpty() }

    fun registeredSwitches(): List<String> = buildList {
        addAll(registeredSurfaces())
        if (registeredPrompts > 0) add("systemPrompt")
        if (registeredSkills > 0) add("skills")
        if (registeredToolGuards > 0) add("fileGuard")
        if (supportsSessionDirectory && enabled && error == null && generation > 0 && hasSessionDirectoryTool) add("sessionDirectory")
        if (supportsPluginCatalog && enabled && error == null && generation > 0 && hasPluginCatalogEntries) add("pluginCatalog")
        if (supportsTranscriptPreview && enabled && error == null && generation > 0 &&
            projectPath != null && File(projectPath).isAbsolute && hasTranscriptImportTool) add("transcriptImport")
        if (supportsModelText && enabled && error == null && generation > 0) {
            val registered = if (supportsDraftRewrite) {
                registeredContributions("composer.actions").any { it.optString("id") == "rewrite-draft" }
            } else {
                registeredContributions("panels").any { it.optString("id") == "batch" }
            }
            if (registered) add("modelText")
        }
    }

    fun hasRegistrations(): Boolean {
        if (registeredPrompts > 0 || registeredSkills > 0 || registeredToolGuards > 0) return true
        if (tools.isNotEmpty() || commands.isNotEmpty() || modelRoutes.isNotEmpty()) return true
        if (registeredHooks.isNotEmpty() || registeredBeforeSend || registeredSessionEvents || registeredLlmStream) return true
        return native.optJSONObject("contributes")?.keys()?.asSequence()?.any { registeredContributions(it).isNotEmpty() } == true
    }
}

private val pluginSurfaceOrder = listOf(
    "composer.actions", "message.actions", "composer.strip", "composer.banner", "panels", "composer.tools", "session.actions", "turn.note",
    "settings.items", "chat.header.actions", "emptyState.starters", "quickPanel.entries", "drawer.shortcuts",
    "drawer.sessionBadge", "overview.cards", "files.actions", "diff.actions", "artifacts.actions", "terminal.toolbar",
    "composer.commands", "composer.mentions", "message.fences", "composer.docks", "themes", "canvases",
)

/** No message text or provider credentials cross the host boundary. */
internal data class PluginHostContext(
    val sessionId: String,
    val workspaceLabel: String? = null,
    val modelId: String? = null,
    val provider: String? = null,
    val workspaceKey: java.util.UUID? = null,
    val contextTokens: Int? = null,
    val contextWindow: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("sessionId", sessionId).apply {
        contextTokens?.takeIf { sessionId.isNotEmpty() && it >= 0 }?.let { put("contextTokens", it) }
        workspaceLabel?.takeIf { it.isNotBlank() && '/' !in it && '\\' !in it }?.let {
            put("workspace", JSONObject().put("label", it).put("key", workspaceKey?.toString()))
        }
        modelId?.takeIf { it.isNotBlank() }?.let { id ->
            put("model", JSONObject().put("id", id).apply {
                provider?.takeIf { it.isNotBlank() }?.let { put("provider", it) }
                contextWindow?.takeIf { it > 0 }?.let { put("contextWindow", it) }
            })
        }
    }
}

internal fun pluginRequestSessionId(params: JSONObject, op: String = ""): String? {
    val source = if (op == "event") params.optJSONObject("data") ?: return null else params
    val value = if (source.has("sessionId")) source.opt("sessionId") else source.optJSONObject("scope")?.opt("sessionId")
    return (value as? String)?.takeIf { it.isNotBlank() }
}

internal fun pluginRequestWithHostContext(params: JSONObject, context: PluginHostContext?, op: String = ""): JSONObject =
    JSONObject().apply {
        params.keys().forEach { key -> if (key != "hostContext") put(key, params.get(key)) }
        context?.takeIf { it.sessionId == pluginRequestSessionId(params, op).orEmpty() }?.let { put("hostContext", it.toJson()) }
    }

internal data class PluginJob(
    val name: String,
    val stage: String,
    val log: List<String> = emptyList(),
    val error: String? = null,
    val running: Boolean = true,
    val progress: Float? = null,
    val inlineSave: Boolean = false,
) {
    val showTask: Boolean get() = error != null || running && !inlineSave
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { opt(it) as? String }
