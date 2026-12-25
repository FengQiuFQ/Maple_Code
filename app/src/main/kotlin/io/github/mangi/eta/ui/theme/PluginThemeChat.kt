package io.github.mangi.eta.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.components.FloatingGlassIconButton
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun PluginThemeStyle.messageShape(user: Boolean): Shape {
    val radius by animateDpAsState(spec.corners?.dp ?: MapleDimens.ButtonCorner, MapleMotion.spatial(), label = "plugin_bubble_radius")
    val corners = bubble("bubbleCorners")
    val leaf = minOf(radius, MapleDimens.GroupSpacing / 2)
    val tail = minOf(radius, MapleDimens.IconEndPadding / 2)
    val topStart = if (corners == "leaf" && !user) leaf else radius
    val topEnd = if (corners == "leaf" && user) leaf else radius
    val bottomStart = if (!user && corners == "tail") tail else topEnd
    val bottomEnd = if (user && corners == "tail") tail else topStart
    return when (bubble("cornerStyle")) {
        "bevel" -> {
            fun cut(size: androidx.compose.ui.unit.Dp) = minOf(size / 2, MapleDimens.ButtonIconSize / 2)
            CutCornerShape(cut(topStart), cut(topEnd), cut(bottomEnd), cut(bottomStart))
        }
        "round" -> RoundedCornerShape(topStart, topEnd, bottomEnd, bottomStart)
        else -> GlassShape(
            topStart = CornerSize(topStart), topEnd = CornerSize(topEnd),
            bottomEnd = CornerSize(bottomEnd), bottomStart = CornerSize(bottomStart),
        )
    }
}

private fun PluginThemeStyle.userFill(colors: Colors): Color = color("userBubble") ?: when (bubble("userStyle")) {
    "accent" -> colors.primary
    "minimal", "outlined" -> Color.Transparent
    else -> colors.surfaceContainerHigh
}

private fun PluginThemeStyle.assistantFill(colors: Colors): Color = color("assistantBubble") ?: when (bubble("assistantStyle")) {
    "card", "quote" -> colors.surfaceContainer
    "glass" -> colors.surfaceContainer.copy(alpha = 0.8f)
    else -> Color.Transparent
}

@Composable
private fun animatedPluginColor(target: Color): Color {
    val color by animateColorAsState(target, MapleMotion.standard(), label = "plugin_component_color")
    return color
}

@Composable
internal fun pluginUserBubbleText(): Color? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    val fill = theme.userFill(colors).compositeOver(colors.background.copy(alpha = 1f))
    val text = theme.color("onUserBubble") ?: if (theme.bubble("userStyle") == "accent") colors.onPrimary else colors.onSurface
    val readable = pluginReadableColor(text, fill)
    return animatedPluginColor(if (theme.bubble("userStyle") == "gradient") pluginReadableColor(readable, lerp(fill, colors.primary, 0.24f)) else readable)
}

/** Return null to preserve the existing bubble exactly when no plugin theme is selected. */
@Composable
internal fun pluginUserBubbleSurface(editing: Boolean): Modifier? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    val shape = theme.messageShape(user = true)
    val fill = animatedPluginColor(theme.userFill(colors))
    val border = if (editing) colors.primary else theme.color("userBubbleBorder")
        ?: colors.outline.takeIf { theme.bubble("userStyle") == "outlined" }
    val surface = if (theme.bubble("userStyle") == "gradient") {
        Modifier.background(Brush.linearGradient(listOf(fill, lerp(fill, colors.primary, 0.24f))), shape)
    } else {
        Modifier.background(fill, shape)
    }
    return Modifier.clip(shape).then(surface).then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
}

@Composable
internal fun pluginAssistantText(): Color? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    return animatedPluginColor(pluginReadableColor(
        theme.color("onAssistantBubble") ?: colors.onSurface,
        theme.assistantFill(colors).compositeOver(colors.background.copy(alpha = 1f)),
    ))
}

@Composable
internal fun pluginAssistantSurface(): Modifier? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    val style = theme.bubble("assistantStyle")
    val shape = theme.messageShape(user = false)
    val fill = animatedPluginColor(theme.assistantFill(colors))
    val border = theme.color("assistantBorder")
    val line = border ?: colors.primary
    return Modifier
        .padding(horizontal = MapleDimens.PageHorizontal)
        .clip(shape)
        .background(fill, shape)
        .then(if (border != null && style != "leftRule" && style != "quote") Modifier.border(1.dp, border, shape) else Modifier)
        .then(if (style == "leftRule" || style == "quote") Modifier.drawBehind {
            drawRect(color = line, size = Size(2.dp.toPx(), size.height))
        } else Modifier)
        .padding(MapleDimens.CardContentPadding)
}

