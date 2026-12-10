package io.github.mangi.eta.agent.mcp

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMounts
import io.github.mangi.eta.agent.terminal.terminalEnvironment
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.McpProtocolMode
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * stdio MCP 服务器的进程池（应用级）：
 * - 按需启动：第一次发现工具或调用工具时在所选 Linux 环境里启动进程并完成 initialize 握手；
 * - 空闲停止：没有进行中的请求且 [IDLE_TIMEOUT_MS] 内未使用时停止进程，下次使用再启动；
 * - 崩溃重启：进程意外退出后按 1 s、2 s、4 s 退避最多重启 [MAX_RESTARTS] 次，仍失败则标记失败并附上最后几行 stderr；
 *   稳定运行超过 [STABLE_RUN_MS] 后重启计数清零；
 * - stderr 与非协议输出写入每个服务器自己的日志文件（有上限），界面可以打开查看。
 *
 * 状态写入 [McpConnectionStatusStore]，界面只读那里。
 */
internal object McpStdioProcessPool {
    const val MAX_RESTARTS = 3
    const val IDLE_TIMEOUT_MS = 5 * 60_000L
    const val STABLE_RUN_MS = 60_000L
    const val INITIALIZE_TIMEOUT_MS = 30_000L
    private const val IDLE_CHECK_SECONDS = 30L
    private const val STDERR_TAIL_LINES = 20
    private const val FAILURE_TAIL_LINES = 8
    private const val MAX_LOG_BYTES = 256L * 1024L
    private const val MAX_LOG_READ_BYTES = 128 * 1024
    private const val LOG_LINE_CHARS = 1_000

    private class Entry(
        val server: McpServerSetting,
        val generation: McpStdioLifecycle.Generation,
        val state: McpStdioSessionState,
        val process: Process,
        val connection: McpStdioConnection,
        val protocolVersion: String,
    ) {
        @Volatile var stopping: Boolean = false
        val exitHandled = AtomicBoolean(false)
    }

    private data class LaunchEnvironment(val distribution: LinuxDistribution, val rootfsPath: String)

    /** 正在使用的连接与协商出的协议版本。 */
    class Lease internal constructor(val connection: McpStdioConnection, val protocolVersion: String)

