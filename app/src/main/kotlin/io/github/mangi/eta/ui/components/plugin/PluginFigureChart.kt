package io.github.mangi.eta.ui.components.plugin

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import org.json.JSONObject
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginFigureChart(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    val chart = pluginFigureChart(
        context.text(node.opt("kind")),
        context.resolve(node.opt("categories")),
        context.resolve(node.opt("series")),
        context.resolve(node.opt("values")),
    )
    val unit = context.text(node.opt("unit"))
    val caption = context.text(node.opt("caption"))
    val colors = listOf(MapleTone.Accent.color(), MapleTone.Positive.color(), MapleTone.Warning.color(), MapleTone.Danger.color(), MapleTone.Neutral.color(), MiuixTheme.colorScheme.onSurface)
    val formatter = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 6 } }
    val missing = stringResource(R.string.maple_plugin_figures_no_value)
    val format: (Double?) -> String = { value -> if (value == null) missing else pluginFigureFormatted(value, formatter) + when { unit.isBlank() -> ""; unit == "%" -> unit; else -> " $unit" } }
    var showData by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        if (!chart.hasValues || chart.categories.isEmpty()) {
            ListEmptyState(stringResource(R.string.maple_plugin_figures_empty))
        } else {
            PluginFigureChartHeader(chart, unit, colors, showData) { showData = !showData }
            MapleCrossfade(state = chart, contentKey = { it.kind }, modifier = Modifier.fillMaxWidth()) { current ->
                when (current.kind) {
                    "donut" -> PluginFigureDonut(current, colors, format)
                    "hbar" -> PluginFigureHorizontalBars(current, colors, format)
                    else -> PluginFigurePlot(current, colors, formatter, format)
                }
            }
        }
        PluginFigureCaption(caption)
        if (chart.hasValues && chart.categories.isNotEmpty()) MapleExpand(showData) { PluginFigureChartValues(chart, format) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginFigureChartHeader(chart: PluginChartData, unit: String, colors: List<Color>, showData: Boolean, onDataClick: () -> Unit) {
    val description = stringResource(if (showData) R.string.maple_plugin_figures_hide_data else R.string.maple_plugin_figures_show_data)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing), verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding / 2)) {
            if (chart.kind != "donut" && chart.series.size > 1) {
                chart.series.forEachIndexed { index, series ->
                    Row(Modifier.widthIn(max = MapleDimens.PluginTableMaxColumn), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding / 2), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(if (chart.kind == "line") MapleDimens.IconSize else MapleDimens.IconEndPadding, if (chart.kind == "line") MapleDimens.IconEndPadding / 4 else MapleDimens.IconEndPadding).background(colors[index % colors.size], CircleShape))
                        PluginFigureCaption(series.name.ifBlank { stringResource(R.string.maple_plugin_figures_series, index + 1) })
                    }
                }
            }
            if (unit.isNotBlank() && chart.kind != "donut" && (chart.kind != "hbar" || chart.series.size > 1)) {
                PluginFigureCaption(stringResource(R.string.maple_plugin_figures_unit, unit))
            }
        }
        IconButton(
            onClick = rememberHapticClick(onDataClick),
            minWidth = MapleDimens.InlineButtonHeight,
            minHeight = MapleDimens.InlineButtonHeight,
            modifier = Modifier.semantics { contentDescription = description },
        ) {
            Icon(Icons.Rounded.TableChart, contentDescription = null, modifier = Modifier.size(MapleDimens.ButtonIconSize), tint = if (showData) MapleTone.Accent.color() else MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun PluginFigurePlot(chart: PluginChartData, colors: List<Color>, formatter: NumberFormat, format: (Double?) -> String) {
    val ticks = chart.ticks
    val low = ticks.first()
    val high = ticks.last()
    val positions = chart.series.mapIndexed { seriesIndex, series ->
        series.values.mapIndexed { valueIndex, value ->
            key(seriesIndex, valueIndex) {
                val position by animateFloatAsState(
                    pluginFigureFraction(value ?: 0.0, low, high),
                    animationSpec = MapleMotion.spatial(),
                    label = "PluginChartPoint",
                )
                if (value == null) null else position
            }
        }
    }
    val baseline by animateFloatAsState(pluginFigureFraction(0.0, low, high), MapleMotion.spatial(), label = "PluginChartBaseline")
    val gridColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.14f)
    val axisColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.3f)
    val axisStyle = MiuixTheme.textStyles.footnote2.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontFeatureSettings = "tnum")
    val textMeasurer = rememberTextMeasurer()
    val tickLabels = ticks.map { textMeasurer.measure(pluginFigureFormatted(it, formatter), axisStyle, maxLines = 1) }
    val categories = chart.categories.map { textMeasurer.measure(it, axisStyle, maxLines = 1) }
    val summary = chart.categories.mapIndexed { index, label ->
        "$label: " + chart.series.joinToString(", ") { series -> listOf(series.name, format(series.values[index])).filter { it.isNotBlank() }.joinToString(" ") }
    }.joinToString("; ")
    val plotHeight = (MapleDimens.CommandMenuHeight - MapleDimens.ButtonHeight) * LocalDensity.current.fontScale.coerceIn(1f, 2f)
    Canvas(Modifier.fillMaxWidth().height(plotHeight).semantics { contentDescription = summary }) {
        val gap = MapleDimens.IconEndPadding.toPx()
        val stroke = gap / 8f
        val labelWidth = min(tickLabels.maxOf { it.size.width }.toFloat(), size.width / 3f)
        val left = labelWidth + gap
        val top = max(gap, tickLabels.maxOf { it.size.height } / 2f)
        val bottom = size.height - categories.maxOf { it.size.height } - gap
        val width = (size.width - left).coerceAtLeast(0f)
        val height = (bottom - top).coerceAtLeast(0f)
        if (width <= 0f || height <= 0f) return@Canvas
        fun y(fraction: Float) = top + (1f - fraction) * height
        ticks.forEachIndexed { index, tick ->
            val vertical = y(pluginFigureFraction(tick, low, high))
            if (tick != 0.0) drawLine(gridColor, Offset(left, vertical), Offset(size.width, vertical), strokeWidth = stroke / 2f)
            val label = tickLabels[index].takeIf { it.size.width <= labelWidth }
                ?: textMeasurer.measure(pluginFigureFormatted(tick, formatter), axisStyle, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = labelWidth.toInt()))
            drawText(label, topLeft = Offset(left - gap - label.size.width, vertical - label.size.height / 2f))
        }
        val zero = y(baseline)
        drawLine(axisColor, Offset(left, zero), Offset(size.width, zero), strokeWidth = stroke)
        val step = width / chart.categories.size
        val every = ceil((min(categories.maxOf { it.size.width }.toFloat(), MapleDimens.PluginGalleryMinCell.toPx()) + gap) / step).toInt().coerceAtLeast(1)
        val room = (step * every - gap / 2f).coerceAtLeast(gap)
        categories.forEachIndexed { index, text ->
            if (index % every == 0) {
                val label = text.takeIf { it.size.width <= room }
                    ?: textMeasurer.measure(chart.categories[index], axisStyle, overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = room.toInt()))
                val x = (left + step * (index + 0.5f) - label.size.width / 2f).coerceIn(left, max(left, size.width - label.size.width))
                drawText(label, topLeft = Offset(x, bottom + gap))
            }
        }
        positions.forEachIndexed { seriesIndex, values ->
            val color = colors[seriesIndex % colors.size]
            if (chart.kind == "line") {
                val path = Path()
                var connected = false
                values.forEachIndexed { index, point ->
                    if (point == null) connected = false else {
                        val offset = Offset(left + step * (index + 0.5f), y(point))
                        if (connected) path.lineTo(offset.x, offset.y) else path.moveTo(offset.x, offset.y)
                        connected = true
                        drawCircle(color, stroke * 2f, offset)
                    }
                }
                drawPath(path, color, style = Stroke(stroke * 2f, cap = StrokeCap.Round))
            } else {
                val barWidth = min(MapleDimens.IconSize.toPx(), step * 0.72f / chart.series.size)
                val groupWidth = barWidth * chart.series.size
                values.forEachIndexed { index, point ->
                    if (point != null) {
                        val end = y(point)
                        drawRect(color, Offset(left + step * index + (step - groupWidth) / 2f + barWidth * seriesIndex, min(end, zero)), Size(barWidth * 0.86f, abs(end - zero)))
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginFigureHorizontalBars(chart: PluginChartData, colors: List<Color>, format: (Double?) -> String) {
    val (low, high) = chart.domain
    val track = MiuixTheme.colorScheme.surfaceContainerHigh
    val baseline = pluginFigureFraction(0.0, low, high)
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.CardContentPadding)) {
        chart.categories.forEachIndexed { index, category ->
            Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                Text(category, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurface)
                chart.series.forEachIndexed { seriesIndex, series ->
                    val value = series.values[index]
                    val position by animateFloatAsState(pluginFigureFraction(value ?: 0.0, low, high), MapleMotion.spatial(), label = "PluginHorizontalBar")
                    val color = colors[seriesIndex % colors.size]
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                        Text(series.name, Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        Text(format(value), Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface, textAlign = TextAlign.End)
                    }
                    Canvas(Modifier.fillMaxWidth().height(MapleDimens.IconEndPadding)) {
                        val middle = size.height / 2f
                        drawLine(track, Offset(middle, middle), Offset(size.width - middle, middle), strokeWidth = size.height, cap = StrokeCap.Round)
                        if (value != null) {
                            val start = middle + (size.width - size.height) * baseline
                            val end = middle + (size.width - size.height) * position
                            drawLine(color, Offset(start, middle), Offset(end, middle), strokeWidth = size.height, cap = StrokeCap.Round)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginFigureDonut(chart: PluginChartData, colors: List<Color>, format: (Double?) -> String) {
    val values = chart.series.first().values
    val scale = values.filterNotNull().filter { it > 0.0 }.maxOrNull() ?: 1.0
    val normalized = values.map { max(it ?: 0.0, 0.0) / scale }
    val total = normalized.sum()
    val sweeps = normalized.map { value ->
        val sweep by animateFloatAsState(if (total > 0.0) (value / total).toFloat() else 0f, MapleMotion.spatial(), label = "PluginDonutSlice")
        sweep
    }
    val track = MiuixTheme.colorScheme.surfaceContainerHigh
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MapleDimens.CardContentPadding)) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(MapleDimens.ButtonHeight * 3), contentAlignment = Alignment.Center) {
                Canvas(Modifier.matchParentSize()) {
                    val stroke = MapleDimens.IconSize.toPx()
                    val side = size.minDimension - stroke
                    val offset = Offset((size.width - side) / 2f, (size.height - side) / 2f)
                    drawArc(track, 0f, 360f, false, offset, Size(side, side), style = Stroke(stroke))
                    var start = -90f
                    sweeps.forEachIndexed { index, fraction ->
                        if (fraction > 0f) drawArc(colors[index % colors.size], start, fraction * 360f, false, offset, Size(side, side), style = Stroke(stroke))
                        start += fraction * 360f
                    }
                }
                val sum = values.filterNotNull().filter { it > 0.0 }.sum()
                if (sum.isFinite()) Text(format(sum), Modifier.padding(horizontal = MapleDimens.IconSize),
                    style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = MiuixTheme.textStyles.footnote2.fontSize, maxFontSize = MiuixTheme.textStyles.body1.fontSize), overflow = TextOverflow.Ellipsis)
            }
        }
        chart.categories.forEachIndexed { index, label -> PluginFigureLegend(label, format(values[index]), colors[index % colors.size]) }
    }
}

@Composable
private fun PluginFigureLegend(label: String, value: String?, color: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(MapleDimens.IconEndPadding).background(color, CircleShape))
        Text(label, Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (value != null) Text(value, Modifier.weight(1f, fill = false), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface, textAlign = TextAlign.End)
    }
}

@Composable
private fun PluginFigureChartValues(chart: PluginChartData, format: (Double?) -> String) {
    val alignments = listOf(TextAlign.Start) + List(chart.series.size) { TextAlign.End }
    PluginDataTable(alignments, chart.categories.size) { row, column ->
        when {
            row == -1 && column == 0 -> stringResource(R.string.maple_plugin_figures_category)
            row == -1 -> chart.series[column - 1].name.ifBlank { stringResource(R.string.maple_plugin_figures_series, column) }
            column == 0 -> chart.categories[row]
            else -> format(chart.series[column - 1].values[row])
        }
    }
}
