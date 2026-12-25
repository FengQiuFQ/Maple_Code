package io.github.mangi.eta.ui.state

import android.content.Context
import android.text.format.Formatter
import androidx.annotation.StringRes
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.linux.AlpineEnvironmentInstaller
import io.github.mangi.eta.agent.terminal.linux.AlpineEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallProgress
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallResult
import io.github.mangi.eta.agent.terminal.linux.AlpineInstallStage
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallProgress
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallResult
import io.github.mangi.eta.agent.terminal.linux.ApkAnalysisInstallStage
import io.github.mangi.eta.agent.terminal.linux.DebianEnvironmentInstaller
import io.github.mangi.eta.agent.terminal.linux.DebianInstallProgress
import io.github.mangi.eta.agent.terminal.linux.DebianInstallResult
import io.github.mangi.eta.agent.terminal.linux.DebianInstallStage
import io.github.mangi.eta.agent.terminal.linux.InstallFailure
import io.github.mangi.eta.agent.terminal.linux.InstallLogSink
import io.github.mangi.eta.agent.terminal.linux.LinuxApkAnalysisInstaller
import io.github.mangi.eta.agent.terminal.linux.LinuxReaInstaller
import io.github.mangi.eta.agent.terminal.linux.ReaInstallResult
import io.github.mangi.eta.agent.terminal.linux.ReaInstallStage
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfile
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfileInstaller
import io.github.mangi.eta.agent.terminal.linux.LinuxPackageProfiles
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallProgress
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallResult
import io.github.mangi.eta.agent.terminal.linux.PackageProfileInstallStage
import io.github.mangi.eta.agent.terminal.linux.PinnedLinuxToolInstaller
import io.github.mangi.eta.agent.terminal.linux.linuxApkAnalysisReady
import io.github.mangi.eta.agent.terminal.linux.linuxReaReady
import io.github.mangi.eta.agent.terminal.linux.linuxPackageProfileReady
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import java.io.File
import java.net.URI

/**
 * 生产环境的安装器：把 `agent/terminal/linux` 的各安装器统一成 [DependencyInstaller]。
 * 每次探测和安装都按当时的发行版与执行方式取 rootfs，切换执行方式后不会沿用旧目录。
 */
