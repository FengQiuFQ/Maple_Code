package io.github.mangi.eta.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemeColorTokens
import io.github.mangi.eta.data.theme.ThemeManifest
import io.github.mangi.eta.data.theme.ThemePackageFormat
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeVariant
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.navigation.NewProviderType
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.defaultTextStyles
import top.yukonga.miuix.kmp.theme.lightColorScheme

class ThemeRenderingRulesTest {

    @Test
    fun routesMapToFinaSuPageSlots() {
        assertEquals(ThemePageSlot.HOME, themePageSlotFor(AppRoute.Home))
        assertEquals(ThemePageSlot.TOOLS, themePageSlotFor(AppRoute.Tools))
        assertEquals(ThemePageSlot.TOOLS, themePageSlotFor(AppRoute.McpServerDetail("x")))
        assertEquals(ThemePageSlot.TOOLS, themePageSlotFor(AppRoute.ModelProviderNew(NewProviderType.Anthropic)))
        assertEquals(ThemePageSlot.TOOLS, themePageSlotFor(AppRoute.ScheduledTaskEditor()))
        assertEquals(ThemePageSlot.PERMISSIONS, themePageSlotFor(AppRoute.PhoneControl()))
        assertEquals(ThemePageSlot.PERMISSIONS, themePageSlotFor(AppRoute.BlockedPaths))
        assertEquals(ThemePageSlot.TERMINAL, themePageSlotFor(AppRoute.LinuxFiles("debian")))
        assertEquals(ThemePageSlot.TERMINAL, themePageSlotFor(AppRoute.LocalChatServer))
        assertEquals(ThemePageSlot.SETTINGS, themePageSlotFor(AppRoute.Settings))
        assertEquals(ThemePageSlot.SETTINGS, themePageSlotFor(AppRoute.MapleAccount))
        assertEquals(ThemePageSlot.SETTINGS, themePageSlotFor(null))
    }

