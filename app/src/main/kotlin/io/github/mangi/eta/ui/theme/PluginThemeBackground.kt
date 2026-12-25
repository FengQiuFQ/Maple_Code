package io.github.mangi.eta.ui.theme

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import kotlin.math.ceil
import kotlin.math.sin
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalPluginThemeBackdrop = staticCompositionLocalOf { false }

/** Only used in the existing page background slot when no installed wallpaper is present. */
@Composable
internal fun PluginThemeBackground(modifier: Modifier = Modifier) {
    val theme = LocalPluginTheme.current ?: return
    val fallback = MiuixTheme.colorScheme.background.copy(alpha = 1f)
    val ink = MiuixTheme.colorScheme.onBackground
    MapleCrossfade(state = theme, modifier = modifier.fillMaxSize()) { current ->
        Spacer(Modifier.fillMaxSize().drawWithCache {
            val hue = current.spec.tintHue
            val chroma = (current.spec.tintChroma ?: 1f).coerceIn(0f, 2f)
            val tint = if (hue != null) Color.hsl(hue, 0.06f * chroma, if (current.dark) 0.08f else 0.97f) else fallback
            val top = current.color("backdropTop") ?: tint
            val bottom = current.color("backdropBottom") ?: tint
            val center = Offset(size.width / 2f, size.height / 2f)
            val direction = current.spec.surface["backdropGradient"]
            val backdrop = when (direction) {
                "radial" -> Brush.radialGradient(listOf(top, bottom), center = center, radius = size.maxDimension.coerceAtLeast(1f))
                "horizontal" -> Brush.horizontalGradient(listOf(top, bottom))
                "diagonal" -> Brush.linearGradient(listOf(top, bottom), start = Offset.Zero, end = Offset(size.width, size.height))
                else -> Brush.verticalGradient(listOf(top, bottom))
            }
            val step = MapleDimens.IconSize.toPx().coerceAtLeast(1f)
            val stroke = MapleDimens.IconEndPadding.toPx() / 12f
            val columns = ceil(size.width / step).toInt().coerceIn(0, 160)
            val rows = ceil(size.height / step).toInt().coerceIn(0, 240)
            val pattern = current.spec.surface["pattern"] ?: "none"
            val patternInk = (current.color("patternInk") ?: ink).copy(alpha = current.spec.patternOpacity)
            val glow = current.spec.glowOpacity * 0.35f
            val glowPrimary = current.color("glowPrimary")
            val glowSecondary = current.color("glowSecondary")
            val glowCenter = when (current.spec.surface["glowLayout"]) {
                "top" -> Offset(size.width / 2f, 0f)
                "bottom" -> Offset(size.width / 2f, size.height)
                "center" -> center
                else -> Offset.Zero
            }
            onDrawBehind {
                drawRect(backdrop)
                if (glow > 0f) {
                    listOf(glowPrimary to glowCenter, glowSecondary to Offset(size.width - glowCenter.x, size.height - glowCenter.y)).forEach { (color, origin) ->
                        if (color != null) drawRect(Brush.radialGradient(
                            listOf(color.copy(alpha = glow), Color.Transparent), center = origin,
                            radius = size.maxDimension.coerceAtLeast(1f),
                        ))
                    }
                }
                if (pattern != "none" && patternInk.alpha > 0f) {
                    for (row in 0..rows) {
                        val y = row * step
                        when (pattern) {
                            "grid", "lines" -> drawLine(patternInk, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
                            "diagonal" -> drawLine(patternInk, Offset(0f, y), Offset(size.width, y - size.width), strokeWidth = stroke)
                            "waves" -> {
                                val path = Path()
                                for (column in 0..columns * 4) {
                                    val x = column * step / 4f
                                    val wave = y + sin(x / step * 2f) * step / 6f
                                    if (column == 0) path.moveTo(x, wave) else path.lineTo(x, wave)
                                }
                                drawPath(path, patternInk, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                            }
                            else -> for (column in 0..columns) {
                                val x = column * step
                                when (pattern) {
                                    "dots" -> drawCircle(patternInk, stroke, Offset(x, y))
                                    "cross" -> {
                                        drawLine(patternInk, Offset(x - stroke * 3f, y), Offset(x + stroke * 3f, y), stroke)
                                        drawLine(patternInk, Offset(x, y - stroke * 3f), Offset(x, y + stroke * 3f), stroke)
                                    }
                                    "grain" -> {
                                        val jitter = ((row * 71 + column * 43) % 29) / 29f
                                        drawCircle(patternInk, stroke, Offset(x + jitter * step, y + (1f - jitter) * step))
                                    }
                                }
                            }
                        }
                    }
                    if (pattern == "grid") for (column in 0..columns) {
                        drawLine(patternInk, Offset(column * step, 0f), Offset(column * step, size.height), stroke)
                    }
                }
            }
        })
    }
}
