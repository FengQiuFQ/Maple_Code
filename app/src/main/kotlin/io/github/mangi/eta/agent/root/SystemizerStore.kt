package io.github.mangi.eta.agent.root

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.text.format.Formatter
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedRootCommandExecutor
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** 与 BoundedRootCommandExecutor 的默认等待时间一致（它的常量不对外公开）。 */
private const val ROOT_DEFAULT_TIMEOUT_MS = 8_000L

/** 可转换为系统应用的目标。包名在运行时取得，不写死本应用包名。 */
internal enum class SystemizerTarget {
    MAPLE_CODE,
    GOOGLE_APP;

    fun packageName(context: Context): String = when (this) {
        MAPLE_CODE -> context.packageName
        GOOGLE_APP -> GOOGLE_APP_PACKAGE
    }

    companion object {
        const val GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox"
    }
}

internal enum class SystemizerPhase {
    /** 正在读取包信息或探测 Root 管理器。 */
    CHECKING,

    /** 目标应用没有安装。 */
    APP_MISSING,

    /** 目标应用已经是系统应用。 */
    ALREADY_SYSTEM,

    /** 没有 Root 授权，无法探测或安装。 */
    ROOT_REQUIRED,

    /** 没有找到 Magisk、KernelSU 或 APatch。 */
    NO_MANAGER,

    /** KernelSU 没有已启用的元模块，模块里的 system 文件不一定会被挂载。 */
    METAMODULE_MISSING,

    /** 可以安装。 */
    READY,

    /** 正在打包模块。 */
    BUILDING,

    /** Root 管理器正在安装模块。 */
    INSTALLING,

    /** 模块已安装，等待重启生效。 */
    PENDING_REBOOT,

    /** 模块已安装但被停用。 */
    MODULE_DISABLED,

    /** 模块已标记移除，等待重启。 */
    PENDING_REMOVAL,

    /** 模块已在生效位置，但应用仍是用户应用：system 目录没有被挂载。 */
    MODULE_NOT_MOUNTED,

    /** 正在移除模块。 */
    REMOVING,

    /** 探测、打包或安装失败，[SystemizerState.reason] 是真实原因。 */
    FAILED,
}

internal data class SystemizerState(
    val phase: SystemizerPhase = SystemizerPhase.CHECKING,
    val appLabel: String = "",
    val manager: RootManagerInfo? = null,
    val moduleState: SystemizerModuleState = SystemizerModuleState.NONE,
    val rootStatus: RootAccessStatus? = null,
    val copiedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val reason: String = "",
    val log: String = "",
) {
    val busy: Boolean
        get() = phase == SystemizerPhase.CHECKING ||
            phase == SystemizerPhase.BUILDING ||
            phase == SystemizerPhase.INSTALLING ||
            phase == SystemizerPhase.REMOVING

    val canInstall: Boolean
        get() = phase == SystemizerPhase.READY ||
            phase == SystemizerPhase.METAMODULE_MISSING ||
            phase == SystemizerPhase.MODULE_NOT_MOUNTED ||
            (phase == SystemizerPhase.FAILED && manager != null)

    val canRemove: Boolean
        get() = !busy && (
            moduleState == SystemizerModuleState.INSTALLED ||
                moduleState == SystemizerModuleState.PENDING_INSTALL ||
                moduleState == SystemizerModuleState.DISABLED
            )
}

/**
 * 系统应用转换：在应用缓存里打包 Magisk/KernelSU 模块，再交给 Root 管理器安装。
 * 状态由应用级单例持有，离开页面不会中断安装；所有 Root 命令都经 [BoundedRootCommandExecutor]。
 */
