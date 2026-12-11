/*
 * 主题包 theme.json → ThemeManifest。
 *
 * FinaSU 字段语义与导入默认值参考 LyraVoid/FinaSU（https://github.com/LyraVoid/FinaSU，GPL-3.0）；
 * SukiSU 格式 1–6 的字段语义参考 SukiSU-Nova/SukiSU-Nova（https://github.com/SukiSU-Nova/SukiSU-Nova，GPL-3.0）
 * 的 ThemePackageStorage 与 MainActivity。两者都经由 MapleSU 的移植改写为本文件。
 */
package io.github.mangi.eta.data.theme

import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceThemeMode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal object ThemeNormalizer {
    /** 解析 theme.json 原文并按容器格式规范化；JSON 不是对象时抛 PACKAGE_INVALID。 */
    fun normalize(format: ThemePackageFormat, config: String, files: Set<String>): ThemeManifest {
        val root = try {
            ThemeJson.parseToJsonElement(config) as? JsonObject
        } catch (error: Exception) {
            throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "theme.json: ${error.detailText()}", error)
        } ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "theme.json is not an object")
        return when (format) {
            ThemePackageFormat.FINASU -> FinasuThemeNormalizer.normalize(root, files)
            ThemePackageFormat.SUKISU -> SukisuThemeNormalizer.normalize(root, files)
        }
    }

    /** "TonalSpot" / "TONAL_SPOT" / "tonal_spot" → [AppearancePaletteStyle]；无法识别为 null。 */
    fun paletteStyle(raw: String?): AppearancePaletteStyle? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val snake = text.replace(Regex("([a-z0-9])([A-Z])"), "$1_$2").replace('-', '_').replace(' ', '_').uppercase()
        return AppearancePaletteStyle.entries.firstOrNull { it.name == snake }
    }

    /** "#RRGGBB" / "#AARRGGBB" → ARGB；格式不对返回 null。 */
    fun parseHexColor(raw: String?): Int? {
        val hex = raw?.trim()?.removePrefix("#") ?: return null
        if (hex.length != 6 && hex.length != 8) return null
        if (!hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        val value = hex.toLong(16)
        return (if (hex.length == 6) value or 0xFF000000L else value).toInt()
    }
}

internal object FinasuThemeNormalizer {
    /** FinaSU 预设色名 → 取色种子（与 FinaSU 的 customColor 表一致）。 */
    val namedColors: Map<String, Int> = linkedMapOf(
        "indigo" to 0xFF4355B9, "blue" to 0xFF0061A4, "light_blue" to 0xFF006493,
        "cyan" to 0xFF006876, "teal" to 0xFF006A60, "green" to 0xFF006E1A,
        "light_green" to 0xFF006C48, "lime" to 0xFF5B6300, "yellow" to 0xFF695F00,
        "amber" to 0xFF785900, "orange" to 0xFF8B5000, "deep_orange" to 0xFFB02F00,
        "red" to 0xFFBB1614, "pink" to 0xFFBC004B, "purple" to 0xFF9A25AE,
        "deep_purple" to 0xFF6F43C0, "brown" to 0xFF9A4522, "blue_grey" to 0xFF00668A,
        "sakura" to 0xFF9B404F, "ink_wash" to 0xFF424242,
    ).mapValues { it.value.toInt() }

    private val imageExtensions = listOf("jpg", "png", "gif", "webp", "jpeg")
    private val videoExtensions = listOf("mp4", "webm", "mkv")
    private val fontExtensions = listOf("ttf", "otf")
    private const val MUSIC_PREFIX = "background_music"

    private val pageEntries = linkedMapOf(
        "background_home" to ThemePageSlot.HOME,
        "background_system_module" to ThemePageSlot.TOOLS,
        "background_superuser" to ThemePageSlot.PERMISSIONS,
        "background_kernel" to ThemePageSlot.TERMINAL,
        "background_settings" to ThemePageSlot.SETTINGS,
    )

