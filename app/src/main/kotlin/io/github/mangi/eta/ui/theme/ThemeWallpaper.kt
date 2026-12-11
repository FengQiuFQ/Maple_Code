package io.github.mangi.eta.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.mangi.eta.data.theme.ThemeImageEffects
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import java.io.File
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.TextStyles

/** 正在使用的主题（所有界面宿主都提供，未使用主题时为 null）。 */
val LocalThemeRuntime = staticCompositionLocalOf<ThemeRuntime?> { null }

/**
 * 当前宿主的主题壁纸；只有主界面（MainActivity）在主题带壁纸时提供，其余宿主与未使用主题时为 null。
 * 不为 null 时界面颜色已按壁纸调整（见 [withWallpaperAlpha]）。
 */
internal val LocalThemeWallpaper = staticCompositionLocalOf<ThemeWallpaperSpec?> { null }

/**
 * 主题壁纸的文件来源（按当前明暗解析，只做 `File.isFile` 检查）。
 * 某页的图片：分页图（勾选分页壁纸时）→ 主壁纸 → 主页分页图 → 视频首帧 → 无。
 */
@Immutable
internal class ThemeWallpaperSources(
    private val images: Map<ThemePageSlot, File>,
    /** 主页动态壁纸；未勾选视频或用户关闭视频时为 null。 */
    val homeVideo: File?,
    /** 视频首帧：视频开始渲染前垫在下面。 */
    val videoPoster: File?,
) {
    fun imageFor(slot: ThemePageSlot): File? = images[slot]

    /** 主页实际垫底的图片：有视频时优先首帧，与视频第一帧衔接。 */
    val homeUnderlay: File? get() = if (homeVideo != null) videoPoster ?: images[ThemePageSlot.HOME] else images[ThemePageSlot.HOME]

    /** [slot] 页实际垫底的图片（主页为 [homeUnderlay]）。 */
    fun underlayFor(slot: ThemePageSlot): File? = if (slot == ThemePageSlot.HOME) homeUnderlay else images[slot]

    val isEmpty: Boolean get() = images.isEmpty() && homeVideo == null

    companion object {
        fun resolve(runtime: ThemeRuntime, dark: Boolean): ThemeWallpaperSources? {
            val wallpaperPart = runtime.has(ThemePart.WALLPAPER)
            val pagesPart = runtime.has(ThemePart.PAGE_WALLPAPERS)
            val videoPart = runtime.has(ThemePart.VIDEO)
            if (!wallpaperPart && !pagesPart && !videoPart) return null
            val variant = runtime.manifest.resolve(dark)
            val pages = if (pagesPart) {
                variant.pages.mapNotNull { (slot, name) -> runtime.file(name)?.let { slot to it } }.toMap()
            } else {
                emptyMap()
            }
            val main = if (wallpaperPart) runtime.file(variant.wallpaper) else null
            val poster = if (wallpaperPart || videoPart) runtime.file(variant.videoPoster) else null
            val homePage = pages[ThemePageSlot.HOME]
            val images = buildMap {
                ThemePageSlot.entries.forEach { slot ->
                    (pages[slot] ?: main ?: homePage ?: poster)?.let { put(slot, it) }
                }
            }
            val video = if (videoPart && runtime.adjustments.videoEnabled) runtime.file(variant.video) else null
            return ThemeWallpaperSources(images, video, poster).takeUnless { it.isEmpty }
        }
    }
}

/** 主界面壁纸的完整描述：来源 + 生效值 + 各页的亮度与中性色极性。 */
@Immutable
internal class ThemeWallpaperSpec(
    val sources: ThemeWallpaperSources,
    val opacity: Float,
    /** 用户 / 主题的带符号遮罩（可读性守卫前）。 */
    val dim: Float,
    val blurDp: Float,
    val effects: ThemeImageEffects?,
    /** 根部（主页壁纸决定的）中性色极性：状态栏以外的浮层、弹窗沿用它。 */
    val darkNeutrals: Boolean,
    /** 解码边长（像素）。 */
    val maxDimension: Int,
    /** 同路径主题重装后，壁纸与亮度缓存使用新的安装版本。 */
    val contentVersion: Long = 0L,
    /** 应用当前是否为深色模式；深色模式下各页始终用深色中性色。 */
    val isDark: Boolean = darkNeutrals,
    /** 各页垫底图片的亮度分布；浅色模式下在全部算出后才生效，未知的页沿用 [darkNeutrals]。 */
    val pageStats: Map<ThemePageSlot, ThemeLumaStats?> = emptyMap(),
) {
    /** [slot] 页垫底的图片；主页有视频时为视频首帧。 */
    fun imageFor(slot: ThemePageSlot): File? = sources.underlayFor(slot)

    /**
     * [slot] 页的中性色极性（参考 MapleSU：中性色跟随这一页的图片，强调色保持不变）。
     * 浅色模式下这一页的图片偏暗时改用深色中性色，偏亮时用浅色中性色。
     */
    fun darkNeutralsFor(slot: ThemePageSlot): Boolean =
        isDark || pageStats[slot]?.mean?.let { ThemeWallpaperMath.useDarkNeutrals(false, it) } ?: darkNeutrals

    val colorMatrix: FloatArray? = ThemeWallpaperMath.effectMatrix(effects)
}

/**
 * 页面重新提供 MIUIX 主题用的配色与字体样式，都是随输入更新的新实例
 * （根部 MIUIX 持有的是原地更新的副本，直接传给内层主题会错过后续变化）。
 * [other] 是另一种极性的整套配色（已按壁纸调好透明度），只在浅色模式、带壁纸时存在。
 */
@Immutable
internal class ThemeNeutralPalettes(
    val root: Colors,
    val rootDark: Boolean,
    val other: Colors?,
    val textStyles: TextStyles,
) {
    /** 是否需要换用另一套配色。 */
    fun flips(darkNeutrals: Boolean): Boolean = other != null && darkNeutrals != rootDark

    fun forDarkNeutrals(darkNeutrals: Boolean): Colors = if (flips(darkNeutrals)) other ?: root else root
}

internal val LocalThemeNeutralPalettes = staticCompositionLocalOf<ThemeNeutralPalettes?> { null }

/**
 * 正在显示的页面上报各自的中性色极性；最后进入的页面在最上层，状态栏图标跟随它。
 * 页面离开组合时撤回。
 */
@Stable
internal class ThemePagePolarity {
    private class Entry(val token: Any, val dark: Boolean)

    private val entries = mutableStateListOf<Entry>()

    /** 最上层页面的极性；没有页面上报时为 null。 */
    val top: Boolean? get() = entries.lastOrNull()?.dark

    fun report(token: Any, dark: Boolean) {
        val index = entries.indexOfFirst { it.token === token }
        when {
            index < 0 -> entries.add(Entry(token, dark))
            entries[index].dark != dark -> entries[index] = Entry(token, dark)
        }
    }

    fun remove(token: Any) {
        entries.removeAll { it.token === token }
    }
}

internal val LocalThemePagePolarity = staticCompositionLocalOf<ThemePagePolarity?> { null }
