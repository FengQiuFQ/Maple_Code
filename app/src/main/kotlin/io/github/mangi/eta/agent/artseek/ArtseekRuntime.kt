package io.github.mangi.eta.agent.artseek

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

internal sealed interface ArtseekStatus {
    data object Idle : ArtseekStatus
    data object Checking : ArtseekStatus
    data class Ready(val version: String) : ArtseekStatus
    data class Failed(val message: String) : ArtseekStatus
}

/** The bundled executable runs as a bounded Root child. Request JSON is sent only through stdin. */
internal object ArtseekRuntime {
    const val VERSION = "0.1.2"
    const val SOURCE_URL = "https://github.com/std-microblock/artseek"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableStatus = MutableStateFlow<ArtseekStatus>(ArtseekStatus.Idle)
    val status = mutableStatus.asStateFlow()

    @Synchronized
    fun probe(context: Context) {
        if (mutableStatus.value is ArtseekStatus.Checking) return
        mutableStatus.value = ArtseekStatus.Checking
        val appContext = context.applicationContext
        scope.launch {
            try {
                BoundedRootCommandExecutor(AndroidAgentLogger).use { executor ->
                    val ping = execute(appContext, executor, JSONObject().put("action", "ping"))
                    val checked = if (ping.optBoolean("ok")) execute(appContext, executor, JSONObject()
                        .put("action", "selfcheck").put("package_name", appContext.packageName).put("timeout_ms", 25_000)) else ping
                    mutableStatus.value = if (checked.optBoolean("ok") && checked.optJSONObject("data")?.optBoolean("passed") == true) {
                        ArtseekStatus.Ready(ping.getJSONObject("data").optString("version", VERSION))
                    } else {
                        val error = checked.optJSONObject("error")
                        val checks = checked.optJSONObject("data")?.optJSONArray("checks")
                        val details = if (checks == null) emptyList() else (0 until checks.length())
                            .mapNotNull { checks.optJSONObject(it) }
                            .filterNot { it.optBoolean("ok") }
                            .map { it.optString("detail").ifBlank { it.optString("name") } }
                        ArtseekStatus.Failed(listOfNotNull(
                            error?.optString("message")?.takeIf(String::isNotBlank)
                                ?: appContext.getString(R.string.maple_artseek_calibration_failed),
                            error?.optString("detail")?.takeIf(String::isNotBlank),
                            details.joinToString("; ").takeIf(String::isNotBlank),
                        ).joinToString("\n"))
                    }
                }
            } catch (failure: Exception) {
                mutableStatus.value = ArtseekStatus.Failed(failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    fun execute(context: Context, executor: BoundedRootCommandExecutor, args: JSONObject): JSONObject {
        val request = ArtseekProtocol.request(args)
        val binary = File(context.applicationInfo.nativeLibraryDir, "libartseek_exec.so")
        if (!RootAccess.isGranted) return failure(context, "ROOT_REQUIRED", R.string.maple_artseek_root)
        if (!binary.isFile) return failure(context, "RUNTIME_MISSING", R.string.maple_artseek_missing)
        val input = (request.toString() + "\n").toByteArray(Charsets.UTF_8)
        if (input.size > 128 * 1024) return failure(context, "INPUT_LIMIT", R.string.maple_artseek_input_limit)
        val cache = File(context.filesDir, "artseek")
        val command = "${quote(binary.absolutePath)} --cache-dir ${quote(cache.absolutePath)} --idle-ms 0"
        val result = executor.execute(command, timeoutMillis = request.getLong("timeoutMs") + 3_000,
            maxOutputBytes = 2 * 1024 * 1024, input = input)
        if (result.timedOut) return failure(context, "TIMEOUT", R.string.maple_artseek_timeout)
        if (result.truncated) return failure(context, "OUTPUT_LIMIT", R.string.maple_artseek_output_limit)
        if (result.errorCode == "ROOT_REQUIRED") return failure(context, "ROOT_REQUIRED", R.string.maple_artseek_root)
        if (!result.ok) return failure(context, result.errorCode.ifBlank { "PROCESS_FAILED" }, R.string.maple_artseek_process_failed,
            result.stderr.take(500).ifBlank { result.exitCode.toString() })
        val response = runCatching { JSONObject(result.stdout.trim()) }.getOrNull()
            ?: return failure(context, "INVALID_RESPONSE", R.string.maple_artseek_invalid_response)
        if (response.optString("id") != request.getString("id")) return failure(context, "INVALID_RESPONSE", R.string.maple_artseek_invalid_response)
        if (!response.optBoolean("ok")) {
            val error = response.optJSONObject("error") ?: JSONObject()
            val messageRes = when (error.optString("code")) {
                "PROCESS_NOT_FOUND" -> R.string.maple_artseek_not_running
                "STALE_REF" -> R.string.maple_artseek_stale
                "CALIBRATION_FAILED" -> R.string.maple_artseek_calibration_failed
                "INVALID_QUERY" -> R.string.maple_artseek_invalid_query
                else -> R.string.maple_artseek_failed
            }
            val detail = error.optString("message")
            error.put("message", context.getString(messageRes)).put("detail", detail)
            response.put("error", error)
        } else if (request.getString("op") == "tree") {
            response.optJSONObject("data")?.let { response.put("data", ArtseekProtocol.compactTree(it, args.optInt("max_nodes", 128))) }
        }
        response.put("tool", ArtseekProtocol.TOOL).put("action", request.getString("op"))
        if (response.toString().length > 64_000) return failure(context, "OUTPUT_LIMIT", R.string.maple_artseek_output_limit)
        return response
    }

    private fun failure(context: Context, code: String, messageRes: Int, vararg args: Any): JSONObject =
        JSONObject().put("ok", false).put("tool", ArtseekProtocol.TOOL)
            .put("error", JSONObject().put("code", code).put("message", context.getString(messageRes, *args)))

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}
