package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import io.github.mangi.eta.data.theme.pluginContentArgb
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.theme.pluginReadableColor
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalPluginViewAccent = staticCompositionLocalOf { "app" }
internal val LocalPluginViewBackground = staticCompositionLocalOf { Color.Unspecified }

/** Keep the author's explicit content palette. Buttons and semantic status roles follow MIUIX. */
@Composable
internal fun pluginViewColor(token: String, fallback: Color? = null): Color {
    val colors = MiuixTheme.colorScheme
    val name = if (token == "accent") LocalPluginViewAccent.current else token
    return when (name) {
        "good", "success", "positive" -> MapleTone.Positive.color()
        "warn", "warning", "caution" -> MapleTone.Warning.color()
        "bad", "danger", "error", "negative" -> MapleTone.Danger.color()
        "info", "note" -> MapleTone.Info.color()
        "muted", "secondary" -> colors.onSurfaceVariantSummary
        "app" -> colors.primary
        else -> pluginContentArgb(name)?.let(::Color) ?: fallback ?: colors.onSurface
    }
}

@Composable
internal fun pluginViewTint(color: Color): Color =
    color.copy(alpha = if (LocalMapleDarkTheme.current) 0.16f else 0.1f).compositeOver(MiuixTheme.colorScheme.surface)

internal fun pluginViewContrast(first: Color, second: Color): Float {
    val firstLuminance = first.compositeOver(second).luminance()
    val secondLuminance = second.luminance()
    return (maxOf(firstLuminance, secondLuminance) + 0.05f) / (minOf(firstLuminance, secondLuminance) + 0.05f)
}

internal fun pluginViewReadableColor(requested: Color, background: Color): Color =
    pluginReadableColor(requested, background)
