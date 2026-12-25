package io.github.mangi.eta.ui.components.plugin

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginViewEmpty(modifier: Modifier = Modifier) {
    Text(
        text = stringResource(R.string.maple_plugin_view_no_data),
        modifier = modifier.fillMaxWidth().squircleSurface(MiuixTheme.colorScheme.secondaryVariant, MapleDimens.GroupSpacing)
            .padding(MapleDimens.CardContentPadding),
        style = MiuixTheme.textStyles.footnote1, textAlign = TextAlign.Center,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
    )
}

@Composable
internal fun PluginViewButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = false,
    selected: Boolean = false,
    fillWidth: Boolean = true,
    icon: String = "",
) {
    if (fillWidth && !selected) {
        if (primary && icon.isBlank()) {
            MaplePrimaryButton(text = label.take(200), onClick = onClick, modifier = modifier, enabled = enabled)
        } else if (!primary) {
            MapleSecondaryButton(text = label.take(200), onClick = onClick, modifier = modifier, enabled = enabled,
                leadingIcon = icon.takeIf(String::isNotBlank)?.let(::pluginViewIcon))
        } else {
            PluginViewFlatButton(label, onClick, modifier, enabled, primary, selected, fillWidth, icon)
        }
        return
    }
    PluginViewFlatButton(label, onClick, modifier, enabled, primary, selected, fillWidth, icon)
}

@Composable
private fun PluginViewFlatButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    primary: Boolean,
    selected: Boolean,
    fillWidth: Boolean,
    icon: String,
) {
    val colors = MiuixTheme.colorScheme
    val foreground by animateColorAsState(if (primary || selected) colors.onPrimary else colors.onSecondaryVariant,
        animationSpec = MapleMotion.standard(), label = "pluginButtonForeground")
    val background by animateColorAsState(if (primary || selected) colors.primary else colors.secondaryVariant,
        animationSpec = MapleMotion.standard(), label = "pluginButtonBackground")
    Button(
        modifier = (if (fillWidth) modifier.fillMaxWidth() else modifier)
            .heightIn(min = MapleDimens.ButtonHeight)
            .semantics { this.selected = selected },
        onClick = rememberHapticClick(onClick),
        enabled = enabled,
        minHeight = MapleDimens.ButtonHeight,
        cornerRadius = MapleDimens.ButtonCorner,
        insideMargin = PaddingValues(horizontal = MapleDimens.IconEndPadding, vertical = MapleDimens.GroupSpacing),
        colors = ButtonDefaults.buttonColors(
            color = background, contentColor = foreground,
            disabledColor = background, disabledContentColor = colors.onSurfaceVariantSummary,
        ),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing), verticalAlignment = Alignment.CenterVertically) {
            if (icon.isNotEmpty()) Icon(pluginViewIcon(icon), null, Modifier.size(MapleDimens.ButtonIconSize), tint = foreground)
            Text(label.take(200), style = MiuixTheme.textStyles.button, textAlign = TextAlign.Center, color = if (enabled) foreground else colors.onSurfaceVariantSummary)
        }
    }
}

@Composable
internal fun PluginViewActions(node: JSONObject, context: PluginRenderContext) {
    if (!context.editable) return
    val values = pluginViewArray(node.opt("items")) ?: return
    val items = (0 until minOf(values.length(), 4)).mapNotNull { values.optJSONObject(it) }
    val paired = items.size == 2
    PluginAdaptiveGrid(items.size, if (paired) 2 else 1, gap = if (paired) MapleDimens.GroupSpacing else MapleDimens.PageTopSpacing) { index, cell ->
        val item = items[index]
        PluginViewButton(
            label = context.text(item.opt("label")), icon = context.text(item.opt("icon")),
            enabled = !context.busy && pluginViewAction(item.opt("action")) != null,
            primary = item.optBoolean(PluginViewPrimary), modifier = cell,
            onClick = { context.action(item.opt("action")) },
        )
    }
}

