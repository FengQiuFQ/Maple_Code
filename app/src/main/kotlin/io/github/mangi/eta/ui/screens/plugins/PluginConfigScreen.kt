package io.github.mangi.eta.ui.screens.plugins

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.SecureTextField
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.settingsGroupItems
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginConfigScreen(name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val loading by PluginStore.loading.collectAsStateWithLifecycle()
    val jobs by PluginStore.jobs.collectAsStateWithLifecycle()
    val entry = installed.firstOrNull { it.name == name }
    val job = jobs[name]
    // A successful secret-only save also replaces the public object, even when its text is unchanged.
    val source = entry?.config
    val fields = remember(name, source, entry?.schema?.toString()) {
        entry?.let { configFields(it.schema, it.config) }.orEmpty()
    }
    var error by remember(name, source) { mutableStateOf<String?>(null) }
    val changed = fields.any { it.changed }
    LaunchedEffect(context.applicationContext) { PluginStore.initialize(context.applicationContext) }

    ScaffoldPage(title = stringResource(R.string.maple_plugin_settings_config), onBack = onBack) {
        item(key = "identity") {
            SettingsGroupCard(modifier = mapleAnimateItem()) {
                BasicComponent(title = entry?.title ?: name, summary = stringResource(R.string.maple_plugin_settings_config_summary))
                MapleInlineError(message = error)
                MapleInlineError(message = entry?.error?.takeIf { it != job?.error })
                MapleExpand(visible = job?.running == true) {
                    MapleLoadingState(text = job?.stage.orEmpty())
                }
                MapleInlineError(message = job?.error)
            }
        }
        if (loading) {
            item(key = "loading") { MapleLoadingState(text = stringResource(R.string.maple_state_loading), modifier = mapleAnimateItem()) }
        } else if (entry == null || fields.isEmpty()) {
            item(key = "empty") {
                ListEmptyState(
                    title = stringResource(if (entry == null) R.string.maple_plugin_settings_missing else R.string.maple_plugin_settings_no_config),
                    modifier = mapleAnimateItem(),
                )
            }
        }
        val byPath = fields.associateBy { JSONArray(it.path).toString() }
        settingsGroupItems(key = "fields", rowKeys = byPath.keys.toList()) { path ->
            PluginConfigField(byPath.getValue(path), enabled = job?.running != true)
        }
        if (entry != null && fields.isNotEmpty()) {
            item(key = "save") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    MaplePrimaryButton(
                        text = stringResource(if (entry.needsConfig) R.string.maple_plugin_store_save_enable else R.string.maple_plugin_settings_save),
                        enabled = changed,
                        loading = job?.running == true,
                        modifier = Modifier.padding(MapleDimens.CardContentPadding),
                        onClick = {
                            runCatching { readConfigDraft(context, entry.config, fields) }
                                .onSuccess { config ->
                                    error = null
                                    PluginStore.saveConfig(name, config)
                                }
                                .onFailure { failure -> error = failure.message ?: failure.javaClass.simpleName }
                        },
                    )
                }
            }
        }
    }
}

private class ConfigField(
    val path: List<String>,
    val spec: JSONObject,
    val required: Boolean,
    initial: Any?,
) {
    val type: String = when (val declared = spec.opt("type")) {
        is JSONArray -> (0 until declared.length()).map { declared.optString(it) }.firstOrNull { it != "null" } ?: "string"
        is String -> declared
        else -> when (initial) {
            is Boolean -> "boolean"
            is Number -> "number"
            is JSONObject -> "object"
            is JSONArray -> "array"
            else -> "string"
        }
    }
    val options: List<Any?> = spec.optJSONArray("enum")?.let { values -> (0 until values.length()).map { values.opt(it) } }.orEmpty()
    val secret: Boolean = spec.optString("format") == "password" || spec.optBoolean("secret") || spec.optBoolean("writeOnly")
    private val originalText = initial?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
    private val originalChecked = initial as? Boolean ?: false
    private val originalSelected = options.indexOfFirst { it.toString() == initial.toString() }.coerceAtLeast(0)
    val text = TextFieldState(originalText)
    var checked by mutableStateOf(originalChecked)
    var selected by mutableIntStateOf(originalSelected)
    val changed: Boolean get() = when {
        secret -> text.text.toString() != originalText
        options.isNotEmpty() -> selected != originalSelected
        type == "boolean" -> checked != originalChecked
        else -> text.text.toString() != originalText
    }
}

