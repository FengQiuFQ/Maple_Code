package io.github.mangi.eta.ui.screens.settings.theme

import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.StoreTheme
import io.github.mangi.eta.data.theme.ThemeCatalogDialect
import io.github.mangi.eta.data.theme.ThemeCatalogState
import io.github.mangi.eta.data.theme.ThemeDeviceType
import io.github.mangi.eta.data.theme.ThemeDownloadState
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStoreException
import java.net.URI
import kotlin.math.roundToInt

/*
 * 主题商店界面用到的纯计算：筛选、目录展示状态、卡片状态、调整项的有效值。
 * 只从 ThemeStoreService 给出的状态推导，不做任何读写。
 */

/** 商店页的两个分区。 */
internal enum class ThemeStoreSection { ONLINE, DOWNLOADED }

/** 在线目录的筛选项；每种目录格式只出现其中几项，见 [themeFiltersFor]。 */
internal enum class ThemeStoreFilter { ALL, PHONE, TABLET, ADAPTIVE, DYNAMIC }

internal fun themeFiltersFor(dialect: ThemeCatalogDialect): List<ThemeStoreFilter> = when (dialect) {
    ThemeCatalogDialect.FINASU -> listOf(ThemeStoreFilter.ALL, ThemeStoreFilter.PHONE, ThemeStoreFilter.TABLET)
    ThemeCatalogDialect.SUKISU -> listOf(ThemeStoreFilter.ALL, ThemeStoreFilter.ADAPTIVE, ThemeStoreFilter.DYNAMIC)
}

/** 按筛选项与关键词（名称、作者、标签、简介）过滤目录。 */
internal fun filterStoreThemes(
    themes: List<StoreTheme>,
    query: String,
    filter: ThemeStoreFilter,
): List<StoreTheme> {
    val term = query.trim()
    return themes.filter { theme ->
        val matchesFilter = when (filter) {
            ThemeStoreFilter.ALL -> true
            ThemeStoreFilter.PHONE -> theme.deviceType == ThemeDeviceType.PHONE
            ThemeStoreFilter.TABLET -> theme.deviceType == ThemeDeviceType.TABLET
            ThemeStoreFilter.ADAPTIVE -> theme.adaptive
            ThemeStoreFilter.DYNAMIC -> theme.dynamic
        }
        matchesFilter && (
            term.isEmpty() ||
                theme.name.contains(term, ignoreCase = true) ||
                theme.author.contains(term, ignoreCase = true) ||
                theme.description.contains(term, ignoreCase = true) ||
                theme.tags.any { it.contains(term, ignoreCase = true) }
            )
    }
}

/** 已下载列表的关键词过滤。 */
internal fun filterInstalledThemes(themes: List<InstalledTheme>, query: String): List<InstalledTheme> {
    val term = query.trim()
    if (term.isEmpty()) return themes
    return themes.filter { theme ->
        theme.manifest.name.contains(term, ignoreCase = true) ||
            theme.manifest.author.contains(term, ignoreCase = true)
    }
}

/** 网格列数：FinaSU 是竖版截图，两列；SukiSU 是 16:9 横图，手机一列、宽屏两列。 */
internal fun themeGridColumns(dialect: ThemeCatalogDialect, wideScreen: Boolean): Int = when (dialect) {
    ThemeCatalogDialect.FINASU -> 2
    ThemeCatalogDialect.SUKISU -> if (wideScreen) 2 else 1
}

/** 在线分区要展示的目录状态。 */
internal sealed interface ThemeCatalogView {
    /** 还没有任何可显示的条目。 */
    data object Loading : ThemeCatalogView

    data class Failed(val failure: ThemeStoreException) : ThemeCatalogView

    /**
     * 有条目可显示。[refreshing] 表示正在拉取新目录（先显示缓存）；
     * [stale] 为 true 时显示的是上次获取的目录，[staleFailure] 是这次失败的原因。
     */
    data class Content(
        val themes: List<StoreTheme>,
        val refreshing: Boolean = false,
        val stale: Boolean = false,
        val staleFailure: ThemeStoreException? = null,
    ) : ThemeCatalogView
}

internal fun themeCatalogView(state: ThemeCatalogState, selectedSourceId: String): ThemeCatalogView {
    // 切换来源后、新来源的状态到达之前，不展示上一个来源的目录。
    if (state.sourceId != selectedSourceId) return ThemeCatalogView.Loading
    return when (state) {
        is ThemeCatalogState.Loading -> if (state.cached.isEmpty()) {
            ThemeCatalogView.Loading
        } else {
            ThemeCatalogView.Content(themes = state.cached, refreshing = true)
        }
        is ThemeCatalogState.Loaded -> ThemeCatalogView.Content(
            themes = state.themes,
            stale = state.fromCache,
            staleFailure = state.failure.takeIf { state.fromCache },
        )
        is ThemeCatalogState.Failed -> ThemeCatalogView.Failed(state.failure)
    }
}

/** 打开商店或切换来源时是否需要拉取目录：当前来源还没有结果，或上次失败。 */
internal fun shouldRefreshCatalog(state: ThemeCatalogState, selectedSourceId: String): Boolean =
    state.sourceId != selectedSourceId || state is ThemeCatalogState.Failed