@Composable
internal fun PluginViewConfirm(node: JSONObject, context: PluginRenderContext) {
    if (!context.editable) return
    val action = node.opt("id")
    PluginAdaptiveGrid(2, 2, gap = MapleDimens.PageTopSpacing) { index, cell ->
        val confirmed = index == 1
        PluginViewButton(
            label = context.text(node.opt(if (confirmed) "confirmLabel" else "cancelLabel")).ifBlank {
                stringResource(if (confirmed) R.string.maple_plugin_view_confirm else R.string.maple_plugin_view_cancel)
            },
            modifier = cell, primary = confirmed && node.optBoolean(PluginViewPrimary),
            enabled = !context.busy && pluginViewAction(action) != null,
            onClick = { context.action(action, JSONObject().put("confirmed", confirmed)) },
        )
    }
}

@Composable
internal fun PluginViewOptions(node: JSONObject, context: PluginRenderContext) {
    val items = pluginViewArray(node.opt("options")) ?: JSONArray()
    if (items.length() == 0) {
        PluginViewEmpty()
        return
    }
    val rawSelected = node.opt("selected")
    val selectedKeys = when (rawSelected) {
        is JSONArray -> (0 until minOf(rawSelected.length(), 32)).map { context.text(rawSelected.opt(it)) }.toSet()
        is String, is Number, is Boolean -> setOf(context.text(rawSelected))
        else -> emptySet()
    }
    val selected = (0 until minOf(items.length(), 8)).mapNotNull { index ->
        val option = items.optJSONObject(index) ?: return@mapNotNull null
        val label = context.text(option.opt("label"))
        val value = context.text(option.opt("value"), label)
        value.takeIf { it in selectedKeys || label in selectedKeys }
    }.toSet()
    val multi = node.optBoolean("multi")
    val colors = MiuixTheme.colorScheme
    val selectedBackground = pluginViewTint(colors.primary)
    val selectedIcon = pluginViewReadableColor(colors.primary, selectedBackground)
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
        for (i in 0 until minOf(items.length(), 8)) {
            val item = items.optJSONObject(i) ?: continue
            val label = context.text(item.opt("label"))
            val value = context.text(item.opt("value"), label)
            val chosen = value in selected || label in selected
            val action = node.opt("id")
            val click = {
                val payload = if (multi) {
                    val next = selected.toMutableSet().also { if (chosen) { it.remove(value); it.remove(label) } else it.add(value) }
                    val ordered = (0 until minOf(items.length(), 8)).mapNotNull { index ->
                        val option = items.optJSONObject(index) ?: return@mapNotNull null
                        context.text(option.opt("value"), context.text(option.opt("label"))).takeIf { it in next }
                    }
                    JSONObject().put("values", JSONArray(ordered))
                } else JSONObject().put("value", value)
                context.action(action, payload)
            }
            val highlight by animateColorAsState(
                if (chosen) selectedBackground else colors.secondaryVariant,
                animationSpec = MapleMotion.fast(), label = "pluginOptionBackground",
            )
            BasicComponent(
                modifier = Modifier.fillMaxWidth().heightIn(min = MapleDimens.ButtonHeight).semantics { this.selected = chosen }
                    .squircleSurface(highlight, MapleDimens.GroupSpacing),
                insideMargin = PaddingValues(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.GroupSpacing),
                startAction = {
                    Icon(pluginViewIcon(if (chosen) "success" else if (multi) "unchecked" else "unselected"), null,
                        Modifier.padding(end = MapleDimens.GroupSpacing).size(MapleDimens.ButtonIconSize),
                        tint = if (chosen) selectedIcon else colors.onSurfaceVariantActions)
                },
                onClick = if (context.editable && !context.busy && pluginViewAction(action) != null) rememberHapticClick(click) else null,
            ) {
                Column {
                    Text(label.take(200), style = MiuixTheme.textStyles.body2,
                        fontWeight = if (chosen) FontWeight.Medium else FontWeight.Normal, color = colors.onSurface)
                    val description = context.text(item.opt("description")).take(200)
                    if (description.isNotBlank()) Text(description, style = MiuixTheme.textStyles.footnote1,
                        color = colors.onSurfaceVariantSummary)
                }
            }
        }
        PluginViewTruncation(items.length() - 8)
    }
}

