package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RangeSliderPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class PluginControlEdit(val sequence: Long, val formRevision: Int, val value: Any?)

private val controlMargin = PaddingValues(vertical = MapleDimens.PageTopSpacing)

@Composable
internal fun PluginControl(node: JSONObject, context: PluginRenderContext, modifier: Modifier = Modifier) {
    val resolved = context.resolve(node) as? JSONObject ?: node
    val parsed = parsePluginControl(resolved)
    if (parsed == null) {
        MapleInlineError(stringResource(R.string.maple_plugin_controls_invalid_definition), modifier)
        return
    }
    val spec = if (parsed.required) {
        parsed.copy(label = stringResource(R.string.maple_plugin_picker_required_label, parsed.label))
    } else parsed
    val resources = LocalResources.current
    val form = LocalPluginForm.current
    val enabled = context.editable && !spec.readOnly
    val value = spec.effective(context.value(node))
    val path = node.optString(PluginViewPath)
    var edit by remember(path, spec.bind, spec.type) { mutableStateOf<PluginControlEdit?>(null) }
    var localError by remember(path, spec.bind, spec.type) { mutableStateOf<String?>(null) }
    val latestContext by rememberUpdatedState(context)
    val latestSpec by rememberUpdatedState(spec)
    val change: (Any?) -> Unit = { updated ->
        val bind = spec.bind
        if (enabled && bind != null) {
            context.setValue(bind, updated)
            localError = null
            form?.edited(bind, if (form.attempted) spec.validate(updated)?.let { pluginControlErrorText(resources, spec, it) } else null)
            edit = PluginControlEdit((edit?.sequence ?: 0L) + 1L, form?.revision ?: 0, updated)
        }
    }
    val rawAction = node.opt("onChange").takeUnless { it === JSONObject.NULL }
    LaunchedEffect(enabled) { if (!enabled) edit = null }
    LaunchedEffect(edit, enabled, form?.revision, rawAction?.toString()) {
        val pending = edit ?: return@LaunchedEffect
        if (!enabled || rawAction == null || pending.formRevision != (form?.revision ?: 0)) return@LaunchedEffect
        delay(250)
        if (pending.sequence != edit?.sequence || pending.formRevision != (form?.revision ?: 0)) return@LaunchedEffect
        val currentSpec = latestSpec
        val error = currentSpec.validate(pending.value)
        if (error != null) {
            localError = pluginControlErrorText(resources, currentSpec, error)
            return@LaunchedEffect
        }
        val payload = JSONObject().put("bind", currentSpec.bind).put("value", currentSpec.submitted(pending.value) ?: JSONObject.NULL)
        val action = latestContext.resolve(rawAction)
        if (!pluginControlPayloadFits(action, payload)) {
            localError = resources.getString(R.string.maple_plugin_controls_payload_too_large)
            return@LaunchedEffect
        }
        if (pluginViewAction(action, payload) == null) {
            localError = resources.getString(R.string.maple_plugin_controls_invalid_definition)
            return@LaunchedEffect
        }
        latestContext.change(rawAction, payload)
    }

    Column(modifier = modifier.fillMaxWidth().mapleAnimateContentSize(), verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        when (spec.type) {
            "textField", "number" -> {
                val placeholder = context.text(node.opt("placeholder"))
                if (placeholder.isNotBlank() && placeholder != spec.label) PluginControlLabel(spec.label)
                val text = pluginControlDisplay(value)
                val state = rememberDraftTextFieldState(text, change)
                val limit = spec.maxLength
                val transformation = remember(limit) {
                    InputTransformation {
                        val content = asCharSequence().toString()
                        if (pluginControlLength(content) > limit) delete(content.offsetByCodePoints(0, limit), length)
                    }
                }
                TextField(
                    state = state,
                    label = placeholder.ifBlank { spec.label },
                    modifier = Modifier.fillMaxWidth(),
                    inputTransformation = transformation,
                    lineLimits = if (spec.lines == 1) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = spec.lines),
                    keyboardOptions = KeyboardOptions(keyboardType = if (spec.type == "number") KeyboardType.Decimal else KeyboardType.Text),
                    enabled = enabled,
                )
                if (spec.type == "textField") Text(
                    text = stringResource(R.string.maple_plugin_controls_counter, pluginControlLength(text), spec.maxLength),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            "stepper" -> PluginStepper(spec, value, enabled, change)
            "toggle" -> SwitchPreference(title = spec.label, checked = value == true, onCheckedChange = change,
                enabled = enabled, insideMargin = controlMargin)
            "slider" -> PluginSlider(spec, value, enabled, change)
            "select" -> PluginSelect(spec, value, enabled, context.text(node.opt("placeholder")), change)
            "segmented", "chips" -> PluginChoices(spec, value, enabled, change)
            "date", "time" -> PluginTemporal(spec, value, enabled, change)
            "rating" -> PluginRating(spec, value, enabled, change)
        }
        MapleInlineError(form?.errors?.get(spec.bind) ?: localError)
    }
}

@Composable
private fun PluginControlLabel(label: String) {
    Text(label, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
}

@Composable
private fun PluginStepper(spec: PluginControlSpec, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val number = pluginControlNumber(value) ?: 0.0.coerceIn(spec.min, spec.max)
    val decrease = pluginControlStep(spec, number, false)
    val increase = pluginControlStep(spec, number, true)
    val decreaseLabel = stringResource(R.string.maple_plugin_controls_decrease_field, spec.label)
    val increaseLabel = stringResource(R.string.maple_plugin_controls_increase_field, spec.label)
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        PluginControlLabel(spec.label)
        Text(pluginControlDisplay(value), style = MiuixTheme.textStyles.title2, color = MiuixTheme.colorScheme.onSurface)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            PluginChoiceButton(stringResource(R.string.maple_plugin_controls_decrease), selected = false, enabled = enabled && decrease != null,
                modifier = Modifier.weight(1f).semantics { contentDescription = decreaseLabel }, onClick = { decrease?.let(onChange) })
            PluginChoiceButton(stringResource(R.string.maple_plugin_controls_increase), selected = false, enabled = enabled && increase != null,
                modifier = Modifier.weight(1f).semantics { contentDescription = increaseLabel }, onClick = { increase?.let(onChange) })
        }
    }
}