internal class LinuxDependencyInstaller(
    context: Context,
    private val id: DependencyTargetId,
) : DependencyInstaller {
    private val context = context.applicationContext
    private val distribution: LinuxDistribution get() = id.distribution
    private val backend: LinuxExecutionBackend
        get() = LinuxEnvironmentSettingsRepository.backend(context, distribution)
    private val rootfs: File get() = LinuxEnvironmentPaths.rootfsDir(context, distribution)

    /** PRoot 的 guest 进程是 App 的子进程，没有前台执行资格时随 App 被回收；chroot 沿用原行为。 */
    override val requiresForeground: Boolean get() = backend == LinuxExecutionBackend.PROOT

    override suspend fun prefetch(log: InstallLogSink) {
        if (id.target == DependencyTarget.NODE && distribution == LinuxDistribution.DEBIAN &&
            backend == LinuxExecutionBackend.PROOT && probe() == DependencyProbe.Missing
        ) {
            PinnedLinuxToolInstaller(context).prefetchNode(log)
        }
    }

    override fun probe(): DependencyProbe {
        val root = rootfs
        if (!id.target.availableOn(distribution)) return DependencyProbe.Missing
        val ready = when (id.target) {
            DependencyTarget.BASE -> LinuxEnvironmentPaths.rootfsReady(root.absolutePath)
            DependencyTarget.BASE_TOOLS -> when (distribution) {
                LinuxDistribution.ALPINE -> AlpineEnvironmentPaths.commonToolsReady(root.absolutePath)
                LinuxDistribution.DEBIAN -> DebianEnvironmentInstaller.commonToolsReadyAt(root)
            }
            DependencyTarget.APK_ANALYSIS -> runCatching { linuxApkAnalysisReady(root) }.getOrDefault(false)
            DependencyTarget.REA -> runCatching { linuxReaReady(root) }.getOrDefault(false)
            else -> runCatching { linuxPackageProfileReady(root, profileOf(id.target)) }.getOrDefault(false)
        }
        if (!ready) return DependencyProbe.Missing
        val version = when (id.target) {
            DependencyTarget.BASE, DependencyTarget.BASE_TOOLS -> readBaseVersion(root)
            DependencyTarget.REA -> LinuxReaInstaller.VERSION
            else -> null
        }
        return DependencyProbe.Ready(version)
    }

    override suspend fun install(
        log: InstallLogSink,
        onProgress: suspend (DependencyInstallProgress) -> Unit,
    ): DependencyInstallOutcome = when (id.target) {
        DependencyTarget.BASE -> when (distribution) {
            LinuxDistribution.ALPINE -> AlpineEnvironmentInstaller(context)
                .installBase(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
                .toOutcome()
            LinuxDistribution.DEBIAN -> DebianEnvironmentInstaller(context)
                .installBase(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
                .toOutcome()
        }
        DependencyTarget.BASE_TOOLS -> when (distribution) {
            LinuxDistribution.ALPINE -> AlpineEnvironmentInstaller(context)
                .installTools(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
                .toOutcome()
            LinuxDistribution.DEBIAN -> DebianEnvironmentInstaller(context)
                .installTools(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
                .toOutcome()
        }
        DependencyTarget.APK_ANALYSIS -> LinuxApkAnalysisInstaller(context, distribution)
            .install(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
            .toOutcome()
        DependencyTarget.REA -> when (val result = LinuxReaInstaller(context, distribution).install(log) { progress ->
            onProgress(DependencyInstallProgress(
                stage = progress.stage.toDependency(),
                downloadedBytes = progress.downloadedBytes,
                totalBytes = progress.totalBytes,
                item = if (progress.stage == ReaInstallStage.DOWNLOADING) "REA / JADX MCP" else null,
                extractedEntries = progress.extractedEntries,
            ))
        }) {
            ReaInstallResult.Installed -> DependencyInstallOutcome.Succeeded(LinuxReaInstaller.VERSION)
            is ReaInstallResult.Failed -> failed(result.stage.toDependency(), dependencyFailureReason(context, result.stage.toDependency(), null, null, result.cause))
        }
        else -> if (!id.target.availableOn(distribution)) {
            failed(DependencyInstallStage.CHECKING, context.getString(id.target.unavailableReasonRes(distribution)))
        } else {
            LinuxPackageProfileInstaller(context, distribution, profileOf(id.target))
                .install(log) { progress -> progress.toDependency()?.let { onProgress(it) } }
                .toOutcome()
        }
    }

    /** 写进日志开头的一行：发行版、执行方式、目标，便于对照是哪一次、装到了哪里。 */
    override fun describe(): String = listOf(
        distribution.label(context),
        context.getString(
            when (backend) {
                LinuxExecutionBackend.PROOT -> R.string.capability_linux_proot
                LinuxExecutionBackend.CHROOT -> R.string.capability_linux_chroot
            },
        ),
        context.getString(id.target.titleRes),
    ).joinToString(" · ")

    private fun AlpineInstallResult.toOutcome(): DependencyInstallOutcome = when (this) {
        AlpineInstallResult.AlreadyReady -> DependencyInstallOutcome.Succeeded(readBaseVersion(rootfs))
        is AlpineInstallResult.BaseInstalled -> DependencyInstallOutcome.Succeeded(version)
        is AlpineInstallResult.ToolsInstalled -> DependencyInstallOutcome.Succeeded(version)
        AlpineInstallResult.BaseNotInstalled -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_base_required))
        is AlpineInstallResult.UnsupportedAbi -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_unsupported_abi, abi))
        AlpineInstallResult.RootUnavailable -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_root_unavailable))
        AlpineInstallResult.BusyBoxUnavailable -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_busybox_unavailable))
        AlpineInstallResult.EnvironmentUnavailable -> failed(DependencyInstallStage.CHECKING, environmentUnavailableReason())
        is AlpineInstallResult.Failed -> failed(stage.toDependency(), dependencyFailureReason(context, stage.toDependency(), code, message, cause))
    }

    private fun DebianInstallResult.toOutcome(): DependencyInstallOutcome = when (this) {
        DebianInstallResult.AlreadyReady -> DependencyInstallOutcome.Succeeded(readBaseVersion(rootfs))
        is DebianInstallResult.BaseInstalled -> DependencyInstallOutcome.Succeeded(version)
        is DebianInstallResult.ToolsInstalled -> DependencyInstallOutcome.Succeeded(version)
        DebianInstallResult.BaseNotInstalled -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_base_required))
        is DebianInstallResult.UnsupportedAbi -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_unsupported_abi, abi))
        DebianInstallResult.RootUnavailable -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_root_unavailable))
        DebianInstallResult.BusyBoxUnavailable -> failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_busybox_unavailable))
        DebianInstallResult.EnvironmentUnavailable -> failed(DependencyInstallStage.CHECKING, environmentUnavailableReason())
        is DebianInstallResult.Failed -> failed(stage.toDependency(), dependencyFailureReason(context, stage.toDependency(), code, message, cause))
    }

    private fun PackageProfileInstallResult.toOutcome(): DependencyInstallOutcome = when (this) {
        PackageProfileInstallResult.AlreadyReady, PackageProfileInstallResult.Installed ->
            DependencyInstallOutcome.Succeeded(null)
        PackageProfileInstallResult.EnvironmentNotReady ->
            failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_base_required))
        is PackageProfileInstallResult.DependencyMissing -> failed(
            DependencyInstallStage.CHECKING,
            context.getString(
                R.string.linux_profile_dependency_missing,
                DependencyTarget.entries.firstOrNull { it.slug == profileId }
                    ?.let { context.getString(it.titleRes) }
                    ?: profileId,
            ),
        )
        PackageProfileInstallResult.Unsupported ->
            failed(DependencyInstallStage.CHECKING, context.getString(id.target.unavailableReasonRes(distribution)))
        is PackageProfileInstallResult.Failed ->
            failed(stage.toDependency(), dependencyFailureReason(context, stage.toDependency(), null, null, cause))
    }

    private fun ApkAnalysisInstallResult.toOutcome(): DependencyInstallOutcome = when (this) {
        ApkAnalysisInstallResult.AlreadyReady, ApkAnalysisInstallResult.Installed ->
            DependencyInstallOutcome.Succeeded(null)
        ApkAnalysisInstallResult.EnvironmentNotReady ->
            failed(DependencyInstallStage.CHECKING, context.getString(R.string.linux_base_required))
        is ApkAnalysisInstallResult.InsufficientSpace -> failed(
            DependencyInstallStage.CHECKING,
            context.getString(
                R.string.linux_insufficient_space,
                Formatter.formatShortFileSize(context, requiredBytes),
                Formatter.formatShortFileSize(context, availableBytes),
            ),
        )
        is ApkAnalysisInstallResult.Failed ->
            failed(stage.toDependency(), dependencyFailureReason(context, stage.toDependency(), null, null, cause))
    }

    private fun environmentUnavailableReason(): String = context.getString(
        if (backend == LinuxExecutionBackend.PROOT) {
            R.string.maple_dependencies_reason_proot_missing
        } else {
            R.string.linux_environment_unavailable
        },
    )

    private fun failed(stage: DependencyInstallStage, reason: String) = DependencyInstallOutcome.Failed(stage, reason)

    private companion object {
        fun profileOf(target: DependencyTarget): LinuxPackageProfile = when (target) {
            DependencyTarget.PYTHON -> LinuxPackageProfiles.PYTHON
            DependencyTarget.NODE -> LinuxPackageProfiles.NODE
            DependencyTarget.SSH -> LinuxPackageProfiles.SSH
            DependencyTarget.DEVELOPMENT -> LinuxPackageProfiles.DEVELOPMENT
            DependencyTarget.GIT -> LinuxPackageProfiles.GIT
            DependencyTarget.MEDIA -> LinuxPackageProfiles.MEDIA
            DependencyTarget.NETWORK -> LinuxPackageProfiles.NETWORK
            DependencyTarget.NATIVE_TOOLS -> LinuxPackageProfiles.NATIVE_TOOLS
            DependencyTarget.ANDROID_BUILD -> LinuxPackageProfiles.ANDROID_BUILD
            DependencyTarget.KIMI_CLI -> LinuxPackageProfiles.KIMI_CLI
            DependencyTarget.BASE, DependencyTarget.BASE_TOOLS, DependencyTarget.APK_ANALYSIS, DependencyTarget.REA ->
                error("not a package profile: $target")
        }

        /** 基础环境的版本写在安装器的完成标记里（Alpine 3.24.1、Debian 13）。 */
        fun readBaseVersion(rootfs: File): String? = runCatching {
            File(rootfs, LinuxEnvironmentPaths.READY_MARKER).useLines { lines ->
                lines.firstOrNull { it.startsWith("version=") }?.substringAfter('=')?.trim()?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
    }
}

private fun AlpineInstallStage.toDependency(): DependencyInstallStage = when (this) {
    AlpineInstallStage.CHECKING -> DependencyInstallStage.CHECKING
    AlpineInstallStage.DOWNLOADING -> DependencyInstallStage.DOWNLOADING
    AlpineInstallStage.EXTRACTING -> DependencyInstallStage.EXTRACTING
    AlpineInstallStage.INSTALLING_TOOLS, AlpineInstallStage.COMPLETE -> DependencyInstallStage.INSTALLING_PACKAGES
}

private fun DebianInstallStage.toDependency(): DependencyInstallStage = when (this) {
    DebianInstallStage.CHECKING -> DependencyInstallStage.CHECKING
    DebianInstallStage.DOWNLOADING -> DependencyInstallStage.DOWNLOADING
    DebianInstallStage.EXTRACTING -> DependencyInstallStage.EXTRACTING
    DebianInstallStage.INSTALLING_TOOLS, DebianInstallStage.COMPLETE -> DependencyInstallStage.INSTALLING_PACKAGES
}

private fun PackageProfileInstallStage.toDependency(): DependencyInstallStage = when (this) {
    PackageProfileInstallStage.CHECKING -> DependencyInstallStage.CHECKING
    PackageProfileInstallStage.DOWNLOADING -> DependencyInstallStage.DOWNLOADING
    PackageProfileInstallStage.INSTALLING, PackageProfileInstallStage.COMPLETE -> DependencyInstallStage.INSTALLING_PACKAGES
}

private fun ApkAnalysisInstallStage.toDependency(): DependencyInstallStage = when (this) {
    ApkAnalysisInstallStage.CHECKING -> DependencyInstallStage.CHECKING
    ApkAnalysisInstallStage.DOWNLOADING -> DependencyInstallStage.DOWNLOADING
    ApkAnalysisInstallStage.PREPARING -> DependencyInstallStage.PREPARING
    ApkAnalysisInstallStage.INSTALLING_JAVA -> DependencyInstallStage.INSTALLING_JAVA
    ApkAnalysisInstallStage.ACTIVATING -> DependencyInstallStage.ACTIVATING
    ApkAnalysisInstallStage.VERIFYING, ApkAnalysisInstallStage.COMPLETE -> DependencyInstallStage.VERIFYING
}

private fun ReaInstallStage.toDependency(): DependencyInstallStage = when (this) {
    ReaInstallStage.CHECKING -> DependencyInstallStage.CHECKING
    ReaInstallStage.DOWNLOADING -> DependencyInstallStage.DOWNLOADING
    ReaInstallStage.PREPARING -> DependencyInstallStage.PREPARING
    ReaInstallStage.INSTALLING_JAVA -> DependencyInstallStage.INSTALLING_JAVA
    ReaInstallStage.ACTIVATING -> DependencyInstallStage.ACTIVATING
    ReaInstallStage.VERIFYING -> DependencyInstallStage.VERIFYING
}

// 完成（COMPLETE）不作为进度上报：结果由返回值决定，避免界面在结果到达前先显示“完成”。
private fun AlpineInstallProgress.toDependency(): DependencyInstallProgress? =
    if (stage == AlpineInstallStage.COMPLETE) {
        null
    } else {
        DependencyInstallProgress(stage.toDependency(), downloadedBytes, totalBytes, extractedEntries = extractedEntries)
    }

private fun DebianInstallProgress.toDependency(): DependencyInstallProgress? =
    if (stage == DebianInstallStage.COMPLETE) {
        null
    } else {
        DependencyInstallProgress(stage.toDependency(), downloadedBytes, totalBytes, extractedEntries = extractedEntries)
    }

private fun PackageProfileInstallProgress.toDependency(): DependencyInstallProgress? =
    if (stage == PackageProfileInstallStage.COMPLETE) null else DependencyInstallProgress(stage.toDependency(), downloadedBytes, totalBytes)

private fun ApkAnalysisInstallProgress.toDependency(): DependencyInstallProgress? =
    if (stage == ApkAnalysisInstallStage.COMPLETE) {
        null
    } else {
        DependencyInstallProgress(stage.toDependency(), downloadedBytes, totalBytes, artifactName?.let(::apkArtifactLabel))
    }

/** 工具名是专有名词，不随语言变化。 */
private fun apkArtifactLabel(id: String): String = when (id) {
    "jadx" -> "JADX"
    "apktool" -> "Apktool"
    "apkeditor" -> "APKEditor"
    else -> id
}

@get:StringRes
internal val DependencyTarget.titleRes: Int
    get() = when (this) {
        DependencyTarget.BASE -> R.string.maple_dependencies_target_base
        DependencyTarget.BASE_TOOLS -> R.string.maple_dependencies_target_base_tools
        DependencyTarget.PYTHON -> R.string.linux_python_tools
        DependencyTarget.NODE -> R.string.linux_node_tools
        DependencyTarget.SSH -> R.string.linux_ssh_tools
        DependencyTarget.APK_ANALYSIS -> R.string.ui_apk_analysis_95ad17
        DependencyTarget.REA -> R.string.maple_rea_title
        DependencyTarget.DEVELOPMENT -> R.string.maple_dependencies_target_development
        DependencyTarget.GIT -> R.string.maple_dependencies_target_git
        DependencyTarget.MEDIA -> R.string.maple_dependencies_target_media
        DependencyTarget.NETWORK -> R.string.maple_dependencies_target_network
        DependencyTarget.NATIVE_TOOLS -> R.string.maple_dependencies_target_native
        DependencyTarget.ANDROID_BUILD -> R.string.maple_dependencies_target_android_build
        DependencyTarget.KIMI_CLI -> R.string.maple_dependencies_target_kimi
    }

/** 工具组与 Kimi CLI 的一句说明：列出会装上的命令，按发行版写真实的包。 */
@StringRes
internal fun DependencyTarget.packageSummaryRes(distribution: LinuxDistribution): Int? = when (this) {
    DependencyTarget.DEVELOPMENT -> R.string.maple_dependencies_target_development_summary
    DependencyTarget.GIT -> R.string.maple_dependencies_target_git_summary
    DependencyTarget.MEDIA -> R.string.maple_dependencies_target_media_summary
    DependencyTarget.NETWORK -> when (distribution) {
        LinuxDistribution.ALPINE -> R.string.maple_dependencies_target_network_summary_alpine
        LinuxDistribution.DEBIAN -> R.string.maple_dependencies_target_network_summary_debian
    }
    DependencyTarget.NATIVE_TOOLS -> R.string.maple_dependencies_target_native_summary
    DependencyTarget.ANDROID_BUILD -> R.string.maple_dependencies_target_android_build_summary
    DependencyTarget.KIMI_CLI -> R.string.maple_dependencies_target_kimi_summary
    else -> null
}

/** 目标在 [distribution] 上不可用的原因；可用的目标不会用到。 */
@StringRes
internal fun DependencyTarget.unavailableReasonRes(distribution: LinuxDistribution): Int = when {
    this == DependencyTarget.ANDROID_BUILD && distribution == LinuxDistribution.ALPINE ->
        R.string.maple_dependencies_unavailable_android_build_alpine
    else -> R.string.maple_dependencies_unavailable_generic
}

internal fun LinuxDistribution.label(context: Context): String = context.getString(
    when (this) {
        LinuxDistribution.ALPINE -> R.string.linux_distribution_alpine
        LinuxDistribution.DEBIAN -> R.string.linux_distribution_debian
    },
)

@StringRes
internal fun DependencyInstallStage.labelRes(): Int = when (this) {
    DependencyInstallStage.WAITING -> R.string.maple_dependencies_stage_waiting
    DependencyInstallStage.CHECKING -> R.string.maple_dependencies_stage_checking
    DependencyInstallStage.DOWNLOADING -> R.string.maple_dependencies_stage_downloading
    DependencyInstallStage.EXTRACTING -> R.string.maple_dependencies_stage_extracting
    DependencyInstallStage.INSTALLING_PACKAGES -> R.string.maple_dependencies_stage_installing_packages
    DependencyInstallStage.PREPARING -> R.string.linux_apk_stage_preparing
    DependencyInstallStage.INSTALLING_JAVA -> R.string.maple_dependencies_apk_stage_dependencies
    DependencyInstallStage.ACTIVATING -> R.string.maple_dependencies_stage_activating
    DependencyInstallStage.VERIFYING -> R.string.maple_dependencies_stage_verifying
}

/**
 * 失败原因：已知错误码给出对应说明，再接真实原因（状态码、退出码、空间数字）与命令输出的最后几行。
 * 只有什么事实都没有时才退回“某阶段失败”。
 */
internal fun dependencyFailureReason(
    context: Context,
    stage: DependencyInstallStage,
    code: String?,
    message: String?,
    cause: InstallFailure?,
): String {
    val codeHeadline = code?.let { knownCode ->
        when (knownCode) {
            "APT_REPAIR_FAILED" -> R.string.linux_debian_repair_failed
            "INSTALL_TIMEOUT" -> R.string.linux_debian_install_timeout
            "PROOT_START_FAILED" -> R.string.maple_dependencies_reason_proot_start
            "INSTALL_DIRECTORY_UNAVAILABLE" -> R.string.maple_dependencies_reason_directory
            "STAGING_CLEANUP_FAILED" -> R.string.maple_dependencies_reason_staging
            "ENVIRONMENT_ALREADY_EXISTS" -> R.string.maple_dependencies_reason_exists
            "ENVIRONMENT_ACTIVATION_FAILED" -> R.string.maple_dependencies_reason_activation
            "INSTALL_IO_FAILED" -> R.string.maple_dependencies_reason_io
            "INVALID_ARCHIVE" -> R.string.maple_dependencies_reason_archive
            else -> null
        }?.let { context.getString(it) }
    }
    val causeLine = cause?.let { describeInstallFailure(context, it) }
    val tail = cause?.outputTailLines().orEmpty()
    val parts = listOfNotNull(
        codeHeadline,
        causeLine,
        message.takeIf { codeHeadline == null && causeLine == null },
    ) + tail
    return parts.filter { it.isNotBlank() }.distinct().joinToString("\n").ifBlank {
        context.getString(R.string.maple_dependencies_reason_stage_failed, context.getString(stage.labelRes()))
    }
}

internal fun describeInstallFailure(context: Context, failure: InstallFailure): String = when (failure) {
    is InstallFailure.Http -> context.getString(R.string.maple_dependencies_reason_http, failure.status, hostOf(failure.url))
    is InstallFailure.Network -> context.getString(R.string.maple_dependencies_reason_network, hostOf(failure.url), failure.error)
    is InstallFailure.SizeMismatch -> context.getString(
        R.string.maple_dependencies_reason_size,
        Formatter.formatShortFileSize(context, failure.receivedBytes),
        Formatter.formatShortFileSize(context, failure.expectedBytes),
    )
    is InstallFailure.ChecksumMismatch -> context.getString(R.string.maple_dependencies_reason_checksum, hostOf(failure.url))
    is InstallFailure.AllSourcesFailed -> context.getString(
        R.string.maple_dependencies_reason_all_sources,
        failure.attempts,
        describeInstallFailure(context, failure.last),
    )
    is InstallFailure.Exit -> context.getString(R.string.maple_dependencies_reason_exit, failure.code)
    is InstallFailure.Timeout -> context.getString(R.string.maple_dependencies_reason_timeout, failure.seconds.toInt())
    InstallFailure.StartFailed -> context.getString(R.string.maple_dependencies_reason_start)
    is InstallFailure.NoSpace -> context.getString(
        R.string.linux_insufficient_space,
        Formatter.formatShortFileSize(context, failure.requiredBytes),
        Formatter.formatShortFileSize(context, failure.availableBytes),
    )
    is InstallFailure.Error -> failure.message
}

private fun InstallFailure.outputTailLines(): List<String> = when (this) {
    is InstallFailure.Exit -> outputTail
    is InstallFailure.Timeout -> outputTail
    else -> emptyList()
}

private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull() ?: url