@Composable
internal fun PluginViewList(node: JSONObject, context: PluginRenderContext) {
    val items = pluginViewArray(node.opt("items")) ?: JSONArray()
    if (items.length() == 0) {
        PluginViewEmpty()
        return
    }
    Column(Modifier.fillMaxWidth()) {
        for (i in 0 until minOf(items.length(), 50)) {
            val item = items.optJSONObject(i) ?: continue
            val action = item.opt("action")
            val clickable = context.editable && pluginViewAction(action) != null
            BasicComponent(
                title = context.text(item.opt("title")).take(200),
                summary = context.text(item.opt("subtitle")).take(200).ifBlank { null },
                startAction = if (item.has("icon")) ({ Icon(pluginViewIcon(context.text(item.opt("icon"))), null,
                    Modifier.padding(end = MapleDimens.IconEndPadding).size(MapleDimens.IconSize),
                    tint = pluginViewTone(context.text(item.opt("tone"))).color()) }) else null,
                endActions = {
                    context.text(item.opt("trailing")).take(200).takeIf(String::isNotBlank)?.let { trailing ->
                        StatusText(trailing, pluginViewTone(context.text(item.opt("tone"))))
                    }
                    if (clickable) Icon(pluginViewIcon("next"), null, Modifier.size(MapleDimens.ButtonIconSize))
                },
                onClick = if (clickable) rememberHapticClick { context.action(action) } else null,
                enabled = !clickable || !context.busy,
            )
        }
        PluginViewTruncation(items.length() - 50)
    }
}

@Composable
internal fun PluginViewKeyValue(node: JSONObject, context: PluginRenderContext) {
    val raw = node.opt("items")
    val items = when (raw) {
        is JSONArray -> raw
        is JSONObject -> JSONArray().also { out -> raw.keys().forEach { key -> out.put(JSONArray().put(key).put(raw.opt(key))) } }
        else -> JSONArray()
    }
    if (items.length() == 0) {
        PluginViewEmpty()
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
        for (i in 0 until minOf(items.length(), 24)) {
            val item = items.opt(i)
            val label = when (item) { is JSONObject -> item.opt("label") ?: item.opt("name"); is JSONArray -> item.opt(0); else -> null }
            val value = when (item) { is JSONObject -> item.opt("value"); is JSONArray -> item.opt(1); else -> null }
            val tone = if (item is JSONObject) context.text(item.opt("tone")) else ""
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing), verticalAlignment = Alignment.Top) {
                Text(context.text(label).take(200), Modifier.weight(1f), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text(context.text(value, "—").take(200), Modifier.weight(1f),
                    style = MiuixTheme.textStyles.body2.copy(fontFeatureSettings = "tnum"), textAlign = TextAlign.End,
                    color = if (tone.isBlank()) MiuixTheme.colorScheme.onSurface else pluginViewTone(tone).color())
            }
        }
        PluginViewTruncation(items.length() - 24)
    }
}

@Composable
internal fun PluginViewTable(node: JSONObject, context: PluginRenderContext) {
    val columns = pluginViewArray(node.opt("columns")) ?: JSONArray()
    val rows = pluginViewArray(node.opt("rows")) ?: JSONArray()
    val count = minOf(columns.length(), 8)
    if (count == 0 || rows.length() == 0) {
        PluginViewEmpty()
        return
    }
    val numeric = Regex("[\\s¥$€£+\\-−]*[0-9][0-9,.]*(?:\\s*(?:%|‰|[A-Za-z]{1,3}|[一-鿿]{1,2}))?\\s*")
    val alignments = List(count) { column ->
        val explicit = columns.optJSONObject(column)?.optString("align")
        when (explicit) {
            "end", "right" -> TextAlign.End
            "start", "left" -> TextAlign.Start
            else -> if ((0 until minOf(rows.length(), 50)).all { row ->
                val value = context.text(rows.optJSONArray(row)?.opt(column))
                value.isBlank() || numeric.matches(value)
            }) TextAlign.End else TextAlign.Start
        }
    }
    PluginDataTable(alignments, minOf(rows.length(), 50)) { row, column ->
        if (row == -1) {
            val raw = columns.opt(column)
            context.text(if (raw is JSONObject) raw.opt("label") else raw).take(40)
        } else context.text(rows.optJSONArray(row)?.opt(column), "—").take(200)
    }
    PluginViewTruncation(maxOf(rows.length() - 50, columns.length() - 8))
}

