package io.github.mangi.eta.agent.artseek

import android.content.Context
import android.os.Process
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.device.privileged.PrivilegedIdentity
import io.github.mangi.eta.agent.device.privileged.PrivilegedKind
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

internal sealed interface ArtseekStatus {
    data object Idle : ArtseekStatus
    data object Checking : ArtseekStatus
    data class Ready(val version: String, val backend: PrivilegedKind = PrivilegedKind.ROOT, val uid: Int = 0) : ArtseekStatus
    open class Unavailable(open val message: String) : ArtseekStatus
    data class Failed(override val message: String) : Unavailable(message)
}

/** The only persisted native cache is ART layout calibration, never observations or responses. */
internal object ArtseekRuntime {
    const val VERSION = "0.1.2"
    const val SOURCE_URL = "https://github.com/std-microblock/artseek"
    private const val SHA256 = "f74f2de9b7c7c5098e4f69a2902e6a631f6892de277a9cc70d2ce16203574aef"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableStatus = MutableStateFlow<ArtseekStatus>(ArtseekStatus.Idle)
    val status: StateFlow<ArtseekStatus> = mutableStatus.asStateFlow()
    private var probeController: AgentRunController? = null
    private var checkedConnection: PrivilegedIdentity? = null
    private var checkedRootGranted: Boolean? = null

    /** 不等自检，不触发授权。换连接时旧结果作废，失败后只在重连或用户重试时再测。 */
    @Synchronized
    fun prepare(context: Context) {
        val current = mutableStatus.value
        if (current == ArtseekStatus.Checking) return
        if (current == ArtseekStatus.Idle || checkedConnection != PrivilegedConnections.state.value.active ||
            checkedRootGranted != RootAccess.isGranted
        ) {
            probe(context)
        }
    }

    @Synchronized
    fun probe(context: Context) {
        if (mutableStatus.value is ArtseekStatus.Checking) return
        val controller = AgentRunController()
        probeController = controller
        mutableStatus.value = ArtseekStatus.Checking
        val app = context.applicationContext
        scope.launch {
            var connection = PrivilegedConnections.state.value.active
            val rootGranted = RootAccess.isGranted
            val checked = try {
                PrivilegedConnections.init(app)
                connection = PrivilegedConnections.state.value.active
                if (rootGranted) {
                    probeRoot(app, controller)
                } else {
                    val client = Client(app, controller)
                    val ping = client.ping()
                    val version = ping.getJSONObject("data").optString("version")
                    if (version != VERSION) throw Unavailable(app.getString(R.string.maple_dive_artseek_version_mismatch))
                    val check = client.selfCheck().getJSONObject("data")
                    if (!check.optBoolean("passed")) {
                        val checks = check.optJSONArray("checks")
                        val reason = if (checks == null) "" else (0 until checks.length())
                            .mapNotNull { checks.optJSONObject(it) }.filterNot { it.optBoolean("ok") }
                            .joinToString("; ") { it.optString("detail").ifBlank { it.optString("name") }.take(200) }
                        throw Unavailable(app.getString(R.string.maple_dive_artseek_check_failed, reason))
                    }
                    val identity = checkNotNull(client.identity)
                    ArtseekStatus.Ready(version, identity.kind, identity.uid)
                }
            } catch (_: AgentRunCancelledException) {
                ArtseekStatus.Idle
            } catch (failure: Exception) {
                ArtseekStatus.Failed(failure.message ?: app.getString(R.string.maple_dive_artseek_failed))
            }
            synchronized(this@ArtseekRuntime) {
                if (probeController === controller) {
                    checkedConnection = connection
                    checkedRootGranted = rootGranted
                    mutableStatus.value = checked
                    probeController = null
                }
            }
        }
    }