    fun normalize(json: JsonObject, files: Set<String>): ThemeManifest {
        // FinaSU 导入时缺省的值。
        val followSystem = json.bool("nightModeFollowSys") ?: true
        val nightMode = json.bool("nightModeEnabled") ?: true
        val systemColor = json.bool("useSystemDynamicColor") ?: true
        val customColor = json.string("customColor")?.trim()?.lowercase() ?: "indigo"
        val colorStyle = json.string("colorStyle") ?: "TONAL_SPOT"
        val colorStandard = json.string("colorStandard") ?: "MD3_2021"

        val themeMode = when {
            followSystem -> AppearanceThemeMode.SYSTEM
            nightMode -> AppearanceThemeMode.DARK
            else -> AppearanceThemeMode.LIGHT
        }
        val keyColor = if (systemColor) {
            null
        } else {
            json.colorInt("finasu_keyColor")?.takeIf { it != 0 }
                ?: json.colorInt("folksu_keyColor")?.takeIf { it != 0 }
                ?: namedColors[customColor]
        }

        fun pick(base: String, extensions: List<String>): String? =
            extensions.firstNotNullOfOrNull { extension -> "$base.$extension".takeIf { it in files } }
                ?: extensions.firstNotNullOfOrNull { extension ->
                    files.firstOrNull { it.equals("$base.$extension", ignoreCase = true) }
                }

        var wallpaper: String? = null
        var video: String? = null
        val pages = linkedMapOf<ThemePageSlot, String>()
        if (json.bool("isBackgroundEnabled") == true) {
            wallpaper = pick("background", imageExtensions)
            if (json.bool("isVideoBackgroundEnabled") == true) video = pick("video_background", videoExtensions)
            if (json.bool("isMultiBackgroundEnabled") == true) {
                pageEntries.forEach { (base, slot) -> pick(base, imageExtensions)?.let { pages[slot] = it } }
            }
        }
        val hasBackdrop = wallpaper != null || video != null || pages.isNotEmpty()

        var shared = ThemeVariant(
            themeMode = themeMode,
            monet = true,
            keyColor = keyColor,
            paletteStyle = ThemeNormalizer.paletteStyle(colorStyle),
            colorSpec = if (colorStandard.equals("M3E_2025", ignoreCase = true)) {
                AppearanceColorSpec.SPEC_2025
            } else {
                AppearanceColorSpec.SPEC_2021
            },
            wallpaper = wallpaper,
            video = video,
            pages = pages,
        )
        var light: ThemeVariant? = null
        var dark: ThemeVariant? = null
        if (hasBackdrop) {
            val baseDim = (json.number("backgroundDim") ?: 0.2).coerceIn(0.0, 1.0).toFloat()
            shared = shared.copy(
                surfaceOpacity = (json.number("backgroundOpacity") ?: 0.5).coerceIn(0.0, 1.0).toFloat(),
                blurDp = (json.number("backgroundBlur") ?: 0.0).coerceIn(0.0, 40.0).toFloat(),
            )
            if (json.bool("isDualBackgroundDimEnabled") == true) {
                val dayDim = json.number("backgroundDayDim")?.coerceIn(0.0, 1.0)?.toFloat() ?: baseDim
                val nightDim = json.number("backgroundNightDim")?.coerceIn(0.0, 1.0)?.toFloat() ?: baseDim
                if (dayDim == nightDim) {
                    shared = shared.copy(dim = dayDim)
                } else {
                    light = ThemeVariant(dim = dayDim)
                    dark = ThemeVariant(dim = nightDim)
                }
            } else {
                shared = shared.copy(dim = baseDim)
            }
        }

        val fontEnabled = json.bool("isFontEnabled") == true || json.string("fontMode") == "custom"
        val font = if (fontEnabled) pick("font", fontExtensions) else null

        val extras = linkedSetOf<ThemeExtra>()
        if (files.any { it.startsWith("nav_icon_") } || (json.child("navIcons")?.isNotEmpty() == true)) {
            extras += ThemeExtra.NAV_ICONS
        }
        val soundName = json.string("soundEffectFilename")
        if ((soundName != null && soundName in files) || files.any { it.startsWith("sound_effect") }) {
            extras += ThemeExtra.SOUND_EFFECTS
        }
        if (files.any {
                it.startsWith("grid_working_card_background") || it.startsWith("focus_card_") ||
                    it.startsWith("dashboard_card_bg")
            }
        ) {
            extras += ThemeExtra.CARD_ARTWORK
        }
        if (files.any { it.startsWith("title_image.") }) extras += ThemeExtra.TITLE_IMAGE
        if (!json.string("appLanguage").isNullOrBlank()) extras += ThemeExtra.LANGUAGE

        return ThemeManifest(
            id = "",
            format = ThemePackageFormat.FINASU,
            formatVersion = 1,
            name = json.string("meta_name")?.trim().orEmpty(),
            author = json.string("meta_author")?.trim().orEmpty(),
            version = json.string("meta_version")?.trim().orEmpty(),
            description = json.string("meta_description")?.trim().orEmpty(),
            shared = shared,
            light = light,
            dark = dark,
            font = font,
            music = music(json, files),
            wallpaperSeed = json.bool("wallpaper_use_color") == true,
            extras = extras,
        )
    }