/** Row -1 is the header. Short columns share the viewport; wide tables scroll as a single unit. */
@Composable
internal fun PluginDataTable(alignments: List<TextAlign>, rows: Int, value: @Composable (Int, Int) -> String) {
    val count = alignments.size
    Layout(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        content = {
            for (row in -1 until rows) {
                for (column in alignments.indices) {
                    val header = row == -1
                    Text(
                        text = value(row, column),
                        modifier = Modifier.padding(
                            start = if (column == 0) 0.dp else MapleDimens.GroupSpacing,
                            end = if (column == count - 1) 0.dp else MapleDimens.GroupSpacing,
                            top = if (header) 0.dp else MapleDimens.PageTopSpacing,
                            bottom = MapleDimens.PageTopSpacing,
                        ),
                        style = if (header) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.body2.copy(
                            fontFeatureSettings = if (alignments[column] == TextAlign.End) "tnum" else null,
                        ),
                        fontWeight = if (header) FontWeight.Medium else FontWeight.Normal,
                        color = if (header) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.onSurface,
                        textAlign = alignments[column],
                    )
                }
            }
            PluginViewDivider()
        },
    ) { cells, constraints ->
        val limit = MapleDimens.PluginTableMaxColumn.roundToPx()
        val widths = IntArray(count) { column ->
            (0..rows).maxOf { row -> cells[row * count + column].maxIntrinsicWidth(Constraints.Infinity) }.coerceIn(1, limit)
        }
        val extra = (constraints.minWidth - widths.sum()).coerceAtLeast(0)
        for (column in widths.indices) widths[column] += extra / count + if (column < extra % count) 1 else 0
        val width = widths.sum()
        val divider = cells.last().measure(Constraints.fixedWidth(width))
        val lines = (0..rows).map { row ->
            List(count) { column -> cells[row * count + column].measure(Constraints.fixedWidth(widths[column])) }
        }
        val heights = lines.map { line -> line.maxOf { it.height } }
        layout(width, heights.sum() + divider.height) {
            var y = 0
            lines.forEachIndexed { row, line ->
                var x = 0
                line.forEach { cell ->
                    cell.placeRelative(x, y)
                    x += cell.width
                }
                y += heights[row]
                if (row == 0) {
                    divider.placeRelative(0, y)
                    y += divider.height
                }
            }
        }
    }
}

@Composable
internal fun PluginViewSteps(node: JSONObject, context: PluginRenderContext) {
    val items = pluginViewArray(node.opt("items")) ?: JSONArray()
    if (items.length() == 0) {
        PluginViewEmpty()
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        for (i in 0 until minOf(items.length(), 12)) {
            val item = items.optJSONObject(i) ?: continue
            val status = context.text(item.opt("status"))
            val tone = pluginViewTone(when (status) { "done", "completed" -> "good"; "failed" -> "bad"; "current", "running" -> "info"; else -> "muted" })
            val statusLabel = stringResource(when (status) {
                "done", "completed" -> R.string.maple_plugin_view_step_done
                "failed" -> R.string.maple_plugin_view_step_failed
                "current", "running" -> R.string.maple_plugin_view_step_current
                else -> R.string.maple_plugin_view_step_todo
            })
            Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing), verticalAlignment = Alignment.Top) {
                Icon(pluginViewIcon(when (status) { "done", "completed" -> "success"; "failed" -> "error"; "current", "running" -> "running"; else -> "pending" }),
                    statusLabel, Modifier.size(MapleDimens.IconSize), tint = tone.color())
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing / 2)) {
                    Text(context.text(item.opt("label")).take(200), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
                    context.text(item.opt("detail")).take(200).takeIf(String::isNotBlank)?.let {
                        Text(it, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    }
                }
            }
        }
        PluginViewTruncation(items.length() - 12)
    }
}

@Composable
private fun PluginViewTruncation(hidden: Int) {
    if (hidden > 0) Text(stringResource(R.string.maple_plugin_view_truncated, hidden), style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(vertical = MapleDimens.PageTopSpacing))
}