private fun configFields(schema: JSONObject, config: JSONObject, path: List<String> = emptyList()): List<ConfigField> {
    val properties = schema.optJSONObject("properties")
    val keys = properties?.keys()?.asSequence()?.toList() ?: config.keys().asSequence().toList()
    val required = schema.optJSONArray("required")?.let { list -> (0 until list.length()).map { list.optString(it) }.toSet() }.orEmpty()
    return keys.flatMap { key ->
        val spec = properties?.optJSONObject(key) ?: JSONObject()
        val value = if (config.has(key)) config.opt(key) else spec.opt("default")
        if (spec.optJSONObject("properties") != null) {
            configFields(spec, value as? JSONObject ?: JSONObject(), path + key)
        } else {
            listOf(ConfigField(path + key, spec, key in required, value))
        }
    }
}

@Composable
private fun PluginConfigField(field: ConfigField, enabled: Boolean) {
    val title = pluginLabel(field.spec).ifBlank { field.path.last() }
    val label = if (field.path.size > 1) field.path.dropLast(1).joinToString(" / ") + " / " + title else title
    val summary = if (field.secret) {
        listOfNotNull(field.spec.optString("description").ifBlank { null }, stringResource(R.string.maple_plugin_settings_secret_keep)).joinToString("\n")
    } else field.spec.optString("description").ifBlank { null }
    when {
        field.options.isNotEmpty() && !field.secret -> GlassDropdownPreference(
            title = label,
            summary = summary,
            items = field.options.map { value -> value?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty() },
            selectedIndex = field.selected,
            enabled = enabled,
            backdrop = currentGlassOverlayBackdrop(),
            onSelectedIndexChange = { field.selected = it },
        )
        field.type == "boolean" && !field.secret -> SwitchPreference(
            title = label,
            summary = summary,
            checked = field.checked,
            enabled = enabled,
            onCheckedChange = { field.checked = it },
        )
        else -> Column(
            modifier = Modifier.padding(MapleDimens.CardContentPadding),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            if (field.secret) {
                SecureTextField(state = field.text, label = label, enabled = enabled)
            } else {
                GlassTextField(
                    state = field.text,
                    label = label,
                    enabled = enabled,
                    lineLimits = if (field.type == "array" || field.type == "object") TextFieldLineLimits.MultiLine(minHeightInLines = 3) else TextFieldLineLimits.SingleLine,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (summary != null) Text(text = summary, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
    }
}

private fun readConfigDraft(context: Context, original: JSONObject, fields: List<ConfigField>): JSONObject {
    val result = JSONObject(original.toString())
    fields.forEach { field ->
        if (!field.changed || (field.secret && field.text.text.isBlank())) return@forEach
        val label = field.path.joinToString(" / ")
        fun invalid(reason: Int): Nothing = throw IllegalArgumentException(context.getString(R.string.maple_plugin_settings_config_invalid, label, context.getString(reason)))
        val text = field.text.text.toString()
        val value: Any? = when {
            field.secret && field.type != "array" && field.type != "object" -> text
            field.options.isNotEmpty() -> field.options.getOrNull(field.selected) ?: JSONObject.NULL
            field.type == "boolean" -> field.checked
            !field.required && text.isBlank() && field.type != "string" -> null
            field.type == "integer" -> text.toLongOrNull() ?: invalid(R.string.maple_plugin_settings_config_integer)
            field.type == "number" -> text.toDoubleOrNull()?.takeIf { it.isFinite() } ?: invalid(R.string.maple_plugin_settings_config_number)
            field.type == "object" -> runCatching { JSONObject(text) }.getOrElse { invalid(R.string.maple_plugin_settings_config_object) }
            field.type == "array" -> runCatching { JSONArray(text) }.getOrElse { invalid(R.string.maple_plugin_settings_config_array) }
            else -> text.also {
                if (field.required && it.isEmpty()) invalid(R.string.maple_plugin_settings_config_required)
                if (field.spec.has("minLength") && it.length < field.spec.optInt("minLength")) invalid(R.string.maple_plugin_settings_config_length)
                if (field.spec.has("maxLength") && it.length > field.spec.optInt("maxLength")) invalid(R.string.maple_plugin_settings_config_length)
            }
        }
        if (value is Number) {
            if (field.spec.has("minimum") && value.toDouble() < field.spec.optDouble("minimum")) invalid(R.string.maple_plugin_settings_config_range)
            if (field.spec.has("maximum") && value.toDouble() > field.spec.optDouble("maximum")) invalid(R.string.maple_plugin_settings_config_range)
        }
        var owner = result
        field.path.dropLast(1).forEach { key ->
            owner = owner.optJSONObject(key) ?: JSONObject().also { owner.put(key, it) }
        }
        if (value == null) owner.remove(field.path.last()) else owner.put(field.path.last(), value)
    }
    return result
}
