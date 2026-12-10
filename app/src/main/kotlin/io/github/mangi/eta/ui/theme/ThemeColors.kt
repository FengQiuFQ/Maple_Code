package io.github.mangi.eta.ui.theme

import androidx.compose.ui.graphics.Color
import io.github.mangi.eta.data.theme.ThemeColorTokens
import top.yukonga.miuix.kmp.theme.Colors

/*
 * 主题对 MIUIX 配色的三步改写，顺序固定：语义色覆盖 → 中性色极性 → 壁纸透明度。
 * 壁纸模式只改透明度、不改 RGB：很多界面用 `surface.luminance() < 0.5f` 判断明暗，
 * 换成 Color.Transparent 会被读成深色。
 */

/** SukiSU Nova 外观覆盖：只替换主题给出的项（映射与 MapleSU `withSukisuColors` 一致）。 */
internal fun Colors.withThemeTokens(tokens: ThemeColorTokens?): Colors {
    if (tokens == null || tokens.isEmpty) return this
    val accent = tokens.accent?.let(::Color)
    val onAccent = tokens.onAccent?.let(::Color)
    val textPrimary = tokens.textPrimary?.let(::Color)
    val textSecondary = tokens.textSecondary?.let(::Color)
    val textDisabled = tokens.textDisabled?.let(::Color)
    val surfaceColor = tokens.surface?.let(::Color)
    val card = tokens.card?.let(::Color)
    val outlineColor = tokens.outline?.let(::Color)
    val errorColor = tokens.error?.let(::Color)
    return copy(
        primary = accent ?: primary,
        primaryVariant = accent ?: primaryVariant,
        onPrimary = onAccent ?: onPrimary,
        onPrimaryVariant = onAccent ?: onPrimaryVariant,
        error = errorColor ?: error,
        onBackground = textPrimary ?: onBackground,
        onBackgroundVariant = textSecondary ?: onBackgroundVariant,
        onSurface = textPrimary ?: onSurface,
        onSurfaceSecondary = textPrimary ?: onSurfaceSecondary,
        onSurfaceContainer = textPrimary ?: onSurfaceContainer,
        onSurfaceContainerVariant = textPrimary ?: onSurfaceContainerVariant,
        onSurfaceContainerHigh = textPrimary ?: onSurfaceContainerHigh,
        onSurfaceContainerHighest = textPrimary ?: onSurfaceContainerHighest,
        onSurfaceVariantSummary = textSecondary ?: onSurfaceVariantSummary,
        onSurfaceVariantActions = textSecondary ?: onSurfaceVariantActions,
        disabledOnSurface = textDisabled ?: disabledOnSurface,
        disabledOnSecondary = textDisabled ?: disabledOnSecondary,
        disabledOnSecondaryVariant = textDisabled ?: disabledOnSecondaryVariant,
        surface = surfaceColor ?: surface,
        background = surfaceColor ?: background,
        surfaceContainer = card ?: surfaceContainer,
        surfaceContainerHigh = card ?: surfaceContainerHigh,
        surfaceContainerHighest = card ?: surfaceContainerHighest,
        outline = outlineColor ?: outline,
        dividerLine = outlineColor ?: dividerLine,
    )
}

/**
 * 中性色极性翻转：浅色模式遇到深色壁纸时，文字、表面、描边与次要色系整体取自深色配色 [neutral]，
 * 强调色（primary 系、错误色、第三色）保持浅色配色，与用户选择的强调色一致。
 */
internal fun Colors.withNeutralRolesFrom(neutral: Colors): Colors = copy(
    secondary = neutral.secondary,
    onSecondary = neutral.onSecondary,
    secondaryVariant = neutral.secondaryVariant,
    onSecondaryVariant = neutral.onSecondaryVariant,
    disabledSecondary = neutral.disabledSecondary,
    disabledOnSecondary = neutral.disabledOnSecondary,
    disabledSecondaryVariant = neutral.disabledSecondaryVariant,
    disabledOnSecondaryVariant = neutral.disabledOnSecondaryVariant,
    secondaryContainer = neutral.secondaryContainer,
    onSecondaryContainer = neutral.onSecondaryContainer,
    secondaryContainerVariant = neutral.secondaryContainerVariant,
    onSecondaryContainerVariant = neutral.onSecondaryContainerVariant,
    background = neutral.background,
    onBackground = neutral.onBackground,
    onBackgroundVariant = neutral.onBackgroundVariant,
    surface = neutral.surface,
    onSurface = neutral.onSurface,
    surfaceVariant = neutral.surfaceVariant,
    onSurfaceSecondary = neutral.onSurfaceSecondary,
    onSurfaceVariantSummary = neutral.onSurfaceVariantSummary,
    onSurfaceVariantActions = neutral.onSurfaceVariantActions,
    disabledOnSurface = neutral.disabledOnSurface,
    surfaceContainer = neutral.surfaceContainer,
    onSurfaceContainer = neutral.onSurfaceContainer,
    onSurfaceContainerVariant = neutral.onSurfaceContainerVariant,
    surfaceContainerHigh = neutral.surfaceContainerHigh,
    onSurfaceContainerHigh = neutral.onSurfaceContainerHigh,
    surfaceContainerHighest = neutral.surfaceContainerHighest,
    onSurfaceContainerHighest = neutral.onSurfaceContainerHighest,
    outline = neutral.outline,
    dividerLine = neutral.dividerLine,
    sliderBackground = neutral.sliderBackground,
)

/**
 * 壁纸模式的表面透明度（FinaSU FolkWallpaperTokens 的分层 + 可读性下限）：
 * background 全透明，surface 为框架层，surfaceContainer 为分组卡片，High 抬高一层，Highest 为浮层。
 * 表面只乘透明度，RGB 不变。直接压在壁纸上的次要文字（分组小标题、页脚说明，onBackgroundVariant）
 * 改用正文色，灰色次要文字在图片上看不清（与 MapleSU 低不透明度时的做法一致）。
 */
internal fun Colors.withWallpaperAlpha(opacity: Float, darkNeutrals: Boolean): Colors {
    val group = ThemeWallpaperMath.groupAlpha(opacity, darkNeutrals)
    return copy(
        background = background.scaleAlpha(0f),
        onBackgroundVariant = onBackground,
        surface = surface.scaleAlpha(ThemeWallpaperMath.chromeAlpha(opacity)),
        surfaceContainer = surfaceContainer.scaleAlpha(group),
        surfaceContainerHigh = surfaceContainerHigh.scaleAlpha(ThemeWallpaperMath.raisedAlpha(group)),
        surfaceContainerHighest = surfaceContainerHighest.scaleAlpha(ThemeWallpaperMath.OVERLAY_ALPHA),
    )
}

internal fun Color.scaleAlpha(factor: Float): Color = copy(alpha = (alpha * factor).coerceIn(0f, 1f))
