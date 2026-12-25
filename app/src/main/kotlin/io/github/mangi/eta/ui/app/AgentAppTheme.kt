package io.github.mangi.eta.ui.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.theme.ThemeColorTokens
import io.github.mangi.eta.data.theme.ThemeImageEffects
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStore
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.components.TopLayerHost
import io.github.mangi.eta.ui.components.TopLayerState
import io.github.mangi.eta.ui.components.captureGlassBackdrop
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.components.maple.SilentHapticFeedback
import io.github.mangi.eta.ui.components.rememberDemandSceneBackdrop
import io.github.mangi.eta.ui.components.rememberGlassBackdrop
import io.github.mangi.eta.ui.theme.LocalThemeNeutralPalettes
import io.github.mangi.eta.ui.theme.LocalThemePagePolarity
import io.github.mangi.eta.ui.theme.LocalThemeRuntime
import io.github.mangi.eta.ui.theme.LocalThemeWallpaper
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import io.github.mangi.eta.ui.theme.PluginThemeStyle
import io.github.mangi.eta.ui.theme.ThemeLumaStats
import io.github.mangi.eta.ui.theme.ThemeLuminance
import io.github.mangi.eta.ui.theme.ThemeNeutralPalettes
import io.github.mangi.eta.ui.theme.ThemePagePolarity
import io.github.mangi.eta.ui.theme.ThemeWallpaperMath
import io.github.mangi.eta.ui.theme.ThemeWallpaperSources
import io.github.mangi.eta.ui.theme.ThemeWallpaperSpec
import io.github.mangi.eta.ui.theme.rememberThemeFontFamily
import io.github.mangi.eta.ui.theme.rememberPluginTheme
import io.github.mangi.eta.ui.theme.withFontFamily
import io.github.mangi.eta.ui.theme.withNeutralRolesFrom
import io.github.mangi.eta.ui.theme.withThemeTokens
import io.github.mangi.eta.ui.theme.withWallpaperAlpha
import io.github.mangi.eta.ui.theme.withPluginTheme
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.LocalHapticFeedback
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeColorSpec
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle
import top.yukonga.miuix.kmp.theme.platformDynamicColors
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost

/**
 * 应用根主题。所有界面宿主（主界面、悬浮窗、浏览器、语音）都经过这里：外观设置决定配色，
 * 正在使用的主题叠加语义色与字体。[themeWallpaper] 只由主界面传 true：此时主题壁纸画在各页下面，
 * 界面表面改为半透明，浅色模式遇到深色壁纸时中性色整体换成深色，实际明暗回报给
 * [onResolvedDarkModeChange] 与 [LocalMapleDarkTheme]。未使用主题时与原先完全一致。
 */