@Composable
internal fun pluginComposerSurface(shape: Shape): Modifier? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    val style = theme.bubble("composerStyle")
    val fill = animatedPluginColor(theme.color("composerFill") ?: colors.surfaceContainer)
    val border = theme.color("composerBorder") ?: colors.outline.takeIf { style == "outlined" }
    return Modifier.clip(shape)
        .background(if (style == "floatingGlass") fill.copy(alpha = fill.alpha * 0.86f) else fill, shape)
        .then(if (border != null) Modifier.border(1.dp, border, shape) else Modifier)
}

internal fun PluginThemeStyle.sendFill(colors: Colors): Color = color("sendButton") ?: when (bubble("sendButtonStyle")) {
    "ink" -> colors.onSurface
    "tonal" -> colors.secondaryContainer
    "outlined" -> colors.surfaceContainer
    else -> colors.primary
}

internal fun PluginThemeStyle.sendText(colors: Colors): Color = pluginReadableColor(
    color("onSendButton") ?: when (bubble("sendButtonStyle")) {
        "ink" -> colors.surface
        "tonal" -> colors.onSecondaryContainer
        "outlined" -> colors.primary
        else -> colors.onPrimary
    },
    sendFill(colors),
)

internal fun PluginThemeStyle.sendShape(): Shape = when (bubble("sendButtonShape")) {
    "square" -> RoundedCornerShape(MapleDimens.IconEndPadding / 2)
    "squircle" -> GlassShape(MapleDimens.GroupSpacing)
    else -> RoundedCornerShape(percent = 50)
}

/** The glass variant keeps the original backdrop and press behavior. */
@Composable
internal fun pluginHeaderSurface(shape: Shape): Modifier? {
    val theme = LocalPluginTheme.current ?: return null
    val colors = MiuixTheme.colorScheme
    val base = Modifier.clip(shape)
    return when (theme.bubble("headerStyle")) {
        "ghost" -> base
        "outlined" -> base.border(1.dp, theme.color("outlineVariant") ?: colors.dividerLine, shape)
        "minimal" -> base.background(colors.surfaceContainer.copy(alpha = 0.72f))
        else -> null
    }
}

@Composable
internal fun ChatHeaderButton(
    onClick: () -> Unit,
    backdrop: Backdrop?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val surface = pluginHeaderSurface(CircleShape)
    if (surface == null) {
        FloatingGlassIconButton(onClick = onClick, backdrop = backdrop, modifier = modifier) { content() }
    } else {
        IconButton(
            onClick = onClick, modifier = modifier.then(surface),
            minWidth = GlassTopAppBarDefaults.ButtonSize, minHeight = GlassTopAppBarDefaults.ButtonSize,
        ) { content() }
    }
}

/** Draw in the existing user row's top gap, so theme changes never shift the chat scroll anchor. */
@Composable
internal fun Modifier.pluginTurnDivider(): Modifier {
    val theme = LocalPluginTheme.current ?: return this
    val style = theme.bubble("turnDivider")?.takeUnless { it == "none" } ?: return this
    val color = theme.color("outlineVariant") ?: MiuixTheme.colorScheme.dividerLine
    return drawBehind {
        val gap = MapleDimens.PageTopSpacing.toPx()
        val inset = MapleDimens.ButtonIconSize.toPx()
        if (size.width <= inset * 2f) return@drawBehind
        val from = Offset(inset, gap)
        val to = Offset(size.width - inset, gap)
        val stroke = 1.dp.toPx()
        when (style) {
            "dots" -> for (i in -1..1) drawCircle(color, stroke * 1.5f, Offset(size.width / 2 + i * gap, gap))
            "dashed" -> drawLine(color, from, to, stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(gap / 2, gap / 2)))
            "fade" -> {
                val clear = color.copy(alpha = 0f)
                drawLine(Brush.horizontalGradient(0f to clear, 0.22f to color, 0.78f to color, 1f to clear,
                    startX = from.x, endX = to.x), from, to, stroke)
            }
            else -> drawLine(color, from, to, stroke)
        }
    }
}

@Composable
internal fun pluginSendBorder(shape: Shape): Modifier {
    val theme = LocalPluginTheme.current ?: return Modifier
    return if (theme.bubble("sendButtonStyle") == "outlined") Modifier.border(1.dp, theme.color("sendButton") ?: MiuixTheme.colorScheme.primary, shape)
    else Modifier
}
