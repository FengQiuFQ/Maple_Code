package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginPickerPromptDialog(request: PluginPickerPromptRequest?) {
    var retained by remember { mutableStateOf<PluginPickerPromptRequest?>(null) }
    if (request != null) retained = request
    val active = request ?: retained ?: return
    val prompt = active.prompt
    val input = remember(prompt.token) {
        mutableStateMapOf<String, Any?>().apply {
            prompt.fields.forEach { field -> put(field.name, field.initial ?: if (field.type == "toggle") false else "") }
        }
    }
    val textFields = remember(prompt.token) {
        prompt.fields.filter { it.type == "text" || it.type == "number" }
            .associate { it.name to TextFieldState(it.initial?.toString().orEmpty()) }
    }
    var error by remember(prompt.token) { mutableStateOf<PluginPickerInputError?>(null) }
    LaunchedEffect(prompt.token, textFields.values.map { it.text.toString() }) { error = null }
    val canEdit = request != null && active.reply.isActive
    val dismiss = { if (canEdit) active.reply.complete(JSONObject().put("submitted", false)); Unit }
    GlassDialog(
        show = request != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = prompt.title,
        summary = prompt.description.takeIf(String::isNotEmpty),
        onDismissRequest = dismiss,
        onDismissFinished = { if (request == null) retained = null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
            ) {
                prompt.fields.forEach { field ->
                    key(prompt.token, field.name) {
                        val title = if (field.required) stringResource(R.string.maple_plugin_picker_required_label, field.label) else field.label
                        when (field.type) {
                            "text", "number" -> {
                                GlassTextField(
                                    state = textFields.getValue(field.name),
                                    label = title,
                                    enabled = canEdit,
                                    lineLimits = if (field.type == "number") TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                                    keyboardOptions = KeyboardOptions(keyboardType = if (field.type == "number") KeyboardType.Decimal else KeyboardType.Text),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (field.placeholder.isNotEmpty()) Text(
                                    text = field.placeholder,
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    style = MiuixTheme.textStyles.body2,
                                    modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding),
                                )
                            }
                            "toggle" -> SwitchPreference(
                                title = title,
                                checked = input[field.name] == true,
                                enabled = canEdit,
                                onCheckedChange = { value -> input[field.name] = value; error = null },
                            )
                            "select" -> {
                                val values = listOf("") + field.choices.map { it.value }
                                GlassDropdownPreference(
                                    title = title,
                                    items = listOf(stringResource(R.string.maple_plugin_picker_select)) + field.choices.map { it.label },
                                    selectedIndex = values.indexOf(input[field.name]).coerceAtLeast(0),
                                    backdrop = currentGlassOverlayBackdrop(),
                                    enabled = canEdit,
                                    onSelectedIndexChange = { index -> values.getOrNull(index)?.let { input[field.name] = it; error = null } },
                                )
                            }
                        }
                    }
                }
            }
            MapleInlineError(message = error?.let { problem ->
                stringResource(
                    when (problem.reason) {
                        PluginPickerInputReason.Required -> R.string.maple_plugin_picker_field_required
                        PluginPickerInputReason.Length -> R.string.maple_plugin_picker_field_length
                        PluginPickerInputReason.Number -> R.string.maple_plugin_picker_field_number
                        PluginPickerInputReason.Bounds -> R.string.maple_plugin_picker_field_bounds
                        PluginPickerInputReason.Option -> R.string.maple_plugin_picker_field_option
                    },
                    problem.label,
                )
            })
            DialogActions(
                confirmText = prompt.submitLabel.ifEmpty { stringResource(R.string.maple_plugin_picker_submit) },
                confirmEnabled = canEdit,
                cancelEnabled = canEdit,
                onCancel = dismiss,
                onConfirm = {
                    if (canEdit) {
                        try {
                            val submitted = input.toMutableMap().apply {
                                textFields.forEach { (name, state) -> put(name, state.text.toString()) }
                            }
                            val values = pluginPickerPromptValues(prompt.fields, submitted)
                            active.reply.complete(JSONObject().put("submitted", true).put("values", values))
                        } catch (problem: PluginPickerInputError) { error = problem }
                    }
                },
            )
        }
    }
}

@Composable
internal fun PluginPickerProgressDialog(progress: PluginPickerProgress?) {
    var retained by remember { mutableStateOf<PluginPickerProgress?>(null) }
    if (progress != null) retained = progress
    val active = progress ?: retained ?: return
    val cancel = { active.job.cancel(); Unit }
    GlassDialog(
        show = progress != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_plugin_picker_sending_title),
        onDismissRequest = cancel,
        onDismissFinished = { if (progress == null) retained = null },
    ) {
        Column {
            MapleLoadingState(text = if (active.total == null) {
                stringResource(R.string.maple_plugin_picker_sending_unknown, active.name, active.bytes)
            } else stringResource(R.string.maple_plugin_picker_sending, active.name, active.bytes, active.total))
            MapleSecondaryButton(
                text = stringResource(R.string.action_cancel),
                enabled = progress != null && active.job.isActive,
                onClick = cancel,
            )
        }
    }
}