@Composable
private fun PluginSlider(spec: PluginControlSpec, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val divisions = ((spec.max - spec.min) / spec.step).roundToInt()
    val array = value as? JSONArray
    val start = pluginControlNumber(if (spec.range) array?.opt(0) else value) ?: spec.min
    val end = pluginControlNumber(array?.opt(1)) ?: spec.max
    fun position(current: Double) = ((current - spec.min) / spec.step).toFloat().coerceIn(0f, divisions.toFloat())
    fun number(index: Float): Double {
        val snapped = index.roundToInt().coerceIn(0, divisions)
        return when (snapped) { 0 -> spec.min; divisions -> spec.max; else -> (spec.min + snapped * spec.step).coerceIn(spec.min, spec.max) }
    }
    if (spec.range) {
        RangeSliderPreference(
            title = spec.label,
            insideMargin = controlMargin,
            value = position(start)..position(end.coerceAtLeast(start)),
            onValueChange = { updated -> onChange(JSONArray().put(number(updated.start)).put(number(updated.endInclusive))) },
            valueRange = 0f..divisions.toFloat(),
            steps = (divisions - 1).coerceAtLeast(0),
            valueText = stringResource(R.string.maple_plugin_controls_range_value, pluginControlDisplay(start), pluginControlDisplay(end)),
            enabled = enabled,
            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
        )
    } else {
        SliderPreference(
            title = spec.label,
            insideMargin = controlMargin,
            value = position(start),
            onValueChange = { onChange(number(it)) },
            valueRange = 0f..divisions.toFloat(),
            steps = (divisions - 1).coerceAtLeast(0),
            valueText = pluginControlDisplay(start),
            enabled = enabled,
            hapticEffect = SliderDefaults.SliderHapticEffect.Step,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginChoices(spec: PluginControlSpec, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val selected = if (spec.multi && value is JSONArray) (0 until value.length()).mapNotNull { value.opt(it) as? String }.toSet() else setOf(value)
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        PluginControlLabel(spec.label)
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = 3, horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            spec.options.forEach { option ->
                val checked = option.value in selected
                PluginChoiceButton(option.label, checked, enabled, modifier = Modifier.weight(1f).semantics {
                    if (spec.multi) toggleableState = ToggleableState(checked)
                }) {
                    if (spec.multi) {
                        val next = if (checked) selected - option.value else selected + option.value
                        onChange(JSONArray(spec.options.filter { it.value in next }.map { it.value }))
                    } else onChange(option.value)
                }
            }
        }
    }
}

@Composable
private fun PluginChoiceButton(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    PluginViewButton(label, onClick, modifier.defaultMinSize(minWidth = MapleDimens.ButtonHeight),
        selected = selected, enabled = enabled, fillWidth = false)
}

@Composable
private fun PluginSelect(spec: PluginControlSpec, value: Any?, enabled: Boolean, placeholder: String, onChange: (Any?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(value as? String) }
    val label = spec.options.firstOrNull { it.value == value }?.label
    ArrowPreference(
        insideMargin = controlMargin,
        title = spec.label, summary = label ?: placeholder.ifBlank { stringResource(R.string.maple_plugin_controls_select_prompt) }, enabled = enabled,
        onClick = rememberHapticClick { pending = value as? String; open = true },
    )
    LaunchedEffect(enabled) { if (!enabled) open = false }
    GlassDialog(
        show = open, backdrop = currentGlassOverlayBackdrop(), title = stringResource(R.string.maple_plugin_controls_select_title),
        onDismissRequest = { open = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = MapleDimens.CommandMenuHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            ) {
                spec.options.forEach { option ->
                    PluginChoiceButton(option.label, pending == option.value, true, Modifier.fillMaxWidth()) { pending = option.value }
                }
            }
            DialogActions(confirmText = stringResource(R.string.action_confirm), onCancel = { open = false },
                confirmEnabled = pending != null, onConfirm = { pending?.let(onChange); open = false })
        }
    }
}

