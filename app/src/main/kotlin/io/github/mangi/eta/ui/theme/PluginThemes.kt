package io.github.mangi.eta.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.data.theme.PluginThemeSpec
import io.github.mangi.eta.data.theme.parsePluginThemeSpec
import io.github.mangi.eta.data.theme.pluginThemeReadableArgb
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargets
import top.yukonga.miuix.kmp.theme.Colors

internal data class PluginThemeChoice(
    val spec: PluginThemeSpec,
    val label: String,
    val owner: String,
    val description: String,
)

internal data class PluginThemeStyle(val choice: PluginThemeChoice, val dark: Boolean) {
    val spec: PluginThemeSpec get() = choice.spec
    fun color(name: String): Color? = spec.colors(dark)[name]?.let(::Color)
    fun bubble(name: String): String? = spec.bubble[name]
}

internal val LocalPluginTheme = staticCompositionLocalOf<PluginThemeStyle?> { null }

internal fun pluginThemeChoices(installed: List<PluginEntry>): List<PluginThemeChoice> =
    pluginTargets(installed, "themes").mapNotNull { target ->
        val spec = parsePluginThemeSpec(target.entry.name, target.item) ?: return@mapNotNull null
        PluginThemeChoice(
            spec = spec,
            label = pluginLabel(target.item).ifBlank { spec.localId },
            owner = target.entry.title.ifBlank { target.entry.name },
            description = (target.item.opt("description") as? String).orEmpty(),
        )
    }.distinctBy { it.spec.id }

/** A persisted selection is dormant until its exact enabled contribution is available. */
@Composable
internal fun rememberPluginTheme(id: String?, dark: Boolean): PluginThemeStyle? {
    val installed by PluginStore.installed.collectAsState()
    return remember(installed, id, dark) {
        if (id == null) null else pluginThemeChoices(installed).firstOrNull { it.spec.id == id }
            ?.let { PluginThemeStyle(it, dark) }
    }
}

/** Opaque foregrounds are repaired only where a plugin explicitly supplies a new background. */
internal fun pluginReadableColor(foreground: Color, background: Color): Color {
    return Color(pluginThemeReadableArgb(foreground.toArgb(), background.toArgb()))
}

/** Semantic native theme roles land in the same MIUIX palette used throughout the app. */
internal fun Colors.withPluginTheme(theme: PluginThemeStyle?): Colors {
    if (theme == null) return this
    val surfaceColor = (theme.color("surface") ?: surface).copy(alpha = 1f)
    val preset = theme.spec.surface["preset"]
    val card = theme.color("cardFill") ?: when (preset) {
        "outlined" -> surfaceColor.copy(alpha = 0.4f)
        "flat" -> surfaceContainer.copy(alpha = 1f)
        "paper" -> surfaceColor
        "elevated" -> surfaceContainerHigh.copy(alpha = 1f)
        else -> surfaceContainer
    }
    val sheet = theme.color("sheetFill") ?: when (preset) {
        "paper", "flat", "outlined" -> surfaceContainer.copy(alpha = 1f)
        "elevated" -> surfaceContainerHighest.copy(alpha = 1f)
        else -> surfaceContainerHighest
    }
    val backgroundColor = theme.color("backdropTop") ?: surfaceColor
    val primaryColor = theme.color("primary") ?: primary
    val chrome = theme.color("chromeFill") ?: if (preset == "outlined") surfaceColor.copy(alpha = 0.94f) else surfaceColor
    val chromeBackground = chrome.compositeOver(surfaceColor)
    val text = pluginReadableColor(theme.color("onSurface") ?: onSurface, chromeBackground)
    val secondaryText = pluginReadableColor(theme.color("onSurfaceVariant") ?: onSurfaceVariantSummary, chromeBackground)
    val tertiary = theme.color("textTertiary") ?: disabledOnSurface
    val outlineColor = theme.color("outline") ?: outline
    val primaryText = pluginReadableColor(theme.color("onPrimary") ?: onPrimary, primaryColor)
    return copy(
        primary = primaryColor,
        primaryVariant = primaryColor,
        onPrimary = primaryText,
        onPrimaryVariant = primaryText,
        secondaryContainer = theme.color("primaryContainer") ?: secondaryContainer,
        onSecondaryContainer = pluginReadableColor(theme.color("onPrimaryContainer") ?: onSecondaryContainer, theme.color("primaryContainer") ?: secondaryContainer),
        background = backgroundColor,
        onBackground = pluginReadableColor(theme.color("onSurface") ?: onBackground, backgroundColor),
        onBackgroundVariant = secondaryText,
        surface = chrome,
        onSurface = text,
        onSurfaceSecondary = text,
        onSurfaceContainer = pluginReadableColor(text, card.compositeOver(surfaceColor)),
        onSurfaceContainerVariant = pluginReadableColor(text, card.compositeOver(surfaceColor)),
        onSurfaceContainerHigh = pluginReadableColor(text, (theme.color("cardFill") ?: surfaceContainerHigh).compositeOver(surfaceColor)),
        onSurfaceContainerHighest = pluginReadableColor(text, sheet.compositeOver(surfaceColor)),
        onSurfaceVariantSummary = secondaryText,
        onSurfaceVariantActions = secondaryText,
        disabledOnSurface = tertiary,
        surfaceContainer = card,
        surfaceContainerHigh = theme.color("cardFill") ?: surfaceContainerHigh,
        surfaceContainerHighest = sheet,
        outline = outlineColor,
        dividerLine = theme.color("hairline") ?: theme.color("outlineVariant") ?: when (preset) {
            "flat" -> dividerLine.copy(alpha = dividerLine.alpha * 0.4f)
            "outlined" -> outlineColor.copy(alpha = if (theme.dark) 0.55f else 0.45f)
            else -> dividerLine
        },
        error = theme.color("danger") ?: error,
    )
}