    /**
     * 主题自带的背景音乐：优先 musicFilename 指向的文件，否则取 background_music 开头的文件。
     * 主题关掉音乐（isMusicEnabled = false）或关掉自动播放时，音乐仍可用，只是默认不播放；
     * 没写循环时按背景音乐循环播放。
     */
    fun music(json: JsonObject, files: Set<String>): ThemeMusicSpec? {
        val named = json.string("musicFilename")?.trim()?.takeIf { it in files }
        val file = named ?: files.filter { it.startsWith(MUSIC_PREFIX) }.minOrNull() ?: return null
        val enabled = json.bool("isMusicEnabled") ?: true
        return ThemeMusicSpec(
            file = file,
            volume = (json.number("musicVolume") ?: ThemeMusicSpec.DEFAULT_VOLUME.toDouble()).coerceIn(0.0, 1.0).toFloat(),
            loop = json.bool("isLoopingEnabled") ?: true,
            autoplay = enabled && (json.bool("isAutoPlayEnabled") ?: true),
        )
    }
}

internal object SukisuThemeNormalizer {
    const val MIN_FORMAT = 1
    const val MAX_FORMAT = 6
    private const val DEFAULT_FORMAT = 2
    private const val ADAPTIVE_FORMAT = 3

    const val BACKGROUND = "background"
    const val BACKGROUND_LIGHT = "background_light"
    const val BACKGROUND_DARK = "background_dark"
    const val DYNAMIC_WALLPAPER = "dynamic_wallpaper"
    const val DYNAMIC_HOME_CARD = "dynamic_home_card"

    fun normalize(json: JsonObject, files: Set<String>): ThemeManifest {
        val version = json.long("version")?.toInt() ?: DEFAULT_FORMAT
        if (version !in MIN_FORMAT..MAX_FORMAT) {
            throw ThemeStoreException(ThemeFailureReason.UNSUPPORTED_FORMAT, "SukiSU theme format $version")
        }
        val adaptive = json.bool("adaptive") == true
        if (adaptive && version < ADAPTIVE_FORMAT) {
            throw ThemeStoreException(ThemeFailureReason.UNSUPPORTED_FORMAT, "Adaptive theme requires format 3, got $version")
        }
        val appearance = json.child("appearance")
        val colors = appearance?.child("colors")

        var shared = variant(json, files, BACKGROUND, includeMode = true)
            .copy(colorTokens = tokens(colors?.child("shared")))
        if (adaptive) shared = shared.copy(themeMode = AppearanceThemeMode.SYSTEM)

        val dynamic = json.child("dynamic")
        if (dynamic?.bool("hasWallpaper") == true && DYNAMIC_WALLPAPER in files) {
            shared = shared.copy(video = DYNAMIC_WALLPAPER)
        }

        appearance?.child("image")?.child("background")?.let { image ->
            val effects = ThemeImageEffects(
                brightness = (image.number("brightness") ?: 0.0).coerceIn(-100.0, 100.0).toFloat(),
                contrast = (image.number("contrast") ?: 100.0).coerceIn(0.0, 400.0).toFloat(),
                saturation = (image.number("saturation") ?: 100.0).coerceIn(0.0, 400.0).toFloat(),
            )
            if (!effects.isIdentity) shared = shared.copy(imageEffects = effects)
        }

        val lightTokens = tokens(colors?.child("light"))
        val darkTokens = tokens(colors?.child("dark"))
        val light: ThemeVariant?
        val dark: ThemeVariant?
        if (adaptive) {
            val lightRaw = json.child("light")
                ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Adaptive theme has no light variant")
            val darkRaw = json.child("dark")
                ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Adaptive theme has no dark variant")
            light = variant(lightRaw, files, BACKGROUND_LIGHT, includeMode = false).copy(colorTokens = lightTokens)
            dark = variant(darkRaw, files, BACKGROUND_DARK, includeMode = false).copy(colorTokens = darkTokens)
        } else {
            // 非自适应主题也可以按明暗给出语义色；只携带颜色，不改变明暗模式。
            light = lightTokens?.let { ThemeVariant(colorTokens = it) }
            dark = darkTokens?.let { ThemeVariant(colorTokens = it) }
        }

        val extras = linkedSetOf<ThemeExtra>()
        if (files.any { it.startsWith("bottom_bar_icon_") }) extras += ThemeExtra.NAV_ICONS
        if (files.any {
                it.startsWith("card_background") || it.startsWith("card_sticker_") || it == DYNAMIC_HOME_CARD
            }
        ) {
            extras += ThemeExtra.CARD_ARTWORK
        }
        val appIcons = listOfNotNull(json, json.child("light"), json.child("dark")).mapNotNull { it.string("appIconId") }
        if (appIcons.any { it.isNotBlank() && it != "default" }) extras += ThemeExtra.APP_ICON

        return ThemeManifest(
            id = "",
            format = ThemePackageFormat.SUKISU,
            formatVersion = version,
            name = "",
            shared = shared,
            light = light,
            dark = dark,
            extras = extras,
        )
    }

