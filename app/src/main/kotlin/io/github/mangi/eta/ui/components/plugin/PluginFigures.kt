package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.markdown.LiteralCodeBlock
import org.json.JSONObject
import java.text.NumberFormat
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginFigure(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    when (node.optString("type")) {
        "metric" -> PluginMetric(node, context, modifier)
        "chart" -> PluginFigureChart(node, context, modifier)
        "progress" -> PluginProgress(node, context, modifier)
        "compare" -> PluginCompare(node, context, modifier)
        "image", "avatar", "gallery" -> PluginImage(node, context, modifier)
        "badge", "tag" -> PluginFigureBadge(node, context, modifier)
        "codeBlock" -> PluginFigureCode(node, context, modifier)
        "emptyState" -> PluginFigureEmpty(node, context, modifier)
    }
}

@Composable
internal fun pluginFigureColor(tone: String): Color = when (tone) {
    "good", "success", "positive" -> MapleTone.Positive.color()
    "warn", "warning", "caution" -> MapleTone.Warning.color()
    "bad", "danger", "error", "negative" -> MapleTone.Danger.color()
    "info", "note" -> MapleTone.Info.color()
    "muted", "secondary" -> MapleTone.Neutral.color()
    else -> MapleTone.Accent.color()
}

@Composable
private fun PluginMetric(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val label = context.text(node.opt("label"))
    val value = context.text(node.opt("value"), stringResource(R.string.maple_plugin_figures_no_value))
    val caption = context.text(node.opt("caption"))
    val view2 = LocalPluginViewVersion.current == 2
    val style = if (view2) context.resolve(node.opt("style")) as? JSONObject else null
    val requested = style?.optString("color")?.takeIf { it.isNotBlank() }?.let { pluginViewColor(it) }
        ?: context.text(node.opt("tone")).takeIf { it.isNotBlank() }?.let { pluginFigureColor(it) }
        ?: MiuixTheme.colorScheme.onSurface
    val color = pluginViewReadableColor(requested, LocalPluginViewBackground.current)
    val textStyle = when (style?.optString("size")) {
        "display" -> MiuixTheme.textStyles.title1
        "title" -> MiuixTheme.textStyles.title2
        "subtitle" -> MiuixTheme.textStyles.subtitle
        "body" -> MiuixTheme.textStyles.body1
        "caption" -> MiuixTheme.textStyles.footnote1
        "mono" -> MiuixTheme.textStyles.body2.copy(fontFamily = FontFamily.Monospace)
        else -> if (LocalPluginViewVersion.current == 2) MiuixTheme.textStyles.title2 else MiuixTheme.textStyles.title1
    }
    val alignment = when (style?.optString("align")) { "center" -> TextAlign.Center; "end" -> TextAlign.End; else -> TextAlign.Start }
    val points = pluginFigureTrend(context.resolve(node.opt("trend")))
    Column(
        modifier = modifier.mapleAnimateContentSize(),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding / 2),
    ) {
        if (label.isNotBlank()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding / 2), verticalAlignment = Alignment.CenterVertically) {
            if (!view2 && context.text(node.opt("tone")).isNotBlank()) Box(Modifier.size(MapleDimens.IconEndPadding * 0.75f).background(color, CircleShape))
            Text(label, Modifier.weight(1f), textAlign = alignment,
                style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = if (view2) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            value.ifBlank { stringResource(R.string.maple_plugin_figures_no_value) },
            modifier = Modifier.fillMaxWidth(),
            style = textStyle.copy(
                fontFeatureSettings = "tnum",
                fontWeight = when (style?.optString("weight")) { "regular" -> FontWeight.Normal; "medium" -> FontWeight.Medium; "bold" -> FontWeight.Bold; else -> FontWeight.SemiBold },
                fontStyle = if (style?.optBoolean("italic") == true) FontStyle.Italic else FontStyle.Normal,
                textDecoration = TextDecoration.combine(listOfNotNull(
                    TextDecoration.Underline.takeIf { style?.optBoolean("underline") == true },
                    TextDecoration.LineThrough.takeIf { style?.optBoolean("strike") == true },
                )),
            ),
            color = color,
            textAlign = alignment,
            maxLines = style?.optInt("maxLines", Int.MAX_VALUE)?.takeIf { it in 1..20 } ?: if (view2) Int.MAX_VALUE else 1,
            autoSize = if (view2) null else TextAutoSize.StepBased(minFontSize = MiuixTheme.textStyles.footnote1.fontSize, maxFontSize = textStyle.fontSize),
            overflow = TextOverflow.Ellipsis,
        )
        if (points.isNotEmpty()) {
            val tone = context.text(node.opt("tone"))
            val trend = if (tone.isBlank()) pluginViewColor("accent") else pluginFigureColor(tone)
            PluginFigureTrend(points, trend, Modifier.fillMaxWidth().height(MapleDimens.IconSize))
        }
        if (caption.isNotBlank()) Text(caption, Modifier.fillMaxWidth(), textAlign = alignment,
            style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = if (view2) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PluginFigureTrend(points: List<Double?>, color: Color, modifier: Modifier) {
    val low = points.filterNotNull().minOrNull() ?: return
    val high = points.filterNotNull().maxOrNull() ?: return
    Canvas(modifier) {
        val inset = MapleDimens.IconEndPadding.toPx() / 4f
        val path = Path()
        var connected = false
        var last: Offset? = null
        points.forEachIndexed { index, value ->
            if (value == null) connected = false else {
                val point = Offset(
                    inset + (size.width - inset * 2f) * index / (points.size - 1),
                    inset + (size.height - inset * 2f) * (1f - pluginFigureFraction(value, low, high)),
                )
                if (connected) path.lineTo(point.x, point.y) else path.moveTo(point.x, point.y)
                connected = true
                last = point
            }
        }
        drawPath(path, color, style = Stroke(width = inset, cap = StrokeCap.Round))
        last?.let { drawCircle(color, radius = inset, center = it) }
    }
}

@Composable
private fun PluginProgress(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val value = pluginFigureNumber(context.resolve(node.opt("value")))
    val max = pluginFigureNumber(context.resolve(node.opt("max")))?.takeIf { it > 0.0 } ?: 100.0
    val fraction = value?.let { (it / max).coerceIn(0.0, 1.0).toFloat() }
    val animated by animateMapleProgress(fraction ?: 0f)
    val label = context.text(node.opt("label"))
    val caption = context.text(node.opt("caption"))
    val color = pluginFigureColor(context.text(node.opt("tone")))
    val track = MiuixTheme.colorScheme.surfaceContainerHigh
    val shown = caption.take(40).ifBlank {
        if (fraction == null) stringResource(R.string.maple_plugin_figures_no_value)
        else NumberFormat.getPercentInstance().apply { maximumFractionDigits = if (fraction < 0.1f) 2 else 1 }.format(fraction)
    }
    val description = listOf(label, shown).filter { it.isNotBlank() }.joinToString(", ")
    val ring = LocalPluginViewVersion.current == 2 && context.text(node.opt("shape")) == "ring"
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = description
            if (fraction != null) progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
        }.mapleAnimateContentSize(),
        horizontalAlignment = if (ring) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        if (ring) {
            Box(Modifier.size(MapleDimens.InlineButtonHeight * 2), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    val stroke = MapleDimens.IconEndPadding.toPx() * 0.75f
                    val side = size.minDimension - stroke
                    val offset = Offset((size.width - side) / 2f, (size.height - side) / 2f)
                    drawArc(track, 0f, 360f, false, offset, Size(side, side), style = Stroke(stroke))
                    if (fraction != null && animated > 0f) drawArc(color, -90f, animated * 360f, false, offset, Size(side, side), style = Stroke(stroke, cap = StrokeCap.Round))
                }
                Text(shown, modifier = Modifier.padding(horizontal = MapleDimens.IconEndPadding),
                    style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = MiuixTheme.textStyles.body2.fontSize),
                    overflow = TextOverflow.Ellipsis)
            }
            if (label.isNotBlank()) Text(label, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.Center)
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(label, modifier = Modifier.weight(1f), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
                Text(shown, style = MiuixTheme.textStyles.body2, color = color, fontWeight = FontWeight.Medium)
            }
            Canvas(Modifier.fillMaxWidth().height(MapleDimens.IconEndPadding)) {
                val radius = size.height / 2f
                drawLine(track, Offset(radius, radius), Offset(size.width - radius, radius), strokeWidth = size.height, cap = StrokeCap.Round)
                if (fraction != null && animated > 0f) drawLine(color, Offset(radius, radius), Offset(radius + (size.width - radius * 2f) * animated, radius), strokeWidth = size.height, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun PluginCompare(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val items = pluginFigureArray(context.resolve(node.opt("items"))).filterIsInstance<JSONObject>().take(4)
    if (items.isEmpty()) {
        ListEmptyState(stringResource(R.string.maple_plugin_figures_empty), modifier)
        return
    }
    val gap = MapleDimens.GroupSpacing
    val minimum = MapleDimens.PluginCompareMinColumn * LocalDensity.current.fontScale.coerceIn(1f, 2f)
    BoxWithConstraints(modifier) {
        val fit = ((maxWidth + gap) / (minimum + gap)).toInt()
        val columns = when {
            items.size <= fit -> items.size
            items.size == 4 && fit >= 2 -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            for (group in items.chunked(columns)) {
                val rows = group.map { pluginFigurePairs(context.resolve(it.opt("rows"))) }
                Box(Modifier.fillMaxWidth()) {
                    Row(Modifier.matchParentSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (item in group) {
                            val background = if (context.text(item.opt("badge")).isNotBlank()) pluginViewTint(MiuixTheme.colorScheme.primary)
                                else MiuixTheme.colorScheme.surfaceContainer
                            Spacer(Modifier.weight(1f).fillMaxHeight().squircleSurface(background, MapleDimens.ButtonCorner))
                        }
                    }
                    // A wrapped title or value must move the next line in every column.
                    Column(Modifier.padding(vertical = gap), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                        for (line in -1 until rows.maxOf { it.size }) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                group.forEachIndexed { index, item ->
                                    Column(Modifier.weight(1f).padding(horizontal = gap)) {
                                        if (line == -1) {
                                            Text(context.text(item.opt("title")), style = MiuixTheme.textStyles.body1,
                                                fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onSurface)
                                            val badge = context.text(item.opt("badge"))
                                            if (badge.isNotBlank()) Text(badge, style = MiuixTheme.textStyles.footnote1, color = MapleTone.Accent.color())
                                        } else rows[index].getOrNull(line)?.let { (label, value) ->
                                            PluginCompareValue(label, value, columns == 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginCompareValue(label: String, value: String, stacked: Boolean) {
    if (stacked) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Text(label, Modifier.weight(1f), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Text(value, Modifier.weight(1f), style = MiuixTheme.textStyles.body2, textAlign = TextAlign.End, color = MiuixTheme.colorScheme.onSurface)
        }
    } else {
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(value, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
    }
}

@Composable
private fun PluginFigureBadge(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val color = pluginFigureColor(context.text(node.opt("tone")))
    Text(
        context.text(node.opt("text")).take(200),
        modifier = modifier.clip(RoundedCornerShape(MapleDimens.ButtonCorner))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = MapleDimens.GroupSpacing, vertical = MapleDimens.IconEndPadding / 2),
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.Medium,
        color = color,
    )
}

@Composable
private fun PluginFigureCode(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val language = context.text(node.opt("language")).take(32).ifBlank { null }
    SelectionContainer(modifier) {
        LiteralCodeBlock(context.text(node.opt("code")).take(8_000), language)
    }
}

@Composable
private fun PluginFigureEmpty(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val action = context.resolve(node.opt("action")) as? JSONObject
    val actionLabel = action?.let { context.text(it.opt("label")) }.orEmpty()
    ListEmptyState(
        title = context.text(node.opt("title")),
        summary = context.text(node.opt("message")).takeIf { it.isNotBlank() },
        icon = pluginViewIcon(context.text(node.opt("icon"))),
        modifier = modifier,
        action = if (!context.editable || actionLabel.isBlank() || action?.opt("action") == null) null else {
            {
                MaplePrimaryButton(
                    text = actionLabel,
                    onClick = { context.action(action.opt("action")) },
                    enabled = !context.busy,
                )
            }
        },
    )
}

@Composable
internal fun PluginFigureCaption(text: String) {
    if (text.isNotBlank()) Text(text, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
}