internal object SystemizerStore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val operations = HashMap<SystemizerTarget, Job>()
    private val refreshes = HashMap<SystemizerTarget, Job>()
    private val mutableStates = MutableStateFlow(SystemizerTarget.entries.associateWith { SystemizerState() })
    val states: StateFlow<Map<SystemizerTarget, SystemizerState>> = mutableStates.asStateFlow()

    private const val PROBE_TIMEOUT_MS = 15_000L
    private const val POLL_INTERVAL_MS = 800L
    private const val INSTALL_LIMIT_MS = 10 * 60_000L
    private const val MAX_POLL_FAILURES = 3
    private const val SPACE_MARGIN_BYTES = 32L * 1024L * 1024L
    private const val PROGRESS_STEP_BYTES = 2L * 1024L * 1024L
    private const val COPY_BUFFER_BYTES = 256 * 1024

    /**
     * 重新读取状态。[showProgress] 为 true 时先切到检查中（用户主动重试）；
     * 回到页面时的静默刷新保留当前内容，结果回来后原位替换。
     */
    fun refresh(context: Context, target: SystemizerTarget, showProgress: Boolean = false) {
        val appContext = context.applicationContext
        launchRefresh(target) {
            if (showProgress) publish(target) { it.copy(phase = SystemizerPhase.CHECKING, reason = "") }
            val inspected = inspect(appContext, target, state(target))
            publish(target) { inspected }
        }
    }

    fun refreshAll(context: Context, showProgress: Boolean = false) {
        SystemizerTarget.entries.forEach { refresh(context, it, showProgress) }
    }

    fun install(context: Context, target: SystemizerTarget) {
        val appContext = context.applicationContext
        launchOperation(target) {
            publish(target) { it.copy(phase = SystemizerPhase.CHECKING, reason = "") }
            val inspected = inspect(appContext, target, state(target))
            val manager = inspected.manager
            if (!inspected.canInstall || manager == null) {
                publish(target) { inspected }
                return@launchOperation
            }
            runInstall(appContext, target, manager, inspected)
        }
    }

    fun remove(context: Context, target: SystemizerTarget) {
        val appContext = context.applicationContext
        launchOperation(target) {
            val moduleId = SystemizerModule.moduleId(target.packageName(appContext))
            publish(target) { it.copy(phase = SystemizerPhase.REMOVING, reason = "") }
            val result = rootExecute(SystemizerModule.removeScript(moduleId))
            val inspected = inspect(appContext, target, state(target))
            publish(target) {
                if (result.ok) inspected
                else inspected.copy(phase = SystemizerPhase.FAILED, reason = describeFailure(appContext, result))
            }
        }
    }

    /** 立即重启设备；返回 null 表示命令已发出，否则是失败原因。 */
    suspend fun reboot(context: Context): String? {
        val result = runInterruptible(Dispatchers.IO) { rootExecute(SystemizerModule.REBOOT_COMMAND) }
        return if (result.ok) null else describeFailure(context.applicationContext, result)
    }

    private fun state(target: SystemizerTarget): SystemizerState =
        mutableStates.value[target] ?: SystemizerState()

    private fun publish(target: SystemizerTarget, transform: (SystemizerState) -> SystemizerState) {
        mutableStates.update { current ->
            current + (target to transform(current[target] ?: SystemizerState()))
        }
    }

    private fun launchRefresh(target: SystemizerTarget, block: suspend CoroutineScope.() -> Unit) {
        synchronized(lock) {
            if (operations[target]?.isActive == true || refreshes[target]?.isActive == true) return
            refreshes[target] = scope.launch(block = block)
        }
    }

    /** 安装与移除互斥；正在进行的静默刷新先完成，再开始操作，点击不会被吞掉。 */
    private fun launchOperation(target: SystemizerTarget, block: suspend CoroutineScope.() -> Unit) {
        synchronized(lock) {
            if (operations[target]?.isActive == true) return
            val pendingRefresh = refreshes[target]
            operations[target] = scope.launch {
                pendingRefresh?.join()
                block()
            }
        }
    }

    private fun rootExecute(
        command: String,
        timeoutMillis: Long = ROOT_DEFAULT_TIMEOUT_MS,
        maxOutputBytes: Int = 32 * 1024,
        input: ByteArray? = null,
    ): BoundedRootCommandExecutor.Result =
        BoundedRootCommandExecutor(AndroidAgentLogger).use { executor ->
            executor.execute(command, timeoutMillis, maxOutputBytes, input)
        }

    private fun packageInfo(context: Context, packageName: String): PackageInfo? = try {
        context.packageManager.getPackageInfo(
            packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()),
        )
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun isSystemApp(info: ApplicationInfo): Boolean =
        (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0

    /** 读取真实状态：包信息、Root 授权、Root 管理器与模块标记。 */
    private suspend fun inspect(
        context: Context,
        target: SystemizerTarget,
        previous: SystemizerState,
    ): SystemizerState {
        val packageName = target.packageName(context)
        val info = packageInfo(context, packageName)
        val application = info?.applicationInfo
            ?: return SystemizerState(phase = SystemizerPhase.APP_MISSING)
        val label = context.packageManager.getApplicationLabel(application).toString()
        val system = isSystemApp(application)
        val root = RootAccess.state.value
        if (!root.isGranted) {
            return SystemizerState(
                phase = when {
                    system -> SystemizerPhase.ALREADY_SYSTEM
                    root.isChecking -> SystemizerPhase.CHECKING
                    else -> SystemizerPhase.ROOT_REQUIRED
                },
                appLabel = label,
                rootStatus = root.status,
                log = previous.log,
            )
        }
        val moduleId = SystemizerModule.moduleId(packageName)
        val result = runInterruptible {
            rootExecute(SystemizerModule.probeScript(moduleId), timeoutMillis = PROBE_TIMEOUT_MS)
        }
        if (!result.ok) {
            return if (result.errorCode == "ROOT_REQUIRED") {
                SystemizerState(
                    phase = if (system) SystemizerPhase.ALREADY_SYSTEM else SystemizerPhase.ROOT_REQUIRED,
                    appLabel = label,
                    rootStatus = RootAccess.state.value.status,
                )
            } else {
                SystemizerState(
                    phase = SystemizerPhase.FAILED,
                    appLabel = label,
                    reason = describeFailure(context, result),
                    log = (result.stdout + "\n" + result.stderr).trim(),
                )
            }
        }
        val probe = SystemizerModule.parseProbe(result.stdout)
        val phase = when {
            probe.moduleState == SystemizerModuleState.PENDING_REMOVAL -> SystemizerPhase.PENDING_REMOVAL
            probe.moduleState == SystemizerModuleState.PENDING_INSTALL -> SystemizerPhase.PENDING_REBOOT
            probe.moduleState == SystemizerModuleState.DISABLED -> SystemizerPhase.MODULE_DISABLED
            system -> SystemizerPhase.ALREADY_SYSTEM
            probe.moduleState == SystemizerModuleState.INSTALLED -> SystemizerPhase.MODULE_NOT_MOUNTED
            probe.manager == null -> SystemizerPhase.NO_MANAGER
            probe.manager.needsMetamodule -> SystemizerPhase.METAMODULE_MISSING
            else -> SystemizerPhase.READY
        }
        return SystemizerState(
            phase = phase,
            appLabel = label,
            manager = probe.manager,
            moduleState = probe.moduleState,
            rootStatus = RootAccessStatus.GRANTED,
            log = if (phase == SystemizerPhase.PENDING_REBOOT) previous.log else "",
        )
    }

    private suspend fun runInstall(
        context: Context,
        target: SystemizerTarget,
        manager: RootManagerInfo,
        inspected: SystemizerState,
    ) {
        val packageName = target.packageName(context)
        val moduleId = SystemizerModule.moduleId(packageName)
        val workDir = File(File(context.cacheDir, "systemizer"), moduleId)
        val zip = File(workDir, "$moduleId.zip")
        fun fail(reason: String, log: String = "") {
            publish(target) {
                inspected.copy(phase = SystemizerPhase.FAILED, reason = reason, log = log)
            }
        }
        try {
            val info = packageInfo(context, packageName)
            val application = info?.applicationInfo
            if (info == null || application == null) {
                publish(target) { SystemizerState(phase = SystemizerPhase.APP_MISSING) }
                return
            }
            val sources = moduleSources(packageName, application)
            sources.firstOrNull { !it.second.canRead() }?.let { (_, file) ->
                fail(context.getString(R.string.maple_system_systemizer_reason_unreadable, file.absolutePath))
                return
            }
            val totalBytes = sources.sumOf { it.second.length() }
            publish(target) {
                inspected.copy(
                    phase = SystemizerPhase.BUILDING,
                    copiedBytes = 0L,
                    totalBytes = totalBytes,
                    reason = "",
                    log = "",
                )
            }
            if (!workDir.isDirectory && !workDir.mkdirs()) {
                fail(
                    context.getString(
                        R.string.maple_system_systemizer_reason_build,
                        context.getString(R.string.maple_system_workspace_private_unavailable, workDir.absolutePath),
                    ),
                )
                return
            }
            workDir.listFiles().orEmpty().forEach { it.delete() }
            val available = workDir.usableSpace
            if (available < totalBytes + SPACE_MARGIN_BYTES) {
                fail(
                    context.getString(
                        R.string.maple_system_systemizer_reason_space,
                        Formatter.formatShortFileSize(context, totalBytes + SPACE_MARGIN_BYTES),
                        Formatter.formatShortFileSize(context, available),
                    ),
                )
                return
            }
            val texts = listOf(
                "module.prop" to SystemizerModule.moduleProp(
                    packageName = packageName,
                    label = inspected.appLabel,
                    versionName = info.versionName,
                    versionCode = info.longVersionCode,
                ),
                "META-INF/com/google/android/update-binary" to SystemizerModule.UPDATE_BINARY,
                "META-INF/com/google/android/updater-script" to SystemizerModule.UPDATER_SCRIPT,
                SystemizerModule.permissionsEntry(packageName) to SystemizerModule.privappPermissionsXml(
                    packageName,
                    privilegedPermissions(context, info),
                ),
            )
            try {
                writeModuleZip(zip, texts, sources) { copied ->
                    publish(target) { it.copy(copiedBytes = copied) }
                }
            } catch (failure: IOException) {
                fail(
                    context.getString(
                        R.string.maple_system_systemizer_reason_build,
                        failure.message?.takeIf { it.isNotBlank() }
                            ?: context.getString(R.string.maple_system_reason_io_unknown),
                    ),
                )
                return
            }

            publish(target) { it.copy(phase = SystemizerPhase.INSTALLING, copiedBytes = totalBytes, log = "") }
            val start = runInterruptible {
                rootExecute(
                    SystemizerModule.startInstallScript(moduleId),
                    input = SystemizerModule.installScriptBody(
                        moduleId,
                        manager.installCommand(zip.absolutePath),
                    ).toByteArray(),
                )
            }
            if (!start.ok || !start.stdout.contains("started")) {
                fail(
                    context.getString(
                        R.string.maple_system_systemizer_reason_not_started,
                        describeFailure(context, start),
                    ),
                    (start.stdout + "\n" + start.stderr).trim(),
                )
                return
            }
            val outcome = pollInstall(context, target, moduleId)
            runInterruptible { rootExecute(SystemizerModule.cleanupScript(moduleId)) }
            when {
                outcome == null -> fail(
                    context.getString(R.string.maple_system_systemizer_reason_install_timeout, INSTALL_LIMIT_MS / 60_000L),
                    state(target).log,
                )
                outcome.exitCode == 0 -> {
                    val after = inspect(context, target, state(target).copy(log = outcome.log))
                    when {
                        // 复查本身失败时，安装命令的成功结果仍然成立。
                        after.phase == SystemizerPhase.FAILED -> publish(target) {
                            after.copy(
                                phase = SystemizerPhase.PENDING_REBOOT,
                                manager = manager,
                                moduleState = SystemizerModuleState.PENDING_INSTALL,
                                reason = "",
                                log = outcome.log,
                            )
                        }
                        after.moduleState == SystemizerModuleState.NONE -> fail(
                            context.getString(R.string.maple_system_systemizer_reason_not_found),
                            outcome.log,
                        )
                        else -> publish(target) { after.copy(log = outcome.log) }
                    }
                }
                else -> fail(
                    installFailureReason(context, outcome),
                    if (outcome.exitCode == null) state(target).log else outcome.log,
                )
            }
        } finally {
            zip.delete()
        }
    }

    /** 轮询后台安装进程；返回 null 表示超出时限。 */
    private suspend fun pollInstall(
        context: Context,
        target: SystemizerTarget,
        moduleId: String,
    ): SystemizerModule.PollResult? {
        val deadline = System.currentTimeMillis() + INSTALL_LIMIT_MS
        var failures = 0
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val result = runInterruptible { rootExecute(SystemizerModule.pollScript(moduleId)) }
            if (!result.ok) {
                failures += 1
                if (failures >= MAX_POLL_FAILURES) {
                    return SystemizerModule.PollResult(
                        finished = true,
                        exitCode = null,
                        log = context.getString(
                            R.string.maple_system_systemizer_reason_poll,
                            describeFailure(context, result),
                        ),
                    )
                }
                continue
            }
            failures = 0
            val poll = SystemizerModule.parsePoll(result.stdout)
            if (poll.log.isNotEmpty()) publish(target) { it.copy(log = poll.log) }
            if (poll.finished) return poll
        }
        return null
    }

    private fun installFailureReason(context: Context, outcome: SystemizerModule.PollResult): String {
        val code = outcome.exitCode
            ?: return outcome.log.ifBlank { context.getString(R.string.maple_system_systemizer_reason_unknown) }
        val line = SystemizerModule.lastMeaningfulLine(outcome.log)
        return if (line == null) {
            context.getString(R.string.maple_system_systemizer_reason_exit_no_output, code)
        } else {
            context.getString(R.string.maple_system_systemizer_reason_exit, code, line)
        }
    }

    private fun moduleSources(packageName: String, application: ApplicationInfo): List<Pair<String, File>> =
        buildList {
            add(SystemizerModule.apkEntry(packageName) to File(application.sourceDir))
            application.splitSourceDirs.orEmpty().forEach { path ->
                val file = File(path)
                add(SystemizerModule.splitEntry(packageName, file.name) to file)
            }
            // 系统分区里的应用不会再解压原生库；已解压的库随 APK 一起放进 lib/<isa>/。
            val libraryDir = application.nativeLibraryDir?.let { File(it) }
            if (libraryDir != null && libraryDir.isDirectory) {
                libraryDir.listFiles().orEmpty().filter(File::isFile).sortedBy(File::getName).forEach { library ->
                    add(SystemizerModule.nativeLibraryEntry(packageName, libraryDir.name, library.name) to library)
                }
            }
        }

    /** 应用实际申请、且在本机定义为 privileged 的权限。 */
    private fun privilegedPermissions(context: Context, info: PackageInfo): List<String> {
        val packageManager = context.packageManager
        return info.requestedPermissions.orEmpty().filter { name ->
            val permission = try {
                packageManager.getPermissionInfo(name, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            permission != null && (permission.protectionFlags and PermissionInfo.PROTECTION_FLAG_PRIVILEGED) != 0
        }
    }

    private suspend fun writeModuleZip(
        zip: File,
        texts: List<Pair<String, String>>,
        sources: List<Pair<String, File>>,
        onProgress: (Long) -> Unit,
    ) {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var copied = 0L
        var reported = 0L
        ZipOutputStream(BufferedOutputStream(FileOutputStream(zip), COPY_BUFFER_BYTES)).use { output ->
            // APK 本身已压缩，存储级别足够，也让 Root 管理器解包更快。
            output.setLevel(Deflater.NO_COMPRESSION)
            texts.forEach { (entry, text) ->
                output.putNextEntry(ZipEntry(entry))
                output.write(text.toByteArray())
                output.closeEntry()
            }
            sources.forEach { (entry, file) ->
                output.putNextEntry(ZipEntry(entry))
                file.inputStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (copied - reported >= PROGRESS_STEP_BYTES) {
                            reported = copied
                            onProgress(copied)
                        }
                    }
                }
                output.closeEntry()
            }
        }
        onProgress(copied)
    }

    private fun describeFailure(context: Context, result: BoundedRootCommandExecutor.Result): String =
        describeRootFailure(context, result)
}