@Composable
fun AgentAppTheme(
    appearance: AppearanceSettings,
    provideGlassHost: Boolean = false,
    themeWallpaper: Boolean = false,
    onResolvedDarkModeChange: (Boolean) -> Unit = {},
    content: @Composable () -> Unit,
) {
    val appContext = LocalContext.current.applicationContext
    val themeStore by produceState<ThemeStoreService?>(ThemeStore.cached(), appContext) {
        if (value == null) {
            try {
                value = withContext(Dispatchers.IO) { ThemeStore.get(appContext) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                AndroidAgentLogger.warn("Theme initialization failed: type=${failure.safeLogType()}")
            }
        }
    }
    val themeRuntime = themeStore?.active?.collectAsState()?.value

    val systemDark = isSystemInDarkTheme()
    val isDark = when (appearance.themeMode) {
        AppearanceThemeMode.SYSTEM -> systemDark
        AppearanceThemeMode.LIGHT -> false
        AppearanceThemeMode.DARK -> true
    }
    val pluginTheme = rememberPluginTheme(appearance.pluginThemeId, isDark)
    // A declarative plugin only overlays colors and components; existing wallpaper/font settings stay active.
    val resources = rememberPreparedThemeResources(themeRuntime)
    val runtime = resources?.runtime
    val pluginSeed = pluginTheme?.spec?.keyColor(isDark)?.let(::Color)
    val colorSchemeMode = when {
        pluginSeed != null -> if (isDark) ColorSchemeMode.MonetDark else ColorSchemeMode.MonetLight
        !appearance.monetEnabled && appearance.themeMode == AppearanceThemeMode.LIGHT -> ColorSchemeMode.Light
        !appearance.monetEnabled && appearance.themeMode == AppearanceThemeMode.DARK -> ColorSchemeMode.Dark
        !appearance.monetEnabled -> ColorSchemeMode.System
        appearance.themeMode == AppearanceThemeMode.LIGHT -> ColorSchemeMode.MonetLight
        appearance.themeMode == AppearanceThemeMode.DARK -> ColorSchemeMode.MonetDark
        else -> ColorSchemeMode.MonetSystem
    }
    val keyColor = pluginSeed ?: appearance.resolveKeyColor(runtime, dark = isDark)
    val colorSpec = appearance.colorSpec.toMiuixColorSpec()
    val controller = remember(appearance, colorSchemeMode, keyColor, isDark) {
        ThemeController(
            colorSchemeMode = colorSchemeMode,
            keyColor = keyColor,
            colorSpec = colorSpec,
            paletteStyle = appearance.paletteStyle.toMiuixPaletteStyle(),
            isDark = isDark,
        )
    }

    val colorsApplied = runtime?.has(ThemePart.COLORS) == true
    val colorTokens = if (colorsApplied) runtime.manifest.resolve(isDark).colorTokens else null

    // 资源路径与存在性已在后台准备；宿主首帧和明暗切换只读内存。
    val wallpaperSources = resources?.sources(isDark)?.takeIf { themeWallpaper }
    val wallpaper = if (wallpaperSources != null && runtime != null) {
        rememberWallpaperSpec(runtime, wallpaperSources, isDark)
    } else {
        null
    }
    // 浅色模式遇到深色壁纸：中性色取自深色配色（第二套 ThemeController），强调色不变。
    // 各页按自己的图片决定极性（参考 MapleSU），浅色模式带壁纸时两套中性色都备好。
    val flipNeutrals = wallpaper != null && wallpaper.darkNeutrals && !isDark
    val darkNeutralColors = if (wallpaper != null && !isDark) {
        rememberDarkNeutralColors(appearance, runtime, colorSpec, colorsApplied)
    } else {
        null
    }
    val neutralColors = if (flipNeutrals) darkNeutralColors else null
    val effectiveDark = isDark || flipNeutrals
    val resolvedPluginTheme = pluginTheme?.copy(dark = effectiveDark)

    val fontFile = resources?.fontFile
    val fontFamily = if (fontFile != null) {
        rememberThemeFontFamily(fontFile, runtime?.manifest?.installedAt ?: 0L)
    } else {
        null
    }

    // 状态栏图标：带壁纸时跟随最上层页面的极性，否则跟随根部。
    val pagePolarity = remember { ThemePagePolarity() }
    SystemBarsPolarity(
        polarity = if (wallpaper != null) pagePolarity else null,
        fallback = effectiveDark,
        onChange = onResolvedDarkModeChange,
    )

    MiuixTheme(controller = controller) {
        val baseColors = MiuixTheme.colorScheme
        val pureBlack = appearance.monetEnabled && appearance.pureBlackEnabled && isDark
        val wallpaperOpacity = wallpaper?.opacity
        // baseColors 是 MIUIX 持有的可变副本，字段变化不换实例；derivedStateOf 读取字段，变化时重算。
        val themedColors by remember(baseColors, pureBlack, colorTokens, neutralColors, wallpaperOpacity, effectiveDark, pluginTheme) {
            derivedStateOf {
                composeThemeColors(
                    base = baseColors,
                    pureBlack = pureBlack,
                    tokens = colorTokens,
                    neutral = neutralColors,
                    wallpaperOpacity = wallpaperOpacity,
                    darkNeutrals = effectiveDark,
                    plugin = resolvedPluginTheme,
                )
            }
        }
        // 另一种极性的整套配色，供明暗与主页不同的页面取用。
        val otherDark = !flipNeutrals
        val otherColors = if (darkNeutralColors != null && wallpaperOpacity != null) {
            val colors by remember(baseColors, pureBlack, colorTokens, darkNeutralColors, wallpaperOpacity, otherDark, pluginTheme) {
                derivedStateOf {
                    composeThemeColors(
                        base = baseColors,
                        pureBlack = pureBlack,
                        tokens = colorTokens,
                        neutral = if (otherDark) darkNeutralColors else null,
                        wallpaperOpacity = wallpaperOpacity,
                        darkNeutrals = otherDark,
                        plugin = pluginTheme?.copy(dark = otherDark),
                    )
                }
            }
            colors
        } else {
            null
        }
        val baseTextStyles = MiuixTheme.textStyles
        val themedTextStyles = if (fontFamily != null) {
            remember(baseTextStyles, fontFamily) { baseTextStyles.withFontFamily(fontFamily) }
        } else {
            baseTextStyles
        }
        val neutralPalettes = remember(themedColors, effectiveDark, otherColors, themedTextStyles) {
            ThemeNeutralPalettes(
                root = themedColors,
                rootDark = effectiveDark,
                other = otherColors,
                textStyles = themedTextStyles,
            )
        }

        MiuixTheme(colors = themedColors, textStyles = themedTextStyles) {
            // 关闭触感时整棵界面树（含 MIUIX 组件自带的触感）统一静默，开关只在这一处生效。
            val platformHaptics = LocalHapticFeedback.current
            val haptics = if (appearance.hapticFeedbackEnabled) platformHaptics else SilentHapticFeedback
            // 界面缩放在根部统一生效：只放大密度，sp 经密度换算，文字与布局按同一比例缩放，并保留系统的非线性字号曲线。
            val baseDensity = LocalDensity.current
            val scale = AppearanceSettings.clampInterfaceScale(appearance.interfaceScalePercent) / 100f
            val density = remember(baseDensity, scale) {
                if (scale == 1f) baseDensity else InterfaceScaledDensity(baseDensity, scale)
            }
            CompositionLocalProvider(
                LocalDensity provides density,
                LocalContentColor provides themedColors.onBackground,
                LocalAppearanceSettings provides appearance,
                LocalPluginTheme provides resolvedPluginTheme,
                LocalHapticFeedback provides haptics,
                LocalMapleDarkTheme provides effectiveDark,
                LocalThemeRuntime provides runtime,
                LocalThemeWallpaper provides wallpaper,
                LocalThemeNeutralPalettes provides neutralPalettes,
                LocalThemePagePolarity provides (if (wallpaper != null) pagePolarity else null),
            ) {
                if (provideGlassHost) {
                    // 根场景不在任何页面里，取样底图保持纯色；各页自己的取样层会垫上壁纸。
                    val surfaceColor = themedColors.surface
                    val delegateBackdrop = rememberGlassBackdrop(surfaceColor)
                    val sceneBackdrop = rememberDemandSceneBackdrop(delegateBackdrop, surfaceColor)
                    val topLayer = remember { TopLayerState() }
                    var hasActiveMiuixPopup by remember { mutableStateOf(false) }
                    var hasActiveTopLayerOverlay by remember { mutableStateOf(false) }
                    val hasActiveOverlay = hasActiveMiuixPopup || hasActiveTopLayerOverlay
                    val captureActive = hasActiveOverlay || sceneBackdrop?.isActive == true
                    if (sceneBackdrop != null) {
                        SideEffect {
                            sceneBackdrop.setDelegateAttached(captureActive, holdActive = hasActiveOverlay)
                        }
                    }
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        containerColor = Color.Transparent,
                        contentWindowInsets = WindowInsets(0),
                        popupHost = {
                            Box(
                                modifier = Modifier.onSizeChanged { size ->
                                    hasActiveMiuixPopup = size.width > 0 && size.height > 0
                                },
                            ) {
                                MiuixPopupHost()
                            }
                        },
                    ) {
                        CompositionLocalProvider(
                            LocalGlassSceneBackdrop provides sceneBackdrop,
                            LocalTopLayer provides topLayer,
                        ) {
                            Box(modifier = Modifier.fillMaxSize()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .captureGlassBackdrop(
                                            if (captureActive) delegateBackdrop else null,
                                        ),
                                ) {
                                    content()
                                }
                                TopLayerHost(
                                    state = topLayer,
                                    onActiveOverlayChanged = { hasActiveTopLayerOverlay = it },
                                )
                            }
                        }
                    }
                } else {
                    content()
                }
            }
        }
    }
}

