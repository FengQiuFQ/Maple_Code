package io.github.mangi.eta.data.model

import kotlinx.serialization.Serializable

@Serializable
data class AppearanceSettings(
    val themeMode: AppearanceThemeMode = AppearanceThemeMode.SYSTEM,
    val monetEnabled: Boolean = false,
    val paletteStyle: AppearancePaletteStyle = AppearancePaletteStyle.TONAL_SPOT,
    val accentColor: AppearanceAccentColor = AppearanceAccentColor.SYSTEM,
    /** [AppearanceAccentColor.CUSTOM] 时的取色种子（ARGB），由主题或取色写入；其余强调色忽略它。 */
    val customAccentColor: Int = DEFAULT_CUSTOM_ACCENT,
    /** 取色算法版本；主题包可指定 2021 版，界面默认 2025 版。 */
    val colorSpec: AppearanceColorSpec = AppearanceColorSpec.SPEC_2025,
    val pureBlackEnabled: Boolean = false,
    val progressiveBlurEnabled: Boolean = true,
    val swipeDismissEnabled: Boolean = true,
    val predictiveBackEnabled: Boolean = true,
    val hapticFeedbackEnabled: Boolean = true,
    /** 界面缩放百分比，作用于整个应用的密度与字号；读写时都限制在 [MIN_INTERFACE_SCALE]..[MAX_INTERFACE_SCALE]。 */
    val interfaceScalePercent: Int = DEFAULT_INTERFACE_SCALE,
    /** 用户在现有主题列表明确选择的声明式插件主题；停用时保留原外观设置。 */
    val pluginThemeId: String? = null,
) {
    companion object {
        const val MIN_INTERFACE_SCALE = 80
        const val MAX_INTERFACE_SCALE = 130
        const val DEFAULT_INTERFACE_SCALE = 100
        const val DEFAULT_CUSTOM_ACCENT: Int = 0xFF4285F4.toInt()

        fun clampInterfaceScale(percent: Int): Int = percent.coerceIn(MIN_INTERFACE_SCALE, MAX_INTERFACE_SCALE)
    }
}

@Serializable
enum class AppearanceThemeMode(val persistedValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceThemeMode =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}

@Serializable
enum class AppearancePaletteStyle(val persistedValue: String) {
    TONAL_SPOT("tonal_spot"),
    NEUTRAL("neutral"),
    VIBRANT("vibrant"),
    EXPRESSIVE("expressive"),
    RAINBOW("rainbow"),
    FRUIT_SALAD("fruit_salad"),
    MONOCHROME("monochrome"),
    FIDELITY("fidelity"),
    CONTENT("content"),
    CMF("cmf");

    companion object {
        fun fromPersistedValue(value: String?): AppearancePaletteStyle =
            entries.firstOrNull { it.persistedValue == value } ?: TONAL_SPOT
    }
}

@Serializable
enum class AppearanceAccentColor(val persistedValue: String) {
    SYSTEM("system"),
    BLUE("blue"),
    PURPLE("purple"),
    PINK("pink"),
    RED("red"),
    ORANGE("orange"),
    YELLOW("yellow"),
    GREEN("green"),
    TEAL("teal"),

    /** 任意取色种子，值在 [AppearanceSettings.customAccentColor]。 */
    CUSTOM("custom");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceAccentColor =
            entries.firstOrNull { it.persistedValue == value } ?: SYSTEM
    }
}

@Serializable
enum class AppearanceColorSpec(val persistedValue: String) {
    SPEC_2021("2021"),
    SPEC_2025("2025");

    companion object {
        fun fromPersistedValue(value: String?): AppearanceColorSpec =
            entries.firstOrNull { it.persistedValue == value } ?: SPEC_2025
    }
}
