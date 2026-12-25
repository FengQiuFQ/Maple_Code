package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val LocalPluginCellHeight = compositionLocalOf<Modifier> { Modifier }

@Composable
internal fun PluginLayout(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    when (node.optString("type")) {
        "stack", "row" -> PluginLayoutContainer(node, context, modifier)
        "grid" -> {
            val children = pluginViewArray(node.opt("children")) ?: JSONArray()
            if (children.length() == 0) {
                PluginViewEmpty(modifier)
                return
            }
            PluginAdaptiveGrid(children.length(), node.optInt("columns", 2).coerceIn(1, 4), modifier = modifier) { index, cell ->
                children.optJSONObject(index)?.let { child ->
                    PluginViewNode(child, context, cell)
                }
            }
        }
        "collapsible", "accordion" -> PluginLayoutFolds(node, context, modifier)
        "tabs", "carousel" -> PluginLayoutPages(node, context, modifier)
        "timeline" -> PluginLayoutTimeline(node, context, modifier)
        "divider" -> Column(modifier) {
            val space = pluginViewSpacing(node.optString("size", "M"))
            Spacer(Modifier.height(space / 2))
            PluginViewDivider()
            Spacer(Modifier.height(space / 2))
        }
        "spacer" -> Spacer(modifier.height(pluginViewSpacing(node.optString("size", "M"))))
    }
}

