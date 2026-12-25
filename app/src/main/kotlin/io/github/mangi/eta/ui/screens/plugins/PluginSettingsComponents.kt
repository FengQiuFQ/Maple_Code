package io.github.mangi.eta.ui.screens.plugins

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginJob
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.plugin.LocalPluginOpen
import io.github.mangi.eta.ui.components.plugin.PluginTarget
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) { content() }
}

@Composable
internal fun PluginStatus(entry: PluginEntry, job: PluginJob? = null) {
    val label = when {
        job?.running == true -> job.stage
        entry.needsConfig -> stringResource(R.string.maple_plugin_store_needs_config)
        entry.error != null -> stringResource(R.string.maple_plugin_settings_failed)
        !entry.enabled -> stringResource(R.string.maple_plugin_settings_disabled)
        entry.issues.isNotEmpty() && !entry.webOnlyIssues -> stringResource(R.string.maple_plugin_settings_partial)
        entry.generation > 0L -> stringResource(R.string.maple_plugin_settings_loaded)
        else -> stringResource(R.string.maple_plugin_settings_enabled)
    }
    StatusText(
        text = label,
        tone = when {
            job?.running == true -> MapleTone.Accent
            entry.needsConfig -> MapleTone.Warning
            entry.error != null -> MapleTone.Danger
            !entry.enabled -> MapleTone.Neutral
            entry.issues.isNotEmpty() && !entry.webOnlyIssues -> MapleTone.Warning
            else -> MapleTone.Positive
        },
    )
}

@Composable
internal fun PluginJobContent(job: PluginJob, onLogs: (() -> Unit)? = null) {
    Column {
        if (job.error == null) BasicComponent(
            title = job.stage,
            endActions = {
                job.progress?.let { progress ->
                    StatusText(
                        text = stringResource(R.string.maple_plugin_settings_percent, (progress.coerceIn(0f, 1f) * 100).toInt()),
                        tone = MapleTone.Accent,
                    )
                }
            },
        )
        MapleExpand(visible = job.running) {
            MapleCrossfade(
                state = job.progress != null,
                modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.CardContentPadding),
            ) { determinate ->
                if (determinate) {
                    val progress = animateMapleProgress(job.progress ?: 0f)
                    LinearProgressIndicator(progress = { progress.value }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }
        MapleInlineError(message = job.error)
        if (onLogs != null) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_plugin_settings_logs),
                icon = Icons.AutoMirrored.Rounded.Article,
                onClick = onLogs,
            )
        }
        if (job.running) {
            MapleActionRow(
                text = stringResource(R.string.maple_plugin_settings_cancel_job),
                icon = Icons.Rounded.Cancel,
                onClick = { PluginStore.cancel(job.name) },
            )
        } else if (job.error != null) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_plugin_settings_retry),
                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.CardContentPadding),
                onClick = { PluginStore.retry(job.name) },
            )
        }
    }
}

/** 插件声明的设置项并入原设置分类；每次回调后由宿主重读真实值。 */
@Composable
internal fun rememberPluginSettingsTargets(groups: Set<String>): List<PluginTarget> {
    val context = LocalContext.current.applicationContext
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    LaunchedEffect(context) { PluginStore.initialize(context) }
    return remember(installed, groups) {
        pluginTargets(installed, "settings.items").filter { it.item.optString("group", "plugins") in groups }
    }
}

@Composable
internal fun PluginSettingsContributions(targets: List<PluginTarget>) {
    val open = LocalPluginOpen.current
    targets.groupBy { it.entry.name }.values.forEach { group ->
        PluginSettingsGroup(group, onOpen = open)
    }
}

@Composable
private fun PluginSettingsGroup(targets: List<PluginTarget>, onOpen: (PluginTarget) -> Unit) {
    val entry = targets.first().entry
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val live = targets.any { it.item.optBoolean("live") }
    var data by remember(entry.name, entry.generation) { mutableStateOf<JSONObject?>(null) }
    var error by remember(entry.name, entry.generation) { mutableStateOf<String?>(null) }
    LaunchedEffect(entry.name, entry.generation, live, locale, lifecycle) {
        if (!live) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (currentCoroutineContext().isActive) {
                try {
                    val response = PluginStore.request(entry, "feed", JSONObject().put("id", "settings.items").put("scope", JSONObject()).put("locale", locale))
                    data = response.optJSONObject("data") ?: JSONObject()
                    error = null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = failure.message ?: failure.javaClass.simpleName
                }
                delay(1_000)
            }
        }
    }
    if (live && data == null && error == null) MapleLoadingState(text = stringResource(R.string.maple_state_loading))
    MapleInlineError(message = error)
    targets.forEach { target ->
        PluginSettingRow(target = target, state = data?.optJSONObject(target.item.optString("id")), enabled = (!live || data != null) && error == null, onOpen = onOpen)
    }
}

@Composable
private fun PluginSettingRow(target: PluginTarget, state: JSONObject?, enabled: Boolean, onOpen: (PluginTarget) -> Unit) {
    val item = target.item
    val title = pluginLabel(item)
    val subtitle = state?.opt("subtitle") ?: item.opt("subtitle") ?: item.opt("description")
    val summary = subtitle?.let { pluginLabel(JSONObject().put("label", it)) }?.ifBlank { null } ?: target.entry.title
    val editable = enabled && state?.optBoolean("disabled") != true
    val glyph = io.github.mangi.eta.ui.components.plugin.pluginTargetIcon(target,
        state?.optString("icon")?.ifBlank { null } ?: item.optString("icon")) ?: Icons.Rounded.Extension
    when (item.optString("kind", item.optString("type", "action"))) {
        "toggle" -> SwitchPreference(
            title = title,
            summary = summary,
            checked = state?.let { it.optBoolean("checked", it.optBoolean("value", item.optBoolean("defaultValue"))) } ?: item.optBoolean("defaultValue"),
            enabled = editable,
            startAction = { SettingsIcon(glyph, enabled = editable) },
            onCheckedChange = { value ->
                onOpen(target.copy(extra = JSONObject().put("value", value)))
            },
        )
        "select" -> {
            val options = item.optJSONArray("options")
            val values = (0 until (options?.length() ?: 0)).map { options!!.opt(it) }
            val labels = values.map { value ->
                if (value is JSONObject) pluginLabel(value) else value.toString()
            }
            val actualValues = values.map { value ->
                if (value is JSONObject) value.opt("value") else value
            }
            GlassDropdownPreference(
                title = title,
                summary = summary,
                items = labels,
                selectedIndex = actualValues.indexOf(state?.opt("value") ?: item.opt("defaultValue")).coerceAtLeast(0),
                enabled = editable && labels.isNotEmpty(),
                startAction = { SettingsIcon(glyph, enabled = editable && labels.isNotEmpty()) },
                backdrop = currentGlassOverlayBackdrop(),
                onSelectedIndexChange = { index ->
                    actualValues.getOrNull(index)?.let { value ->
                        onOpen(target.copy(extra = JSONObject().put("value", value)))
                    }
                },
            )
        }
        else -> MapleArrowPreference(
            title = title,
            summary = summary,
            icon = glyph,
            enabled = editable,
            onClick = { onOpen(target) },
        )
    }
}
