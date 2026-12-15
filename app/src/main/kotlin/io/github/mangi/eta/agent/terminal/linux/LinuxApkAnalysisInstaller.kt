package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.agent.terminal.terminalEnvironment

internal enum class ApkAnalysisInstallStage {
    CHECKING,
    DOWNLOADING,
    PREPARING,
    INSTALLING_JAVA,
    ACTIVATING,
    VERIFYING,
    COMPLETE,
}

internal data class ApkAnalysisInstallProgress(
    val stage: ApkAnalysisInstallStage,
    val artifactName: String? = null,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
)

internal sealed interface ApkAnalysisInstallResult {
    data object AlreadyReady : ApkAnalysisInstallResult
    data object EnvironmentNotReady : ApkAnalysisInstallResult
    data class InsufficientSpace(val requiredBytes: Long, val availableBytes: Long) : ApkAnalysisInstallResult
    data object Installed : ApkAnalysisInstallResult

    /** [cause] 是真实原因（HTTP 状态、退出码与输出尾部），由界面层组织成文案。 */
    data class Failed(val stage: ApkAnalysisInstallStage, val cause: InstallFailure? = null) : ApkAnalysisInstallResult
}

internal fun linuxApkAnalysisReady(rootfs: File): Boolean {
    val marker = File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER)
    if (!marker.isFile) return false
    return marker.useLines { lines ->
        lines.any { line -> line.trim() == "profile=${AlpineEnvironmentPaths.APK_ANALYSIS_REVISION}" }
    }
}

internal fun linuxApkDependenciesInstallCommand(distribution: LinuxDistribution): String =
    when (distribution) {
        LinuxDistribution.ALPINE -> "/usr/local/bin/eta-apk install openjdk25-jdk python3 py3-capstone binutils"
        LinuxDistribution.DEBIAN -> "/usr/local/bin/eta-apt install openjdk-25-jdk-headless python3 capstone-tool binutils aapt apksigner zipalign dexdump"
    }

