package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import android.os.Build
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import kotlin.coroutines.coroutineContext
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.shellQuote

internal enum class AlpineEnvironmentState {
    NOT_INSTALLED,
    BASE_READY,
    READY,
}

internal data class AlpineEnvironmentStatus(
    val state: AlpineEnvironmentState,
    val version: String? = null,
)

internal enum class AlpineInstallStage {
    CHECKING,
    DOWNLOADING,
    EXTRACTING,
    INSTALLING_TOOLS,
    COMPLETE,
}

internal data class AlpineInstallProgress(
    val stage: AlpineInstallStage,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    /** 免 Root 解包时已处理的归档条目数；Root 方式由 busybox tar 一次解完，不上报。 */
    val extractedEntries: Long = 0,
)

internal sealed interface AlpineInstallResult {
    data object AlreadyReady : AlpineInstallResult
    data class BaseInstalled(val version: String) : AlpineInstallResult
    data class ToolsInstalled(val version: String) : AlpineInstallResult
    data object BaseNotInstalled : AlpineInstallResult
    data class UnsupportedAbi(val abi: String) : AlpineInstallResult
    data object RootUnavailable : AlpineInstallResult
    data object BusyBoxUnavailable : AlpineInstallResult
    data object EnvironmentUnavailable : AlpineInstallResult
    data class Failed(
        val stage: AlpineInstallStage,
        val code: String? = null,
        val message: String? = null,
        /** 真实原因（HTTP 状态、退出码与输出尾部、空间数字），由界面层组织成文案。 */
        val cause: InstallFailure? = null,
    ) : AlpineInstallResult
}

/**
 * 下载官方 Alpine minirootfs，并在 Root 授权边界内完成原子解压。
 * 下载内容先校验固定 SHA-256；安装过程不会扩大到 App 私有环境目录之外。
 */