@Composable
private fun PluginLayoutContainer(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val style = if (LocalPluginViewVersion.current == 2) node.optJSONObject("style") else null
    val card = style?.optString("card", "plain") ?: "plain"
    val children = pluginViewArray(node.opt("children")) ?: JSONArray()
    if (children.length() == 0) {
        PluginViewEmpty(modifier)
        return
    }
    val gap = pluginViewSpacing(style?.optString("gap")?.takeIf { it in setOf("S", "M", "L") }
        ?: if (node.optString(PluginViewPath) == "view") "L" else "M")
    val requestPadding = style?.optString("padding")?.takeIf { it in setOf("S", "M", "L") }
        ?.let(::pluginViewSpacing) ?: if (card == "plain") 0.dp else MapleDimens.GroupSpacing
    val colors = MiuixTheme.colorScheme
    val inherited = LocalPluginViewBackground.current.let { if (it == androidx.compose.ui.graphics.Color.Unspecified) colors.surface else it }
    val requestedBackground = style?.optString("background").orEmpty()
    val tone = pluginViewColor(if (requestedBackground.isBlank()) "accent" else requestedBackground)
    val background = when {
        requestedBackground.isNotBlank() -> pluginViewTint(tone)
        card == "tinted" -> pluginViewTint(pluginViewColor("accent"))
        card == "surface" -> colors.surfaceContainerHigh
        else -> inherited
    }
    val painted = if (card in setOf("surface", "tinted") || requestedBackground.isNotBlank()) {
        modifier.squircleSurface(color = background, cornerRadius = MapleDimens.ButtonCorner)
    } else modifier
    val container = if (card == "outlined") painted.border(MapleDimens.PageTopSpacing / 8, tone,
        RoundedCornerShape(MapleDimens.ButtonCorner)) else painted
    val fontScale = LocalDensity.current.fontScale
    val cellHeight = if (card != "plain") LocalPluginCellHeight.current else Modifier
    BoxWithConstraints(container.fillMaxWidth().then(cellHeight)) {
        val inset = pluginViewPadding(maxWidth.value, fontScale, requestPadding.value).dp
        val inner = Modifier.padding(inset)
        CompositionLocalProvider(LocalPluginViewBackground provides background, LocalPluginCellHeight provides Modifier) {
            if (node.optString("type") == "row") {
                val rawWeights = style?.optJSONArray("columns")
                val weights = if (rawWeights == null) emptyList() else List(minOf(rawWeights.length(), 8)) { rawWeights.optInt(it, 1).coerceIn(1, 12) }
                val metrics = LocalPluginViewVersion.current == 1 &&
                    (0 until children.length()).all { children.optJSONObject(it)?.optString("type") == "metric" }
                val requested = if (weights.isNotEmpty()) weights.size else minOf(if (metrics) 4 else 3, children.length()).coerceAtLeast(1)
                PluginAdaptiveGrid(children.length(), requested, inner, weights, gap, style?.optBoolean("dividers") == true,
                    minimumWidth = if (metrics) MapleDimens.ButtonHeight * 2 else null,
                    verticalAlignment = when (style?.optString("align")) { "center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top },
                ) { index, cell ->
                    children.optJSONObject(index)?.let { PluginViewNode(it, context, cell) }
                }
            } else {
                val align = when (style?.optString("align")) {
                    "center" -> Alignment.CenterHorizontally
                    "end" -> Alignment.End
                    else -> Alignment.Start
                }
                val divided = style?.optBoolean("dividers") == true
                Column(inner.fillMaxWidth(), horizontalAlignment = align) {
                    var previous: String? = null
                    for (i in 0 until children.length()) {
                        val child = children.optJSONObject(i) ?: continue
                        val type = child.optString("type")
                        if (pluginViewEmptyText(child)) continue
                        if (previous != null) {
                            if (divided) {
                                Spacer(Modifier.height(gap / 2))
                                PluginLayoutDivider()
                                Spacer(Modifier.height(gap / 2))
                            } else {
                                val adjacentActions = previous == "actions" && type == "actions" && style?.has("gap") != true
                                Spacer(Modifier.height(if (adjacentActions) MapleDimens.PageTopSpacing else gap))
                            }
                        }
                        key(child.optString(PluginViewPath)) { PluginViewNode(child, context, Modifier.fillMaxWidth(), alignment = align) }
                        previous = type
                    }
                }
            }
        }
    }
}

/** The final partial row keeps empty cells, so subsequent rows retain column alignment. */
@Composable
internal fun PluginAdaptiveGrid(
    count: Int,
    requested: Int,
    modifier: Modifier = Modifier,
    weights: List<Int> = emptyList(),
    gap: Dp = MapleDimens.GroupSpacing,
    dividers: Boolean = false,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    minimumWidth: Dp? = null,
    content: @Composable (Int, Modifier) -> Unit,
) {
    val scale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = maxWidth
        val columns = pluginViewColumnCount(width.value, scale, gap.value, weights, requested, minimumWidth?.value ?: 136f)
        val dividerColor = if (dividers) pluginViewColor("accent") else MiuixTheme.colorScheme.dividerLine
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            var start = 0
            while (start < count) {
                val rowStart = start
                val heights = remember(rowStart, columns, count, scale, width) { mutableStateMapOf<Int, Int>() }
                val tallest = with(LocalDensity.current) { (heights.values.maxOrNull() ?: 0).toDp() }
                if (rowStart > 0 && dividers) PluginLayoutDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().drawWithContent {
                        drawContent()
                        if (dividers && columns > 1) {
                            val rowWeights = List(columns) { weights.getOrElse(it) { 1 }.coerceIn(1, 12) }
                            val available = size.width - gap.toPx() * (columns - 1)
                            var x = 0f
                            for (column in 0 until columns - 1) {
                                x += available * rowWeights[column] / rowWeights.sum() + gap.toPx() / 2f
                                drawLine(dividerColor, Offset(x, 0f), Offset(x, size.height), MapleDimens.PageTopSpacing.toPx() / 8f)
                                x += gap.toPx() / 2f
                            }
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalAlignment = verticalAlignment,
                ) {
                    for (column in 0 until columns) {
                        val cell = Modifier.weight(weights.getOrElse(column) { 1 }.coerceIn(1, 12).toFloat())
                        if (rowStart + column >= count) {
                            Spacer(cell)
                        } else if (columns == 1) {
                            content(rowStart + column, cell)
                        } else {
                            // Measure natural content inside the shared minimum. Nested BoxWithConstraints
                            // cannot use intrinsic measurements, and a previous tall row must be able to shrink.
                            val alignCard = Modifier.heightIn(min = tallest).wrapContentHeight(Alignment.Top)
                                .onSizeChanged { heights[column] = it.height }
                            CompositionLocalProvider(LocalPluginCellHeight provides alignCard) {
                                content(rowStart + column, cell)
                            }
                        }
                    }
                }
                start += columns
            }
        }
    }
}

