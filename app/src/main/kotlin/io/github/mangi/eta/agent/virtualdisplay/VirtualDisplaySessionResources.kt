package io.github.mangi.eta.agent.virtualdisplay

import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import io.github.mangi.eta.agent.device.DeviceToolContract
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.device.adb.WirelessDebugging
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import org.json.JSONObject

/** 已分离的资源只在工作线程回收，不再持有 Controller 的状态锁。 */
internal class VirtualDisplaySessionResources(
    val reader: ImageReader?,
    val frameWorker: HandlerThread?,
    val virtualDisplay: VirtualDisplay?,
    val bridge: RootVirtualDisplayBridge?,
    val manager: DisplayManager?,
    val listener: DisplayManager.DisplayListener?,
) {
    fun close() {
        fun closePart(block: () -> Unit) {
            try {
                block()
            } catch (exception: Exception) {
                AndroidAgentLogger.warnThrottled("virtual_display_cleanup_failed") {
                    "Virtual display cleanup failed: type=${exception.safeLogType()}"
                }
            }
        }
        closePart { listener?.let { manager?.unregisterDisplayListener(it) } }
        closePart { reader?.setOnImageAvailableListener(null, null) }
        closePart { reader?.close() }
        closePart { frameWorker?.quitSafely() }
        closePart { virtualDisplay?.release() }
        closePart { bridge?.close() }
    }
}