internal class PreparedThemeResources(
    val runtime: ThemeRuntime,
    private val lightSources: ThemeWallpaperSources?,
    private val darkSources: ThemeWallpaperSources?,
    val fontFile: File?,
) {
    fun sources(dark: Boolean): ThemeWallpaperSources? = if (dark) darkSources else lightSources
}

/** 只保留一套主题的两种明暗来源；缓存查询不检查文件，也不等待后台准备。 */
internal object ThemeRenderResources {
    @Volatile
    private var last: PreparedThemeResources? = null

    fun cached(runtime: ThemeRuntime?): PreparedThemeResources? =
        last?.takeIf { runtime != null && it.runtime == runtime }

    suspend fun load(runtime: ThemeRuntime): PreparedThemeResources = withContext(Dispatchers.IO) {
        cached(runtime) ?: PreparedThemeResources(
            runtime = runtime,
            lightSources = ThemeWallpaperSources.resolve(runtime, dark = false),
            darkSources = ThemeWallpaperSources.resolve(runtime, dark = true),
            fontFile = runtime.takeIf { it.has(ThemePart.FONT) }?.let { it.file(it.manifest.font) },
        ).also { last = it }
    }
}

@Composable
internal fun rememberPreparedThemeResources(runtime: ThemeRuntime?): PreparedThemeResources? {
    val cached = ThemeRenderResources.cached(runtime)
    val resources by produceState(cached, runtime) {
        value = runtime?.let { ThemeRenderResources.load(it) }
    }
    // 换主题时沿用上一套完整资源，直到新的一套准备好；停用主题立即清空。
    return if (runtime == null) null else resources?.takeIf { it.runtime == runtime } ?: cached ?: resources
}

