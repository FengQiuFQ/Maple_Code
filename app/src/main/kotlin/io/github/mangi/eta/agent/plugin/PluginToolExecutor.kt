package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.requiredText
import io.github.mangi.eta.core.AppStrings
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

/** 只转发本轮目录中的工具；所有调用仍从 AgentApprovalGate 进入。 */
internal class PluginToolExecutor(
    private val snapshot: PluginToolRunSnapshot,
    private val sessionId: String,
    private val currentEntries: () -> List<PluginEntry> = { PluginStore.installed.value },
    private val request: suspend (PluginEntry, String, JSONObject) -> JSONObject = { entry, op, params ->
        PluginStore.request(entry, op, params)
    },
) : AgentModelClient.ToolExecutor, AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val calls = SupervisorJob()

    /** Called after approval and only for built-in file operations. Never forward the original arguments. */
    fun checkFileTool(call: AgentModelClient.ToolCall, fileTarget: (JSONObject) -> String): AgentModelClient.ToolResult? {
        if (snapshot.fileGuards.isEmpty()) return null
        val name = when (call.name) {
            "read_file", "stat_file", "list_directory" -> "read"
            "read_image" -> "read_image"
            "write_file" -> "write"
            "edit_file" -> "edit"
            "glob_files" -> "glob"
            "grep_files" -> "grep"
            else -> return null
        }
        if (closed.get()) return stopped()
        val metadata = try {
            val args = JSONObject(call.argumentsJson.ifBlank { "{}" })
            JSONObject().apply {
                if (name == "read_image") {
                    val source = args.requiredText("path").removePrefix("file://")
                    // A document URI can carry a grant or query. Only disclose the operation.
                    if (source.startsWith('/')) put("path", source)
                } else {
                    val target = fileTarget(args)
                    require("://" !in target)
                    put("path", target)
                    if (name == "glob") put("pattern", args.requiredText("pattern"))
                    if (name == "grep" && args.has("glob")) put("glob", args.requiredText("glob"))
                }
            }
        } catch (_: IllegalArgumentException) {
            return invalidArguments()
        } catch (_: org.json.JSONException) {
            return invalidArguments()
        } catch (error: java.io.IOException) {
            return guardFailed(error)
        }
        fun current(): Boolean {
            val installed = currentEntries()
            return snapshot.fileGuards.all { guard ->
                installed.singleOrNull { it.name == guard.name }?.matchesFileGuard(guard) == true
            }
        }
        for (guard in snapshot.fileGuards) {
            if (!current()) return instanceChanged()
            val result = try {
                runBlocking(calls + Dispatchers.IO) {
                    request(guard, "tools.guard", JSONObject().put("name", name)
                        .put("expectedGuardCount", guard.registeredToolGuards).put("arguments", metadata))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return guardFailed(error)
            }
            if (closed.get()) return stopped()
            if (!current()) return instanceChanged()
            if (result.opt("denied") == false && result.length() == 1) continue
            val reason = result.opt("reason") as? String
            if (result.opt("denied") == true && !reason.isNullOrBlank() &&
                (!result.has("info") || result.opt("info") is JSONObject) &&
                result.length() == (if (result.has("info")) 3 else 2)
            ) return failure("PLUGIN_GUARD_DENIED", text(R.string.maple_plugin_guard_denied,
                "%1\$s blocked this file operation: %2\$s", guard.title, reason))
            return failure("PLUGIN_RESULT_INVALID", text(R.string.maple_plugin_tools_result_invalid, "The plugin tool returned an invalid result."))
        }
        return null
    }

    private fun guardFailed(error: Exception) = failure("PLUGIN_GUARD_FAILED", text(R.string.maple_plugin_guard_failed,
        "The file check failed. The operation did not run: %1\$s", error.message ?: error.javaClass.simpleName))

    private fun stopped() = failure("PLUGIN_CALL_STOPPED", text(R.string.maple_plugin_tools_stopped, "The plugin tool call has stopped."))

    private fun invalidArguments() = failure("INVALID_ARGUMENTS", text(R.string.maple_plugin_tools_arguments, "Plugin tool arguments must be a JSON object."))

    override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        if (closed.get()) return stopped()
        val tool = snapshot.resolve(toolCall.name)
            ?: return failure("PLUGIN_TOOL_NOT_AVAILABLE", text(R.string.maple_plugin_tools_unavailable, "This plugin tool is not enabled in this run."))
        if (!isCurrent(tool)) return instanceChanged()
        val arguments = runCatching { JSONObject(toolCall.argumentsJson.ifBlank { "{}" }) }.getOrNull()
            ?: return invalidArguments()
        return try {
            val result = runBlocking(calls + Dispatchers.IO) {
                request(tool.entry, "tool", JSONObject().put("name", tool.originalName).put("arguments", arguments)
                    .put("callId", toolCall.id).put("sessionId", sessionId))
            }
            if (closed.get()) throw CancellationException("Plugin tool executor closed")
            if (!isCurrent(tool)) return instanceChanged()
            val output = result.opt("text") as? String
                ?: return failure("PLUGIN_RESULT_INVALID", text(R.string.maple_plugin_tools_result_invalid, "The plugin tool returned an invalid result."))
            if (result.has("isError") && result.opt("isError") !is Boolean ||
                result.has("meta") && result.opt("meta") !is JSONObject
            ) return failure("PLUGIN_RESULT_INVALID", text(R.string.maple_plugin_tools_result_invalid, "The plugin tool returned an invalid result."))
            val isError = result.opt("isError") == true
            AgentModelClient.ToolResult(
                content = output,
                sensitive = true,
                isError = isError,
                presentationJson = PluginToolPresentation.create(
                    tool.entry, tool.originalName, toolCall.id, output, isError, result.optJSONObject("meta"),
                ),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure("PLUGIN_CALL_FAILED", text(R.string.maple_plugin_tools_failed, "Plugin tool failed: %1\$s", error.message ?: error.javaClass.simpleName))
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) calls.cancel()
    }

    private fun isCurrent(tool: PluginRunTool): Boolean = currentEntries().singleOrNull { it.name == tool.entry.name }
        ?.let { it.enabled && it.error == null && it.generation == tool.entry.generation } == true

    private fun instanceChanged() = failure("PLUGIN_INSTANCE_CHANGED", text(R.string.maple_plugin_tools_changed,
        "The plugin instance changed. Start a new request to use its current tools."))

    private fun failure(code: String, message: String) = AgentModelClient.ToolResult(
        JSONObject().put("ok", false).put("code", code).put("message", message).toString(), sensitive = true, isError = true,
    )

    private fun text(id: Int, fallback: String, vararg args: Any): String = AppStrings.get(id, fallback, *args)
}

internal class PluginRoutingToolExecutor(
    private val delegate: AgentModelClient.ToolExecutor,
    private val plugin: PluginToolExecutor,
    private val fileTarget: (JSONObject) -> String,
) : AgentModelClient.ToolExecutor, AutoCloseable {
    override fun execute(toolCall: AgentModelClient.ToolCall): AgentModelClient.ToolResult =
        if (isPluginToolName(toolCall.name)) plugin.execute(toolCall)
        else plugin.checkFileTool(toolCall, fileTarget) ?: delegate.execute(toolCall)

    override fun close() {
        plugin.close()
        (delegate as? AutoCloseable)?.close()
    }
}