internal class RootVirtualDisplayBridge private constructor(
    val displayId: Int,
    val process: Process,
    private val supervisor: ShellProcessSupervisor?,
    private val disconnected: AtomicBoolean,
    val startup: VirtualDisplayStartup,
    private val available: () -> Boolean,
    private val replies: ConcurrentHashMap<Long, CompletableFuture<JSONObject>>,
) {
    private val writes = Any()
    private val sequence = AtomicLong()
    private val closing = AtomicBoolean(false)
    val isAlive: Boolean
        get() = runCatching { !disconnected.get() && available() && process.isAlive }.getOrDefault(false)

    /** An ambiguous dispatch closes this canvas; it is never replayed through another backend. */
    fun request(payload: JSONObject, timeoutMs: Long = 8_000): JSONObject {
        if (!isAlive) return JSONObject().put("ok", false).put("code", "DISPLAY_UNAVAILABLE")
        val id = sequence.incrementAndGet()
        val reply = CompletableFuture<JSONObject>()
        replies[id] = reply
        try {
            synchronized(writes) {
                val encoded = payload.put("request_id", id).put("display_id", displayId)
                    .toString().plus("\n").toByteArray(Charsets.UTF_8)
                if (encoded.size > 64 * 1024) return JSONObject().put("ok", false).put("code", "INVALID_ARGUMENT")
                process.outputStream.write(encoded)
                process.outputStream.flush()
            }
            return reply.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (error: Exception) {
            if (error is InterruptedException) Thread.currentThread().interrupt()
            close()
            return JSONObject().put("ok", false).put("code", "ACTION_OUTCOME_UNKNOWN")
        } finally { replies.remove(id) }
    }

    fun close() {
        if (!closing.compareAndSet(false, true)) return
        disconnected.set(true)
        replies.values.forEach { it.complete(JSONObject().put("ok", false).put("code", "DISPLAY_UNAVAILABLE")) }
        try {
            synchronized(writes) {
                process.outputStream.write("release\n".toByteArray(Charsets.UTF_8))
                process.outputStream.flush()
                process.outputStream.close()
            }
        } catch (_: Exception) {
            // 断开的管道交给下面的进程树回收处理。
        }
        supervisor?.beginClosing()
        try {
            if (supervisor == null) runCatching { process.destroy() }
            else if (process.isAlive) supervisor.terminateAndReap(process) else supervisor.reapProcess(process)
        } finally {
            supervisor?.unregisterProcess(process)
        }
    }

    companion object {
        fun create(
            appContext: Context,
            surface: android.view.Surface,
            width: Int,
            height: Int,
            densityDpi: Int,
            rootAvailable: () -> Boolean,
            onDisconnected: (Process) -> Unit,
            startup: VirtualDisplayStartup = VirtualDisplayStartup.ROOT,
            onFailure: (String?) -> Unit = {},
        ): RootVirtualDisplayBridge? {
            var token: String? = null
            val supervisor = if (startup == VirtualDisplayStartup.ROOT) ShellProcessSupervisor(rootAvailable = rootAvailable) else null
            var process: Process? = null
            var bootstrap: Process? = null
            var localControl: Array<ParcelFileDescriptor>? = null
            var accepted = false
            try {
                val apkPath = appContext.applicationInfo.sourceDir
                val wireless = startup == VirtualDisplayStartup.WIRELESS
                val command = "CLASSPATH=${DeviceToolContract.quote(apkPath)} " + (if (wireless) "setsid " else "") + "app_process /system/bin " +
                    "io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayCommandMain"
                val launcher = when (startup) {
                    VirtualDisplayStartup.ROOT -> supervisor?.startShellProcess("root", command, mergeStderr = true)
                    VirtualDisplayStartup.SHIZUKU -> PrivilegedConnections.shizuku(appContext).startProcess(command)
                    VirtualDisplayStartup.WIRELESS -> WirelessDebugging.startProcess(
                        appContext, "IFS= read -r p; (printf '%s\\n' \"\$p\" | $command >/dev/null 2>&1 &); IFS= read -r _",
                    )
                    else -> null
                } ?: run {
                    onFailure(if (startup == VirtualDisplayStartup.WIRELESS) WirelessDebugging.state.value.error else null)
                    return null
                }
                bootstrap = launcher
                val sockets = if (wireless) ParcelFileDescriptor.createSocketPair().also { localControl = it } else null
                val started = if (sockets != null) LocalDisplayControlProcess(sockets[0]) else launcher
                process = started
                thread(name = "maple-vd-stderr", isDaemon = true) {
                    runCatching { started.errorStream.use { input ->
                        val buffer = ByteArray(4096)
                        while (input.read(buffer) >= 0) Unit
                    } }
                }
                val readyLatch = CountDownLatch(1)
                val disconnected = AtomicBoolean(false)
                val replies = ConcurrentHashMap<Long, CompletableFuture<JSONObject>>()
                var resolvedDisplayId: Int? = null
                var failureResultLine: String? = null
                token = VirtualDisplaySurfaceRegistry.register(surface, sockets?.get(1))
                val payload = JSONObject()
                    .put("action", "hold_display")
                    .put("user_id", DeviceToolContract.appUserId(appContext))
                    .put("surface_token", token)
                    .put("width", width)
                    .put("height", height)
                    .put("density_dpi", densityDpi)
                    .toString() + "\n"

                thread(name = "eta-vd-bridge-stdout", isDaemon = true) {
                    try {
                        BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8)).use { reader ->
                            while (true) {
                                val line = reader.readLine() ?: break
                                if (line.startsWith(VirtualDisplayCommandMain.READY_PREFIX)) {
                                    resolvedDisplayId = line.removePrefix(VirtualDisplayCommandMain.READY_PREFIX)
                                        .trim().toIntOrNull()
                                    readyLatch.countDown()
                                } else if (line.startsWith(VirtualDisplayCommandMain.RESULT_PREFIX)) {
                                    failureResultLine = line
                                    readyLatch.countDown()
                                } else if (line.startsWith(VirtualDisplayCommandMain.REPLY_PREFIX)) {
                                    val result = JSONObject(line.removePrefix(VirtualDisplayCommandMain.REPLY_PREFIX))
                                    replies[result.optLong("request_id")]?.complete(result)
                                }
                            }
                        }
                    } catch (_: Exception) {
                        // 管道关闭与子进程退出共用失效路径。
                    } finally {
                        disconnected.set(true)
                        replies.values.forEach { it.complete(JSONObject().put("ok", false).put("code", "DISPLAY_UNAVAILABLE")) }
                        readyLatch.countDown()
                        onDisconnected(started)
                    }
                }
                launcher.outputStream.write(payload.toByteArray(Charsets.UTF_8))
                launcher.outputStream.flush()
                val awaited = try {
                    readyLatch.await(4, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    false
                }
                val id = resolvedDisplayId
                if (!awaited || id == null || !CanvasRoutingPolicy.isVirtualDisplay(id) ||
                    disconnected.get() || !started.isAlive
                ) {
                    AndroidAgentLogger.warn(
                        formatFailureSummary(
                            resultLine = failureResultLine,
                            awaited = awaited,
                            resolvedDisplayId = id,
                            disconnected = disconnected.get(),
                            alive = started.isAlive,
                        ),
                    )
                    onFailure(failureResultLine?.removePrefix(VirtualDisplayCommandMain.RESULT_PREFIX))
                    return null
                }
                accepted = true
                if (wireless) {
                    // READY arrived over the local FD: setsid and Surface handoff have completed.
                    runCatching { launcher.destroy() }
                    bootstrap = null
                }
                val available = when (startup) {
                    VirtualDisplayStartup.SHIZUKU -> { { PrivilegedConnections.shizuku(appContext).isReady() } }
                    VirtualDisplayStartup.WIRELESS -> { { true } }
                    else -> rootAvailable
                }
                return RootVirtualDisplayBridge(id, started, supervisor, disconnected, startup, available, replies)
            } catch (exception: Exception) {
                AndroidAgentLogger.warn("Virtual display bridge failed: type=${exception.safeLogType()}")
                onFailure(exception.message)
                return null
            } finally {
                localControl?.get(1)?.let { runCatching { it.close() } }
                token?.let(VirtualDisplaySurfaceRegistry::unregister)
                if (!accepted) {
                    localControl?.forEach { runCatching { it.close() } }
                    if (bootstrap !== process) runCatching { bootstrap?.destroy() }
                    supervisor?.beginClosing()
                    process?.let { failed ->
                        try {
                            if (supervisor == null) runCatching { failed.destroy() }
                            else if (failed.isAlive) supervisor.terminateAndReap(failed) else supervisor.reapProcess(failed)
                        } finally {
                            supervisor?.unregisterProcess(failed)
                        }
                    }
                }
            }
        }

        internal fun formatFailureSummary(
            resultLine: String?,
            awaited: Boolean,
            resolvedDisplayId: Int?,
            disconnected: Boolean,
            alive: Boolean,
        ): String {
            val rawJson = resultLine?.removePrefix(VirtualDisplayCommandMain.RESULT_PREFIX)?.trim()
            val parsed = rawJson?.takeIf { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
            if (parsed != null) {
                val parts = buildList {
                    parsed.optString("code").takeIf { it.isNotBlank() }?.let { add("code=$it") }
                    parsed.optString("reason").takeIf { it.isNotBlank() }?.let { add("reason=$it") }
                    parsed.optString("flags").takeIf { it.isNotBlank() }?.let { add("flags=$it") }
                    parsed.optString("missing").takeIf { it.isNotBlank() }?.let { add("missing=$it") }
                    if (parsed.has("actual_policy")) add("actualPolicy=${parsed.opt("actual_policy")}")
                    parsed.optString("error_type").takeIf { it.isNotBlank() }?.let { add("errorType=$it") }
                    parsed.optString("type").takeIf { it.isNotBlank() }?.let { add("type=$it") }
                    if (parsed.has("uid")) add("uid=${parsed.opt("uid")}")
                }
                if (parts.isNotEmpty()) {
                    return "Virtual display bridge rejected: ${parts.joinToString(" ")}"
                }
            }
            return "Virtual display bridge rejected: awaited=$awaited displayId=$resolvedDisplayId disconnected=$disconnected alive=$alive"
        }
    }
}