/**
 * 配色叠加顺序：纯黑 → 主题语义色 → 中性色极性 → 壁纸透明度。什么都不叠加时原样返回 [base]，
 * 未使用主题的界面与原先逐字节一致。
 */
private fun composeThemeColors(
    base: Colors,
    pureBlack: Boolean,
    tokens: ThemeColorTokens?,
    neutral: Colors?,
    wallpaperOpacity: Float?,
    darkNeutrals: Boolean,
    plugin: PluginThemeStyle? = null,
): Colors {
    var colors = base
    if (pureBlack) {
        colors = colors.copy(
            background = Color.Black,
            surface = Color.Black,
        )
    }
    if (tokens != null && !tokens.isEmpty) colors = colors.withThemeTokens(tokens)
    if (neutral != null) colors = colors.withNeutralRolesFrom(neutral)
    colors = colors.withPluginTheme(plugin)
    if (wallpaperOpacity != null) colors = colors.withWallpaperAlpha(wallpaperOpacity, darkNeutrals)
    return colors
}

/**
 * 壁纸描述：生效值、图像效果、解码尺寸，以及各页图片的亮度分布与中性色极性（根部按主页图片）。
 * 浅色模式下极性取决于壁纸亮度：各页亮度都算出来之前沿用上一份描述（切换主题时继续显示旧壁纸，
 * 冷启动时先按未使用壁纸显示），避免界面先按浅色画一帧再翻成深色。
 */
@Composable
private fun rememberWallpaperSpec(
    runtime: ThemeRuntime,
    sources: ThemeWallpaperSources,
    isDark: Boolean,
): ThemeWallpaperSpec? {
    val variant = remember(runtime, isDark) { runtime.manifest.resolve(isDark) }
    val values = ThemeWallpaperMath.effectiveValues(runtime.adjustments, variant)
    val effects = variant.imageEffects?.takeUnless { it.isIdentity }
    val contentVersion = runtime.manifest.installedAt
    val pageStats = rememberPageStats(sources, effects, contentVersion)
    val statsReady = pageStats.isFor(sources, effects, contentVersion)
    val pending = !isDark && !statsReady
    val darkNeutrals = ThemeWallpaperMath.useDarkNeutrals(isDark, pageStats.stats[ThemePageSlot.HOME]?.mean)
    val metrics = LocalResources.current.displayMetrics
    val screenEdge = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1)
    // 模糊较重时细节看不出来，按半边长解码，省一半以上内存与解码时间。
    val maxDimension = if (values.blurDp >= HALF_RES_BLUR_DP) (screenEdge / 2).coerceAtLeast(1) else screenEdge
    val readyStats = if (statsReady) pageStats.stats else emptyMap()
    val spec = remember(sources, values, effects, darkNeutrals, maxDimension, contentVersion, isDark, readyStats) {
        ThemeWallpaperSpec(
            sources = sources,
            opacity = values.opacity,
            dim = values.dim,
            blurDp = values.blurDp,
            effects = effects,
            darkNeutrals = darkNeutrals,
            maxDimension = maxDimension,
            contentVersion = contentVersion,
            isDark = isDark,
            pageStats = readyStats,
        )
    }
    var settled by remember { mutableStateOf<ThemeWallpaperSpec?>(null) }
    if (!pending) {
        SideEffect { settled = spec }
    }
    return if (pending) settled else spec
}

