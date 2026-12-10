package io.github.mangi.eta.ui.theme

import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeImageEffects
import io.github.mangi.eta.data.theme.ThemeVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeWallpaperMathTest {
    private val delta = 1e-4f

    @Test
    fun effectiveValuesPreferAdjustmentsThenVariantThenDefaults() {
        val variant = ThemeVariant(surfaceOpacity = 0.2f, dim = 0.1f, blurDp = 3f)
        val fromVariant = ThemeWallpaperMath.effectiveValues(ThemeAdjustments(), variant)
        assertEquals(0.2f, fromVariant.opacity, delta)
        assertEquals(0.1f, fromVariant.dim, delta)
        assertEquals(3f, fromVariant.blurDp, delta)

        val adjusted = ThemeWallpaperMath.effectiveValues(
            ThemeAdjustments(surfaceOpacity = 0.8f, dim = -0.3f, blurDp = 60f),
            variant,
        )
        assertEquals(0.8f, adjusted.opacity, delta)
        assertEquals(-0.3f, adjusted.dim, delta)
        assertEquals(ThemeWallpaperMath.MAX_BLUR_DP, adjusted.blurDp, delta)

        val defaults = ThemeWallpaperMath.effectiveValues(ThemeAdjustments(), ThemeVariant())
        assertEquals(ThemeWallpaperMath.DEFAULT_OPACITY, defaults.opacity, delta)
        assertEquals(0f, defaults.dim, delta)
        assertEquals(0f, defaults.blurDp, delta)
    }

    @Test
    fun surfaceAlphasFollowOpacityWithReadabilityFloors() {
        assertEquals(0.1f, ThemeWallpaperMath.chromeAlpha(0f), delta)
        assertEquals(0.55f, ThemeWallpaperMath.chromeAlpha(0.5f), delta)
        assertEquals(1f, ThemeWallpaperMath.chromeAlpha(1f), delta)

        // 透明主题（FinaSU 常见 0）仍有可读的分组卡片。
        assertEquals(0.5f, ThemeWallpaperMath.groupAlpha(0f, darkNeutrals = false), delta)
        assertEquals(0.58f, ThemeWallpaperMath.groupAlpha(0f, darkNeutrals = true), delta)
        assertEquals(0.56f, ThemeWallpaperMath.groupAlpha(0.5f, darkNeutrals = false), delta)
        assertEquals(0.824f, ThemeWallpaperMath.groupAlpha(0.8f, darkNeutrals = true), delta)
        assertEquals(1f, ThemeWallpaperMath.groupAlpha(1f, darkNeutrals = false), delta)

        assertEquals(0.58f, ThemeWallpaperMath.raisedAlpha(0.5f), delta)
        assertEquals(1f, ThemeWallpaperMath.raisedAlpha(0.95f), delta)
    }

    @Test
    fun chatBubblesStayMoreTransparentThanGroupCards() {
        assertEquals(0.4f, ThemeWallpaperMath.chatBubbleAlpha(0.5f, darkNeutrals = false, raised = false), delta)
        assertEquals(0.48f, ThemeWallpaperMath.chatBubbleAlpha(0.5f, darkNeutrals = true, raised = true), delta)
        // 透明主题下仍有一层底，不让正文直接压在图片上。
        assertEquals(0.32f, ThemeWallpaperMath.chatBubbleAlpha(0f, darkNeutrals = false, raised = false), delta)
        assertEquals(0.4f, ThemeWallpaperMath.chatBubbleAlpha(0f, darkNeutrals = true, raised = false), delta)
        assertEquals(0.88f, ThemeWallpaperMath.chatBubbleAlpha(1f, darkNeutrals = false, raised = true), delta)
        assertEquals(0.4f, ThemeWallpaperMath.chatBubbleAlpha(Float.NaN, darkNeutrals = false, raised = false), delta)
        for (opacity in listOf(0f, 0.3f, 0.5f, 0.8f, 1f)) {
            for (dark in listOf(true, false)) {
                val answer = ThemeWallpaperMath.chatBubbleAlpha(opacity, dark, raised = false)
                val user = ThemeWallpaperMath.chatBubbleAlpha(opacity, dark, raised = true)
                assertTrue(answer < ThemeWallpaperMath.groupAlpha(opacity, dark))
                assertTrue(user > answer)
            }
        }
    }

    @Test
    fun darkNeutralsOnlyFlipInLightModeOverDarkWallpaper() {
        assertTrue(ThemeWallpaperMath.useDarkNeutrals(isDark = true, wallpaperLuma = 0.9f))
        assertTrue(ThemeWallpaperMath.useDarkNeutrals(isDark = false, wallpaperLuma = 0.3f))
        assertFalse(ThemeWallpaperMath.useDarkNeutrals(isDark = false, wallpaperLuma = 0.7f))
        assertFalse(ThemeWallpaperMath.useDarkNeutrals(isDark = false, wallpaperLuma = null))
        assertFalse(ThemeWallpaperMath.useDarkNeutrals(isDark = false, wallpaperLuma = Float.NaN))
    }

    @Test
    fun signedScrimDarkensOrBrightens() {
        assertEquals(0.4f, ThemeWallpaperMath.scrimmedLuma(0.8f, 0.5f), delta)
        assertEquals(0.6f, ThemeWallpaperMath.scrimmedLuma(0.2f, -0.5f), delta)
        assertEquals(0.5f, ThemeWallpaperMath.scrimmedLuma(0.5f, 0f), delta)
        assertEquals(Pair(true, false), Pair(scrimColor(0.3f).alpha > 0f, scrimColor(0f).alpha > 0f))
        assertTrue(scrimColor(0.3f).red < 0.01f)
        assertTrue(scrimColor(-0.3f).red > 0.99f)
    }

    @Test
    fun guardKeepsUserDimWhenAlreadyReadable() {
        assertEquals(0.4f, ThemeWallpaperMath.guardedDim(0.4f, 0.3f, darkNeutrals = true), delta)
        assertEquals(-0.2f, ThemeWallpaperMath.guardedDim(-0.2f, 0.7f, darkNeutrals = false), delta)
        assertEquals(0.1f, ThemeWallpaperMath.guardedDim(0.1f, luma = null, darkNeutrals = true), delta)
    }

    @Test
    fun guardRaisesBlackScrimForLightTextOverBrightWallpaper() {
        val dim = ThemeWallpaperMath.guardedDim(0.1f, 0.9f, darkNeutrals = true)
        assertTrue(dim > 0.1f)
        assertEquals(ThemeWallpaperMath.DARK_NEUTRAL_MAX_LUMA, ThemeWallpaperMath.scrimmedLuma(0.9f, dim), 1e-3f)
        // 用户提亮会让浅色文字看不清：改成足量的黑色遮罩。
        val fromWhite = ThemeWallpaperMath.guardedDim(-0.4f, 0.6f, darkNeutrals = true)
        assertTrue(fromWhite > 0f)
        assertTrue(ThemeWallpaperMath.scrimmedLuma(0.6f, fromWhite) <= ThemeWallpaperMath.DARK_NEUTRAL_MAX_LUMA + 1e-3f)
        // 壁纸本身够暗时只把提亮收到上限。
        val capped = ThemeWallpaperMath.guardedDim(-0.5f, 0.1f, darkNeutrals = true)
        assertTrue(capped < 0f)
        assertEquals(ThemeWallpaperMath.DARK_NEUTRAL_MAX_LUMA, ThemeWallpaperMath.scrimmedLuma(0.1f, capped), 1e-3f)
    }

    @Test
    fun guardRaisesWhiteScrimForDarkTextOverDimWallpaper() {
        val dim = ThemeWallpaperMath.guardedDim(0f, 0.3f, darkNeutrals = false)
        assertTrue(dim < 0f)
        assertEquals(ThemeWallpaperMath.LIGHT_NEUTRAL_MIN_LUMA, ThemeWallpaperMath.scrimmedLuma(0.3f, dim), 1e-3f)
        // 浅色壁纸上用户压暗过头：只保留到下限。
        val capped = ThemeWallpaperMath.guardedDim(0.6f, 0.9f, darkNeutrals = false)
        assertTrue(capped in 0f..0.6f)
        assertEquals(ThemeWallpaperMath.LIGHT_NEUTRAL_MIN_LUMA, ThemeWallpaperMath.scrimmedLuma(0.9f, capped), 1e-3f)
    }

    @Test
    fun guardAlsoCoversBrightAndDarkPatches() {
        // 平均够暗、但有大块亮区：浅色文字压在亮区上看不清，黑色遮罩按亮端补足。
        val brightPatch = ThemeLumaStats(mean = 0.2f, low = 0.05f, high = 0.8f)
        val dim = ThemeWallpaperMath.guardedDim(0f, brightPatch, darkNeutrals = true)
        assertTrue(dim > 0f)
        assertEquals(ThemeWallpaperMath.LIGHT_TEXT_MAX_HIGH_LUMA, ThemeWallpaperMath.scrimmedLuma(0.8f, dim), 1e-3f)
        // 平均够亮、但有大块暗区：深色文字按暗端补白色遮罩。
        val darkPatch = ThemeLumaStats(mean = 0.7f, low = 0.1f, high = 0.95f)
        val lifted = ThemeWallpaperMath.guardedDim(0f, darkPatch, darkNeutrals = false)
        assertTrue(lifted < 0f)
        assertEquals(ThemeWallpaperMath.DARK_TEXT_MIN_LOW_LUMA, ThemeWallpaperMath.scrimmedLuma(0.1f, lifted), 1e-3f)
        // 两端都在范围内时不加遮罩。
        val calm = ThemeLumaStats(mean = 0.12f, low = 0.05f, high = 0.3f)
        assertEquals(0f, ThemeWallpaperMath.guardedDim(0f, calm, darkNeutrals = true), delta)
    }

    @Test
    fun guardWithUniformStatsMatchesMeanOnlyGuard() {
        for (luma in listOf(0.05f, 0.3f, 0.6f, 0.9f)) {
            val flat = ThemeLumaStats(luma, luma, luma)
            for (dark in listOf(true, false)) {
                assertEquals(
                    ThemeWallpaperMath.guardedDim(0.1f, luma, dark),
                    ThemeWallpaperMath.guardedDim(0.1f, flat, dark),
                    1e-6f,
                )
            }
        }
        assertEquals(0.1f, ThemeWallpaperMath.guardedDim(0.1f, ThemeLumaStats(Float.NaN, 0f, 1f), true), delta)
        assertEquals(0.1f, ThemeWallpaperMath.guardedDim(0.1f, stats = null, darkNeutrals = false), delta)
    }

    @Test
    fun lumaStatsTakeTenPercentTails() {
        val lumas = FloatArray(100) { (99 - it) / 100f }
        val stats = ThemeLuminance.statsOf(lumas, mean = 0.495f)
        assertEquals(0.495f, stats.mean, delta)
        assertEquals(0.09f, stats.low, delta)
        assertEquals(0.89f, stats.high, delta)
        // 输入数组保持原样。
        assertEquals(0.99f, lumas[0], delta)
        val single = ThemeLuminance.statsOf(floatArrayOf(0.4f), mean = 0.4f)
        assertEquals(ThemeLumaStats(0.4f, 0.4f, 0.4f), single)
    }

    @Test
    fun titleBandIsTopOfCenteredPortraitCrop() {
        // 竖图（比手机更窄）：整宽，最上面约 20% 的行。
        val tall = FloatArray(4 * 10) { (it / 4).toFloat() }
        assertTrue(ThemeLuminance.topBandLumas(tall, 4, 10).all { it in 0f..1f })
        assertEquals(4 * 2, ThemeLuminance.topBandLumas(tall, 4, 10).size)
        // 横图：取中间一条竖屏比例的区域，仍是最上面的行。
        val wide = FloatArray(20 * 10) { index -> if (index % 20 in 7..11 && index / 20 < 2) 1f else 0f }
        val band = ThemeLuminance.topBandLumas(wide, 20, 10)
        assertEquals(5 * 2, band.size)
        assertTrue(band.all { it == 1f })
    }

    @Test
    fun brightTitleBandRaisesHighTailButNotMean() {
        // 整体偏暗、只有顶部一条亮带：平均值仍判为暗图，亮端取标题带，守卫因此加黑色遮罩。
        val width = 30
        val height = 60
        val lumas = FloatArray(width * height) { index -> if (index / width < 6) 0.95f else 0.1f }
        val stats = ThemeLuminance.pageStatsOf(lumas, width, height)
        assertEquals(lumas.average().toFloat(), stats.mean, delta)
        assertTrue(stats.mean < ThemeWallpaperMath.DARK_NEUTRAL_THRESHOLD)
        assertEquals(0.95f, stats.high, delta)
        assertEquals(0.1f, stats.low, delta)
        val dim = ThemeWallpaperMath.guardedDim(0f, stats, darkNeutrals = true)
        assertEquals(ThemeWallpaperMath.LIGHT_TEXT_MAX_HIGH_LUMA, ThemeWallpaperMath.scrimmedLuma(0.95f, dim), 1e-3f)
        // 只看整图时亮带不到 10%，亮端仍是暗色。
        assertEquals(0.1f, ThemeLuminance.statsOf(lumas, stats.mean).high, delta)
    }

    @Test
    fun effectMatrixIsNullForIdentityAndMovesLuma() {
        assertNull(ThemeWallpaperMath.effectMatrix(null))
        assertNull(ThemeWallpaperMath.effectMatrix(ThemeImageEffects()))

        val grey = ThemeWallpaperMath.pixelLuma(128, 128, 128, null)
        val brighter = ThemeWallpaperMath.effectMatrix(ThemeImageEffects(brightness = 20f))
        assertTrue(ThemeWallpaperMath.pixelLuma(128, 128, 128, brighter) > grey)

        val flat = ThemeWallpaperMath.effectMatrix(ThemeImageEffects(contrast = 0f))
        assertEquals(128f / 255f, ThemeWallpaperMath.pixelLuma(10, 240, 30, flat), 1e-3f)

        // 去饱和保持亮度大致不变，结果为灰。
        val mono = ThemeWallpaperMath.effectMatrix(ThemeImageEffects(saturation = 0f))!!
        val r = mono[0] * 200 + mono[1] * 40 + mono[2] * 40
        val g = mono[5] * 200 + mono[6] * 40 + mono[7] * 40
        assertEquals(r, g, 1e-3f)
    }
}