    private fun probeRoot(context: Context, controller: AgentRunController): ArtseekStatus =
        BoundedRootCommandExecutor(AndroidAgentLogger).use { executor ->
            val binding = controller.register(executor::close)
            try {
                controller.throwIfCancelled()
                val ping = execute(context, executor, JSONObject().put("action", "ping"))
                controller.throwIfCancelled()
                val checked = if (ping.optBoolean("ok")) execute(context, executor, JSONObject()
                    .put("action", "selfcheck").put("package_name", context.packageName).put("timeout_ms", 25_000)) else ping
                controller.throwIfCancelled()
                if (checked.optBoolean("ok") && checked.optJSONObject("data")?.optBoolean("passed") == true) {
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
                            ?: context.getString(R.string.maple_artseek_calibration_failed),
                        error?.optString("detail")?.takeIf(String::isNotBlank),
                        details.joinToString("; ").takeIf(String::isNotBlank),
                    ).joinToString("\n"))
                }
            } finally {
                binding.close()
            }
        }

    @Synchronized
    fun cancelProbe() {
        probeController?.cancel()
        probeController = null
        mutableStatus.value = ArtseekStatus.Idle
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

    internal class Unavailable(message: String) : Exception(message)

    /** No callers can supply native parameters, executable paths or shell fragments. */
    internal class Client(private val context: Context, private val controller: AgentRunController) {
        var identity: PrivilegedIdentity? = null
            private set

        fun ping(): JSONObject = execute(ArtseekProtocol.pingRequest())

        fun selfCheck(): JSONObject = execute(ArtseekProtocol.selfCheckRequest(Process.myPid()))

        fun tree(observedPackage: String): JSONObject = execute(ArtseekProtocol.treeRequest(observedPackage))

        private fun execute(request: JSONObject): JSONObject {
            controller.throwIfCancelled()
            PrivilegedConnections.init(context)
            val backend = PrivilegedConnections.activeBackend()
                ?: throw Unavailable(context.getString(R.string.maple_dive_artseek_connection_needed))
            val identified = backend.exec("id -u", 1_000L, 1_024, controller)
            val uid = identified.stdout.trim().toIntOrNull()
            if (!identified.ok || uid == null) {
                throw Unavailable(context.getString(R.string.maple_dive_artseek_identity_failed))
            }
            identity = PrivilegedIdentity(backend.kind, uid)
            if (uid != 0) throw Unavailable(context.getString(R.string.maple_dive_artseek_identity_unavailable, uid))
            val binary = File(context.applicationInfo.nativeLibraryDir, "libartseek_exec.so")
            if (!binary.isFile) throw Unavailable(context.getString(R.string.maple_dive_artseek_missing))
            val digest = MessageDigest.getInstance("SHA-256")
            binary.inputStream().use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            if (digest.digest().joinToString("") { "%02x".format(it) } != SHA256) {
                throw Unavailable(context.getString(R.string.maple_dive_artseek_integrity_failed))
            }
            val cache = File(context.codeCacheDir, "maple-dive-artseek-layout")
            // A fixed heredoc feeds NDJSON to stdin. exec keeps cancellation attached to the native process.
            val command = "exec ${quote(binary.absolutePath)} --cache-dir ${quote(cache.absolutePath)} --idle-ms 0 <<'MAPLE_DIVE_INPUT'\n" +
                request.toString() + "\nMAPLE_DIVE_INPUT\n"
            val result = backend.exec(command, request.getLong("timeoutMs") + 300L, 2 * 1024 * 1024, controller)
            controller.throwIfCancelled()
            if (result.timedOut) throw Unavailable(context.getString(R.string.maple_dive_artseek_timeout))
            if (result.truncated) throw Unavailable(context.getString(R.string.maple_dive_artseek_output_limit))
            if (!result.ok) throw Unavailable(context.getString(R.string.maple_dive_artseek_process_failed,
                (result.error ?: result.stderr.ifBlank { result.exitCode.toString() }).take(400)))
            val response = runCatching { JSONObject(result.stdout.trim()) }.getOrNull()
                ?: throw Unavailable(context.getString(R.string.maple_dive_artseek_invalid_response))
            if (response.optString("id") != request.getString("id")) {
                throw Unavailable(context.getString(R.string.maple_dive_artseek_invalid_response))
            }
            if (!response.optBoolean("ok")) {
                throw Unavailable(context.getString(R.string.maple_dive_artseek_process_failed,
                    response.optJSONObject("error")?.optString("message").orEmpty().take(400)))
            }
            return response
        }

        private fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
}
