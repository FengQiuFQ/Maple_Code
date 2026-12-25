package io.github.mangi.eta.ui.screens.plugins

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginMarketCatalog
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.screens.account.rememberRetained
import io.github.mangi.eta.ui.screens.settings.theme.rememberThemeSheetMaxHeight
import java.net.URI
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun pluginMarketSourceLabel(source: String): String {
    val normalized = runCatching { PluginMarketCatalog.normalizeSource(source) }.getOrDefault(source)
    return when {
        normalized.isEmpty() -> stringResource(R.string.maple_plugin_source_default)
        else -> PluginMarketCatalog.communitySource(normalized)?.let { stringResource(it.label) } ?: normalized
    }
}

@Composable
internal fun PluginMarketSourceRow(onClick: () -> Unit) {
    val source by PluginStore.marketSource.collectAsStateWithLifecycle()
    MapleArrowPreference(
        title = stringResource(R.string.maple_plugin_source_title),
        summary = pluginMarketSourceLabel(source),
        icon = Icons.Rounded.Language,
        modifier = Modifier.testTag("plugin_market_source"),
        onClick = onClick,
    )
}

@Composable
internal fun PluginMarketSourceSheet(show: Boolean, onDismiss: () -> Unit) {
    val source by PluginStore.marketSource.collectAsStateWithLifecycle()
    val sources by PluginStore.marketSources.collectAsStateWithLifecycle()
    val haptics = rememberMapleHaptics()
    val maxHeight = rememberThemeSheetMaxHeight()
    var adding by remember { mutableStateOf(false) }
    var pendingRemoval by remember { mutableStateOf<String?>(null) }
    val removingSource = rememberRetained(pendingRemoval)

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_plugin_source_title),
        onDismissRequest = onDismiss,
        insideMargin = DpSize.Zero,
    ) { contentPadding ->
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = contentPadding.calculateTopPadding())
                .navigationBarsPadding()
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            SettingsGroupCard {
                (listOf("") + PluginMarketCatalog.communitySources.map { it.source } + sources).distinct().forEach { value ->
                    val current = value == source
                    val builtin = PluginMarketCatalog.isBuiltinSource(value)
                    val community = PluginMarketCatalog.communitySource(value)
                    BasicComponent(
                        modifier = Modifier.semantics { selected = current }
                            .testTag(if (value.isBlank()) "plugin_market_default_source" else "plugin_market_source:$value"),
                        role = Role.Button,
                        onClick = rememberHapticClick {
                            if (!current) PluginStore.selectMarketSource(value)
                            onDismiss()
                        },
                        endActions = {
                            if (current) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(R.string.maple_plugin_source_selected),
                                    modifier = Modifier.size(MapleDimens.ButtonIconSize),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                            if (!builtin) {
                                MapleRowIconButton(
                                    icon = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.maple_plugin_source_remove),
                                    onClick = { pendingRemoval = value },
                                )
                            }
                        },
                    ) {
                        Text(
                            text = if (builtin) pluginMarketSourceLabel(value) else URI(value).host.orEmpty(),
                            style = MiuixTheme.textStyles.body1,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = community?.indexes?.first() ?: if (value.isBlank()) stringResource(R.string.maple_plugin_source_automatic) else value,
                            style = MiuixTheme.textStyles.footnote1,
                            lineHeight = MiuixTheme.textStyles.footnote1.fontSize * 1.45f,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.maple_plugin_source_add),
                    summary = stringResource(R.string.maple_plugin_source_add_summary),
                    icon = Icons.Rounded.Add,
                    onClick = { adding = true },
                )
            }
        }
    }
    PluginUrlDialog(
        show = adding,
        title = stringResource(R.string.maple_plugin_source_add),
        label = stringResource(R.string.maple_plugin_source_url),
        confirm = stringResource(R.string.maple_plugin_source_add_confirm),
        tag = "plugin_market_source_url",
        onDismiss = { adding = false },
        onSubmit = { rawUrl ->
            PluginStore.selectMarketSource(PluginMarketCatalog.normalizeSource(rawUrl))
            adding = false
            onDismiss()
        },
    )
    GlassDialog(
        show = pendingRemoval != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_plugin_source_remove_title),
        summary = removingSource?.let { stringResource(R.string.maple_plugin_source_remove_summary, it) },
        onDismissRequest = { pendingRemoval = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_plugin_source_remove),
            destructive = true,
            onCancel = { pendingRemoval = null },
            onConfirm = {
                pendingRemoval?.let(PluginStore::removeMarketSource)
                pendingRemoval = null
                haptics.confirm()
            },
        )
    }
}

@Composable
internal fun PluginUrlDialog(
    show: Boolean,
    title: String,
    label: String,
    confirm: String,
    tag: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val input = remember { TextFieldState() }
    val haptics = rememberMapleHaptics()
    var error by remember { mutableStateOf<String?>(null) }
    val rawUrl = input.text.toString()
    LaunchedEffect(rawUrl) { error = null }
    val submit: () -> Unit = submit@{
        if (rawUrl.isBlank()) return@submit
        try {
            onSubmit(rawUrl.trim())
            haptics.confirm()
        } catch (failure: Exception) {
            error = failure.message ?: failure.javaClass.simpleName
            haptics.reject()
        }
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = title,
        onDismissRequest = onDismiss,
        onDismissFinished = {
            input.clearText()
            error = null
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassTextField(
                state = input,
                label = label,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                onKeyboardAction = { submit() },
                modifier = Modifier.fillMaxWidth().testTag(tag),
            )
            MapleInlineError(message = error)
            DialogActions(
                confirmText = confirm,
                confirmEnabled = rawUrl.isNotBlank(),
                onCancel = onDismiss,
                onConfirm = submit,
            )
        }
    }
}
