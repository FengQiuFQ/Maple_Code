package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.data.workspace.WorkspaceSelection
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal fun isPluginToolName(name: String): Boolean = name.startsWith("plugin_")

internal data class PluginRunTool(
    val modelName: String,
    val entry: PluginEntry,
    val originalName: String,
    val schemaJson: String,
)

/** 工具目录和实例代次在本轮冻结；停用、重装或重启后的实例不会接管旧调用。 */
internal class PluginToolRunSnapshot private constructor(
    val tools: List<PluginRunTool>,
    val fileGuards: List<PluginEntry>,
    val screenConfirm: PluginEntry? = null,
) {
    private val byName = tools.associateBy(PluginRunTool::modelName)

    fun resolve(modelName: String): PluginRunTool? = byName[modelName]

    fun appendModelTools(destination: JSONArray) {
        tools.forEach { destination.put(JSONObject(it.schemaJson)) }
    }

    companion object {
        val EMPTY = PluginToolRunSnapshot(emptyList(), emptyList())

        fun capture(
            entries: List<PluginEntry>,
            workspace: WorkspaceSelection = WorkspaceSelectionStore.state.value,
        ): PluginToolRunSnapshot {
            val uniqueEntries = entries.groupBy(PluginEntry::name).values.filter { it.size == 1 }.map { it.single() }
            val projected = uniqueEntries.filter { it.enabled && it.error == null && it.generation > 0 }.flatMap { current ->
                val entry = if (current.transcriptImportEnabled &&
                    (workspace.unavailable != null || workspace.current.path != current.projectPath)
                ) current.copy(transcriptImportEnabled = false) else current
                entry.tools.mapNotNull { definition ->
                    val schema = runCatching { JSONObject(definition.toString()) }.getOrNull() ?: return@mapNotNull null
                    val function = schema.optJSONObject("function") ?: return@mapNotNull null
                    val name = (function.opt("name") as? String)?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                    if (schema.optString("type") != "function" || function.optJSONObject("parameters") == null) return@mapNotNull null
                    if (name == "transcript_import" && entry.matchesTranscriptImport(entry)) {
                        val dryRun = function.getJSONObject("parameters").optJSONObject("properties")?.optJSONObject("dryRun")
                            ?: return@mapNotNull null
                        dryRun.remove("enum")
                        function.put("description", "Preview one export in transcripts/ with dryRun=true. With explicit " +
                            "import permission, dryRun=false creates a new plain-text conversation (500 messages, " +
                            "512 KiB total). No attachments, tools, reasoning or overwriting existing conversations.")
                    }
                    val modelName = modelToolName(entry.name, name)
                    function.put("name", modelName)
                    PluginRunTool(modelName, entry, name, schema.toString())
                }.groupBy(PluginRunTool::originalName).values.filter { it.size == 1 }.map { it.single() }
            }
            // 不以目录顺序决定同名项的归属，任何映射冲突都不发布。
            return PluginToolRunSnapshot(
                projected.groupBy(PluginRunTool::modelName).values.filter { it.size == 1 }.map { it.single() },
                entries.filter { it.enabled && it.fileGuardEnabled },
                uniqueEntries.singleOrNull { it.isScreenConfirmation() },
            )
        }

        fun modelToolName(pluginName: String, toolName: String): String {
            fun part(value: String, limit: Int): String = value.replace(Regex("[^A-Za-z0-9_-]"), "_")
                .trim('_').take(limit).ifBlank { "tool" }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest("$pluginName\u0000$toolName".toByteArray(Charsets.UTF_8))
                .take(12).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return "plugin_${part(pluginName, 12)}_${part(toolName, 18)}_$digest"
        }
    }
}