    @Test
    fun slotImagesFallBackFromPageToMainToHomeToPoster() {
        val dir = Files.createTempDirectory("theme").toFile()
        try {
            val assets = File(dir, "assets").apply { mkdirs() }
            listOf("bg", "home", "tools", "poster", "clip").forEach { File(assets, it).writeBytes(byteArrayOf(1)) }
            val manifest = ThemeManifest(
                id = "t",
                format = ThemePackageFormat.FINASU,
                name = "t",
                shared = ThemeVariant(
                    wallpaper = "bg",
                    videoPoster = "poster",
                    video = "clip",
                    pages = mapOf(ThemePageSlot.HOME to "home", ThemePageSlot.TOOLS to "tools"),
                ),
            )
            fun runtime(parts: Set<ThemePart>, adjustments: ThemeAdjustments = ThemeAdjustments()) =
                ThemeRuntime(manifest, dir, parts, adjustments)

            val all = ThemeWallpaperSources.resolve(
                runtime(setOf(ThemePart.WALLPAPER, ThemePart.PAGE_WALLPAPERS, ThemePart.VIDEO)),
                dark = false,
            )!!
            assertEquals("tools", all.imageFor(ThemePageSlot.TOOLS)?.name)
            assertEquals("bg", all.imageFor(ThemePageSlot.SETTINGS)?.name)
            assertEquals("clip", all.homeVideo?.name)
            assertEquals("poster", all.homeUnderlay?.name)

            val pagesOnly = ThemeWallpaperSources.resolve(runtime(setOf(ThemePart.PAGE_WALLPAPERS)), dark = false)!!
            assertEquals("home", pagesOnly.imageFor(ThemePageSlot.SETTINGS)?.name)
            assertNull(pagesOnly.homeVideo)

            val videoOff = ThemeWallpaperSources.resolve(
                runtime(setOf(ThemePart.VIDEO), ThemeAdjustments(videoEnabled = false)),
                dark = false,
            )!!
            assertNull(videoOff.homeVideo)
            assertEquals("poster", videoOff.imageFor(ThemePageSlot.HOME)?.name)

            assertNull(ThemeWallpaperSources.resolve(runtime(setOf(ThemePart.COLORS, ThemePart.FONT)), dark = false))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun wallpaperAlphaKeepsRgbAndPolarity() {
        val light = lightColorScheme()
        val adapted = light.withWallpaperAlpha(opacity = 0f, darkNeutrals = false)
        assertEquals(0f, adapted.background.alpha)
        assertEquals(light.background.copy(alpha = 1f), adapted.background.copy(alpha = 1f))
        // 很多界面按 luminance 判断明暗：只改透明度时判断结果不变。
        assertTrue(adapted.surface.luminance() >= 0.5f)
        // sRGB 颜色的透明度按 8 位存储，误差在一个量化级以内。
        assertEquals(0.1f, adapted.surface.alpha, ALPHA_STEP)
        assertEquals(0.5f, adapted.surfaceContainer.alpha, ALPHA_STEP)
        assertEquals(0.58f, adapted.surfaceContainerHigh.alpha, ALPHA_STEP)
        assertEquals(0.96f, adapted.surfaceContainerHighest.alpha, ALPHA_STEP)
        assertEquals(light.primary, adapted.primary)
        assertEquals(light.onSurface, adapted.onSurface)
    }

    @Test
    fun neutralFlipTakesDarkNeutralsAndKeepsAccent() {
        val light = lightColorScheme()
        val dark = darkColorScheme()
        val flipped = light.withNeutralRolesFrom(dark)
        assertEquals(dark.onSurface, flipped.onSurface)
        assertEquals(dark.surfaceContainer, flipped.surfaceContainer)
        assertEquals(dark.background, flipped.background)
        assertEquals(light.primary, flipped.primary)
        assertEquals(light.onPrimary, flipped.onPrimary)
        assertTrue(flipped.background.luminance() < 0.5f)
    }

    @Test
    fun colorTokensReplaceOnlyGivenRoles() {
        val base = lightColorScheme()
        assertSame(base, base.withThemeTokens(null))
        assertSame(base, base.withThemeTokens(ThemeColorTokens()))
        val accent = 0xFF112233.toInt()
        val card = 0x80FFFFFF.toInt()
        val themed = base.withThemeTokens(ThemeColorTokens(accent = accent, card = card))
        assertEquals(Color(accent), themed.primary)
        assertEquals(Color(accent), themed.primaryVariant)
        assertEquals(Color(card), themed.surfaceContainer)
        assertEquals(Color(card), themed.surfaceContainerHighest)
        assertEquals(base.onSurface, themed.onSurface)
        assertEquals(base.surface, themed.surface)
    }
    @Test
    fun secondaryTextOnWallpaperUsesPrimaryTextColor() {
        for (base in listOf(lightColorScheme(), darkColorScheme())) {
            val adapted = base.withWallpaperAlpha(opacity = 0.5f, darkNeutrals = base.background.luminance() < 0.5f)
            assertEquals(adapted.onBackground, adapted.onBackgroundVariant)
        }
    }

    @Test
    fun eachPageTakesPolarityFromItsOwnImage() {
        val sources = ThemeWallpaperSources(images = emptyMap(), homeVideo = null, videoPoster = null)
        fun spec(isDark: Boolean) = ThemeWallpaperSpec(
            sources = sources,
            opacity = 0.5f,
            dim = 0f,
            blurDp = 0f,
            effects = null,
            darkNeutrals = isDark,
            maxDimension = 1080,
            isDark = isDark,
            pageStats = mapOf(
                ThemePageSlot.HOME to ThemeLumaStats(0.8f, 0.6f, 0.95f),
                ThemePageSlot.SETTINGS to ThemeLumaStats(0.2f, 0.05f, 0.4f),
                ThemePageSlot.TERMINAL to null,
            ),
        )
        val light = spec(isDark = false)
        assertEquals(false, light.darkNeutralsFor(ThemePageSlot.HOME))
        assertEquals(true, light.darkNeutralsFor(ThemePageSlot.SETTINGS))
        // 亮度未知的页沿用根部极性。
        assertEquals(false, light.darkNeutralsFor(ThemePageSlot.TERMINAL))
        assertEquals(false, light.darkNeutralsFor(ThemePageSlot.TOOLS))
        // 深色模式下所有页都用深色中性色。
        val dark = spec(isDark = true)
        ThemePageSlot.entries.forEach { assertEquals(true, dark.darkNeutralsFor(it)) }
    }

    @Test
    fun pagePalettesSwitchOnlyWhenPolarityDiffers() {
        val light = lightColorScheme()
        val dark = darkColorScheme()
        val textStyles = defaultTextStyles()
        val palettes = ThemeNeutralPalettes(root = light, rootDark = false, other = dark, textStyles = textStyles)
        assertFalse(palettes.flips(false))
        assertTrue(palettes.flips(true))
        assertSame(light, palettes.forDarkNeutrals(false))
        assertSame(dark, palettes.forDarkNeutrals(true))
        // 没有另一套配色（深色模式或无壁纸）时始终用根部配色。
        val single = ThemeNeutralPalettes(root = dark, rootDark = true, other = null, textStyles = textStyles)
        assertFalse(single.flips(false))
        assertSame(dark, single.forDarkNeutrals(false))
    }

    @Test
    fun statusBarFollowsTopmostPage() {
        val polarity = ThemePagePolarity()
        assertNull(polarity.top)
        val home = Any()
        val settings = Any()
        polarity.report(home, dark = false)
        polarity.report(settings, dark = true)
        assertEquals(true, polarity.top)
        // 已上报的页更新极性不改变层级。
        polarity.report(home, dark = true)
        polarity.report(settings, dark = false)
        assertEquals(false, polarity.top)
        polarity.remove(settings)
        assertEquals(true, polarity.top)
        polarity.remove(home)
        assertNull(polarity.top)
    }
}

private const val ALPHA_STEP = 1f / 255f
