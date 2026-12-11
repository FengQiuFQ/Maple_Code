package io.github.mangi.eta.data.theme

import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ThemeNormalizerTest {
    // ---- FinaSU ----

    @Test
    fun finasuMultiBackgroundThemeMapsPagesDimsAndExtras() {
        // 字段取自真实包（Lacrimosa）。
        val config = """
            {"isBackgroundEnabled":true,"backgroundOpacity":0,"backgroundBlur":0,"backgroundDim":0,
             "isDualBackgroundDimEnabled":true,"backgroundDayDim":0,"backgroundNightDim":0.5681179165840149,
             "isFontEnabled":true,"customColor":"indigo","nightModeEnabled":false,"nightModeFollowSys":false,
             "useSystemDynamicColor":true,"colorStandard":"MD3_2021","colorStyle":"TONAL_SPOT","appLanguage":"ja",
             "isMultiBackgroundEnabled":true,"isMusicEnabled":true,"musicFilename":"background_music_1785478744748.mp3",
             "isVideoBackgroundEnabled":false,"meta_name":"Lacrimosa","meta_version":"1.0","meta_author":"Matsuzaka Yuki",
             "navIcons":{"Home":"nav_icon_Home.png"},"navIconCustomEnabled":true}
        """.trimIndent()
        val files = setOf(
            "nav_icon_Home.png", "background.jpg", "grid_working_card_background.gif", "background_home.png",
            "background_kernel.png", "background_superuser.png", "background_system_module.png",
            "background_settings.jpg", "font.ttf", "background_music_1785478744748.mp3", "title_image.png",
        )

        val manifest = ThemeNormalizer.normalize(ThemePackageFormat.FINASU, config, files)

        assertEquals("Lacrimosa", manifest.name)
        assertEquals("1.0", manifest.version)
        assertEquals(AppearanceThemeMode.LIGHT, manifest.shared.themeMode)
        assertEquals(true, manifest.shared.monet)
        assertNull(manifest.shared.keyColor)
        assertEquals(AppearancePaletteStyle.TONAL_SPOT, manifest.shared.paletteStyle)
        assertEquals(AppearanceColorSpec.SPEC_2021, manifest.shared.colorSpec)
        assertEquals("background.jpg", manifest.shared.wallpaper)
        assertEquals(
            mapOf(
                ThemePageSlot.HOME to "background_home.png",
                ThemePageSlot.TOOLS to "background_system_module.png",
                ThemePageSlot.PERMISSIONS to "background_superuser.png",
                ThemePageSlot.TERMINAL to "background_kernel.png",
                ThemePageSlot.SETTINGS to "background_settings.jpg",
            ),
            manifest.shared.pages,
        )
        assertEquals(0f, manifest.shared.surfaceOpacity)
        assertEquals(0f, manifest.shared.blurDp)
        assertEquals(0f, manifest.light?.dim)
        assertEquals(0.5681179f, manifest.dark?.dim!!, 1e-6f)
        assertEquals("font.ttf", manifest.font)
        assertEquals(
            setOf(ThemeExtra.NAV_ICONS, ThemeExtra.CARD_ARTWORK, ThemeExtra.TITLE_IMAGE, ThemeExtra.LANGUAGE),
            manifest.extras,
        )
        // 背景音乐成为可应用的部分：没写自动播放、循环与音量时按默认值。
        assertEquals(
            ThemeMusicSpec(file = "background_music_1785478744748.mp3", volume = ThemeMusicSpec.DEFAULT_VOLUME, loop = true, autoplay = true),
            manifest.music,
        )
    }

    @Test
    fun finasuMusicFlagsVolumeAndFallbackFile() {
        val files = setOf("background_music_2.mp3", "background_music_1.mp3")
        val flagged = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"isMusicEnabled":true,"isAutoPlayEnabled":false,"isLoopingEnabled":false,"musicVolume":1.7,"musicFilename":"missing.mp3"}""",
            files,
        ).music!!
        // musicFilename 不在包里时取 background_music 开头的第一个文件。
        assertEquals("background_music_1.mp3", flagged.file)
        assertFalse(flagged.autoplay)
        assertFalse(flagged.loop)
        assertEquals(1f, flagged.volume)

        val disabled = ThemeNormalizer.normalize(ThemePackageFormat.FINASU, """{"isMusicEnabled":false}""", files).music!!
        assertFalse(disabled.autoplay)
        assertNull(ThemeNormalizer.normalize(ThemePackageFormat.FINASU, """{"isMusicEnabled":true}""", emptySet()).music)
    }

    @Test
    fun finasuDefaultsAndColorFallbacks() {
        val manifest = ThemeNormalizer.normalize(ThemePackageFormat.FINASU, "{}", emptySet())

        assertEquals(AppearanceThemeMode.SYSTEM, manifest.shared.themeMode)
        assertNull(manifest.shared.keyColor)
        assertNull(manifest.shared.wallpaper)
        assertNull(manifest.shared.dim)
        assertFalse(manifest.wallpaperSeed)

        val named = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"useSystemDynamicColor":false,"customColor":"blue","nightModeFollowSys":false,"nightModeEnabled":true}""",
            emptySet(),
        )
        assertEquals(0xFF0061A4.toInt(), named.shared.keyColor)
        assertEquals(AppearanceThemeMode.DARK, named.shared.themeMode)

        val explicit = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"useSystemDynamicColor":"false","finasu_keyColor":-12364359,"folksu_keyColor":5,"colorStandard":"M3E_2025",
               "colorStyle":"RAINBOW","wallpaper_use_color":true}""",
            emptySet(),
        )
        assertEquals(-12364359, explicit.shared.keyColor)
        assertEquals(AppearanceColorSpec.SPEC_2025, explicit.shared.colorSpec)
        assertEquals(AppearancePaletteStyle.RAINBOW, explicit.shared.paletteStyle)
        assertTrue(explicit.wallpaperSeed)

        val zeroKey = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"useSystemDynamicColor":false,"finasu_keyColor":0,"customColor":"red"}""",
            emptySet(),
        )
        assertEquals(0xFFBB1614.toInt(), zeroKey.shared.keyColor)
    }

    @Test
    fun finasuBackgroundNeedsEnableFlagAndSingleDimUsesShared() {
        val disabled = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"isBackgroundEnabled":false}""",
            setOf("background.png"),
        )
        assertNull(disabled.shared.wallpaper)

        val enabled = ThemeNormalizer.normalize(
            ThemePackageFormat.FINASU,
            """{"isBackgroundEnabled":true,"isVideoBackgroundEnabled":true,"backgroundBlur":75,"backgroundOpacity":0.2}""",
            setOf("background.webp", "video_background.mp4", "font.otf"),
        )
        assertEquals("background.webp", enabled.shared.wallpaper)
        assertEquals("video_background.mp4", enabled.shared.video)
        assertEquals(40f, enabled.shared.blurDp)
        assertEquals(0.2f, enabled.shared.surfaceOpacity)
        assertEquals(0.2f, enabled.shared.dim)
        assertNull(enabled.light)
        assertNull(enabled.font)
    }

    // ---- SukiSU ----

    @Test
    fun sukisuFormat6DynamicWallpaper() {
        // 字段取自真实包 11408-02-v1。
        val config = """
            {"version":6,"themeMode":0,"miuixMonet":false,"keyColor":0,"colorStyle":"TonalSpot","colorSpec":"SPEC_2025",
             "cardBackgroundAlphaPercent":45,"customBackgroundBlurPercent":0,"customBackgroundScrimPercent":-25,
             "uiMode":"material","appIconId":"default","bottomBarIcons":["home","superuser","module","setting"],
             "appearance":{"schema":1,"image":{"background":{"contrast":110.0,"brightness":-5.0}}},
             "dynamic":{"hasWallpaper":true,"hasHomeCard":true},"adaptive":false}
        """.trimIndent()
        val files = setOf(
            "bottom_bar_icon_home", "bottom_bar_icon_superuser", "bottom_bar_icon_module", "bottom_bar_icon_setting",
            "dynamic_wallpaper", "dynamic_home_card",
        )

        val manifest = ThemeNormalizer.normalize(ThemePackageFormat.SUKISU, config, files)

        assertEquals(6, manifest.formatVersion)
        assertEquals(AppearanceThemeMode.SYSTEM, manifest.shared.themeMode)
        assertEquals(true, manifest.shared.monet)
        assertNull(manifest.shared.keyColor)
        assertEquals(AppearancePaletteStyle.TONAL_SPOT, manifest.shared.paletteStyle)
        assertEquals(AppearanceColorSpec.SPEC_2025, manifest.shared.colorSpec)
        assertEquals("dynamic_wallpaper", manifest.shared.video)
        assertNull(manifest.shared.wallpaper)
        assertEquals(0.45f, manifest.shared.surfaceOpacity!!, 1e-6f)
        assertEquals(0.25f, manifest.shared.dim!!, 1e-6f)
        assertEquals(0f, manifest.shared.blurDp)
        assertEquals(ThemeImageEffects(brightness = -5f, contrast = 110f, saturation = 100f), manifest.shared.imageEffects)
        assertFalse(manifest.isAdaptive)
        assertEquals(setOf(ThemeExtra.NAV_ICONS, ThemeExtra.CARD_ARTWORK), manifest.extras)
    }

    @Test
    fun sukisuAdaptiveThemeSplitsVariantsAndTokens() {
        // 字段取自真实包 11433-01-v1（自适应，深浅两套语义色）。
        val config = """
            {"version":6,"themeMode":2,"miuixMonet":false,"keyColor":-15575407,"colorStyle":"TonalSpot",
             "colorSpec":"SPEC_2025","cardBackgroundAlphaPercent":91,"customBackgroundBlurPercent":100,
             "customBackgroundScrimPercent":-35,"uiMode":"miuix","appIconId":"zako",
             "appearance":{"schema":1,"colors":{
                "light":{"textPrimary":"#FF111111","textSecondary":"#FF333333","textDisabled":"#66111111"},
                "dark":{"textPrimary":"#FFF5F5F5","textSecondary":"#FFE0E0E0","textDisabled":"#66F5F5F5"}},
                "image":{"background":{"brightness":32.0}}},
             "dynamic":{"hasWallpaper":false,"hasHomeCard":true},"adaptive":true,
             "light":{"themeMode":0,"keyColor":-15575407,"cardBackgroundAlphaPercent":91,"customBackgroundBlurPercent":100,
                      "customBackgroundScrimPercent":-35,"hasBackground":true,"uiMode":"miuix"},
             "dark":{"themeMode":6,"keyColor":-15575407,"cardBackgroundAlphaPercent":80,"customBackgroundBlurPercent":50,
                     "customBackgroundScrimPercent":20,"hasBackground":true,"uiMode":"miuix"}}
        """.trimIndent()
        val files = setOf("dynamic_home_card", "background_light", "background_dark")

        val manifest = ThemeNormalizer.normalize(ThemePackageFormat.SUKISU, config, files)

        assertTrue(manifest.isAdaptive)
        assertEquals(AppearanceThemeMode.SYSTEM, manifest.shared.themeMode)
        assertEquals(-15575407, manifest.shared.keyColor)
        assertNull(manifest.shared.video)
        assertNull(manifest.light?.themeMode)
        assertNull(manifest.dark?.themeMode)
        assertEquals("background_light", manifest.light?.wallpaper)
        assertEquals("background_dark", manifest.dark?.wallpaper)
        assertEquals(40f, manifest.light?.blurDp)
        assertEquals(0.35f, manifest.light?.dim!!, 1e-6f)
        // 正值（白色遮罩）变成负的 dim（提亮）。
        assertEquals(-0.2f, manifest.dark?.dim!!, 1e-6f)
        assertEquals(true, manifest.dark!!.pureBlack)
        assertEquals(true, manifest.dark!!.monet)
        assertEquals(false, manifest.light!!.pureBlack)
        assertEquals(0xFF111111.toInt(), manifest.light!!.colorTokens?.textPrimary)
        assertEquals(0x66F5F5F5, manifest.dark!!.colorTokens?.textDisabled)

        val darkResolved = manifest.resolve(dark = true)
        assertEquals("background_dark", darkResolved.wallpaper)
        assertEquals(0.8f, darkResolved.surfaceOpacity!!, 1e-6f)
        assertEquals(ThemeImageEffects(brightness = 32f), manifest.shared.imageEffects)
        assertEquals(setOf(ThemeExtra.CARD_ARTWORK, ThemeExtra.APP_ICON), manifest.extras)
    }

    @Test
    fun sukisuNonAdaptiveBackgroundAndModes() {
        val manifest = ThemeNormalizer.normalize(
            ThemePackageFormat.SUKISU,
            """{"version":4,"themeMode":6,"colorStyle":"FruitSalad","colorSpec":"SPEC_2021",
                "customBackgroundScrimPercent":40,"appearance":{"colors":{"shared":{"accent":"#3366CC","error":"bad"}}}}""",
            setOf("background", "card_background"),
        )

        assertEquals(AppearanceThemeMode.DARK, manifest.shared.themeMode)
        assertEquals(true, manifest.shared.pureBlack)
        assertEquals(true, manifest.shared.monet)
        assertEquals(AppearancePaletteStyle.FRUIT_SALAD, manifest.shared.paletteStyle)
        assertEquals(AppearanceColorSpec.SPEC_2021, manifest.shared.colorSpec)
        assertEquals("background", manifest.shared.wallpaper)
        assertEquals(-0.4f, manifest.shared.dim!!, 1e-6f)
        assertEquals(0xFF3366CC.toInt(), manifest.shared.colorTokens?.accent)
        assertNull(manifest.shared.colorTokens?.error)

        val hidden = ThemeNormalizer.normalize(
            ThemePackageFormat.SUKISU,
            """{"version":2,"themeMode":1,"hasBackground":false}""",
            setOf("background"),
        )
        assertNull(hidden.shared.wallpaper)
        assertEquals(AppearanceThemeMode.LIGHT, hidden.shared.themeMode)
        assertEquals(false, hidden.shared.monet)
    }

    @Test
    fun sukisuUnsupportedFormatsAreRejected() {
        listOf(
            """{"version":7}""",
            """{"version":0}""",
            """{"version":2,"adaptive":true,"light":{},"dark":{}}""",
        ).forEach { config ->
            try {
                ThemeNormalizer.normalize(ThemePackageFormat.SUKISU, config, emptySet())
                fail("expected failure for $config")
            } catch (error: ThemeStoreException) {
                assertEquals(ThemeFailureReason.UNSUPPORTED_FORMAT, error.reason)
            }
        }
        try {
            ThemeNormalizer.normalize(ThemePackageFormat.SUKISU, "[1,2]", emptySet())
            fail("expected failure")
        } catch (error: ThemeStoreException) {
            assertEquals(ThemeFailureReason.PACKAGE_INVALID, error.reason)
        }
    }

    @Test
    fun paletteStyleAndHexColorParsing() {
        assertEquals(AppearancePaletteStyle.TONAL_SPOT, ThemeNormalizer.paletteStyle("TonalSpot"))
        assertEquals(AppearancePaletteStyle.FRUIT_SALAD, ThemeNormalizer.paletteStyle("FRUIT_SALAD"))
        assertEquals(AppearancePaletteStyle.MONOCHROME, ThemeNormalizer.paletteStyle("Monochrome"))
        assertNull(ThemeNormalizer.paletteStyle("Sparkly"))
        assertEquals(0xFF112233.toInt(), ThemeNormalizer.parseHexColor("#112233"))
        assertEquals(0x80112233.toInt(), ThemeNormalizer.parseHexColor("#80112233"))
        assertNull(ThemeNormalizer.parseHexColor("#12345"))
        assertNull(ThemeNormalizer.parseHexColor("#GG2233"))
    }
}