/** 安装 APK、DEX、资源与 ELF 分析工具；Debian 同时安装原生资源编译、签名与对齐工具。 */
internal class LinuxApkAnalysisInstaller(
    private val context: Context,
    private val distribution: LinuxDistribution,
    private val artifactDownloader: VerifiedArtifactDownloader =
        VerifiedArtifactDownloader(VerifiedArtifactDownloader.defaultHttpClient(context)),
) {
    private val rootfs = LinuxEnvironmentPaths.rootfsDir(context, distribution)

    fun isReady(): Boolean = linuxApkAnalysisReady(rootfs)

    suspend fun install(
        log: InstallLogSink = InstallLogSink.None,
        onProgress: suspend (ApkAnalysisInstallProgress) -> Unit = {},
    ): ApkAnalysisInstallResult {
        installMutex.lock()
        return try {
            installLocked(log, onProgress)
        } finally {
            installMutex.unlock()
        }
    }

    private suspend fun installLocked(
        log: InstallLogSink,
        onProgress: suspend (ApkAnalysisInstallProgress) -> Unit,
    ): ApkAnalysisInstallResult = withContext(Dispatchers.IO) {
        if (isReady()) return@withContext ApkAnalysisInstallResult.AlreadyReady
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.CHECKING))
        if (!LinuxEnvironmentPaths.rootfsReady(rootfs.absolutePath) ||
            !File(rootfs, AlpineEnvironmentPaths.COMMON_TOOLS_MARKER).isFile
        ) {
            return@withContext ApkAnalysisInstallResult.EnvironmentNotReady
        }
        val availableBytes = rootfs.parentFile?.usableSpace ?: context.filesDir.usableSpace
        log.line("free space ${availableBytes / (1024 * 1024)} MB, required ${MIN_AVAILABLE_BYTES / (1024 * 1024)} MB")
        if (availableBytes < MIN_AVAILABLE_BYTES) {
            return@withContext ApkAnalysisInstallResult.InsufficientSpace(
                requiredBytes = MIN_AVAILABLE_BYTES,
                availableBytes = availableBytes,
            )
        }

        val downloadedArtifacts = linkedMapOf<VerifiedArtifact, File>()
        for (artifact in ARTIFACTS) {
            coroutineContext.ensureActive()
            val target = File(AlpineEnvironmentPaths.artifactDir(context), artifact.fileName)
            onProgress(
                ApkAnalysisInstallProgress(
                    stage = ApkAnalysisInstallStage.DOWNLOADING,
                    artifactName = artifact.id,
                    totalBytes = artifact.sizeBytes,
                ),
            )
            val downloaded = artifactDownloader.fetch(artifact, target, log) { downloadedBytes, totalBytes ->
                onProgress(
                    ApkAnalysisInstallProgress(
                        stage = ApkAnalysisInstallStage.DOWNLOADING,
                        artifactName = artifact.id,
                        downloadedBytes = downloadedBytes,
                        totalBytes = totalBytes,
                    ),
                )
            }
            if (downloaded is ArtifactDownloadResult.Failed) {
                return@withContext ApkAnalysisInstallResult.Failed(ApkAnalysisInstallStage.DOWNLOADING, downloaded.failure)
            }
            downloadedArtifacts[artifact] = target
        }

        coroutineContext.ensureActive()
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.PREPARING))
        val staging = AlpineEnvironmentPaths.profileStagingDir(context, PROFILE_ID)
        prepareStaging(staging, downloadedArtifacts, log)?.let { failure ->
            return@withContext ApkAnalysisInstallResult.Failed(ApkAnalysisInstallStage.PREPARING, failure)
        }

        coroutineContext.ensureActive()
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.INSTALLING_JAVA))
        installDependencies(rootfs, log)?.let { failure ->
            return@withContext ApkAnalysisInstallResult.Failed(ApkAnalysisInstallStage.INSTALLING_JAVA, failure)
        }

        coroutineContext.ensureActive()
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.ACTIVATING))
        activateStaging(rootfs, staging, log)?.let { failure ->
            return@withContext ApkAnalysisInstallResult.Failed(ApkAnalysisInstallStage.ACTIVATING, failure)
        }

        coroutineContext.ensureActive()
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.VERIFYING))
        verifyAndMark(rootfs, log)?.let { failure ->
            rollback(rootfs)
            return@withContext ApkAnalysisInstallResult.Failed(ApkAnalysisInstallStage.VERIFYING, failure)
        }

        cleanupAfterSuccess(rootfs, downloadedArtifacts.values)
        onProgress(ApkAnalysisInstallProgress(ApkAnalysisInstallStage.COMPLETE))
        ApkAnalysisInstallResult.Installed
    }

    private fun prepareStaging(
        staging: File,
        artifacts: Map<VerifiedArtifact, File>,
        log: InstallLogSink,
    ): InstallFailure? = try {
        log.line("prepare ${staging.name}: unpack JADX, copy Apktool / APKEditor / smali / baksmali, write CLI tools")
        staging.deleteRecursively()
        check(staging.mkdirs())
        val jadxArchive = artifacts.getValue(JADX_ARTIFACT)
        check(extractJadx(jadxArchive, staging)) { "JADX archive is missing expected entries" }
        val libraryDir = File(staging, "lib").apply { check(mkdirs()) }
        artifacts.getValue(APKTOOL_ARTIFACT).copyTo(File(libraryDir, "apktool.jar"), overwrite = true)
        artifacts.getValue(APKEDITOR_ARTIFACT).copyTo(File(libraryDir, "apkeditor.jar"), overwrite = true)
        artifacts.getValue(SMALI_ARTIFACT).copyTo(File(libraryDir, "smali.jar"), overwrite = true)
        artifacts.getValue(BAKSMALI_ARTIFACT).copyTo(File(libraryDir, "baksmali.jar"), overwrite = true)
        val binDir = File(staging, "bin").apply { check(mkdirs()) }
        File(binDir, "java").writeText(JAVA_WRAPPER)
        File(binDir, "apktool").writeText(APKTOOL_WRAPPER)
        File(binDir, "apkeditor").writeText(javaJarWrapper("apkeditor.jar"))
        File(binDir, "smali").writeText(javaJarWrapper("smali.jar"))
        File(binDir, "baksmali").writeText(javaJarWrapper("baksmali.jar"))
        File(binDir, "cstool").writeText(CSTOOL_WRAPPER)
        context.assets.open("linux/apk-analysis/cstool.py").use { input ->
            File(libraryDir, "cstool.py").outputStream().use(input::copyTo)
        }
        context.assets.open("linux/apk-analysis/file_editor.py").use { input ->
            File(binDir, "file_editor").outputStream().use(input::copyTo)
        }
        context.assets.open("licenses/APKEditor-LICENSE").use { input ->
            File(staging, "licenses/APKEditor-LICENSE").outputStream().use(input::copyTo)
        }
        null
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (throwable: Throwable) {
        AndroidAgentLogger.warn(
            "APK analysis profile action=prepare outcome=failed errorType=${throwable.safeLogType()}",
        )
        staging.deleteRecursively()
        throwable.asInstallFailure().also { log.line(it.message) }
    }

    private fun extractJadx(archive: File, staging: File): Boolean {
        val targets = mapOf(
            "bin/jadx" to File(staging, "jadx/bin/jadx"),
            "lib/jadx-$JADX_VERSION-all.jar" to File(staging, "jadx/lib/jadx-$JADX_VERSION-all.jar"),
            "LICENSE" to File(staging, "licenses/jadx-LICENSE"),
        )
        val extracted = mutableSetOf<String>()
        var extractedBytes = 0L
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val target = targets[entry.name]
                if (target != null) {
                    check(!entry.isDirectory && extracted.add(entry.name))
                    target.parentFile?.mkdirs()
                    target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = zip.read(buffer)
                            if (count < 0) break
                            extractedBytes += count.toLong()
                            check(extractedBytes <= MAX_JADX_EXTRACTED_BYTES)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        return extracted == targets.keys
    }

    private suspend fun installDependencies(rootfs: File, log: InstallLogSink): InstallFailure? {
        val command = linuxApkDependenciesInstallCommand(distribution)
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = JAVA_TIMEOUT_SECONDS,
            environment = distribution.terminalEnvironment,
            linuxRootfsPath = rootfs.absolutePath,
            log = log,
            logLabel = command.removePrefix("/usr/local/bin/"),
        )
        val launchFailure = LinuxLaunchDiagnostics.extractFailureTag(result.exitCode, result.output)
        AndroidAgentLogger.info(
            "APK analysis profile action=install_dependencies " +
                "outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}" +
                (launchFailure?.let { " failure=$it" }.orEmpty()),
        )
        return if (result.exitCode == 0) null else result.failure(JAVA_TIMEOUT_SECONDS)
    }

    private suspend fun activateStaging(rootfs: File, staging: File, log: InstallLogSink): InstallFailure? {
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            log.line("activate /opt/eta/apk-analysis/current and link commands into /usr/local/bin")
            return activateRootless(rootfs, staging)
        }
        val profileRoot = File(rootfs, "opt/eta/apk-analysis")
        val current = File(profileRoot, "current")
        val installing = File(profileRoot, "current.installing")
        val previous = File(profileRoot, "previous")
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}eta_busybox" ] || exit 127
            "${'$'}eta_busybox" mkdir -p ${shellQuote(profileRoot.absolutePath)} || exit 70
            "${'$'}eta_busybox" rm -rf ${shellQuote(installing.absolutePath)} ${shellQuote(previous.absolutePath)}
            "${'$'}eta_busybox" mv ${shellQuote(staging.absolutePath)} ${shellQuote(installing.absolutePath)} || exit 71
            "${'$'}eta_busybox" chmod 0755 \
              ${shellQuote(File(installing, "jadx/bin/jadx").absolutePath)} \
              ${shellQuote(File(installing, "bin/java").absolutePath)} \
              ${shellQuote(File(installing, "bin/apktool").absolutePath)} \
              ${shellQuote(File(installing, "bin/apkeditor").absolutePath)} \
              ${shellQuote(File(installing, "bin/smali").absolutePath)} \
              ${shellQuote(File(installing, "bin/baksmali").absolutePath)} \
              ${shellQuote(File(installing, "bin/cstool").absolutePath)} \
              ${shellQuote(File(installing, "bin/file_editor").absolutePath)} || exit 72
            eta_link_commands() {
              "${'$'}eta_busybox" mkdir -p ${shellQuote(File(rootfs, "usr/local/bin").absolutePath)} || return 1
              for eta_command in ${COMMANDS.joinToString(" ")}; do
                "${'$'}eta_busybox" rm -f ${shellQuote(File(rootfs, "usr/local/bin").absolutePath)}/"${'$'}eta_command"
              done
              "${'$'}eta_busybox" ln -s ../../../opt/eta/apk-analysis/current/bin/java \
                ${shellQuote(File(rootfs, "usr/local/bin/java").absolutePath)} || return 1
              "${'$'}eta_busybox" ln -s ../../../opt/eta/apk-analysis/current/jadx/bin/jadx \
                ${shellQuote(File(rootfs, "usr/local/bin/jadx").absolutePath)} || return 1
              for eta_command in ${COMMANDS.filterNot { it == "java" || it == "jadx" }.joinToString(" ")}; do
                "${'$'}eta_busybox" ln -s ../../../opt/eta/apk-analysis/current/bin/"${'$'}eta_command" \
                  ${shellQuote(File(rootfs, "usr/local/bin").absolutePath)}/"${'$'}eta_command" || return 1
              done
            }
            eta_restore_previous() {
              "${'$'}eta_busybox" rm -rf ${shellQuote(current.absolutePath)}
              if [ -d ${shellQuote(previous.absolutePath)} ]; then
                "${'$'}eta_busybox" mv ${shellQuote(previous.absolutePath)} ${shellQuote(current.absolutePath)}
                eta_link_commands || true
              fi
            }
            if [ -d ${shellQuote(current.absolutePath)} ]; then
              "${'$'}eta_busybox" mv ${shellQuote(current.absolutePath)} ${shellQuote(previous.absolutePath)} || exit 73
            fi
            "${'$'}eta_busybox" mv ${shellQuote(installing.absolutePath)} ${shellQuote(current.absolutePath)} || {
              eta_restore_previous
              exit 74
            }
            eta_link_commands || {
              eta_restore_previous
              exit 76
            }
            "${'$'}eta_busybox" rm -f ${shellQuote(File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER).absolutePath)}
        """.trimIndent()
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = ACTIVATE_TIMEOUT_SECONDS,
            environment = TerminalEnvironment.ANDROID,
            log = log,
            logLabel = "activate /opt/eta/apk-analysis/current and link commands into /usr/local/bin (root)",
        )
        AndroidAgentLogger.info(
            "APK analysis profile action=activate " +
                "outcome=${if (result.exitCode == 0) "succeeded" else "failed"} exitCode=${result.exitCode}",
        )
        return if (result.exitCode == 0) null else result.failure(ACTIVATE_TIMEOUT_SECONDS)
    }

    private suspend fun verifyAndMark(rootfs: File, log: InstallLogSink): InstallFailure? {
        val command = """
            rm -f /${AlpineEnvironmentPaths.APK_ANALYSIS_MARKER}
            java -version >/dev/null 2>&1 || exit 81
            jadx --version >/dev/null 2>&1 || exit 82
            apktool --version >/dev/null 2>&1 || exit 83
            smali --version >/dev/null 2>&1 || exit 84
            baksmali --version >/dev/null 2>&1 || exit 85
            $APKEDITOR_VERIFY_SCRIPT
            cstool arm64 c0035fd6 1000 || exit 88
            file_editor --help >/dev/null || exit 89
        """.trimIndent() + "\n" +
            (if (distribution == LinuxDistribution.DEBIAN) DEBIAN_VERIFY_SCRIPT else "") + "\n" + MARKER_SCRIPT
        val result = InstallerShellRunner.run(
            command = command,
            timeoutSeconds = VERIFY_TIMEOUT_SECONDS,
            environment = distribution.terminalEnvironment,
            linuxRootfsPath = rootfs.absolutePath,
            log = log,
            logLabel = "verify APK analysis commands, Capstone disassembly and native APK alignment",
        )
        AndroidAgentLogger.info(
            "APK analysis profile action=verify " +
                "outcome=${if (result.exitCode == 0) "succeeded" else "failed"} " +
                "exitCode=${result.exitCode} outputChars=${result.output.length}",
        )
        return if (result.exitCode == 0) null else result.failure(VERIFY_TIMEOUT_SECONDS)
    }

    private suspend fun rollback(rootfs: File) {
        val profileRoot = File(rootfs, "opt/eta/apk-analysis")
        val current = File(profileRoot, "current")
        val previous = File(profileRoot, "previous")
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            current.deleteRecursively()
            File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER).delete()
            if (previous.exists()) previous.renameTo(current)
            return
        }
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}eta_busybox" ] || exit 127
            "${'$'}eta_busybox" rm -rf ${shellQuote(current.absolutePath)}
            "${'$'}eta_busybox" rm -f ${shellQuote(File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER).absolutePath)}
            if [ -d ${shellQuote(previous.absolutePath)} ]; then
              "${'$'}eta_busybox" mv ${shellQuote(previous.absolutePath)} ${shellQuote(current.absolutePath)}
            fi
        """.trimIndent()
        InstallerShellRunner.run(command, 30, TerminalEnvironment.ANDROID)
    }

    private suspend fun cleanupAfterSuccess(rootfs: File, artifacts: Collection<File>) {
        artifacts.forEach(File::delete)
        val previous = File(rootfs, "opt/eta/apk-analysis/previous")
        if (LinuxEnvironmentPaths.backendOf(rootfs.absolutePath) == LinuxExecutionBackend.PROOT) {
            previous.deleteRecursively()
            return
        }
        val command = """
            ${AndroidBusyBox.discoveryScript()}
            [ -n "${'$'}eta_busybox" ] || exit 127
            "${'$'}eta_busybox" rm -rf ${shellQuote(previous.absolutePath)}
        """.trimIndent()
        InstallerShellRunner.run(command, 30, TerminalEnvironment.ANDROID)
    }

    private fun activateRootless(rootfs: File, staging: File): InstallFailure? {
        val profileRoot = File(rootfs, "opt/eta/apk-analysis").apply { mkdirs() }
        val current = File(profileRoot, "current")
        val previous = File(profileRoot, "previous")
        if (previous.exists() && !previous.deleteRecursively()) return InstallFailure.Error("cannot remove ${previous.path}")
        if (current.exists() && !current.renameTo(previous)) return InstallFailure.Error("cannot move ${current.path} aside")
        try {
            if (!staging.renameTo(current)) throw java.io.IOException("cannot move ${staging.path} to ${current.path}")
            (listOf("jadx/bin/jadx") + COMMANDS.filterNot { it == "jadx" }.map { "bin/$it" }).forEach {
                if (!File(current, it).setExecutable(true, false)) throw java.io.IOException("cannot mark $it executable")
            }
            val localBin = File(rootfs, "usr/local/bin").apply { mkdirs() }
            COMMANDS.forEach { name ->
                val path = File(localBin, name).toPath()
                java.nio.file.Files.deleteIfExists(path)
                val relative = if (name == "jadx") "jadx/bin/jadx" else "bin/$name"
                java.nio.file.Files.createSymbolicLink(path, java.nio.file.Paths.get("../../../opt/eta/apk-analysis/current/$relative"))
            }
            File(rootfs, AlpineEnvironmentPaths.APK_ANALYSIS_MARKER).delete()
            return null
        } catch (failure: java.io.IOException) {
            current.deleteRecursively()
            if (previous.exists()) previous.renameTo(current)
            return failure.asInstallFailure()
        }
    }

    companion object {
        private const val PROFILE_ID = "apk-analysis"
        private const val JADX_VERSION = "1.5.6"
        private const val APKTOOL_VERSION = "3.0.3"
        private const val APKEDITOR_VERSION = "1.4.9"
        private const val SMALI_VERSION = "3.0.10"
        private const val MAX_JADX_EXTRACTED_BYTES = 128L * 1024L * 1024L
        private const val JAVA_TIMEOUT_SECONDS = 900L
        private const val ACTIVATE_TIMEOUT_SECONDS = 60L
        private const val VERIFY_TIMEOUT_SECONDS = 90L
        internal const val MIN_AVAILABLE_BYTES = 768L * 1024L * 1024L

        private val installMutex = Mutex()
        internal val COMMANDS = listOf("java", "jadx", "apktool", "apkeditor", "smali", "baksmali", "cstool", "file_editor")

        internal val JADX_ARTIFACT = githubReleaseArtifact(
            id = "jadx",
            version = JADX_VERSION,
            fileName = "jadx-$JADX_VERSION.zip",
            repository = "skylot/jadx",
            tag = "v$JADX_VERSION",
            sha256 = "545ea2be9c242511bc145755cf4bda2485ade42966e096f8b4d3da2a230e8974",
            sizeBytes = 72_646_741L,
        )
        internal val APKTOOL_ARTIFACT = githubReleaseArtifact(
            id = "apktool",
            version = APKTOOL_VERSION,
            fileName = "apktool_$APKTOOL_VERSION.jar",
            repository = "iBotPeaches/Apktool",
            tag = "v$APKTOOL_VERSION",
            sha256 = "dbf930b076c6b9be08d57c449cacefc3bdd6b71ebd59b3066fc0e1f5b14f9423",
            sizeBytes = 15_478_013L,
        )
        internal val APKEDITOR_ARTIFACT = githubReleaseArtifact(
            id = "apkeditor",
            version = APKEDITOR_VERSION,
            fileName = "APKEditor-$APKEDITOR_VERSION.jar",
            repository = "REAndroid/APKEditor",
            tag = "V$APKEDITOR_VERSION",
            sha256 = "a9cd40df818845456be6d696de6110c89edf4b0a0580cb83438ed6b25a366e67",
            sizeBytes = 7_733_037L,
        )
        internal val SMALI_ARTIFACT = githubReleaseArtifact(
            id = "smali",
            version = SMALI_VERSION,
            fileName = "smali-$SMALI_VERSION-fat-release.jar",
            repository = "baksmali/smali",
            tag = SMALI_VERSION,
            sha256 = "32fa0e88a6c397b3922201adf5f3e534fbaed5a663c71d0c558c3ddce0af844a",
            sizeBytes = 5_384_623L,
        )
        internal val BAKSMALI_ARTIFACT = githubReleaseArtifact(
            id = "baksmali",
            version = SMALI_VERSION,
            fileName = "baksmali-$SMALI_VERSION-fat-release.jar",
            repository = "baksmali/smali",
            tag = SMALI_VERSION,
            sha256 = "37ae4a41a8886e15c20b8362fa4250f96bbdb55e1a608199ad8b5dff068b588f",
            sizeBytes = 4_447_943L,
        )
        internal val ARTIFACTS = listOf(
            JADX_ARTIFACT,
            APKTOOL_ARTIFACT,
            APKEDITOR_ARTIFACT,
            SMALI_ARTIFACT,
            BAKSMALI_ARTIFACT,
        )

        private fun githubReleaseArtifact(
            id: String,
            version: String,
            fileName: String,
            repository: String,
            tag: String,
            sha256: String,
            sizeBytes: Long,
        ): VerifiedArtifact {
            val officialUrl = "https://github.com/$repository/releases/download/$tag/$fileName"
            return VerifiedArtifact(
                id = id,
                version = version,
                fileName = fileName,
                url = officialUrl,
                sha256 = sha256,
                sizeBytes = sizeBytes,
                preferredUrls = GithubReleaseMirrors.candidates(officialUrl),
            )
        }

        internal val APKTOOL_WRAPPER = """
            #!/bin/sh
            case "${'$'}{1:-}" in
              b|build)
                maple_aapt2=${'$'}(command -v aapt2) || {
                  echo "APKTOOL_AAPT2_MISSING: install APK analysis in Debian for native resource rebuilding; use apkeditor d/b in Alpine." >&2
                  exit 64
                }
                shift
                exec java -jar /opt/eta/apk-analysis/current/lib/apktool.jar build --aapt "${'$'}maple_aapt2" "${'$'}@"
                ;;
            esac
            exec java -jar /opt/eta/apk-analysis/current/lib/apktool.jar "${'$'}@"
        """.trimIndent() + "\n"

        internal val JAVA_WRAPPER = """
            #!/bin/sh
            exec /usr/bin/java "${'$'}@"
        """.trimIndent() + "\n"

        internal val APKEDITOR_VERIFY_SCRIPT = """
            maple_apkeditor_status=0
            maple_apkeditor_version=${'$'}(apkeditor -version 2>&1) || maple_apkeditor_status=${'$'}?
            printf '%s\n' "${'$'}maple_apkeditor_version"
            # APKEditor uses exit 2 for informational commands, including version.
            case "${'$'}maple_apkeditor_status" in
              0|2) ;;
              *) printf 'APKEditor version check failed (exit %s)\n' "${'$'}maple_apkeditor_status" >&2; exit 87 ;;
            esac
            printf '%s\n' "${'$'}maple_apkeditor_version" | grep -Eq '^APKEditor version ${APKEDITOR_VERSION.replace(".", "[.]")}([,[:space:]]|${'$'})' || {
              printf 'APKEditor version mismatch (expected $APKEDITOR_VERSION)\n' >&2
              exit 87
            }
        """.trimIndent()

        internal val CSTOOL_WRAPPER = """
            #!/bin/sh
            if [ -x /usr/bin/cstool ]; then
              exec /usr/bin/cstool "${'$'}@"
            fi
            exec /usr/bin/python3 /opt/eta/apk-analysis/current/lib/cstool.py "${'$'}@"
        """.trimIndent() + "\n"

        internal val DEBIAN_VERIFY_SCRIPT = """
            for maple_command in aapt aapt2 apksigner zipalign dexdump; do
              command -v "${'$'}maple_command" >/dev/null 2>&1 || { echo "missing command: ${'$'}maple_command" >&2; exit 90; }
            done
            aapt2 version || exit 91
            apksigner version || exit 92
            maple_probe=${'$'}(mktemp -d) || exit 93
            trap 'rm -rf "${'$'}maple_probe"' EXIT
            /usr/bin/python3 -c 'import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], "w"); z.writestr("probe", b"maple"); z.close()' "${'$'}maple_probe/input.apk" || exit 94
            zipalign 4 "${'$'}maple_probe/input.apk" "${'$'}maple_probe/aligned.apk" || exit 95
            zipalign -c 4 "${'$'}maple_probe/aligned.apk" || exit 96
        """.trimIndent()

        // 多行脚本分别 trim 后再拼接，避免中间脚本的缩进改变 heredoc 结束行。
        internal val MARKER_SCRIPT = """
            cat > /${AlpineEnvironmentPaths.APK_ANALYSIS_MARKER} <<'ETA_APK_ANALYSIS_EOF'
            profile=${AlpineEnvironmentPaths.APK_ANALYSIS_REVISION}
            jadx=$JADX_VERSION
            apktool=$APKTOOL_VERSION
            apkeditor=$APKEDITOR_VERSION
            smali=$SMALI_VERSION
            ETA_APK_ANALYSIS_EOF
            chmod 0644 /${AlpineEnvironmentPaths.APK_ANALYSIS_MARKER} || exit 86
        """.trimIndent()

        private fun javaJarWrapper(fileName: String): String =
            "#!/bin/sh\nexec java -jar /opt/eta/apk-analysis/current/lib/$fileName \"${'$'}@\"\n"
    }
}