/** 各页垫底图片的亮度分布；只在 [isFor] 当前来源时完整可用，图片无法解码的页为 null。 */
private class PageStats(
    val sources: ThemeWallpaperSources?,
    val effects: ThemeImageEffects?,
    val contentVersion: Long,
    val stats: Map<ThemePageSlot, ThemeLumaStats?>,
) {
    fun isFor(sources: ThemeWallpaperSources, effects: ThemeImageEffects?, contentVersion: Long): Boolean =
        this.sources === sources && this.effects == effects && this.contentVersion == contentVersion
}

private val PendingStats = PageStats(sources = null, effects = null, contentVersion = Long.MIN_VALUE, stats = emptyMap())

@Composable
private fun rememberPageStats(
    sources: ThemeWallpaperSources,
    effects: ThemeImageEffects?,
    contentVersion: Long,
): PageStats {
    val initial = remember(sources, effects, contentVersion) {
        val cached = ThemePageSlot.entries.associateWith { slot ->
            sources.underlayFor(slot)?.let { ThemeLuminance.cached(it, effects, contentVersion) }
        }
        val complete = ThemePageSlot.entries.all { slot -> sources.underlayFor(slot) == null || cached[slot] != null }
        if (complete) PageStats(sources, effects, contentVersion, cached) else PendingStats
    }
    val result by produceState(initial, sources, effects, contentVersion) {
        // 多页共用同一张图时只算一次；ThemeLuminance 本身也按文件缓存。
        val byFile = HashMap<File, ThemeLumaStats?>()
        val stats = ThemePageSlot.entries.associateWith { slot ->
            sources.underlayFor(slot)?.let { file ->
                if (file in byFile) byFile[file] else ThemeLuminance.load(file, effects, contentVersion).also { byFile[file] = it }
            }
        }
        value = PageStats(sources, effects, contentVersion, stats)
    }
    // produceState 换键时保留旧值；旧值不属于当前来源时以缓存或“待定”为准。
    return if (result.isFor(sources, effects, contentVersion)) result else initial
}

/**
 * 状态栏明暗：带壁纸时跟随最上层页面的中性色极性，没有页面上报或没有壁纸时跟随根部。
 * 单独成一个作用域，页面上报变化只重组这里，不牵动根部。
 */
@Composable
private fun SystemBarsPolarity(polarity: ThemePagePolarity?, fallback: Boolean, onChange: (Boolean) -> Unit) {
    val dark = polarity?.top ?: fallback
    LaunchedEffect(dark) { onChange(dark) }
}

/** 极性翻转用的深色配色：与当前设置相同的取色，只是固定为深色，并叠加主题深色一半的语义色。 */
@Composable
private fun rememberDarkNeutralColors(
    appearance: AppearanceSettings,
    runtime: ThemeRuntime?,
    colorSpec: ThemeColorSpec,
    colorsApplied: Boolean,
): Colors {
    val darkKey = appearance.resolveKeyColor(runtime, dark = true)
    val darkController = remember(appearance, darkKey, colorSpec) {
        ThemeController(
            colorSchemeMode = if (appearance.monetEnabled) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark,
            keyColor = darkKey,
            colorSpec = colorSpec,
            paletteStyle = appearance.paletteStyle.toMiuixPaletteStyle(),
            isDark = true,
        )
    }
    val darkColors = darkController.currentColors()
    val darkTokens = if (colorsApplied) runtime?.manifest?.resolve(true)?.colorTokens else null
    return remember(darkColors, darkTokens) { darkColors.withThemeTokens(darkTokens) }
}

/**
 * 取色种子。系统强调色沿用原规则（非 TonalSpot 时取系统动态色的 primary 作种子）；
 * 自定义强调色取 [AppearanceSettings.customAccentColor]，自适应主题按当前明暗换成对应一半的主色。
 */