    /** SukiSU 的 themeMode：0/3 跟随系统，1/4 浅色，2/5 深色，6 纯黑深色；3–6 同时开启 Monet。 */
    fun themeMode(mode: Int): AppearanceThemeMode = when (mode) {
        1, 4 -> AppearanceThemeMode.LIGHT
        2, 5, 6 -> AppearanceThemeMode.DARK
        else -> AppearanceThemeMode.SYSTEM
    }

    private fun variant(raw: JsonObject, files: Set<String>, backgroundEntry: String, includeMode: Boolean): ThemeVariant {
        val modeValue = raw.long("themeMode")?.toInt()
        val mode = modeValue?.takeIf { it in 0..6 } ?: 0
        val monet = mode in 3..6 || raw.bool("miuixMonet") == true || raw.string("uiMode") == "material"
        val spec = raw.string("colorSpec")?.let {
            if (it == "SPEC_2021") AppearanceColorSpec.SPEC_2021 else AppearanceColorSpec.SPEC_2025
        }
        val wallpaper = backgroundEntry.takeIf { raw.bool("hasBackground") != false && it in files }
        return ThemeVariant(
            themeMode = if (includeMode) themeMode(mode) else null,
            monet = monet,
            keyColor = raw.colorInt("keyColor")?.takeIf { it != 0 },
            paletteStyle = ThemeNormalizer.paletteStyle(raw.string("colorStyle")),
            colorSpec = spec,
            pureBlack = if (modeValue != null) mode == 6 else null,
            wallpaper = wallpaper,
            surfaceOpacity = raw.number("cardBackgroundAlphaPercent")?.let { (it / 100.0).coerceIn(0.0, 1.0).toFloat() },
            // Nova 的遮罩负值为黑色、正值为白色；本地约定正值压暗，所以取反。
            dim = raw.number("customBackgroundScrimPercent")?.let { (-it / 100.0).coerceIn(-1.0, 1.0).toFloat() },
            blurDp = raw.number("customBackgroundBlurPercent")?.let { (it / 100.0 * 40.0).coerceIn(0.0, 40.0).toFloat() },
        )
    }

    private fun tokens(section: JsonObject?): ThemeColorTokens? {
        if (section == null) return null
        fun color(key: String): Int? = (section[key] as? JsonPrimitive)?.contentOrNull?.let(ThemeNormalizer::parseHexColor)
        val tokens = ThemeColorTokens(
            accent = color("accent"),
            onAccent = color("onAccent"),
            textPrimary = color("textPrimary"),
            textSecondary = color("textSecondary"),
            textDisabled = color("textDisabled"),
            surface = color("surface"),
            card = color("card"),
            outline = color("outline"),
            error = color("error"),
        )
        return tokens.takeUnless { it.isEmpty }
    }
}
