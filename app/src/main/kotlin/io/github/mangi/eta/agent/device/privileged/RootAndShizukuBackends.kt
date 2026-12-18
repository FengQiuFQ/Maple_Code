package io.github.mangi.eta.agent.device.privileged

import android.content.Context
import android.content.pm.PackageManager
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.root.describeRootFailure
import io.github.mangi.eta.core.AndroidAgentLogger
import rikka.shizuku.Shizuku

/** Root：复用已有的 su 执行器与失败说明。 */
internal class RootPrivilegedBackend(private val context: Context) : PrivilegedBackend {
    override val kind = PrivilegedKind.ROOT

    override fun isReady(): Boolean = RootAccess.isGranted

    override fun identity(): PrivilegedIdentity? = if (isReady()) PrivilegedIdentity(kind, 0) else null

    override fun exec(command: String, timeoutMs: Long, maxOutputBytes: Int, controller: AgentRunController?): PrivilegedShellResult {
        controller?.throwIfCancelled()
        val result = BoundedRootCommandExecutor(AndroidAgentLogger, maxTimeoutMillis = 60_000L).use { executor ->
            val binding = controller?.register { executor.close() }
            try {
                controller?.throwIfCancelled()
                executor.execute(command, timeoutMillis = timeoutMs, maxOutputBytes = maxOutputBytes)
            } catch (failure: Exception) {
                controller?.throwIfCancelled()
                throw failure
            } finally {
                binding?.close()
            }
        }
        controller?.throwIfCancelled()
        val executed = result.errorCode.isBlank()
        return PrivilegedShellResult(
            exitCode = if (executed && !result.timedOut) result.exitCode else null,
            stdout = result.stdout,
            stderr = result.stderr,
            timedOut = result.timedOut,
            truncated = result.truncated,
            error = if (executed) null else describeRootFailure(context, result),
        )
    }
}

/** Shizuku 的当前状态，连接页只显示下一步需要做的事。 */
internal enum class ShizukuStatus { NOT_INSTALLED, NOT_RUNNING, PERMISSION_NEEDED, PERMISSION_DENIED, READY }

/**
 * Shizuku / Sui：用户在 Shizuku（或 Sui 模块）里授权后，命令以 Shizuku 服务的身份执行，
 * 可能是 shell（uid 2000）或 root（uid 0），以 [identity] 实际读到的为准。
 */
internal class ShizukuPrivilegedBackend(private val context: Context) : PrivilegedBackend {
    override val kind = PrivilegedKind.SHIZUKU

    fun status(): ShizukuStatus {
        val binderAlive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!binderAlive) {
            val installed = runCatching {
                context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, PackageManager.PackageInfoFlags.of(0))
                true
            }.getOrDefault(false)
            return if (installed) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        if (runCatching { Shizuku.isPreV11() }.getOrDefault(true)) return ShizukuStatus.NOT_RUNNING
        val granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (granted) return ShizukuStatus.READY
        val denied = runCatching { Shizuku.shouldShowRequestPermissionRationale() }.getOrDefault(false)
        return if (denied) ShizukuStatus.PERMISSION_DENIED else ShizukuStatus.PERMISSION_NEEDED
    }

    override fun isReady(): Boolean = status() == ShizukuStatus.READY

    override fun identity(): PrivilegedIdentity? =
        if (isReady()) runCatching { PrivilegedIdentity(kind, Shizuku.getUid()) }.getOrNull() else null

    /** 弹出 Shizuku 的授权框；结果通过 [Shizuku.addRequestPermissionResultListener] 回来。 */
    fun requestPermission(onResult: (Boolean) -> Unit) {
        val listener = object : Shizuku.OnRequestPermissionResultListener {
            override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                if (requestCode != REQUEST_CODE) return
                runCatching { Shizuku.removeRequestPermissionResultListener(this) }
                onResult(grantResult == PackageManager.PERMISSION_GRANTED)
            }
        }
        runCatching {
            Shizuku.addRequestPermissionResultListener(listener)
            Shizuku.requestPermission(REQUEST_CODE)
        }.onFailure {
            runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
            onResult(false)
        }
    }

    override fun exec(command: String, timeoutMs: Long, maxOutputBytes: Int, controller: AgentRunController?): PrivilegedShellResult {
        controller?.throwIfCancelled()
        if (!isReady()) {
            return PrivilegedShellResult(null, "", "", timedOut = false, truncated = false, error = NOT_READY)
        }
        val process = runCatching { startProcess(command) }.getOrElse { failure ->
            val reason = (failure.cause ?: failure).message ?: failure.javaClass.simpleName
            return PrivilegedShellResult(null, "", "", timedOut = false, truncated = false, error = reason)
        }
        return BoundedProcessReader.run(process, timeoutMs, maxOutputBytes, controller)
    }

    /** Keeps shell and virtual-display process startup on the same granted Shizuku connection. */
    fun startProcess(command: String): Process {
        check(isReady()) { NOT_READY }
        // API 13 keeps newProcess internal; resolve its exact signature rather than shelling out to su.
        return run {
            val stringArray: Class<*> = arrayOf<String>().javaClass
            val method = Class.forName("rikka.shizuku.Shizuku").getDeclaredMethod(
                "newProcess",
                stringArray,
                stringArray,
                String::class.java,
            )
            method.isAccessible = true
            method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
        private const val REQUEST_CODE = 4_711
        private const val NOT_READY = "Shizuku not authorized"

        /** Sui 以 Magisk/KernelSU 模块提供同一套接口；有则初始化，没有不影响 Shizuku。 */
        fun initSui(context: Context) {
            runCatching {
                Class.forName("rikka.sui.Sui")
                    .getMethod("init", String::class.java)
                    .invoke(null, context.packageName)
            }
        }
    }
}
