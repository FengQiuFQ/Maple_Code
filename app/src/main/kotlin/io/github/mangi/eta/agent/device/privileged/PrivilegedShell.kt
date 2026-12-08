package io.github.mangi.eta.agent.device.privileged

import io.github.mangi.eta.agent.runtime.AgentRunController
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 提权连接方式。 */
internal enum class PrivilegedKind(val wire: String) {
    ROOT("root"), SHIZUKU("shizuku");

    companion object {
        fun fromWire(value: String?): PrivilegedKind? = entries.firstOrNull { it.wire == value }
    }
}

/** 命令实际以谁的身份执行：shell 是 uid 2000，root 是 uid 0。 */
internal data class PrivilegedIdentity(val kind: PrivilegedKind, val uid: Int) {
    val isRoot: Boolean get() = uid == 0
}

internal data class PrivilegedShellResult(
    val exitCode: Int?,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean,
    val truncated: Boolean,
    /** 命令没能执行时的原因（连接断开、授权失效等）；执行了则为 null。 */
    val error: String? = null,
) {
    val ok: Boolean get() = error == null && !timedOut && exitCode == 0
}

internal interface PrivilegedBackend {
    val kind: PrivilegedKind
    fun isReady(): Boolean
    fun identity(): PrivilegedIdentity?
    fun exec(command: String, timeoutMs: Long, maxOutputBytes: Int, controller: AgentRunController? = null): PrivilegedShellResult
}

/** 读取一个进程的标准输出与标准错误，合计不超过上限，超时即结束进程。 */
internal object BoundedProcessReader {
    fun run(process: Process, timeoutMs: Long, maxOutputBytes: Int, controller: AgentRunController? = null): PrivilegedShellResult {
        val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "maple-privileged-io").apply { isDaemon = true } }
        val half = (maxOutputBytes / 2).coerceAtLeast(1)
        val binding = controller?.register { terminate(process) }
        try {
            controller?.throwIfCancelled()
            runCatching { process.outputStream.close() }
            val stdout = pool.submit<Pair<String, Boolean>> { process.inputStream.readBounded(half) }
            val stderr = pool.submit<Pair<String, Boolean>> { process.errorStream.readBounded(half) }
            val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) terminate(process)
            controller?.throwIfCancelled()
            val out = runCatching { stdout.get(1_500, TimeUnit.MILLISECONDS) }.getOrDefault("" to false)
            val err = runCatching { stderr.get(1_500, TimeUnit.MILLISECONDS) }.getOrDefault("" to false)
            controller?.throwIfCancelled()
            return PrivilegedShellResult(
                exitCode = if (finished) runCatching { process.exitValue() }.getOrNull() else null,
                stdout = out.first,
                stderr = err.first,
                timedOut = !finished,
                truncated = out.second || err.second,
            )
        } finally {
            binding?.close()
            terminate(process)
            pool.shutdownNow()
        }
    }

    private fun terminate(process: Process) {
        runCatching { process.destroy() }
        if (runCatching { process.isAlive }.getOrDefault(false)) runCatching { process.destroyForcibly() }
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
    }

    fun InputStream.readBounded(limit: Int): Pair<String, Boolean> {
        val collected = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        var truncated = false
        while (true) {
            val read = runCatching { read(buffer) }.getOrDefault(-1)
            if (read < 0) break
            val remaining = limit - collected.size()
            if (remaining > 0) collected.write(buffer, 0, minOf(read, remaining))
            if (read > remaining) truncated = true
        }
        return collected.toString(Charsets.UTF_8.name()) to truncated
    }
}
