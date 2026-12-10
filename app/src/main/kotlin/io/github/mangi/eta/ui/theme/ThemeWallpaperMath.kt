package io.github.mangi.eta.ui.theme

import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeImageEffects
import io.github.mangi.eta.data.theme.ThemeVariant
import kotlin.math.max
import kotlin.math.min

/**
 * 一张壁纸的亮度分布（sRGB 伽马空间 0..1，已计入图像效果）：平均值与最暗、最亮 10% 分位
 * （整图与页面顶部标题带取更极端的一个，见 [ThemeLuminance]）。
 * 平均值决定文字明暗，分位值让可读性守卫照顾到局部的亮斑与暗斑。
 */
internal data class ThemeLumaStats(val mean: Float, val low: Float, val high: Float) {
    val isFinite: Boolean get() = mean.isFinite() && low.isFinite() && high.isFinite()
}

/**
 * 壁纸模式下的纯数值规则：表面透明度、明暗极性、可读性遮罩与图像效果矩阵。
 * 不依赖 Compose，单元测试直接覆盖。
 *
 * “亮度”一律指 sRGB 伽马空间下的平均亮度 0..1（0.299R + 0.587G + 0.114B），
 * 与 Android 在伽马空间里叠加遮罩的方式一致，遮罩后的亮度因此可以线性推算。
 */
internal object ThemeWallpaperMath {
    const val DEFAULT_OPACITY = 0.5f
    const val DEFAULT_DIM = 0f
    const val DEFAULT_BLUR_DP = 0f
    const val MAX_BLUR_DP = 40f

    /** 顶栏、页面底色等“框架”表面的最低不透明度。 */
    const val CHROME_FLOOR = 0.1f

    /** 分组卡片在主题不透明度之上再混入的比例。 */
    const val GROUP_MIX = 0.12f

    /**
     * 分组卡片的可读性下限：浅色中性色 / 深色中性色。壁纸本身已按 [guardedDim] 调过明暗，
     * 卡片只需把正文和图片隔开一层，下限压低让壁纸透出来。
     */
    const val LIGHT_GROUP_FLOOR = 0.5f
    const val DARK_GROUP_FLOOR = 0.58f

    /** 抬高一层（surfaceContainerHigh）比分组多出的不透明度。 */
    const val RAISED_STEP = 0.08f

    /**
     * 聊天气泡（用户消息气泡、回答卡片）的不透明度：随主题不透明度变化，但比分组卡片更透，
     * 对话页大部分面积是气泡，壁纸主要靠这里露出来。
     */
    const val CHAT_BUBBLE_SCALE = 0.8f
    const val LIGHT_CHAT_BUBBLE_FLOOR = 0.32f
    const val DARK_CHAT_BUBBLE_FLOOR = 0.4f

    /** 用户消息气泡比回答卡片多出的不透明度，两种气泡仍能分清。 */
    const val CHAT_BUBBLE_RAISED_STEP = 0.08f

    /** 浮层（surfaceContainerHighest）固定接近不透明。 */
    const val OVERLAY_ALPHA = 0.96f

    /** 浅色模式下壁纸亮度低于它时改用深色中性色（浅色文字）。 */
    const val DARK_NEUTRAL_THRESHOLD = 0.5f

    /**
     * 浅色文字直接压在壁纸上时，壁纸遮罩后的平均亮度上限（正文对比度约 8:1）。
     * 定得再低，整张壁纸会被压成一片暗色。
     */
    const val DARK_NEUTRAL_MAX_LUMA = 0.3f

    /** 深色文字直接压在壁纸上时，壁纸遮罩后的平均亮度下限（正文对比度约 4.5:1）。 */
    const val LIGHT_NEUTRAL_MIN_LUMA = 0.48f

    /**
     * 局部可读性：浅色文字下，壁纸最亮的 10% 遮罩后不高于它；深色文字下，最暗的 10% 不低于下面的值。
     * 两个值对应正文色与背景约 3:1 的对比度（大标题、分组标题直接压在壁纸上的下限）。
     */
    const val LIGHT_TEXT_MAX_HIGH_LUMA = 0.55f
    const val DARK_TEXT_MIN_LOW_LUMA = 0.34f

    /** 实际生效的不透明度、遮罩、模糊：用户调整 → 主题包 → 默认值。 */
    data class Values(val opacity: Float, val dim: Float, val blurDp: Float)

    fun effectiveValues(adjustments: ThemeAdjustments, variant: ThemeVariant): Values = Values(
        opacity = (adjustments.surfaceOpacity ?: variant.surfaceOpacity ?: DEFAULT_OPACITY).finiteOr(DEFAULT_OPACITY)
            .coerceIn(0f, 1f),
        dim = (adjustments.dim ?: variant.dim ?: DEFAULT_DIM).finiteOr(DEFAULT_DIM).coerceIn(-1f, 1f),
        blurDp = (adjustments.blurDp ?: variant.blurDp ?: DEFAULT_BLUR_DP).finiteOr(DEFAULT_BLUR_DP)
            .coerceIn(0f, MAX_BLUR_DP),
    )

    fun chromeAlpha(opacity: Float): Float {
        val o = opacity.coerceIn(0f, 1f)
        return CHROME_FLOOR + (1f - CHROME_FLOOR) * o
    }

    fun groupAlpha(opacity: Float, darkNeutrals: Boolean): Float {
        val o = opacity.coerceIn(0f, 1f)
        val floor = if (darkNeutrals) DARK_GROUP_FLOOR else LIGHT_GROUP_FLOOR
        return max(o + (1f - o) * GROUP_MIX, floor)
    }

    fun raisedAlpha(groupAlpha: Float): Float = min(groupAlpha + RAISED_STEP, 1f)

