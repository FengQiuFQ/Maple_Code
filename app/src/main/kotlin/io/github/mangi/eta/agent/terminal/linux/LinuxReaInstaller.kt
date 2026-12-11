package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.mcp.McpServerManager
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.agent.terminal.terminalEnvironment
import io.github.mangi.eta.data.repository.McpServerRepository
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

internal enum class ReaInstallStage { CHECKING, DOWNLOADING, PREPARING, INSTALLING_JAVA, ACTIVATING, VERIFYING }

internal data class ReaInstallProgress(
    val stage: ReaInstallStage,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val extractedEntries: Long = 0,
)

internal sealed interface ReaInstallResult {
    data object Installed : ReaInstallResult
    data class Failed(val stage: ReaInstallStage, val cause: InstallFailure) : ReaInstallResult
}

/** 安装、实测协议和 JADX 链后才注册；既有进程池负责后续按需启动。 */
internal class LinuxReaInstaller(
    private val context: Context,
    private val distribution: LinuxDistribution,
    private val downloader: VerifiedArtifactDownloader = VerifiedArtifactDownloader(VerifiedArtifactDownloader.defaultHttpClient(context)),
) {
    suspend fun install(
        log: InstallLogSink,
        onProgress: suspend (ReaInstallProgress) -> Unit,
    ): ReaInstallResult {
        mutex.lock()
        return try {
            withContext(Dispatchers.IO) { installLocked(log, onProgress) }
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun installLocked(
        log: InstallLogSink,
        onProgress: suspend (ReaInstallProgress) -> Unit,
    ): ReaInstallResult {
        val rootfs = LinuxEnvironmentPaths.rootfsDir(context, distribution)
        val staging = AlpineEnvironmentPaths.profileStagingDir(context, "rea")
        var stage = ReaInstallStage.CHECKING
        var activated = false
        var succeeded = false
        suspend fun progress(next: ReaInstallStage) {
            coroutineContext.ensureActive()
            stage = next
            onProgress(ReaInstallProgress(stage))
        }
        try {
            progress(ReaInstallStage.CHECKING)
            check(LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath)) { "Linux environment is not installed" }
            val available = rootfs.parentFile?.usableSpace ?: context.filesDir.usableSpace
            if (available in 1 until MIN_AVAILABLE_BYTES) {
                return ReaInstallResult.Failed(stage, InstallFailure.NoSpace(MIN_AVAILABLE_BYTES, available))
            }
            // 使用与 Node 设置行相同的安装器，旧版本的完成标记也在这里升级。
            val nodeResult = LinuxPackageProfileInstaller(context, distribution, LinuxPackageProfiles.NODE).install(log) {
                onProgress(ReaInstallProgress(ReaInstallStage.DOWNLOADING, it.downloadedBytes, it.totalBytes))
            }
            if (nodeResult !in listOf(PackageProfileInstallResult.AlreadyReady, PackageProfileInstallResult.Installed)) {
                val failure = (nodeResult as? PackageProfileInstallResult.Failed)?.cause
                    ?: InstallFailure.Error("Node installation did not complete: $nodeResult")
                return ReaInstallResult.Failed(stage, failure)
            }
            progress(ReaInstallStage.DOWNLOADING)
            val jar = File(AlpineEnvironmentPaths.artifactDir(context), JADX_ARTIFACT.fileName)
            val download = downloader.fetch(JADX_ARTIFACT, jar, log) { done, total ->
                onProgress(ReaInstallProgress(stage, done, total))
            }
            if (download is ArtifactDownloadResult.Failed) return ReaInstallResult.Failed(stage, download.failure)

            progress(ReaInstallStage.PREPARING)
            check(!staging.exists() || staging.deleteRecursively()) { "REA staging cleanup failed" }
            check(staging.mkdirs()) { "REA staging directory creation failed" }
            val archive = File(context.cacheDir, "linux-installer/rea-runtime-$VERSION.tar.xz")
            try {
                context.assets.open("rea/rea-runtime-$VERSION.tar.xz").use { input -> archive.outputStream().use(input::copyTo) }
                check(archive.length() == RUNTIME_BYTES && sha256(archive) == RUNTIME_SHA256) { "REA runtime checksum mismatch" }
                log.line("extract REA $VERSION (bundled dependencies; no npm install)")
                RootlessLinuxInstaller.extract(archive, File(staging, "runtime"), xz = true) { count ->
                    onProgress(ReaInstallProgress(stage, extractedEntries = count.toLong()))
                }
            } finally {
                archive.delete()
            }
            File(staging, "providers").mkdirs()
            jar.copyTo(File(staging, "providers/${JADX_ARTIFACT.fileName}"), overwrite = true)
            File(staging, "verification").mkdirs()
            listOf("verify.mjs", "verification/probe.apk").forEach { asset ->
                context.assets.open("rea/$asset").use { input -> File(staging, asset).outputStream().use(input::copyTo) }
            }
            File(staging, "bin").mkdirs()
            File(staging, "bin/rea").writeText(LAUNCHER)
            File(staging, "tmp").mkdirs()

            progress(ReaInstallStage.INSTALLING_JAVA)
            runGuest(rootfs, javaInstallCommand(distribution), 900, log)?.let { return ReaInstallResult.Failed(stage, it) }
            progress(ReaInstallStage.ACTIVATING)
            McpStdioProcessPool.stop(BuiltinReaMcp.SERVER_ID)
            activate(rootfs, staging, log)?.let { return ReaInstallResult.Failed(stage, it) }
            activated = true
            progress(ReaInstallStage.VERIFYING)
            runGuest(rootfs, VERIFY_COMMAND, 240, log)?.let { return ReaInstallResult.Failed(stage, it) }
            val setting = BuiltinReaMcp.setting(
                context.getString(R.string.maple_rea_title), distribution, LinuxEnvironmentPaths.backendOf(rootfs.absolutePath),
            )
            McpStdioProcessPool.initialize(context.applicationContext)
            val discovered = try {
                McpServerManager.discover(setting, null)
            } finally {
                McpStdioProcessPool.stop(BuiltinReaMcp.SERVER_ID)
            }
            check(discovered.tools.isNotEmpty() && discovered.toolsTruncationReason == null) { "REA tool discovery is incomplete" }
            runGuest(rootfs, "printf '%s\\n' ${shellQuote(MARKER_CONTENT)} > $MARKER", 15, log)?.let {
                return ReaInstallResult.Failed(stage, it)
            }
            withContext(NonCancellable) {
                McpServerRepository.registerBuiltinRea(discovered)
                succeeded = true
            }
            log.line("REA $VERSION installed; ${discovered.tools.size} tools registered, process stopped until needed")
            return ReaInstallResult.Installed
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            val cause = failure.asInstallFailure()
            log.line(cause.message)
            return ReaInstallResult.Failed(stage, cause)
        } finally {
            withContext(NonCancellable) {
                runCatching {
                    if (activated && !succeeded) rollback(rootfs)
                    if (succeeded) cleanupPrevious(rootfs)
                }.onFailure { log.line("REA cleanup: ${it.asInstallFailure().message}") }
                runCatching { staging.deleteRecursively() }
            }
        }
    }

    private suspend fun runGuest(rootfs: File, command: String, timeout: Long, log: InstallLogSink): InstallFailure? {
        val result = InstallerShellRunner.run(command, timeout, distribution.terminalEnvironment, rootfs.absolutePath, log = log, logLabel = command)
        return if (result.exitCode == 0) null else result.failure(timeout)
    }

    private suspend fun activate(rootfs: File, staging: File, log: InstallLogSink): InstallFailure? {
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            ReaRootlessInstallation.activate(rootfs, staging)
            return null
        }
        val target = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        val previous = File(target.parentFile, "rea.previous")
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}eta_busybox" ] || exit 127
            "${'$'}eta_busybox" mkdir -p ${shellQuote(target.parentFile!!.absolutePath)} || exit 70
            "${'$'}eta_busybox" rm -rf ${shellQuote(previous.absolutePath)} || exit 70
            maple_rea_moved=0
            maple_rea_rollback() {
              if [ "${'$'}maple_rea_moved" = 1 ]; then
                "${'$'}eta_busybox" rm -rf ${shellQuote(target.absolutePath)}
                if [ -d ${shellQuote(previous.absolutePath)} ]; then
                  "${'$'}eta_busybox" mv ${shellQuote(previous.absolutePath)} ${shellQuote(target.absolutePath)}
                fi
              fi
            }
            trap maple_rea_rollback EXIT
            if [ -d ${shellQuote(target.absolutePath)} ]; then
              "${'$'}eta_busybox" mv ${shellQuote(target.absolutePath)} ${shellQuote(previous.absolutePath)} || exit 71
            fi
            maple_rea_moved=1
            "${'$'}eta_busybox" mv ${shellQuote(staging.absolutePath)} ${shellQuote(target.absolutePath)} || exit 72
            "${'$'}eta_busybox" chmod 0755 ${shellQuote(File(target, "bin/rea").absolutePath)} || exit 73
            "${'$'}eta_busybox" ln -sfn /opt/maple-code/rea/bin/rea ${shellQuote(File(rootfs, "usr/local/bin/rea").absolutePath)} || exit 74
            trap - EXIT
        """.trimIndent()
        val result = InstallerShellRunner.run(command, 60, TerminalEnvironment.ANDROID, log = log, logLabel = "activate REA $VERSION")
        return if (result.exitCode == 0) null else result.failure(60)
    }

    private suspend fun rollback(rootfs: File) {
        val target = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        val previous = File(target.parentFile, "rea.previous")
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            ReaRootlessInstallation.rollback(rootfs)
        } else {
            InstallerShellRunner.run("""
                ${AndroidBusyBox.discoveryScript()}
                [ -n "${'$'}eta_busybox" ] || exit 127
                "${'$'}eta_busybox" rm -rf ${shellQuote(target.absolutePath)}
                if [ -d ${shellQuote(previous.absolutePath)} ]; then
                  "${'$'}eta_busybox" mv ${shellQuote(previous.absolutePath)} ${shellQuote(target.absolutePath)}
                fi
            """.trimIndent(), 30, TerminalEnvironment.ANDROID)
        }
    }

    private suspend fun cleanupPrevious(rootfs: File) {
        val previous = File(rootfs, "opt/maple-code/rea.previous")
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            previous.deleteRecursively()
        } else {
            InstallerShellRunner.run("""
                ${AndroidBusyBox.discoveryScript()}
                [ -n "${'$'}eta_busybox" ] || exit 127
                "${'$'}eta_busybox" rm -rf ${shellQuote(previous.absolutePath)}
            """.trimIndent(), 30, TerminalEnvironment.ANDROID)
        }
    }

    companion object {
        const val VERSION = "6.10.1"
        const val MARKER = "${BuiltinReaMcp.ROOT}/.maple-rea-ready"
        const val RUNTIME_BYTES = 20_024_248L
        const val RUNTIME_SHA256 = "b8f9e923d82fe7e2aeb4160eb3d63ddf28474db5b02da84e2143976a02d6cbc1"
        private const val MIN_AVAILABLE_BYTES = 768L * 1024L * 1024L
        private val mutex = Mutex()
        internal const val MARKER_CONTENT = "profile=1\nversion=$VERSION\nruntime_sha256=$RUNTIME_SHA256"
        internal val JADX_ARTIFACT = VerifiedArtifact(
            id = "rea-jadx-mcp", version = "0.7.1", fileName = "jadx-headless-mcp-0.7.1-all.jar",
            url = "https://github.com/1013503897/jadx-headless-mcp/releases/download/v0.7.1/jadx-headless-mcp-0.7.1-all.jar",
            sha256 = "6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75", sizeBytes = 42_619_858L,
            preferredUrls = GithubReleaseMirrors.candidates("https://github.com/1013503897/jadx-headless-mcp/releases/download/v0.7.1/jadx-headless-mcp-0.7.1-all.jar"),
        )
        internal val LAUNCHER = """
            #!/bin/sh
            umask 077
            export TMPDIR=${BuiltinReaMcp.ROOT}/tmp
            mkdir -p "${'$'}TMPDIR" || exit 70
            export REA_JADX_MCP_JAR=${BuiltinReaMcp.ROOT}/providers/${JADX_ARTIFACT.fileName}
            maple_javac=${'$'}(readlink -f /usr/bin/javac) || exit 71
            [ -x "${'$'}maple_javac" ] || exit 72
            export JAVA_HOME=${'$'}{maple_javac%/bin/javac}
            exec node ${BuiltinReaMcp.ROOT}/runtime/scripts/rea.mjs "${'$'}@"
        """.trimIndent() + "\n"
        internal val VERIFY_COMMAND = """
            /usr/bin/java --list-modules | grep '^jdk.compiler@' || exit 81
            ${BuiltinReaMcp.ROOT}/bin/rea --version || exit 82
            export TMPDIR=${BuiltinReaMcp.ROOT}/tmp
            export REA_JADX_MCP_JAR=${BuiltinReaMcp.ROOT}/providers/${JADX_ARTIFACT.fileName}
            maple_javac=${'$'}(readlink -f /usr/bin/javac) || exit 83
            export JAVA_HOME=${'$'}{maple_javac%/bin/javac}
            node ${BuiltinReaMcp.ROOT}/verify.mjs
        """.trimIndent()

        internal fun javaInstallCommand(distribution: LinuxDistribution): String = when (distribution) {
            LinuxDistribution.ALPINE -> "/usr/local/bin/eta-apk install openjdk25-jdk python3"
            LinuxDistribution.DEBIAN -> "/usr/local/bin/eta-apt install openjdk-25-jdk-headless python3"
        }

        internal fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}

internal fun linuxReaReady(rootfs: File): Boolean {
    val root = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
    return File(root, ".maple-rea-ready").takeIf(File::isFile)?.readText()?.trim() == LinuxReaInstaller.MARKER_CONTENT &&
        File(root, "runtime/scripts/rea.mjs").isFile && File(root, "providers/${LinuxReaInstaller.JADX_ARTIFACT.fileName}").isFile
}

/** 同一文件系统内先移出旧目录再激活，后续验证失败可恢复旧目录及其完成标记。 */
internal object ReaRootlessInstallation {
    fun activate(rootfs: File, staging: File) {
        val target = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        val previous = File(target.parentFile, "rea.previous")
        check(target.parentFile!!.mkdirs() || target.parentFile!!.isDirectory)
        check(!previous.exists() || previous.deleteRecursively())
        check(!target.exists() || target.renameTo(previous))
        try {
            check(staging.renameTo(target)) { "REA activation move failed" }
            check(File(target, "bin/rea").setExecutable(true, false))
            val link = File(rootfs, "usr/local/bin/rea").toPath()
            java.nio.file.Files.deleteIfExists(link)
            java.nio.file.Files.createSymbolicLink(link, java.nio.file.Paths.get("../../../opt/maple-code/rea/bin/rea"))
        } catch (failure: Exception) {
            rollback(rootfs)
            throw failure
        }
    }

    fun rollback(rootfs: File) {
        val target = File(rootfs, BuiltinReaMcp.ROOT.removePrefix("/"))
        val previous = File(target.parentFile, "rea.previous")
        check(!target.exists() || target.deleteRecursively())
        check(!previous.exists() || previous.renameTo(target))
    }
}
