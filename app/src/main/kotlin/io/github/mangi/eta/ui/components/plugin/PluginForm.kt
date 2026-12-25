package io.github.mangi.eta.ui.components.plugin

import android.content.res.Resources
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PluginFormState {
    val errors = mutableStateMapOf<String, String>()
    var attempted by mutableStateOf(false)
    var revision by mutableIntStateOf(0)
    var summary by mutableStateOf<String?>(null)

    fun edited(bind: String, message: String?) {
        if (message == null) errors.remove(bind) else errors[bind] = message
        summary = null
    }
}

internal val LocalPluginForm = staticCompositionLocalOf<PluginFormState?> { null }

internal fun pluginControlErrorText(resources: Resources, spec: PluginControlSpec, error: PluginControlError): String = when (error) {
    PluginControlError.Required -> resources.getString(R.string.maple_plugin_controls_required)
    PluginControlError.Invalid -> resources.getString(R.string.maple_plugin_controls_invalid_value)
    PluginControlError.Number -> resources.getString(R.string.maple_plugin_controls_number_error)
    PluginControlError.Bounds -> resources.getString(R.string.maple_plugin_controls_bounds, pluginControlDisplay(spec.min), pluginControlDisplay(spec.max))
    PluginControlError.Length -> resources.getString(R.string.maple_plugin_controls_length, spec.minLength, spec.maxLength)
    PluginControlError.Pattern -> resources.getString(R.string.maple_plugin_controls_pattern)
    PluginControlError.Date -> resources.getString(R.string.maple_plugin_controls_date_error)
    PluginControlError.Time -> resources.getString(R.string.maple_plugin_controls_time_error)
}

@Composable
internal fun PluginForm(
    node: JSONObject,
    context: PluginRenderContext,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (LocalPluginForm.current != null || pluginFormHasNestedForm(node)) {
        MapleInlineError(stringResource(R.string.maple_plugin_controls_nested_form), modifier)
        return
    }
    val state = remember(node.optString(PluginViewPath)) { PluginFormState() }
    val resources = LocalResources.current
    val rawAction = node.opt("submit")
    val action = context.resolve(rawAction)
    val validAction = pluginViewAction(action, JSONObject().put("values", JSONObject())) != null
    val fields = pluginCollectControlNodes(node)
    Column(modifier = modifier.fillMaxWidth().mapleAnimateContentSize(), verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        context.text(node.opt("label")).takeIf(String::isNotBlank)?.let { label ->
            Text(label, style = MiuixTheme.textStyles.subtitle, color = MiuixTheme.colorScheme.onSurface)
        }
        CompositionLocalProvider(LocalPluginForm provides state) { content() }
        if (context.editable) {
            MaplePrimaryButton(
                text = context.text(node.opt("submitLabel")).ifBlank { stringResource(R.string.maple_plugin_controls_submit) },
                enabled = !context.busy && validAction,
                loading = context.busy,
                onClick = {
                    state.attempted = true
                    state.errors.clear()
                    val values = JSONObject()
                    var invalidDefinition = fields.size > 32 || pluginFormHasInvalidFields(node)
                    for (field in fields) {
                        val resolved = context.resolve(field) as? JSONObject ?: field
                        val spec = parsePluginControl(resolved)
                        if (spec == null) {
                            invalidDefinition = true
                            continue
                        }
                        val bind = spec.bind
                        if (spec.readOnly || bind == null) continue
                        val current = spec.effective(context.value(field))
                        val error = spec.validate(current)
                        if (error != null) state.errors[bind] = pluginControlErrorText(resources, spec, error)
                        else values.put(bind, spec.submitted(current) ?: JSONObject.NULL)
                    }
                    val payload = JSONObject().put("values", values)
                    state.summary = when {
                        invalidDefinition -> resources.getString(R.string.maple_plugin_controls_invalid_definition)
                        state.errors.isNotEmpty() -> resources.getString(R.string.maple_plugin_controls_form_invalid)
                        !pluginControlPayloadFits(action, payload) -> resources.getString(R.string.maple_plugin_controls_payload_too_large)
                        else -> null
                    }
                    if (state.summary == null) {
                        state.revision += 1
                        context.action(rawAction, payload)
                    }
                },
            )
        }
        MapleInlineError(state.summary)
        if (!validAction) MapleInlineError(stringResource(R.string.maple_plugin_controls_invalid_definition))
    }
}