    /** 聊天气泡的不透明度；[raised] 为用户消息气泡。 */
    fun chatBubbleAlpha(opacity: Float, darkNeutrals: Boolean, raised: Boolean): Float {
        val o = opacity.finiteOr(DEFAULT_OPACITY).coerceIn(0f, 1f)
        val floor = if (darkNeutrals) DARK_CHAT_BUBBLE_FLOOR else LIGHT_CHAT_BUBBLE_FLOOR
        val base = max(o * CHAT_BUBBLE_SCALE, floor)
        return if (raised) min(base + CHAT_BUBBLE_RAISED_STEP, 1f) else base
    }

    /**
     * 是否改用深色中性色。深色模式始终是；浅色模式只看壁纸本身的亮度（不含用户遮罩，
     * 拖动遮罩不会翻转文字极性）；亮度未知时保持应用自身的明暗。
     */
    fun useDarkNeutrals(isDark: Boolean, wallpaperLuma: Float?): Boolean =
        isDark || (wallpaperLuma != null && wallpaperLuma < DARK_NEUTRAL_THRESHOLD)

    /** 带符号遮罩后的亮度：正值叠黑色（压暗），负值叠白色（提亮）。 */
    fun scrimmedLuma(luma: Float, dim: Float): Float {
        val l = luma.coerceIn(0f, 1f)
        val d = dim.coerceIn(-1f, 1f)
        return if (d >= 0f) l * (1f - d) else l * (1f + d) - d
    }

    /**
     * 可读性守卫：返回实际使用的带符号遮罩。用户遮罩已满足要求时原样使用；
     * 深色中性色（浅色文字）把壁纸压到 [DARK_NEUTRAL_MAX_LUMA] 以下，浅色中性色（深色文字）提到
     * [LIGHT_NEUTRAL_MIN_LUMA] 以上；用户的反向遮罩只保留到不破坏可读性的程度。亮度未知时沿用用户遮罩。
     */
    fun guardedDim(dim: Float, luma: Float?, darkNeutrals: Boolean): Float =
        guardedDim(dim, luma?.takeIf { it.isFinite() }?.let { ThemeLumaStats(it, it, it) }, darkNeutrals)

    /**
     * 同上，另外照顾局部：浅色文字时最亮的 10% 压到 [LIGHT_TEXT_MAX_HIGH_LUMA] 以下，
     * 深色文字时最暗的 10% 提到 [DARK_TEXT_MIN_LOW_LUMA] 以上，大片亮斑或暗斑上的标题也看得清。
     * 遮罩越正越暗：浅色文字取满足两条的最小压暗量与用户值中较大者，深色文字取较小者。
     */
    fun guardedDim(dim: Float, stats: ThemeLumaStats?, darkNeutrals: Boolean): Float {
        val d = dim.finiteOr(0f).coerceIn(-1f, 1f)
        if (stats == null || !stats.isFinite) return d
        return if (darkNeutrals) {
            max(d, max(scrimBound(stats.mean, DARK_NEUTRAL_MAX_LUMA), scrimBound(stats.high, LIGHT_TEXT_MAX_HIGH_LUMA)))
        } else {
            min(d, min(scrimBound(stats.mean, LIGHT_NEUTRAL_MIN_LUMA), scrimBound(stats.low, DARK_TEXT_MIN_LOW_LUMA)))
        }
    }

    /**
     * 把亮度 [luma] 恰好带到 [target] 的带符号遮罩：比目标亮时为正（叠黑），比目标暗时为负（叠白）。
     * 浅色文字要求遮罩不小于它，深色文字要求不大于它。
     */
    private fun scrimBound(luma: Float, target: Float): Float {
        val l = luma.coerceIn(0f, 1f)
        return if (l > target) (1f - target / l).coerceIn(0f, 1f) else -((target - l) / (1f - l)).coerceIn(0f, 1f)
    }

    /**
     * SukiSU Nova 的图像效果矩阵（Android ColorMatrix 约定，4×5，平移量按 0..255）：
     * 先饱和度，再对比度（绕 128）与亮度偏移（±100 → ±255）。无效果时返回 null。
     */
    fun effectMatrix(effects: ThemeImageEffects?): FloatArray? {
        if (effects == null || effects.isIdentity) return null
        val s = (effects.saturation / 100f).finiteOr(1f).coerceIn(0f, 4f)
        val c = (effects.contrast / 100f).finiteOr(1f).coerceIn(0f, 4f)
        val b = (effects.brightness / 100f).finiteOr(0f).coerceIn(-1f, 1f) * 255f
        val inv = 1f - s
        val r = 0.213f * inv
        val g = 0.715f * inv
        val bl = 0.072f * inv
        val offset = 128f * (1f - c) + b
        return floatArrayOf(
            c * (r + s), c * g, c * bl, 0f, offset,
            c * r, c * (g + s), c * bl, 0f, offset,
            c * r, c * g, c * (bl + s), 0f, offset,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** 单个像素（0..255）经 [matrix] 后的亮度 0..1；[matrix] 为 null 时直接取原像素。 */
    fun pixelLuma(red: Int, green: Int, blue: Int, matrix: FloatArray?): Float {
        if (matrix == null) return (0.299f * red + 0.587f * green + 0.114f * blue) / 255f
        val r = (matrix[0] * red + matrix[1] * green + matrix[2] * blue + matrix[4]).coerceIn(0f, 255f)
        val g = (matrix[5] * red + matrix[6] * green + matrix[7] * blue + matrix[9]).coerceIn(0f, 255f)
        val b = (matrix[10] * red + matrix[11] * green + matrix[12] * blue + matrix[14]).coerceIn(0f, 255f)
        return (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    }

    private fun Float.finiteOr(fallback: Float): Float = if (isFinite()) this else fallback
}
