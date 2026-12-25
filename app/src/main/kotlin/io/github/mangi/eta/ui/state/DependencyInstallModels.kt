package io.github.mangi.eta.ui.state

import androidx.compose.runtime.Immutable
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.linux.InstallLogSink

/**
 * 可安装的依赖目标；[slug] 进入稳定的目标标识，不随界面文案变化。
 * 声明顺序就是依赖顺序：每个目标的 [requires] 都排在它前面，“全部安装”按这个顺序排队。
 */
internal enum class DependencyTarget(val slug: String) {
    BASE("base"),
    BASE_TOOLS("base-tools"),
    PYTHON("python"),
    NODE("node"),
    SSH("ssh"),
    APK_ANALYSIS("apk-analysis"),
    REA("rea"),
    DEVELOPMENT("development"),
    GIT("git"),
    MEDIA("media"),
    NETWORK("network"),
    NATIVE_TOOLS("native-tools"),
    ANDROID_BUILD("android-build"),
    KIMI_CLI("kimi-cli"),
    ;

    /** 安装前必须就绪的目标；可选工具都依赖基础工具，基础工具依赖基础环境，Kimi CLI 用 Python 组件里的 uv。 */
    val requires: DependencyTarget?
        get() = when (this) {
            BASE -> null
            BASE_TOOLS -> BASE
            KIMI_CLI -> PYTHON
            REA -> NODE
            PYTHON, NODE, SSH, APK_ANALYSIS,
            DEVELOPMENT, GIT, MEDIA, NETWORK, NATIVE_TOOLS, ANDROID_BUILD -> BASE_TOOLS
        }

    /** 发行版仓库里有没有这组软件包；没有的目标在该发行版上显示为不可用并写明原因。 */
    fun availableOn(distribution: LinuxDistribution): Boolean = when (this) {
        ANDROID_BUILD -> distribution == LinuxDistribution.DEBIAN
        else -> true
    }

    companion object {
        val OPTIONAL = listOf(PYTHON, NODE, SSH, APK_ANALYSIS, REA)

        /** 只从发行版包管理器安装的工具组。 */
        val TOOL_GROUPS = listOf(DEVELOPMENT, GIT, MEDIA, NETWORK, NATIVE_TOOLS, ANDROID_BUILD)

        /** 依赖顺序（即声明顺序）下、在 [distribution] 上可用的全部目标。 */
        fun installOrder(distribution: LinuxDistribution): List<DependencyTarget> =
            entries.filter { it.availableOn(distribution) }
    }
}

/**
 * 安装目标的稳定标识，形如 `debian-base-tools`，用于 `AppRoute.InstallLog(targetId)` 与日志文件名。
 * 发行版进入标识：两个发行版的同名目标是两份独立的安装与日志。
 */
@Immutable
internal data class DependencyTargetId(
    val distribution: LinuxDistribution,
    val target: DependencyTarget,
) {
    val value: String get() = "${distribution.wireName}-${target.slug}"

    override fun toString(): String = value

    companion object {
        fun parse(value: String): DependencyTargetId? {
            val distribution = LinuxDistribution.entries.firstOrNull { value.startsWith("${it.wireName}-") } ?: return null
            val slug = value.removePrefix("${distribution.wireName}-")
            val target = DependencyTarget.entries.firstOrNull { it.slug == slug } ?: return null
            return DependencyTargetId(distribution, target)
        }

        fun all(): List<DependencyTargetId> = LinuxDistribution.entries.flatMap { distribution ->
            DependencyTarget.entries.map { target -> DependencyTargetId(distribution, target) }
        }
    }
}

/** 统一的安装阶段；各安装器的阶段映射到这里，界面只认这一套。 */
internal enum class DependencyInstallStage {
    WAITING,
    CHECKING,
    DOWNLOADING,
    EXTRACTING,
    INSTALLING_PACKAGES,
    PREPARING,
    INSTALLING_JAVA,
    ACTIVATING,
    VERIFYING,
}