/** 商店条目在卡片与详情里的状态。 */
internal sealed interface StoreThemeStatus {
    data object NotDownloaded : StoreThemeStatus

    data object Queued : StoreThemeStatus

    /** [percent] 为 null 时服务端没有给出总大小。 */
    data class Downloading(val fraction: Float?) : StoreThemeStatus {
        val percent: Int? get() = fraction?.let { (it * 100f).roundToInt().coerceIn(0, 100) }
    }

    data object Verifying : StoreThemeStatus

    data object Installing : StoreThemeStatus

    data class Failed(val failure: ThemeStoreException) : StoreThemeStatus

    data class Downloaded(val installed: InstalledTheme) : StoreThemeStatus

    data class InUse(val installed: InstalledTheme) : StoreThemeStatus

    /** 下载任务仍在进行（可以取消）。 */
    val isBusy: Boolean get() = this is Queued || this is Downloading || this is Verifying || this is Installing

    val installedTheme: InstalledTheme?
        get() = when (this) {
            is Downloaded -> installed
            is InUse -> installed
            else -> null
        }
}

/** 下载任务优先（重新下载时显示进度），没有任务时按是否已安装、是否正在使用。 */
internal fun storeThemeStatus(
    download: ThemeDownloadState?,
    installed: InstalledTheme?,
    activeThemeId: String?,
): StoreThemeStatus = when (download) {
    ThemeDownloadState.Queued -> StoreThemeStatus.Queued
    is ThemeDownloadState.Downloading -> StoreThemeStatus.Downloading(download.fraction)
    ThemeDownloadState.Verifying -> StoreThemeStatus.Verifying
    ThemeDownloadState.Installing -> StoreThemeStatus.Installing
    is ThemeDownloadState.Failed -> StoreThemeStatus.Failed(download.failure)
    null -> when {
        installed == null -> StoreThemeStatus.NotDownloaded
        installed.id == activeThemeId -> StoreThemeStatus.InUse(installed)
        else -> StoreThemeStatus.Downloaded(installed)
    }
}

/** 应用面板的初始勾选：正在使用这个主题时沿用它现在的部分，否则全选。 */
internal fun initialApplyParts(theme: InstalledTheme, active: ThemeRuntime?): Set<ThemePart> {
    val available = theme.manifest.parts
    if (active != null && active.manifest.id == theme.id) {
        val current = active.parts intersect available
        if (current.isNotEmpty()) return current
    }
    return available
}

/** 渲染层未给出时的壁纸效果默认值，与渲染规则一致。 */
internal object ThemeAdjustmentDefaults {
    const val SURFACE_OPACITY = 0.5f
    const val DIM = 0f
    const val BLUR_DP = 0f
    const val MAX_BLUR_DP = 40f
}

/** 调整项的当前有效值：用户调整 → 主题包（按明暗） → 默认值。 */
internal data class EffectiveThemeAdjustments(
    val opacityPercent: Int,
    val dimPercent: Int,
    val blurDp: Int,
    val videoEnabled: Boolean,
)

internal fun effectiveThemeAdjustments(runtime: ThemeRuntime, dark: Boolean): EffectiveThemeAdjustments {
    val variant = runtime.manifest.resolve(dark)
    val adjustments = runtime.adjustments
    val opacity = adjustments.surfaceOpacity ?: variant.surfaceOpacity ?: ThemeAdjustmentDefaults.SURFACE_OPACITY
    val dim = adjustments.dim ?: variant.dim ?: ThemeAdjustmentDefaults.DIM
    val blur = adjustments.blurDp ?: variant.blurDp ?: ThemeAdjustmentDefaults.BLUR_DP
    return EffectiveThemeAdjustments(
        opacityPercent = (opacity * 100f).roundToInt().coerceIn(0, 100),
        dimPercent = (dim * 100f).roundToInt().coerceIn(-100, 100),
        blurDp = blur.roundToInt().coerceIn(0, ThemeAdjustmentDefaults.MAX_BLUR_DP.toInt()),
        videoEnabled = adjustments.videoEnabled,
    )
}

/** 带壁纸的部分；界面不透明度、遮罩、模糊只在应用了其中之一时出现。 */
internal val WallpaperParts: Set<ThemePart> = setOf(ThemePart.WALLPAPER, ThemePart.PAGE_WALLPAPERS, ThemePart.VIDEO)

/** 自定义来源地址的本地检查结果；通过后再由服务端拉取目录确认格式。 */
internal enum class SourceUrlProblem { NOT_HTTPS, MALFORMED }

internal fun checkSourceUrl(raw: String): SourceUrlProblem? {
    val url = raw.trim()
    if (url.isEmpty()) return null
    if (!url.startsWith("https://", ignoreCase = true)) return SourceUrlProblem.NOT_HTTPS
    val uri = runCatching { URI(url) }.getOrNull() ?: return SourceUrlProblem.MALFORMED
    if (uri.host.isNullOrBlank() || uri.userInfo != null) return SourceUrlProblem.MALFORMED
    return null
}

/** 来源列表里的地址摘要：只显示主机名。 */
internal fun sourceHost(url: String?): String? =
    url?.let { runCatching { URI(it.trim()).host }.getOrNull() }?.takeIf { it.isNotBlank() }