@Composable
private fun PluginLayoutFolds(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val sections = if (node.optString("type") == "collapsible") JSONArray().put(JSONObject()
        .put("label", node.opt("label") ?: stringResource(R.string.maple_plugin_view_details))
        .put("children", node.opt("children") ?: JSONArray())) else pluginViewArray(node.opt("items")) ?: JSONArray()
    Column(modifier) {
        for (i in 0 until sections.length()) {
            val section = sections.optJSONObject(i) ?: continue
            key(i) {
                var open by rememberSaveable(context.entry.name, context.entry.generation, node.optString(PluginViewPath)) {
                    mutableStateOf(node.optBoolean("expanded") && i == 0)
                }
                if (i > 0) PluginViewDivider()
                BasicComponent(
                    title = context.text(section.opt("label")),
                    onClick = rememberHapticClick { open = !open },
                    endActions = { Icon(pluginViewIcon(if (open) "collapse" else "expand"), null) },
                )
                MapleExpand(visible = open) {
                    PluginViewChildren(section, context, Modifier.padding(MapleDimens.GroupSpacing))
                }
            }
        }
    }
}

@Composable
private fun PluginLayoutPages(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val sections = pluginViewArray(node.opt("items")) ?: JSONArray()
    if (sections.length() == 0) {
        PluginViewEmpty(modifier)
        return
    }
    var selected by rememberSaveable(context.entry.name, context.entry.generation, node.optString(PluginViewPath)) { mutableIntStateOf(0) }
    val current = selected.coerceIn(0, sections.length() - 1)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        if (node.optString("type") == "tabs") {
            val stretch = sections.length() <= 3
            val tabs = if (stretch) Modifier.fillMaxWidth() else Modifier.horizontalScroll(rememberScrollState())
            Row(tabs, horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                for (i in 0 until sections.length()) {
                    PluginViewButton(
                        label = context.text(sections.optJSONObject(i)?.opt("label")),
                        onClick = { selected = i },
                        selected = current == i,
                        modifier = if (stretch) Modifier.weight(1f) else Modifier,
                        fillWidth = false,
                    )
                }
            }
        } else {
            Text(context.text(sections.optJSONObject(current)?.opt("label")), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
        }
        MapleCrossfade(state = current) { page ->
            sections.optJSONObject(page)?.let { PluginViewChildren(it, context) }
        }
        if (node.optString("type") == "carousel") {
            PluginAdaptiveGrid(2, 2, gap = MapleDimens.PageTopSpacing) { index, cell ->
                PluginViewButton(
                    label = stringResource(if (index == 0) R.string.maple_plugin_view_previous else R.string.maple_plugin_view_next),
                    onClick = { selected = (current + if (index == 0) -1 else 1).coerceIn(0, sections.length() - 1) },
                    enabled = if (index == 0) current > 0 else current < sections.length() - 1,
                    modifier = cell,
                )
            }
            Text(stringResource(R.string.maple_plugin_view_page, current + 1, sections.length()), style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

@Composable
private fun PluginLayoutTimeline(node: JSONObject, context: PluginRenderContext, modifier: Modifier) {
    val sections = pluginViewArray(node.opt("items")) ?: JSONArray()
    if (sections.length() == 0) {
        PluginViewEmpty(modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(MapleDimens.CardContentPadding)) {
        for (i in 0 until sections.length()) {
            val section = sections.optJSONObject(i) ?: continue
            Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing), verticalAlignment = Alignment.Top) {
                Text((i + 1).toString(), color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.squircleSurface(MiuixTheme.colorScheme.surfaceContainerHigh, MapleDimens.ButtonCorner)
                        .padding(MapleDimens.PageTopSpacing))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                    Text(context.text(section.opt("label")), style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Medium)
                    PluginViewChildren(section, context)
                }
            }
        }
    }
}

internal fun pluginViewSpacing(value: String): Dp = when (value) {
    "S" -> MapleDimens.PageTopSpacing
    "L" -> MapleDimens.CardContentPadding
    else -> MapleDimens.GroupSpacing
}

@Composable
private fun PluginLayoutDivider() {
    HorizontalDivider(modifier = Modifier.fillMaxWidth(), thickness = MapleDimens.PageTopSpacing / 8,
        color = pluginViewReadableColor(pluginViewColor("accent"), LocalPluginViewBackground.current))
}

@Composable
internal fun PluginViewDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(modifier = modifier.fillMaxWidth(), thickness = MapleDimens.PageTopSpacing / 8, color = MiuixTheme.colorScheme.dividerLine)
}
