package io.github.mangi.eta.data.theme

import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import kotlinx.serialization.Serializable

/** 应用第一个主题前的颜色设置；停用主题并选择恢复时写回。 */
@Serializable
internal data class ThemeColorSnapshot(
    val themeMode: AppearanceThemeMode = AppearanceThemeMode.SYSTEM,
    val monetEnabled: Boolean = false,
    val paletteStyle: AppearancePaletteStyle = AppearancePaletteStyle.TONAL_SPOT,
    val accentColor: AppearanceAccentColor = AppearanceAccentColor.SYSTEM,
    val customAccentColor: Int = AppearanceSettings.DEFAULT_CUSTOM_ACCENT,
    val colorSpec: AppearanceColorSpec = AppearanceColorSpec.SPEC_2025,
    val pureBlackEnabled: Boolean = false,
) {
    fun restore(settings: AppearanceSettings): AppearanceSettings = settings.copy(
        themeMode = themeMode,
        monetEnabled = monetEnabled,
        paletteStyle = paletteStyle,
        accentColor = accentColor,
        customAccentColor = customAccentColor,
        colorSpec = colorSpec,
        pureBlackEnabled = pureBlackEnabled,
    )

    companion object {
        fun of(settings: AppearanceSettings) = ThemeColorSnapshot(
            themeMode = settings.themeMode,
            monetEnabled = settings.monetEnabled,
            paletteStyle = settings.paletteStyle,
            accentColor = settings.accentColor,
            customAccentColor = settings.customAccentColor,
            colorSpec = settings.colorSpec,
            pureBlackEnabled = settings.pureBlackEnabled,
        )
    }
}

/** `filesDir/themes/active.json`。 */
@Serializable
internal data class ActiveThemeRecord(
    val themeId: String,
    val parts: Set<ThemePart> = emptySet(),
    val adjustments: ThemeAdjustments = ThemeAdjustments(),
    val snapshot: ThemeColorSnapshot? = null,
    /** 记录格式；缺省 0 是支持背景音乐之前写下的记录。 */
    val schema: Int = 0,
) {
    companion object {
        /** 1：背景音乐成为可应用的部分。 */
        const val SCHEMA = 1
    }
}

internal object ThemeApplyRules {
    /**
     * 把主题的颜色与明暗写进外观设置（只处理 [parts] 中的 COLORS / DARK_MODE）。
     * 颜色按浅色一半解析；自适应主题的深色一半由渲染层按当前明暗选用。
     */
    fun applyToSettings(settings: AppearanceSettings, manifest: ThemeManifest, parts: Set<ThemePart>): AppearanceSettings {
        var result = settings.copy(pluginThemeId = null)
        val variant = manifest.resolve(dark = false)
        if (ThemePart.COLORS in parts) {
            val seed = manifest.seedColor
            val key = variant.keyColor
            result = when {
                manifest.wallpaperSeed && seed != null -> result.copy(
                    monetEnabled = true,
                    accentColor = AppearanceAccentColor.CUSTOM,
                    customAccentColor = seed,
                )
                key != null -> result.copy(
                    monetEnabled = true,
                    accentColor = AppearanceAccentColor.CUSTOM,
                    customAccentColor = key,
                )
                else -> result.copy(
                    monetEnabled = variant.monet ?: false,
                    accentColor = AppearanceAccentColor.SYSTEM,
                )
            }
            result = result.copy(
                paletteStyle = variant.paletteStyle ?: AppearancePaletteStyle.TONAL_SPOT,
                colorSpec = variant.colorSpec ?: AppearanceColorSpec.SPEC_2025,
                pureBlackEnabled = variant.pureBlack ?: false,
            )
        }
        if (ThemePart.DARK_MODE in parts) {
            val mode = if (manifest.format == ThemePackageFormat.SUKISU && manifest.isAdaptive) {
                AppearanceThemeMode.SYSTEM
            } else {
                manifest.shared.themeMode ?: AppearanceThemeMode.SYSTEM
            }
            result = result.copy(themeMode = mode)
        }
        return result
    }

    /** 用户调整限制在渲染层接受的范围内。 */
    fun sanitize(adjustments: ThemeAdjustments): ThemeAdjustments = adjustments.copy(
        surfaceOpacity = adjustments.surfaceOpacity?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
        dim = adjustments.dim?.takeIf { it.isFinite() }?.coerceIn(-1f, 1f),
        blurDp = adjustments.blurDp?.takeIf { it.isFinite() }?.coerceIn(0f, 40f),
        musicVolume = adjustments.musicVolume?.takeIf { it.isFinite() }?.coerceIn(0f, 1f),
    )
}