    private val initialized = AtomicBoolean(false)
    @Volatile
    private var appContext: Context? = null
    private val supervisor = ShellProcessSupervisor()
    private val entries = ConcurrentHashMap<String, Entry>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val lifecycles = ConcurrentHashMap<String, McpStdioLifecycle>()
    private val stderrTails = ConcurrentHashMap<String, ArrayDeque<String>>()
    private val scheduler = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "mcp-stdio-pool").apply { isDaemon = true }
    }

    private val _logRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** 每个服务器日志的修订号；界面据此重新读取日志。 */
    val logRevisions: StateFlow<Map<String, Long>> = _logRevisions.asStateFlow()

    fun initialize(context: Context) {
        if (!initialized.compareAndSet(false, true)) return
        appContext = context.applicationContext
        scheduler.scheduleWithFixedDelay(::stopIdle, IDLE_CHECK_SECONDS, IDLE_CHECK_SECONDS, TimeUnit.SECONDS)
    }

    fun isRunning(serverId: String): Boolean = entries[serverId]?.connection?.isOpen == true

    /** 进程在运行，或崩溃后正在按退避重启。 */
    fun isRunningOrRestarting(serverId: String): Boolean =
        isRunning(serverId) || McpConnectionStatusStore.get(serverId) is McpConnectionStatus.Retrying

    /** 取得（必要时启动）服务器进程，在其连接上执行 [block]。同步阻塞，调用方负责放到后台线程。 */
    fun <T> use(server: McpServerSetting, block: (Lease) -> T): T {
        val entry = acquire(server)
        try {
            return block(Lease(entry.connection, entry.protocolVersion))
        } finally {
            synchronized(lockFor(server.id)) {
                entry.state.endUse(System.currentTimeMillis())
            }
        }
    }

    /** 手动停止：结束进程，状态写为“已停止”。 */
    fun stop(serverId: String) {
        synchronized(lockFor(serverId)) {
            stopLocked(serverId, idle = false)
        }
    }

    /** 手动重启：清零重启计数后重新启动并握手。同步阻塞。 */
    fun restart(server: McpServerSetting) {
        synchronized(lockFor(server.id)) {
            stopLocked(server.id, idle = false)
            startLocked(server)
        }
    }

    /** 删除服务器时调用：停止进程、清掉状态与日志。 */
    fun forget(serverId: String) {
        synchronized(lockFor(serverId)) {
            stopLocked(serverId, idle = false)
            McpConnectionStatusStore.clear(serverId)
            stderrTails.remove(serverId)
            runCatching { logFile(serverId)?.delete() }
            bumpLogRevision(serverId)
        }
    }

    fun readLog(serverId: String): String {
        val file = logFile(serverId) ?: return ""
        if (!file.isFile) return ""
        return synchronized(logLock(serverId)) {
            runCatching {
                RandomAccessFile(file, "r").use { access ->
                    val length = access.length()
                    val start = (length - MAX_LOG_READ_BYTES).coerceAtLeast(0L)
                    access.seek(start)
                    val bytes = ByteArray((length - start).toInt())
                    access.readFully(bytes)
                    val text = String(bytes, Charsets.UTF_8)
                    if (start > 0L) text.substringAfter('\n') else text
                }
            }.getOrDefault("")
        }
    }

    fun clearLog(serverId: String) {
        synchronized(logLock(serverId)) { runCatching { logFile(serverId)?.delete() } }
        bumpLogRevision(serverId)
    }

    private fun acquire(server: McpServerSetting): Entry {
        synchronized(lockFor(server.id)) {
            val environment = launchEnvironment(server)
            val config = server.stdio ?: throw McpStdioException(invalidConfigMessage())
            val fingerprint = McpStdioConfigs.fingerprint(config, environment.distribution.wireName)
            val existing = entries[server.id]
            val entry = if (existing != null && existing.connection.isOpen &&
                existing.state.canReuse(fingerprint, environment.rootfsPath)
            ) {
                existing
            } else {
                if (existing != null) stopLocked(server.id, idle = false, report = false)
                startLocked(server, environment = environment)
            }
            entry.state.beginUse(System.currentTimeMillis())
            return entry
        }
    }

    private fun startLocked(
        server: McpServerSetting,
        generation: McpStdioLifecycle.Generation = lifecycleFor(server.id).beginGeneration(),
        environment: LaunchEnvironment = launchEnvironment(server),
    ): Entry {
        val config = server.stdio ?: throw McpStdioException(invalidConfigMessage())
        if (McpStdioConfigs.validate(config).isNotEmpty()) throw McpStdioException(invalidConfigMessage())
        val distribution = environment.distribution
        val rootfs = environment.rootfsPath
        if (!LinuxEnvironmentPaths.rootfsReady(rootfs)) {
            val failure = McpStdioException(
                AppStrings.get(
                    R.string.maple_mcp_stdio_linux_missing,
                    "The Linux environment is not installed. Install it in Linux environment settings first.",
                ),
            )
            McpConnectionStatusStore.update(server.id, McpConnectionStatus.Failed(failure.message.orEmpty()))
            throw failure
        }
        McpConnectionStatusStore.update(server.id, McpConnectionStatus.Connecting)
        appendLog(server.id, "--- start: " + McpStdioConfigs.describeForLog(config))
        val terminalEnvironment = distribution.terminalEnvironment
        val process = supervisor.startShellProcess(
            identity = TerminalRuntime.defaultIdentity(terminalEnvironment, rootfs),
            command = McpStdioConfigs.launchScript(config),
            mergeStderr = false,
            environment = terminalEnvironment,
            linuxRootfsPath = rootfs,
            linuxSharedMounts = SharedFolderMounts.current(),
        ) ?: run {
            val failure = McpStdioException(
                AppStrings.get(R.string.maple_mcp_stdio_start_failed, "The server process could not be started."),
            )
            McpConnectionStatusStore.update(server.id, McpConnectionStatus.Failed(failure.message.orEmpty()))
            throw failure
        }
        thread(isDaemon = true, name = "mcp-stdio-stderr") {
            runCatching {
                process.errorStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line -> recordStderr(server.id, line) }
                }
            }
        }
        val holder = arrayOfNulls<Entry>(1)
        val connection = McpStdioConnection(
            input = process.inputStream,
            output = process.outputStream,
            onLog = { line -> appendLog(server.id, "[stdout] $line") },
            onClosed = { _ -> holder[0]?.let(::onExited) },
            threadName = "mcp-stdio-${server.id.take(8)}",
        )
        connection.start()
        val protocolVersion = try {
            val result = connection.request(
                method = "initialize",
                params = JSONObject()
                    .put("protocolVersion", McpProtocolMode.LEGACY)
                    .put("capabilities", JSONObject())
                    .put(
                        "clientInfo",
                        JSONObject().put("name", MapleBrand.APP_NAME).put("version", McpHttpClient.CLIENT_VERSION),
                    ),
                timeoutMs = INITIALIZE_TIMEOUT_MS,
            )
            val version = result.optString("protocolVersion")
            if (version !in McpHttpClient.SUPPORTED_LEGACY_PROTOCOL_VERSIONS) {
                throw McpResponseException(
                    AppStrings.get(R.string.mcp_err_unsupported_protocol, "MCP 服务器返回了不支持的协议版本"),
                )
            }
            connection.notify("notifications/initialized")
            version
        } catch (failure: IOException) {
            connection.close()
            supervisor.terminateAndReap(process)
            supervisor.unregisterProcess(process)
            // 给 stderr 读线程一点时间把进程最后的输出写进来，失败原因才完整。
            runCatching { Thread.sleep(200) }
            val tail = stderrTail(server.id, FAILURE_TAIL_LINES)
            val reason = McpFailureText.describe(failure)
            appendLog(server.id, "--- start failed: $reason")
            McpConnectionStatusStore.update(server.id, McpConnectionStatus.Failed(reason, tail))
            throw McpStdioException(reason, tail)
        }
        val entry = Entry(
            server = server,
            generation = generation,
            state = McpStdioSessionState(
                configuration = McpStdioConfigs.fingerprint(config, distribution.wireName),
                rootfsPath = rootfs,
                startedAt = System.currentTimeMillis(),
            ),
            process = process,
            connection = connection,
            protocolVersion = protocolVersion,
        )
        holder[0] = entry
        entries[server.id] = entry
        // 握手完成前退出的进程按启动失败清理，由调用方决定是否重试。
        if (!connection.isOpen) {
            stopLocked(server.id, idle = false, report = false, invalidate = false)
            throw McpStdioException(exitedMessage(), stderrTail(server.id, FAILURE_TAIL_LINES))
        }
        McpConnectionStatusStore.markConnected(server.id)
        return entry
    }

    private fun onExited(entry: Entry) {
        val serverId = entry.server.id
        synchronized(lockFor(serverId)) {
            if (entry.stopping || !lifecycleFor(serverId).isCurrent(entry.generation) ||
                !entry.exitHandled.compareAndSet(false, true) || !entries.remove(serverId, entry)
            ) return
        }
        runCatching { supervisor.terminateAndReap(entry.process) }
        supervisor.unregisterProcess(entry.process)
        runCatching { Thread.sleep(200) }
        synchronized(lockFor(serverId)) {
            if (!lifecycleFor(serverId).isCurrent(entry.generation)) return
            appendLog(serverId, "--- process exited")
            scheduleRestart(
                entry.server,
                entry.generation,
                exitedMessage(),
                stableRun = System.currentTimeMillis() - entry.state.startedAt >= STABLE_RUN_MS,
            )
        }
    }

    /** 崩溃后按退避重启；超过次数时标记失败并附上最后几行 stderr。 */
    private fun scheduleRestart(
        server: McpServerSetting,
        generation: McpStdioLifecycle.Generation,
        reason: String,
        stableRun: Boolean = false,
    ) {
        val retry = lifecycleFor(server.id).nextRetry(generation, stableRun) ?: return
        val attempt = retry.attempt
        if (attempt > MAX_RESTARTS) {
            McpConnectionStatusStore.update(
                server.id,
                McpConnectionStatus.Failed(reason, stderrTail(server.id, FAILURE_TAIL_LINES)),
            )
            return
        }
        McpConnectionStatusStore.update(server.id, McpConnectionStatus.Retrying(attempt, MAX_RESTARTS, reason))
        val delayMs = McpHttpClient.BASE_RETRY_DELAY_MS shl (attempt - 1)
        val task = Runnable {
            synchronized(lockFor(server.id)) {
                // 期间已被手动停止、重启或按需启动时不再重复。
                if (!entries.containsKey(server.id) && lifecycleFor(server.id).isCurrent(retry)) {
                    try {
                        startLocked(server, generation)
                    } catch (failure: IOException) {
                        scheduleRestart(server, generation, McpFailureText.describe(failure))
                    }
                }
            }
        }
        scheduler.schedule(task, delayMs, TimeUnit.MILLISECONDS)
    }

    private fun stopLocked(serverId: String, idle: Boolean, report: Boolean = true, invalidate: Boolean = true) {
        if (invalidate) lifecycleFor(serverId).beginGeneration()
        val entry = entries.remove(serverId)
        if (entry != null) {
            entry.stopping = true
            entry.connection.close()
            runCatching { supervisor.terminateAndReap(entry.process) }
            supervisor.unregisterProcess(entry.process)
            appendLog(serverId, if (idle) "--- stopped after idle timeout" else "--- stopped")
        }
        if (report && (entry != null || McpConnectionStatusStore.get(serverId) !is McpConnectionStatus.Idle)) {
            McpConnectionStatusStore.update(serverId, McpConnectionStatus.Stopped(idle))
        }
    }

    private fun stopIdle() {
        entries.values.toList().forEach { entry ->
            synchronized(lockFor(entry.server.id)) {
                if (entries[entry.server.id] === entry && entry.state.isIdle(
                        now = System.currentTimeMillis(),
                        timeoutMs = IDLE_TIMEOUT_MS,
                        inFlight = entry.connection.inFlight,
                    )
                ) {
                    stopLocked(entry.server.id, idle = true)
                }
            }
        }
    }

    private fun recordStderr(serverId: String, line: String) {
        val bounded = line.take(LOG_LINE_CHARS)
        val tail = stderrTails.getOrPut(serverId) { ArrayDeque() }
        synchronized(tail) {
            tail.addLast(bounded)
            while (tail.size > STDERR_TAIL_LINES) tail.removeFirst()
        }
        appendLog(serverId, bounded)
    }

    private fun stderrTail(serverId: String, lines: Int): List<String> {
        val tail = stderrTails[serverId] ?: return emptyList()
        return synchronized(tail) { tail.toList().takeLast(lines) }
    }

    private val logLocks = ConcurrentHashMap<String, Any>()

    private fun logLock(serverId: String): Any = logLocks.getOrPut(serverId) { Any() }

    private fun logFile(serverId: String): File? {
        val context = appContext ?: return null
        val safeName = serverId.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "server" }
        return File(File(context.filesDir, "mcp-stdio-logs"), "$safeName.log")
    }

    private fun appendLog(serverId: String, line: String) {
        val file = logFile(serverId) ?: return
        synchronized(logLock(serverId)) {
            runCatching {
                file.parentFile?.mkdirs()
                val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                file.appendText("$stamp $line\n", Charsets.UTF_8)
                if (file.length() > MAX_LOG_BYTES) trimLog(file)
            }
        }
        bumpLogRevision(serverId)
    }

    /** 日志超过上限时保留后一半。 */
    private fun trimLog(file: File) {
        val keep = MAX_LOG_BYTES / 2
        val bytes = RandomAccessFile(file, "r").use { access ->
            val start = (access.length() - keep).coerceAtLeast(0L)
            access.seek(start)
            ByteArray((access.length() - start).toInt()).also(access::readFully)
        }
        val text = String(bytes, Charsets.UTF_8).substringAfter('\n')
        file.writeText(text, Charsets.UTF_8)
    }

    private fun bumpLogRevision(serverId: String) {
        _logRevisions.update { it + (serverId to ((it[serverId] ?: 0L) + 1L)) }
    }

    private fun lockFor(serverId: String): Any = locks.getOrPut(serverId) { Any() }

    private fun lifecycleFor(serverId: String): McpStdioLifecycle = lifecycles.getOrPut(serverId) { McpStdioLifecycle() }

    private fun launchEnvironment(server: McpServerSetting): LaunchEnvironment {
        val context = appContext ?: throw McpStdioException(notReadyMessage())
        val distribution = BuiltinReaMcp.distribution(server) ?: LinuxEnvironmentSettingsRepository.current(context)
        val backend = BuiltinReaMcp.backend(server) ?: LinuxEnvironmentSettingsRepository.backend(context, distribution)
        return LaunchEnvironment(
            distribution,
            LinuxEnvironmentPaths.rootfsDir(context, distribution, backend).absolutePath,
        )
    }

    private fun notReadyMessage(): String =
        AppStrings.get(R.string.maple_mcp_stdio_start_failed, "The server process could not be started.")

    private fun invalidConfigMessage(): String =
        AppStrings.get(R.string.maple_mcp_stdio_config_invalid, "The launch settings are incomplete. Check the command and try again.")

    private fun exitedMessage(): String =
        AppStrings.get(R.string.maple_mcp_stdio_exited, "The server process exited.")
}