internal class AlpineEnvironmentInstaller(
    private val context: Context,
    httpClient: OkHttpClient = VerifiedArtifactDownloader.defaultHttpClient(context),
) {
    private val artifactDownloader = VerifiedArtifactDownloader(httpClient)
    fun status(): AlpineEnvironmentStatus {
        val rootfs = AlpineEnvironmentPaths.rootfsDir(context)
        val version = readInstalledVersion(rootfs)
        val state = when {
            AlpineEnvironmentPaths.commonToolsReady(rootfs.absolutePath) -> AlpineEnvironmentState.READY
            AlpineEnvironmentPaths.rootfsReady(rootfs.absolutePath) -> AlpineEnvironmentState.BASE_READY
            else -> AlpineEnvironmentState.NOT_INSTALLED
        }
        return AlpineEnvironmentStatus(state = state, version = version)
    }

    suspend fun installBase(
        log: InstallLogSink = InstallLogSink.None,
        onProgress: suspend (AlpineInstallProgress) -> Unit = {},
    ): AlpineInstallResult {
        installMutex.lock()
        return try {
            installBaseLocked(log, onProgress)
        } finally {
            installMutex.unlock()
        }
    }

    suspend fun installTools(
        log: InstallLogSink = InstallLogSink.None,
        onProgress: suspend (AlpineInstallProgress) -> Unit = {},
    ): AlpineInstallResult {
        installMutex.lock()
        return try {
            installToolsLocked(log, onProgress)
        } finally {
            installMutex.unlock()
        }
    }

    private suspend fun installBaseLocked(
        log: InstallLogSink,
        onProgress: suspend (AlpineInstallProgress) -> Unit,
    ): AlpineInstallResult = withContext(Dispatchers.IO) {
        val rootfs = AlpineEnvironmentPaths.rootfsDir(context)
        if (AlpineEnvironmentPaths.rootfsReady(rootfs.absolutePath)) {
            return@withContext AlpineInstallResult.AlreadyReady
        }
        io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository.selectBackend(
            LinuxDistribution.ALPINE, LinuxEnvironmentPaths.backendOf(rootfs.absolutePath),
        )
        val artifact = artifactForAbis(Build.SUPPORTED_ABIS.toList())
            ?: return@withContext AlpineInstallResult.UnsupportedAbi(
                Build.SUPPORTED_ABIS.firstOrNull().orEmpty().ifBlank { "unknown" },
            )

        onProgress(AlpineInstallProgress(AlpineInstallStage.CHECKING))
        preflightFailure(log)?.let { return@withContext it }

        val archive = File(context.cacheDir, artifact.fileName + ".download")
        try {
            onProgress(AlpineInstallProgress(AlpineInstallStage.DOWNLOADING, totalBytes = artifact.sizeBytes))
            val downloaded = artifactDownloader.fetch(artifact, archive, log) { downloadedBytes, totalBytes ->
                onProgress(
                    AlpineInstallProgress(
                        stage = AlpineInstallStage.DOWNLOADING,
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                    ),
                )
            }
            if (downloaded is ArtifactDownloadResult.Failed) {
                return@withContext AlpineInstallResult.Failed(AlpineInstallStage.DOWNLOADING, cause = downloaded.failure)
            }
            coroutineContext.ensureActive()
            onProgress(AlpineInstallProgress(AlpineInstallStage.EXTRACTING))
            installRootfs(artifact, archive, rootfs, log) { entries ->
                onProgress(AlpineInstallProgress(AlpineInstallStage.EXTRACTING, extractedEntries = entries.toLong()))
            }?.let { failure ->
                return@withContext AlpineInstallResult.Failed(AlpineInstallStage.EXTRACTING, cause = failure)
            }
        } catch (failure: RootlessInstallFailure) {
            log.line("${failure.code}: ${failure.failure?.logText() ?: failure.message}")
            return@withContext AlpineInstallResult.Failed(AlpineInstallStage.EXTRACTING, failure.code, failure.message, failure.failure)
        } catch (failure: java.io.IOException) {
            log.line(failure.asInstallFailure().message)
            return@withContext AlpineInstallResult.Failed(AlpineInstallStage.EXTRACTING, "INSTALL_IO_FAILED", "安装文件无法读写，请检查内部存储空间并重试", failure.asInstallFailure())
        } catch (failure: IllegalArgumentException) {
            log.line(failure.asInstallFailure().message)
            return@withContext AlpineInstallResult.Failed(AlpineInstallStage.EXTRACTING, "INVALID_ARCHIVE", "环境归档无效或包含不安全路径，请重新下载后重试", failure.asInstallFailure())
        } finally {
            archive.delete()
        }

        onProgress(AlpineInstallProgress(AlpineInstallStage.COMPLETE))
        AlpineInstallResult.BaseInstalled(artifact.version)
    }

    private suspend fun installToolsLocked(
        log: InstallLogSink,
        onProgress: suspend (AlpineInstallProgress) -> Unit,
    ): AlpineInstallResult = withContext(Dispatchers.IO) {
        val rootfs = AlpineEnvironmentPaths.rootfsDir(context)
        if (!AlpineEnvironmentPaths.rootfsReady(rootfs.absolutePath)) {
            return@withContext AlpineInstallResult.BaseNotInstalled
        }
        if (AlpineEnvironmentPaths.commonToolsReady(rootfs.absolutePath)) {
            return@withContext AlpineInstallResult.AlreadyReady
        }
        onProgress(AlpineInstallProgress(AlpineInstallStage.CHECKING))
        preflightFailure(log)?.let { return@withContext it }
        onProgress(AlpineInstallProgress(AlpineInstallStage.INSTALLING_TOOLS))
        val result = installCommonTools(rootfs, log)
        if (result.exitCode != 0) {
            val backend = LinuxEnvironmentPaths.backendOf(rootfs.absolutePath)
            return@withContext when (val failure = classifyToolsInstallFailure(result, backend)) {
                ToolsInstallFailure.BusyBoxUnavailable -> AlpineInstallResult.BusyBoxUnavailable
                ToolsInstallFailure.BaseNotInstalled -> AlpineInstallResult.BaseNotInstalled
                ToolsInstallFailure.EnvironmentUnavailable -> AlpineInstallResult.EnvironmentUnavailable
                is ToolsInstallFailure.StageFailure -> AlpineInstallResult.Failed(
                    AlpineInstallStage.INSTALLING_TOOLS,
                    failure.code,
                    failure.messageRes?.let(context::getString),
                    result.failure(COMMON_TOOLS_TIMEOUT_SECONDS),
                )
            }
        }
        onProgress(AlpineInstallProgress(AlpineInstallStage.COMPLETE))
        AlpineInstallResult.ToolsInstalled(readInstalledVersion(rootfs) ?: ALPINE_VERSION)
    }

    private suspend fun preflightFailure(log: InstallLogSink): AlpineInstallResult? {
        val result = runPreflight(log)
        return when (result.exitCode) {
            0 -> null
            PREFLIGHT_ROOT_UNAVAILABLE -> AlpineInstallResult.RootUnavailable
            PREFLIGHT_BUSYBOX_UNAVAILABLE, PREFLIGHT_BUSYBOX_INCOMPLETE ->
                AlpineInstallResult.BusyBoxUnavailable
            PREFLIGHT_ENVIRONMENT_UNAVAILABLE -> AlpineInstallResult.EnvironmentUnavailable
            else -> AlpineInstallResult.Failed(AlpineInstallStage.CHECKING, cause = result.failure(PREFLIGHT_TIMEOUT_SECONDS))
        }
    }

    private suspend fun runPreflight(log: InstallLogSink): InstallerCommandResult {
        if (LinuxEnvironmentPaths.backendOf(AlpineEnvironmentPaths.rootfsDir(context).absolutePath) == LinuxExecutionBackend.PROOT) {
            val available = ProotCommandBuilder.available()
            log.line(if (available) "proot runtime present" else "proot runtime missing (libproot_exec.so / libproot_loader.so)")
            return InstallerCommandResult(if (available) 0 else PREFLIGHT_ENVIRONMENT_UNAVAILABLE, "")
        }
        if (!TerminalRuntime.rootAvailable) {
            log.line("root not available")
            return InstallerCommandResult(PREFLIGHT_ROOT_UNAVAILABLE, "")
        }
        val requiredApplets = listOf(
            "ash",
            "awk",
            "chroot",
            "grep",
            "gzip",
            "mkdir",
            "mount",
            "sha256sum",
            "tar",
            "unshare",
        ).joinToString(" ")
        val command = """
            if [ "${'$'}(id -u)" != 0 ]; then exit $PREFLIGHT_ROOT_UNAVAILABLE; fi
            ${AndroidBusyBox.discoveryScript()}
            if [ -z "${'$'}eta_busybox" ]; then exit $PREFLIGHT_BUSYBOX_UNAVAILABLE; fi
            for eta_applet in $requiredApplets; do
              "${'$'}eta_busybox" --list | "${'$'}eta_busybox" grep -qx "${'$'}eta_applet" || exit $PREFLIGHT_BUSYBOX_INCOMPLETE
            done
            "${'$'}eta_busybox" unshare -m --propagation private \
              "${'$'}eta_busybox" chroot / /system/bin/sh -c ':' || exit $PREFLIGHT_ENVIRONMENT_UNAVAILABLE
        """.trimIndent()
        return InstallerShellRunner.run(
            command = command,
            timeoutSeconds = PREFLIGHT_TIMEOUT_SECONDS,
            environment = TerminalEnvironment.ANDROID,
            log = log,
            logLabel = "preflight: root, busybox ($requiredApplets), unshare + chroot",
        )
    }

    /** 成功返回 null；失败返回真实原因（校验不符、解包退出码与输出尾部）。 */
    private suspend fun installRootfs(
        artifact: VerifiedArtifact,
        archive: File,
        rootfs: File,
        log: InstallLogSink,
        onEntries: suspend (Int) -> Unit = {},
    ): InstallFailure? {
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            RootlessLinuxInstaller.installBase(artifact, archive, rootfs, LinuxDistribution.ALPINE, log, onEntries)
            return null
        }
        val parent = rootfs.parentFile ?: return InstallFailure.Error("rootfs has no parent directory")
        val temporaryRootfs = File(parent, "rootfs.installing")
        val markerBody = "version=${artifact.version}\\nsha256=${artifact.sha256}\\n"
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}eta_busybox" ] || exit 127
            eta_archive=${shellQuote(archive.absolutePath)}
            eta_parent=${shellQuote(parent.absolutePath)}
            eta_rootfs=${shellQuote(rootfs.absolutePath)}
            eta_temporary=${shellQuote(temporaryRootfs.absolutePath)}
            eta_actual_sha=${'$'}("${'$'}eta_busybox" sha256sum "${'$'}eta_archive" | "${'$'}eta_busybox" awk '{print ${'$'}1}')
            [ "${'$'}eta_actual_sha" = ${shellQuote(artifact.sha256)} ] || exit 65
            "${'$'}eta_busybox" mkdir -p "${'$'}eta_parent" || exit 66
            "${'$'}eta_busybox" rm -rf "${'$'}eta_temporary"
            "${'$'}eta_busybox" mkdir -p "${'$'}eta_temporary" || exit 66
            "${'$'}eta_busybox" tar -xzf "${'$'}eta_archive" -C "${'$'}eta_temporary" || exit 67
            "${'$'}eta_busybox" mkdir -p \
              "${'$'}eta_temporary/proc" \
              "${'$'}eta_temporary/sys" \
              "${'$'}eta_temporary/dev" \
              "${'$'}eta_temporary/workspace" \
              "${'$'}eta_temporary/storage/emulated/0" \
              "${'$'}eta_temporary/data/local/tmp" \
              "${'$'}eta_temporary/tmp" || exit 67
            "${'$'}eta_busybox" chmod 1777 "${'$'}eta_temporary/tmp"
            "${'$'}eta_busybox" rm -f "${'$'}eta_temporary/sdcard"
            "${'$'}eta_busybox" ln -s /storage/emulated/0 "${'$'}eta_temporary/sdcard"
            cat > "${'$'}eta_temporary/etc/resolv.conf" <<'ETA_RESOLV_EOF'
            nameserver 223.5.5.5
            nameserver 119.29.29.29
            nameserver 1.1.1.1
            ETA_RESOLV_EOF
            printf '%s\n' \
              ${shellQuote("${APK_MIRROR_BASE_URLS.first()}/v3.24/main")} \
              ${shellQuote("${APK_MIRROR_BASE_URLS.first()}/v3.24/community")} > "${'$'}eta_temporary/etc/apk/repositories"
            "${'$'}eta_busybox" mkdir -p "${'$'}eta_temporary/usr/local/bin"
            printf '%s\n' '#!/bin/sh' > "${'$'}eta_temporary/usr/local/bin/eta-apk"
            printf %s ${shellQuote(apkMirrorScriptBody())} >> "${'$'}eta_temporary/usr/local/bin/eta-apk"
            "${'$'}eta_busybox" chmod 0755 "${'$'}eta_temporary/usr/local/bin/eta-apk"
            printf ${shellQuote(markerBody)} > "${'$'}eta_temporary/${AlpineEnvironmentPaths.READY_MARKER}"
            "${'$'}eta_busybox" chmod 0644 "${'$'}eta_temporary/${AlpineEnvironmentPaths.READY_MARKER}"
            "${'$'}eta_busybox" rm -rf "${'$'}eta_rootfs"
            "${'$'}eta_busybox" mv "${'$'}eta_temporary" "${'$'}eta_rootfs" || exit 69
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = EXTRACT_TIMEOUT_SECONDS,
            environment = TerminalEnvironment.ANDROID,
            log = log,
            logLabel = "verify sha256 and extract ${artifact.fileName} (busybox tar, root)",
        )
        AndroidAgentLogger.info(
            "Alpine environment action=extract outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}",
        )
        return if (result.exitCode == 0) null else result.failure(EXTRACT_TIMEOUT_SECONDS)
    }

    private suspend fun installCommonTools(rootfs: File, log: InstallLogSink): InstallerCommandResult {
        val packages = AGENT_PACKAGES.joinToString(" ")
        val command = """
            mkdir -p /usr/local/bin
            printf '%s\n' '#!/bin/sh' > /usr/local/bin/eta-apk
            printf %s ${shellQuote(apkMirrorScriptBody())} >> /usr/local/bin/eta-apk
            chmod 0755 /usr/local/bin/eta-apk
            /usr/local/bin/eta-apk install $packages || exit 70
            cat > /${AlpineEnvironmentPaths.COMMON_TOOLS_MARKER} <<'ETA_TOOLSET_EOF'
            alpine=$ALPINE_VERSION
            toolset=${AlpineEnvironmentPaths.TOOLSET_REVISION}
            profiles=agent
            ETA_TOOLSET_EOF
            chmod 0644 /${AlpineEnvironmentPaths.COMMON_TOOLS_MARKER}
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = COMMON_TOOLS_TIMEOUT_SECONDS,
            environment = TerminalEnvironment.ALPINE,
            linuxRootfsPath = rootfs.absolutePath,
            log = log,
            logLabel = "eta-apk install $packages",
        )
        val launchFailure = LinuxLaunchDiagnostics.extractFailureTag(result.exitCode, result.output)
        AndroidAgentLogger.info(
            "Alpine environment action=install_tools " +
                "outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}" +
                (launchFailure?.let { " failure=$it" }.orEmpty()),
        )
        return result
    }

    private fun readInstalledVersion(rootfs: File): String? =
        runCatching {
            File(rootfs, AlpineEnvironmentPaths.READY_MARKER)
                .readLines()
                .firstOrNull { line -> line.startsWith("version=") }
                ?.substringAfter('=')
                ?.trim()
                ?.takeIf { value -> value.matches(Regex("[0-9]+(?:\\.[0-9]+){1,2}")) }
        }.getOrNull()

    internal sealed interface ToolsInstallFailure {
        data object BusyBoxUnavailable : ToolsInstallFailure
        data object BaseNotInstalled : ToolsInstallFailure
        data object EnvironmentUnavailable : ToolsInstallFailure
        data class StageFailure(val code: String?, val messageRes: Int?) : ToolsInstallFailure
    }

    companion object {
        internal fun classifyToolsInstallFailure(
            result: InstallerCommandResult,
            backend: LinuxExecutionBackend,
        ): ToolsInstallFailure {
            when (LinuxLaunchDiagnostics.classifyLaunchFailure(result.exitCode, result.output)) {
                LinuxLaunchDiagnostics.LaunchFailureKind.MOUNT_SETUP -> return ToolsInstallFailure.StageFailure(
                    code = if (backend == LinuxExecutionBackend.PROOT) "PROOT_WORKSPACE_FAILED" else "LINUX_MOUNT_FAILED",
                    messageRes = if (backend == LinuxExecutionBackend.PROOT) {
                        R.string.linux_proot_workspace_failed
                    } else {
                        R.string.linux_launch_mount_failed
                    },
                )
                LinuxLaunchDiagnostics.LaunchFailureKind.BUSYBOX_MISSING -> return ToolsInstallFailure.BusyBoxUnavailable
                LinuxLaunchDiagnostics.LaunchFailureKind.ENVIRONMENT_NOT_READY -> return ToolsInstallFailure.BaseNotInstalled
                LinuxLaunchDiagnostics.LaunchFailureKind.PROOT_UNAVAILABLE -> return ToolsInstallFailure.EnvironmentUnavailable
                null -> Unit
            }
            return when (result.exitCode) {
                -1 -> ToolsInstallFailure.StageFailure("PROCESS_START_FAILED", R.string.linux_process_start_failed)
                else -> ToolsInstallFailure.StageFailure(code = null, messageRes = null)
            }
        }

        private const val ALPINE_VERSION = "3.24.1"
        private const val COMMON_TOOLS_TIMEOUT_SECONDS = 600L
        private const val PREFLIGHT_TIMEOUT_SECONDS = 15L
        private const val EXTRACT_TIMEOUT_SECONDS = 120L
        private const val PREFLIGHT_ROOT_UNAVAILABLE = 40
        private const val PREFLIGHT_BUSYBOX_UNAVAILABLE = 41
        private const val PREFLIGHT_BUSYBOX_INCOMPLETE = 42
        private const val PREFLIGHT_ENVIRONMENT_UNAVAILABLE = 43

        private val installMutex = Mutex()

        internal val AGENT_PACKAGES = listOf(
            "bash",
            "ca-certificates",
            "coreutils",
            "curl",
            "diffutils",
            "fd",
            "file",
            "findutils",
            "gawk",
            "git",
            "grep",
            "gzip",
            "jq",
            "less",
            "openssl",
            "openssh-client-default",
            "patch",
            "procps-ng",
            "ripgrep",
            "rsync",
            "sed",
            "sqlite",
            "tar",
            "unzip",
            "util-linux",
            "wget",
            "xz",
            "zip",
            "zstd",
        )

        /** 真机链路只保留一个国内镜像，避免可访问但过慢的源阻塞后续尝试。 */
        internal val APK_MIRROR_BASE_URLS = listOf(
            "https://mirrors.aliyun.com/alpine",
            "https://dl-cdn.alpinelinux.org/alpine",
        )

        /** 逐个尝试镜像并把成功者写回 repositories，后续 profile 安装会复用它。 */
        internal fun apkMirrorScript(): String = "#!/bin/sh\n${apkMirrorScriptBody()}"

        private fun apkMirrorScriptBody(): String = buildString {
            append("set -u; ")
            append("case \"${'$'}{1:-}\" in ")
            append("install) shift; [ \"${'$'}#\" -gt 0 ] || exit 64; ")
            append("for eta_apk_mirror in ${APK_MIRROR_BASE_URLS.joinToString(" ")}; do ")
            append("echo \"APK mirror: ${'$'}eta_apk_mirror\" >&2; ")
            append("printf '%s\\n' \"${'$'}eta_apk_mirror/v3.24/main\" \"${'$'}eta_apk_mirror/v3.24/community\" > /etc/apk/repositories || exit 65; ")
            append("if apk --timeout 20 update && apk --timeout 20 add --no-cache \"${'$'}@\"; then exit 0; fi; ")
            append("done; exit 1;; ")
            append("update) for eta_apk_mirror in ${APK_MIRROR_BASE_URLS.joinToString(" ")}; do ")
            append("echo \"APK mirror: ${'$'}eta_apk_mirror\" >&2; ")
            append("printf '%s\\n' \"${'$'}eta_apk_mirror/v3.24/main\" \"${'$'}eta_apk_mirror/v3.24/community\" > /etc/apk/repositories || exit 65; ")
            append("apk --timeout 20 update && exit 0; done; exit 1;; ")
            append("*) echo \"usage: eta-apk install PACKAGE... | update\" >&2; exit 64;; esac")
        }

        internal fun artifactForAbis(abis: List<String>): VerifiedArtifact? =
            abis.firstNotNullOfOrNull { abi ->
                when (abi) {
                    "arm64-v8a" -> VerifiedArtifact(
                        id = "alpine-minirootfs-aarch64",
                        version = ALPINE_VERSION,
                        fileName = "alpine-minirootfs-$ALPINE_VERSION-aarch64.tar.gz",
                        url = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/aarch64/" +
                            "alpine-minirootfs-$ALPINE_VERSION-aarch64.tar.gz",
                        sha256 = "f55a90f69052c5bd6f92cb09a8f47065970830b194c917a006fb94028e721259",
                        sizeBytes = 4_023_732L,
                        preferredUrls = listOf(
                            "https://mirrors.aliyun.com/alpine/v3.24/releases/aarch64/" +
                                "alpine-minirootfs-$ALPINE_VERSION-aarch64.tar.gz",
                        ),
                    )
                    "x86_64" -> VerifiedArtifact(
                        id = "alpine-minirootfs-x86_64",
                        version = ALPINE_VERSION,
                        fileName = "alpine-minirootfs-$ALPINE_VERSION-x86_64.tar.gz",
                        url = "https://dl-cdn.alpinelinux.org/alpine/v3.24/releases/x86_64/" +
                            "alpine-minirootfs-$ALPINE_VERSION-x86_64.tar.gz",
                        sha256 = "41f73e3cf5fa919b8aa5ca6b30dc48f0da2720776d7423e2a7748211456fe081",
                        sizeBytes = 3_698_422L,
                        preferredUrls = listOf(
                            "https://mirrors.aliyun.com/alpine/v3.24/releases/x86_64/" +
                                "alpine-minirootfs-$ALPINE_VERSION-x86_64.tar.gz",
                        ),
                    )
                    else -> null
                }
            }

    }
}

internal data class InstallerCommandResult(
    val exitCode: Int,
    val output: String,
)

internal object InstallerShellRunner {
    private const val MAX_OUTPUT_CHARS = 64 * 1024
    private const val MAX_RAW_LINE_CHARS = 4 * 1024
    private const val MAX_LABEL_CHARS = 200

    /**
     * [log] 收到命令摘要、按行切分并清洗过的每一行输出，以及退出码或超时；
     * [InstallerCommandResult.output] 保留的是输出的末尾而不是开头，失败原因要看最后几行。
     */
    suspend fun run(
        command: String,
        timeoutSeconds: Long,
        environment: TerminalEnvironment,
        linuxRootfsPath: String? = null,
        identity: String? = null,
        log: InstallLogSink? = null,
        logLabel: String? = null,
    ): InstallerCommandResult = runInterruptible(Dispatchers.IO) {
        log?.line("$ " + (logLabel ?: summarize(command)))
        val supervisor = ShellProcessSupervisor()
        val process = supervisor.startShellProcess(
            identity = identity ?: TerminalRuntime.defaultIdentity(environment, linuxRootfsPath),
            command = command,
            mergeStderr = true,
            environment = environment,
            linuxRootfsPath = linuxRootfsPath,
        ) ?: run {
            log?.line("command could not start")
            return@runInterruptible InstallerCommandResult(exitCode = -1, output = "")
        }
        val output = OutputTail(MAX_OUTPUT_CHARS)
        val reader = thread(name = "maple-installer-output", isDaemon = true) {
            runCatching {
                process.inputStream.reader(Charsets.UTF_8).use { input ->
                    val pending = StringBuilder()
                    fun emit() {
                        if (pending.isEmpty()) return
                        val line = InstallOutputText.sanitize(pending.toString())
                        pending.setLength(0)
                        if (line.isBlank()) return
                        output.append(line)
                        log?.line(line)
                    }
                    val buffer = CharArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        for (index in 0 until count) {
                            val char = buffer[index]
                            // \r 也作为行尾：apt、curl 用它原地刷新进度，按行切开后日志里能看到每次刷新的真实内容。
                            if (char == '\n' || char == '\r') {
                                emit()
                            } else {
                                pending.append(char)
                                if (pending.length >= MAX_RAW_LINE_CHARS) emit()
                            }
                        }
                    }
                    emit()
                }
            }
        }
        runCatching { process.outputStream.close() }
        try {
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                supervisor.terminateProcessTree(process)
                reader.join(1_000)
                log?.line("timed out after ${timeoutSeconds}s")
                InstallerCommandResult(exitCode = -2, output = output.text())
            } else {
                reader.join(1_000)
                val exitCode = process.exitValue()
                log?.line("exit $exitCode")
                InstallerCommandResult(exitCode = exitCode, output = output.text())
            }
        } finally {
            if (process.isAlive) {
                supervisor.terminateAndReap(process)
            } else {
                supervisor.reapProcess(process)
            }
            supervisor.unregisterProcess(process)
        }
    }

    /** 多行脚本只记第一条有效命令，脚本全文对排错帮助不大，还会淹没真实输出。 */
    private fun summarize(command: String): String {
        val lines = command.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val first = lines.firstOrNull().orEmpty().take(MAX_LABEL_CHARS)
        return if (lines.size > 1) "$first … (+${lines.size - 1} lines)" else first
    }

    /** 只保留最近的输出：按行追加，总长度超限时从头丢弃。 */
    private class OutputTail(private val maxChars: Int) {
        private val lines = ArrayDeque<String>()
        private var chars = 0

        @Synchronized
        fun append(line: String) {
            lines.addLast(line)
            chars += line.length + 1
            while (chars > maxChars && lines.size > 1) {
                chars -= lines.removeFirst().length + 1
            }
        }

        @Synchronized
        fun text(): String = lines.joinToString("\n")
    }
}
