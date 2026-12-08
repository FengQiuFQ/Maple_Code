package io.github.mangi.eta.agent.terminal.linux

import android.content.Context
import java.io.File
import io.github.mangi.eta.agent.terminal.LinuxDistribution

/** Maple_Code 管理的 Linux 工具环境路径；内部历史包名不参与对外展示。 */
internal object AlpineEnvironmentPaths {
    const val READY_MARKER = LinuxEnvironmentPaths.READY_MARKER
    const val COMMON_TOOLS_MARKER = ".eta-common-tools-ready"
    const val APK_ANALYSIS_MARKER = ".eta-apk-analysis-ready"
    const val PYTHON_TOOLS_MARKER = ".eta-python-tools-ready"
    const val NODE_TOOLS_MARKER = ".eta-node-tools-ready"
    const val SSH_TOOLS_MARKER = ".eta-ssh-tools-ready"
    const val TOOLSET_REVISION = 1
    const val APK_ANALYSIS_REVISION = 1
    const val PYTHON_TOOLS_REVISION = 1
    // revision 2：Debian 规格补装 libatomic1，已就绪环境需重走安装补齐依赖。
    const val NODE_TOOLS_REVISION = 2
    const val SSH_TOOLS_REVISION = 1

    // 工具组：只装发行版仓库里的包，完成标记与 revision 规则同上（标记名沿用内部前缀，不对外展示）。
    const val DEVELOPMENT_TOOLS_MARKER = ".eta-development-tools-ready"
    const val GIT_TOOLS_MARKER = ".eta-git-tools-ready"
    const val MEDIA_TOOLS_MARKER = ".eta-media-tools-ready"
    const val NETWORK_TOOLS_MARKER = ".eta-network-tools-ready"
    const val NATIVE_TOOLS_MARKER = ".eta-native-tools-ready"
    const val ANDROID_BUILD_TOOLS_MARKER = ".eta-android-build-tools-ready"
    const val KIMI_CLI_MARKER = ".eta-kimi-cli-ready"
    const val DEVELOPMENT_TOOLS_REVISION = 1
    const val GIT_TOOLS_REVISION = 1
    const val MEDIA_TOOLS_REVISION = 1
    const val NETWORK_TOOLS_REVISION = 1
    const val NATIVE_TOOLS_REVISION = 1
    const val ANDROID_BUILD_TOOLS_REVISION = 1
    const val KIMI_CLI_REVISION = 1

    fun environmentDir(context: Context): File =
        LinuxEnvironmentPaths.environmentDir(context, LinuxDistribution.ALPINE)

    fun rootfsDir(context: Context): File =
        LinuxEnvironmentPaths.rootfsDir(context, LinuxDistribution.ALPINE)

    fun artifactDir(context: Context): File =
        File(context.cacheDir, "linux-installer/artifacts")

    fun profileStagingDir(context: Context, profile: String): File =
        File(context.cacheDir, "linux-installer/profiles/$profile.installing")

    fun rootfsReady(rootfsPath: String?): Boolean {
        return LinuxEnvironmentPaths.rootfsReady(rootfsPath)
    }

    fun commonToolsReady(rootfsPath: String?): Boolean {
        if (!rootfsReady(rootfsPath)) return false
        val marker = File(rootfsPath, COMMON_TOOLS_MARKER)
        if (!marker.isFile) return false
        return runCatching {
            marker.useLines { lines ->
                lines.any { line -> line.trim() == "toolset=$TOOLSET_REVISION" }
            }
        }.getOrDefault(false)
    }

}