@Immutable
internal sealed interface DependencyInstallState {
    data object NotInstalled : DependencyInstallState

    /** 已排队，等前一个安装结束；同一时间只运行一个安装。 */
    data object Queued : DependencyInstallState

    /**
     * [totalBytes] 大于 0 时字节进度确定；[item] 是正在下载的具体制品（例如 APK 分析的 JADX），没有则为 null。
     * [startedAtMillis] 是本目标开始执行的时间，界面据此显示已用时间；[extractedEntries] 是免 Root 解包已处理的条目数。
     * [currentPackage] 来自包管理器输出（apk 的 `(3/12) Installing x`、apt 的 `Get:`/`Unpacking`/`Setting up`），
     * [packageIndex]/[packageTotal] 只在包管理器给出计数时大于 0。
     */
    data class Installing(
        val stage: DependencyInstallStage,
        val downloadedBytes: Long = 0,
        val totalBytes: Long = 0,
        val item: String? = null,
        val startedAtMillis: Long = 0,
        val extractedEntries: Long = 0,
        val currentPackage: String? = null,
        val packageIndex: Int = 0,
        val packageTotal: Int = 0,
    ) : DependencyInstallState {
        val fraction: Float?
            get() = when {
                stage == DependencyInstallStage.DOWNLOADING && totalBytes > 0L ->
                    (downloadedBytes.toDouble() / totalBytes.toDouble()).toFloat().coerceIn(0f, 1f)
                stage == DependencyInstallStage.INSTALLING_PACKAGES && packageTotal > 0 && packageIndex > 0 ->
                    (packageIndex.toFloat() / packageTotal.toFloat()).coerceIn(0f, 1f)
                else -> null
            }
    }

    data class Installed(val version: String?) : DependencyInstallState

    /** [reason] 是真实原因：服务端状态码、命令退出码与最后几行输出、或空间数字。 */
    data class Failed(val stage: DependencyInstallStage, val reason: String) : DependencyInstallState
}

internal val DependencyInstallState.isPending: Boolean
    get() = this is DependencyInstallState.Installing || this == DependencyInstallState.Queued

/** 安装器上报的进度。 */
internal data class DependencyInstallProgress(
    val stage: DependencyInstallStage,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val item: String? = null,
    val extractedEntries: Long = 0,
)

internal sealed interface DependencyInstallOutcome {
    data class Succeeded(val version: String?) : DependencyInstallOutcome
    data class Failed(val stage: DependencyInstallStage, val reason: String) : DependencyInstallOutcome
}

/** 就绪探测的结果：只看安装器写下的完成标记，不看界面状态。 */
internal sealed interface DependencyProbe {
    data object Missing : DependencyProbe
    data class Ready(val version: String?) : DependencyProbe
}

/**
 * Store 与具体安装器之间的边界：生产实现包装 `agent/terminal/linux` 的安装器，测试用假实现。
 * [install] 的 [log] 由 Store 提供，安装器把真实过程写进去。
 */
internal interface DependencyInstaller {
    /** 当前目标是否在所选发行版、所选执行方式下真实就绪；会读文件，调用方放在 IO 线程。 */
    fun probe(): DependencyProbe

    /** 当前执行方式是否必须持有前台执行资格才能运行。 */
    val requiresForeground: Boolean

    /** 写进日志开头的一行：装到哪个发行版、哪种执行方式。 */
    fun describe(): String = ""

    /** 只预取固定制品，不写 rootfs；生命周期由安装队列持有，队列结束时取消并清理未消费的缓存。 */
    suspend fun prefetch(log: InstallLogSink) = Unit

    suspend fun install(
        log: InstallLogSink,
        onProgress: suspend (DependencyInstallProgress) -> Unit,
    ): DependencyInstallOutcome
}

/** 日志中的一行：[sequence] 单调递增，界面用它做稳定 key。 */
@Immutable
internal data class DependencyLogLine(
    val sequence: Long,
    val timeMillis: Long,
    val text: String,
)