@Composable
private fun PluginRating(spec: PluginControlSpec, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        PluginControlLabel(spec.label)
        Text(stringResource(R.string.maple_plugin_controls_rating_value, pluginControlNumber(value)?.toInt() ?: 0, spec.max.toInt()),
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val gap = MapleDimens.IconEndPadding
            val columns = ((maxWidth + gap) / (MapleDimens.ButtonHeight + gap)).toInt().coerceIn(1, 5)
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                for (row in (1..spec.max.toInt()).chunked(columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        for (index in row) PluginChoiceButton(index.toString(), pluginControlNumber(value) == index.toDouble(),
                            enabled, Modifier.weight(1f)) { onChange(index) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PluginTemporal(spec: PluginControlSpec, value: Any?, enabled: Boolean, onChange: (Any?) -> Unit) {
    val isDate = spec.type == "date"
    val earliest = spec.minDate ?: LocalDate.of(1900, 1, 1)
    val latest = spec.maxDate ?: LocalDate.of(2100, 12, 31)
    var open by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(LocalDate.now().coerceIn(earliest, latest)) }
    var time by remember { mutableStateOf(LocalTime.NOON) }
    ArrowPreference(
        insideMargin = controlMargin,
        title = spec.label,
        summary = pluginControlDisplay(value).ifBlank { stringResource(R.string.maple_plugin_controls_select_prompt) },
        enabled = enabled,
        onClick = rememberHapticClick {
            date = (pluginControlDate(value) ?: LocalDate.now()).coerceIn(earliest, latest)
            time = pluginControlTime(value) ?: LocalTime.NOON
            open = true
        },
    )
    LaunchedEffect(enabled) { if (!enabled) open = false }
    GlassDialog(
        show = open, backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(if (isDate) R.string.maple_plugin_controls_date_title else R.string.maple_plugin_controls_time_title),
        onDismissRequest = { open = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.CenterVertically) {
                if (isDate) {
                    PluginNumberPicker(stringResource(R.string.maple_plugin_controls_year), date.year, earliest.year..latest.year, Modifier.weight(1f)) { date = date.withYear(it) }
                    PluginNumberPicker(stringResource(R.string.maple_plugin_controls_month), date.monthValue, 1..12, Modifier.weight(1f)) { date = date.withMonth(it) }
                    PluginNumberPicker(stringResource(R.string.maple_plugin_controls_day), date.dayOfMonth, 1..date.lengthOfMonth(), Modifier.weight(1f)) { date = date.withDayOfMonth(it) }
                } else {
                    PluginNumberPicker(stringResource(R.string.maple_plugin_controls_hour), time.hour, 0..23, Modifier.weight(1f)) { time = time.withHour(it) }
                    PluginNumberPicker(stringResource(R.string.maple_plugin_controls_minute), time.minute, 0..59, Modifier.weight(1f)) { time = time.withMinute(it) }
                }
            }
            DialogActions(confirmText = stringResource(R.string.action_confirm), onCancel = { open = false },
                confirmEnabled = !isDate || date in earliest..latest, onConfirm = {
                    onChange(if (isDate) date.toString() else "%02d:%02d".format(java.util.Locale.ROOT, time.hour, time.minute))
                    open = false
                })
        }
    }
}

@Composable
private fun PluginNumberPicker(label: String, value: Int, range: IntRange, modifier: Modifier, onChange: (Int) -> Unit) {
    Column(modifier = modifier.widthIn(min = MapleDimens.ButtonHeight), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        NumberPicker(value = value, onValueChange = onChange, range = range, label = { it.toString() })
    }
}
