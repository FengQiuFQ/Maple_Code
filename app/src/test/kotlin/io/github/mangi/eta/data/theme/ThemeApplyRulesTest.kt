package io.github.mangi.eta.data.theme

import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeApplyRulesTest {
    private val base = AppearanceSettings(
        themeMode = AppearanceThemeMode.LIGHT,
        monetEnabled = false,
        paletteStyle = AppearancePaletteStyle.VIBRANT,
        accentColor = AppearanceAccentColor.GREEN,
        colorSpec = AppearanceColorSpec.SPEC_2021,
        pureBlackEnabled = true,
        interfaceScalePercent = 110,
    )

    @Test
    fun wallpaperSeedWinsOverKeyColor() {
        val manifest = ThemeManifest(
            id = "a",
            format = ThemePackageFormat.FINASU,
            name = "A",
            shared = ThemeVariant(themeMode = AppearanceThemeMode.DARK, keyColor = 0xFF0000FF.toInt(), monet = true),
            wallpaperSeed = true,
            seedColor = 0xFFFF8800.toInt(),
        )

        val result = ThemeApplyRules.applyToSettings(base, manifest, setOf(ThemePart.COLORS, ThemePart.DARK_MODE))

        assertEquals(true, result.monetEnabled)
        assertEquals(AppearanceAccentColor.CUSTOM, result.accentColor)
        assertEquals(0xFFFF8800.toInt(), result.customAccentColor)
        assertEquals(AppearancePaletteStyle.TONAL_SPOT, result.paletteStyle)
        assertEquals(AppearanceColorSpec.SPEC_2025, result.colorSpec)
        assertEquals(false, result.pureBlackEnabled)
        assertEquals(AppearanceThemeMode.DARK, result.themeMode)
        assertEquals(110, result.interfaceScalePercent)
    }

    @Test
    fun keyColorOrSystemAccent() {
        val keyed = ThemeManifest(
            id = "b",
            format = ThemePackageFormat.SUKISU,
            name = "B",
            shared = ThemeVariant(keyColor = 0xFF123456.toInt(), paletteStyle = AppearancePaletteStyle.EXPRESSIVE),
        )
        val keyedResult = ThemeApplyRules.applyToSettings(base, keyed, setOf(ThemePart.COLORS))
        assertEquals(AppearanceAccentColor.CUSTOM, keyedResult.accentColor)
        assertEquals(0xFF123456.toInt(), keyedResult.customAccentColor)
        assertEquals(AppearancePaletteStyle.EXPRESSIVE, keyedResult.paletteStyle)
        // 未勾选明暗：保持原设置。
        assertEquals(AppearanceThemeMode.LIGHT, keyedResult.themeMode)

        val system = keyed.copy(shared = ThemeVariant(monet = true, pureBlack = true))
        val systemResult = ThemeApplyRules.applyToSettings(base, system, setOf(ThemePart.COLORS))
        assertEquals(AppearanceAccentColor.SYSTEM, systemResult.accentColor)
        assertEquals(true, systemResult.monetEnabled)
        assertEquals(true, systemResult.pureBlackEnabled)
    }

    @Test
    fun adaptiveSukisuFollowsSystemAndSnapshotRestores() {
        val adaptive = ThemeManifest(
            id = "c",
            format = ThemePackageFormat.SUKISU,
            name = "C",
            shared = ThemeVariant(themeMode = AppearanceThemeMode.DARK),
            light = ThemeVariant(keyColor = 1),
            dark = ThemeVariant(keyColor = 2),
        )
        val applied = ThemeApplyRules.applyToSettings(base, adaptive, setOf(ThemePart.DARK_MODE))
        assertEquals(AppearanceThemeMode.SYSTEM, applied.themeMode)

        val snapshot = ThemeColorSnapshot.of(base)
        val restored = snapshot.restore(applied.copy(accentColor = AppearanceAccentColor.CUSTOM, interfaceScalePercent = 90))
        assertEquals(base.copy(interfaceScalePercent = 90), restored)
    }

    @Test
    fun adjustmentsAreClamped() {
        val sanitized = ThemeApplyRules.sanitize(ThemeAdjustments(surfaceOpacity = 2f, dim = -3f, blurDp = Float.NaN))
        assertEquals(1f, sanitized.surfaceOpacity)
        assertEquals(-1f, sanitized.dim)
        assertEquals(null, sanitized.blurDp)
        assertEquals(1f, ThemeApplyRules.sanitize(ThemeAdjustments(musicVolume = 3f)).musicVolume)
        assertEquals(null, ThemeApplyRules.sanitize(ThemeAdjustments(musicVolume = Float.NaN)).musicVolume)
    }

    @Test
    fun manifestRoundTripsThroughJson() {
        val manifest = ThemeManifest(
            id = "d",
            format = ThemePackageFormat.SUKISU,
            formatVersion = 6,
            name = "D",
            shared = ThemeVariant(
                pages = mapOf(ThemePageSlot.HOME to "background_home.png"),
                colorTokens = ThemeColorTokens(accent = 0x11223344),
                imageEffects = ThemeImageEffects(brightness = 3f),
            ),
            parts = setOf(ThemePart.COLORS, ThemePart.PAGE_WALLPAPERS),
            extras = setOf(ThemeExtra.APP_ICON),
        )

        val text = ThemeJson.encodeToString(ThemeManifest.serializer(), manifest)
        val decoded = ThemeJson.decodeFromString(ThemeManifest.serializer(), text)

        assertEquals(manifest, decoded)
        // 未来版本新增字段不影响读取。
        val extended = text.replaceFirst("{", """{"futureField":42,""")
        assertEquals(manifest, ThemeJson.decodeFromString(ThemeManifest.serializer(), extended))
    }
}
