package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.data.theme.pluginContentArgb
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import java.text.NumberFormat
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalPluginViewVersion = staticCompositionLocalOf { 1 }

/** Shared draft and dispatch boundary. Only the view entry resolves template expressions. */
internal class PluginRenderContext internal constructor(
    val entry: PluginEntry,
    val data: JSONObject,
    val editable: Boolean,
    val busy: Boolean,
    val allowAssets: Boolean,
    private val drafts: MutableState<String>,
    private val onAction: (String, Any?) -> Unit,
    private val onChange: ((String, Any?) -> Unit)?,
    private val yes: String,
    private val no: String,
) {
    // Nodes have already passed formula -> binding resolution. Resolving again would interpret
    // a value returned from plugin data as an expression, which the SDK deliberately forbids.
    fun resolve(value: Any?): Any? = pluginNonNull(value)

    fun text(value: Any?, fallback: String = ""): String = when (val current = pluginNonNull(value)) {
        is String -> current
        is Boolean -> if (current) yes else no
        is Number -> if (!current.toDouble().isFinite()) fallback else if (kotlin.math.abs(current.toDouble()) >= 10_000) {
            NumberFormat.getNumberInstance().apply { maximumFractionDigits = 6 }.format(current)
        } else current.toString()
        else -> fallback
    }

    fun value(node: JSONObject): Any? {
        val bind = node.opt("bind") as? String
        if (bind != null && pluginWritablePath(bind)) {
            val local = JSONObject(drafts.value)
            if (local.has(bind)) return pluginNonNull(local.opt(bind))
            return pluginBindingRead(data, bind)
        }
        return pluginNonNull(node.opt("value"))
    }

    fun setValue(bind: String, value: Any?) {
        if (!editable || !pluginWritablePath(bind)) return
        val local = JSONObject(drafts.value).put(bind, value ?: JSONObject.NULL)
        if (pluginJsonWithin(local, 32_768)) drafts.value = local.toString()
    }

    fun action(action: Any?, value: Any? = null) {
        if (!editable) return
        // The batch toolbar sits outside its form. Capture the visible draft now,
        // even when the field's debounced onChange hasn't reached the host yet.
        val snapshot = if (entry.name == "dshgo-batch-requirements" && entry.supportsModelText &&
            value == null && (action == "organize" || action == "split")) {
            JSONObject().put("values", JSONObject().put("data.input", data.optString("input")))
        } else value
        pluginViewAction(action, snapshot)?.let { (id, args) -> onAction(id, args) }
    }

    fun change(action: Any?, value: Any? = null) {
        if (!editable) return
        pluginViewAction(action, value)?.let { (id, args) -> onChange?.invoke(id, args) }
    }

}

