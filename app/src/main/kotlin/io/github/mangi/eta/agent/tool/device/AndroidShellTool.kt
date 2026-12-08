package io.github.mangi.eta.agent.tool.device

import io.github.mangi.eta.agent.device.privileged.PrivilegedBackend
import io.github.mangi.eta.agent.device.privileged.PrivilegedIdentity
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.json.JSONArray
import org.json.JSONObject

/**
 * android_shell：通过已连接的提权方式（Shizuku/Sui、自连 ADB 或 Root）执行一条 Android Shell 命令。
 * 每条命令都先经确认中心逐条确认；这里只负责参数校验、限额与结果结构。
 */
internal object AndroidShellTool {
    const val NAME = "android_shell"
    const val DEFAULT_TIMEOUT_SECONDS = 30
    const val MAX_TIMEOUT_SECONDS = 60
    const val MAX_COMMAND_BYTES = 2_048
    const val MAX_OUTPUT_BYTES = 64 * 1024

    data class Request(val command: String, val timeoutSeconds: Int)

    sealed interface Parsed {
        data class Ok(val request: Request) : Parsed
        data class Invalid(val code: String, val message: String) : Parsed
    }

    fun schema(identity: PrivilegedIdentity): JSONObject = AgentToolSchema.function(
        name = NAME,
        description = "在本机以 ${identityLabel(identity)} 身份执行一条 Android Shell 命令（/system/bin/sh）。" +
            "每条命令执行前都由用户确认，用户看到的是完整命令与执行身份。" +
            "命令最多 $MAX_COMMAND_BYTES 字节；默认超时 $DEFAULT_TIMEOUT_SECONDS 秒，最多 $MAX_TIMEOUT_SECONDS 秒；" +
            "标准输出与标准错误合计最多返回 ${MAX_OUTPUT_BYTES / 1024} KiB。" +
            "返回 exit_code、stdout、stderr、timed_out。用于 pm、am、settings、dumpsys、cmd 等系统命令；" +
            "普通文件与脚本工作使用 terminal。",
        parameters = JSONObject()
            .put("type", "object")
            .put(
                "properties",
                JSONObject()
                    .put("command", JSONObject().put("type", "string").put("description", "完整命令。"))
                    .put(
                        "timeout_seconds",
                        JSONObject()
                            .put("type", "integer")
                            .put("minimum", 1)
                            .put("maximum", MAX_TIMEOUT_SECONDS)
                            .put("default", DEFAULT_TIMEOUT_SECONDS),
                    ),
            )
            .put("required", JSONArray().put("command")),
    )

    fun parse(argumentsJson: String): Parsed {
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull()
            ?: return Parsed.Invalid("INVALID_ARGUMENTS", "参数不是 JSON 对象")
        val command = args.optString("command")
        if (command.isBlank()) return Parsed.Invalid("INVALID_ARGUMENTS", "command 不能为空")
        val bytes = command.toByteArray(Charsets.UTF_8).size
        if (bytes > MAX_COMMAND_BYTES) {
            return Parsed.Invalid("COMMAND_TOO_LONG", "command 为 $bytes 字节，上限 $MAX_COMMAND_BYTES 字节")
        }
        val timeout = if (args.has("timeout_seconds")) args.optInt("timeout_seconds", DEFAULT_TIMEOUT_SECONDS) else DEFAULT_TIMEOUT_SECONDS
        return Parsed.Ok(Request(command, timeout.coerceIn(1, MAX_TIMEOUT_SECONDS)))
    }

    fun execute(backend: PrivilegedBackend, identity: PrivilegedIdentity, request: Request, controller: AgentRunController? = null): JSONObject {
        controller?.throwIfCancelled()
        val result = backend.exec(request.command, request.timeoutSeconds * 1_000L, MAX_OUTPUT_BYTES, controller)
        controller?.throwIfCancelled()
        val json = JSONObject()
            .put("ok", result.ok)
            .put("identity", identityLabel(identity))
            .put("uid", identity.uid)
            .put("connection", identity.kind.wire)
            .put("timed_out", result.timedOut)
            .put("truncated", result.truncated)
            .put("exit_code", result.exitCode ?: JSONObject.NULL)
            .put("stdout", result.stdout)
            .put("stderr", result.stderr)
        if (result.error != null) {
            json.put("code", "EXECUTION_FAILED").put("message", result.error)
        } else if (result.timedOut) {
            json.put("code", "TIMED_OUT").put("message", "命令在 ${request.timeoutSeconds} 秒内没有结束，已终止")
        }
        return json
    }

    fun identityLabel(identity: PrivilegedIdentity): String =
        if (identity.isRoot) "root（uid 0）" else if (identity.uid == 2000) "shell（uid 2000）" else "uid ${identity.uid}"
}