@Composable
private fun AppearanceSettings.resolveKeyColor(runtime: ThemeRuntime?, dark: Boolean): Color? {
    val systemSeedColor = if (
        monetEnabled &&
        accentColor == AppearanceAccentColor.SYSTEM &&
        paletteStyle != AppearancePaletteStyle.TONAL_SPOT
    ) {
        platformDynamicColors(dark).primary
    } else {
        null
    }
    return when {
        !monetEnabled -> null
        accentColor == AppearanceAccentColor.SYSTEM -> systemSeedColor
        accentColor == AppearanceAccentColor.CUSTOM ->
            runtime?.adaptiveKeyColor(customAccentColor, dark) ?: Color(customAccentColor)
        else -> accentColor.seedColor()
    }
}

/**
 * 自适应主题的强调色：主题写入的自定义强调色正是浅色一半的主色时，深色下换成深色一半的主色。
 * 用户之后改过强调色（值不再相等）就不再替换。
 */
private fun ThemeRuntime.adaptiveKeyColor(customAccentColor: Int, dark: Boolean): Color? {
    if (!has(ThemePart.COLORS) || !manifest.isAdaptive) return null
    val lightKey = manifest.resolve(dark = false).keyColor ?: return null
    if (lightKey != customAccentColor) return null
    return manifest.resolve(dark).keyColor?.let(::Color)
}

private const val HALF_RES_BLUR_DP = 8f

/**
 * 按界面缩放比例放大的密度。dp 与 sp 之间的换算仍交给系统密度（含 Android 14 起的非线性字号），
 * 因此 sp 先换成 dp、再按放大后的密度换成像素，文字与布局一起缩放，不会叠加两次。
 */
internal class InterfaceScaledDensity(
    private val base: Density,
    private val scale: Float,
) : Density {
    override val density: Float = base.density * scale
    override val fontScale: Float = base.fontScale

    override fun Dp.toSp(): TextUnit = with(base) { this@toSp.toSp() }

    override fun TextUnit.toDp(): Dp = with(base) { this@toDp.toDp() }

    override fun equals(other: Any?): Boolean =
        other is InterfaceScaledDensity && other.base == base && other.scale == scale

    override fun hashCode(): Int = 31 * base.hashCode() + scale.hashCode()
}

private fun AppearanceColorSpec.toMiuixColorSpec(): ThemeColorSpec = when (this) {
    AppearanceColorSpec.SPEC_2021 -> ThemeColorSpec.Spec2021
    AppearanceColorSpec.SPEC_2025 -> ThemeColorSpec.Spec2025
}

private fun AppearancePaletteStyle.toMiuixPaletteStyle(): ThemePaletteStyle = when (this) {
    AppearancePaletteStyle.TONAL_SPOT -> ThemePaletteStyle.TonalSpot
    AppearancePaletteStyle.NEUTRAL -> ThemePaletteStyle.Neutral
    AppearancePaletteStyle.VIBRANT -> ThemePaletteStyle.Vibrant
    AppearancePaletteStyle.EXPRESSIVE -> ThemePaletteStyle.Expressive
    AppearancePaletteStyle.RAINBOW -> ThemePaletteStyle.Rainbow
    AppearancePaletteStyle.FRUIT_SALAD -> ThemePaletteStyle.FruitSalad
    AppearancePaletteStyle.MONOCHROME -> ThemePaletteStyle.Monochrome
    AppearancePaletteStyle.FIDELITY -> ThemePaletteStyle.Fidelity
    AppearancePaletteStyle.CONTENT -> ThemePaletteStyle.Content
    AppearancePaletteStyle.CMF -> ThemePaletteStyle.Cmf
}

private fun AppearanceAccentColor.seedColor(): Color = when (this) {
    AppearanceAccentColor.SYSTEM, AppearanceAccentColor.BLUE -> Color(0xFF4285F4)
    AppearanceAccentColor.PURPLE -> Color(0xFF7C4DFF)
    AppearanceAccentColor.PINK -> Color(0xFFE91E63)
    AppearanceAccentColor.RED -> Color(0xFFEA4335)
    AppearanceAccentColor.ORANGE -> Color(0xFFFF5722)
    AppearanceAccentColor.YELLOW -> Color(0xFFFBBC04)
    AppearanceAccentColor.GREEN -> Color(0xFF34A853)
    AppearanceAccentColor.TEAL -> Color(0xFF00BCD4)
    AppearanceAccentColor.CUSTOM -> Color(AppearanceSettings.DEFAULT_CUSTOM_ACCENT)
}