@Composable
internal fun PluginView(
    entry: PluginEntry,
    view: JSONObject,
    data: JSONObject,
    modifier: Modifier = Modifier,
    profile: PluginViewProfile = PluginViewProfile.Panel,
    editable: Boolean = profile != PluginViewProfile.ToolCard,
    busy: Boolean = false,
    shownTitle: String = "",
    showTitle: Boolean = profile != PluginViewProfile.Dock,
    onChange: ((String, Any?) -> Unit)? = null,
    onAction: (String, Any?) -> Unit = { _, _ -> },
) {
    val templateKey = if (pluginJsonWithin(view, profile.bytes)) view.toString() else ""
    val session = LocalPluginSession.current
    val drafts = rememberSaveable(entry.name, entry.generation, session, templateKey) { mutableStateOf("{}") }
    val local by drafts
    val effective = remember(data, local) {
        JSONObject().also { result ->
            data.keys().forEach { result.put(it, data.opt(it)) }
            val values = JSONObject(local)
            values.keys().forEach { bind -> pluginBindingWrite(result, bind, pluginNonNull(values.opt(bind))) }
        }
    }
    val document = remember(templateKey, effective, profile) { pluginViewDocument(view, effective, profile) }
    // An acknowledged value stops being a draft; later authoritative changes can then reach it.
    LaunchedEffect(data, local) {
        val pending = JSONObject(local)
        val acknowledged = pending.keys().asSequence().filter { bind ->
            pluginViewEqual(pluginBindingRead(data, bind), pluginNonNull(pending.opt(bind)))
        }.toList()
        if (acknowledged.isNotEmpty() && drafts.value == local) {
            acknowledged.forEach(pending::remove)
            drafts.value = pending.toString()
        }
    }
    val context = PluginRenderContext(
        entry = entry, data = effective, editable = editable && profile != PluginViewProfile.ToolCard,
        busy = busy, allowAssets = profile != PluginViewProfile.ToolCard, drafts = drafts,
        onAction = onAction, onChange = onChange,
        yes = stringResource(R.string.maple_plugin_view_yes), no = stringResource(R.string.maple_plugin_view_no),
    )
    CompositionLocalProvider(
        LocalPluginViewVersion provides document.version,
        LocalPluginViewAccent provides if (document.version == 2) {
            document.root?.optString("accent")?.takeIf { it == "app" || pluginContentArgb(it) != null } ?: "blue"
        } else "app",
        LocalPluginViewBackground provides MiuixTheme.colorScheme.surface,
    ) {
        val frame = if (profile == PluginViewProfile.ToolCard) modifier
            .squircleSurface(color = MiuixTheme.colorScheme.surface, cornerRadius = MapleDimens.ButtonCorner)
            .padding(MapleDimens.CardContentPadding) else modifier
        Column(
            modifier = frame.fillMaxWidth().mapleAnimateContentSize(),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
        ) {
            val title = context.text(document.root?.opt("title")).trim()
            if (showTitle && title.isNotEmpty() && title != shownTitle.trim()) {
                Text(
                    text = title.take(200),
                    style = MiuixTheme.textStyles.subtitle,
                    fontWeight = FontWeight.Medium,
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
            if (document.root == null) {
                MapleInlineError(stringResource(pluginViewIssueResource(document.issue)))
            } else {
                PluginViewNode(document.root, context)
            }
        }
    }
}

private fun pluginViewEqual(first: Any?, second: Any?): Boolean = when {
    first is Number && second is Number -> first.toDouble() == second.toDouble()
    first is JSONObject && second is JSONObject -> first.toString() == second.toString()
    first is JSONArray && second is JSONArray -> first.toString() == second.toString()
    else -> first == second
}

internal fun pluginViewEmptyText(node: JSONObject): Boolean {
    if (node.optString("type") !in setOf("text", "callout") || node.opt("text") != "") return false
    val spans = node.optJSONArray("spans") ?: return true
    return (0 until spans.length()).all { spans.optJSONObject(it)?.optString("text").isNullOrEmpty() }
}

@Composable
internal fun PluginViewNode(
    node: JSONObject,
    context: PluginRenderContext,
    modifier: Modifier = Modifier,
    alignment: Alignment.Horizontal = Alignment.Start,
) {
    // An empty live text binding is not a spacer. Keep the original node paths for later patches.
    if (pluginViewEmptyText(node)) return
    Column(modifier = modifier.mapleAnimateContentSize(), horizontalAlignment = alignment) {
        when (node.optString("type")) {
            "stack", "row", "grid", "tabs", "collapsible", "accordion", "carousel", "timeline", "divider", "spacer" ->
                PluginLayout(node, context, Modifier.fillMaxWidth())
            "text", "callout" -> PluginViewText(node, context, Modifier.fillMaxWidth())
            "form" -> PluginForm(node, context, Modifier.fillMaxWidth()) { PluginViewChildren(node, context) }
            "textField", "number", "stepper", "toggle", "slider", "select", "segmented", "chips", "date", "time", "rating" ->
                PluginControl(node, context, Modifier.fillMaxWidth())
            "avatar", "badge", "tag" -> PluginFigure(node, context)
            "metric", "chart", "compare", "progress", "image", "gallery", "codeBlock", "emptyState" ->
                PluginFigure(node, context, Modifier.fillMaxWidth())
            "list" -> PluginViewList(node, context)
            "keyValue" -> PluginViewKeyValue(node, context)
            "table" -> PluginViewTable(node, context)
            "actions" -> PluginViewActions(node, context)
            "options" -> PluginViewOptions(node, context)
            "confirm" -> PluginViewConfirm(node, context)
            "steps" -> PluginViewSteps(node, context)
            else -> Text(
                text = stringResource(pluginViewIssueResource(node.optString(PluginViewIssue))),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(vertical = MapleDimens.PageTopSpacing),
            )
        }
        val hidden = node.optInt(PluginViewHidden)
        if (hidden > 0) {
            Text(
                text = stringResource(R.string.maple_plugin_view_truncated, hidden),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = MapleDimens.PageTopSpacing),
            )
        }
        if (node.optBoolean(PluginViewTextClipped)) {
            Text(
                text = stringResource(R.string.maple_plugin_view_text_truncated),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = MapleDimens.PageTopSpacing),
            )
        }
    }
}

@Composable
internal fun PluginViewChildren(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    val children = pluginViewArray(node.opt("children")) ?: JSONArray()
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        for (i in 0 until children.length()) {
            val child = children.optJSONObject(i) ?: continue
            key(child.optString(PluginViewPath, i.toString())) { PluginViewNode(child, context, Modifier.fillMaxWidth()) }
        }
    }
}

internal fun pluginViewIssueResource(issue: String?): Int = when (issue) {
    "size" -> R.string.maple_plugin_view_size_limit
    "limit" -> R.string.maple_plugin_view_node_limit
    "fields" -> R.string.maple_plugin_view_field_limit
    "binding" -> R.string.maple_plugin_view_binding_error
    "version" -> R.string.maple_plugin_view_version_error
    "form" -> R.string.maple_plugin_view_nested_form
    else -> R.string.maple_plugin_view_invalid
}
