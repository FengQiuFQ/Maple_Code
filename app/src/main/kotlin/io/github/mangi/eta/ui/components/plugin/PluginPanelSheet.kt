package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.theme.LocalThemePageWallpaper
import io.github.mangi.eta.ui.theme.LocalPluginThemeBackdrop
import io.github.mangi.eta.ui.theme.ThemePageHost
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.squircle.squircleSurface
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalPluginFeedbackSlot = staticCompositionLocalOf<MutableState<PluginEffectHostState?>?> { null }
internal val LocalPluginPageSlot = staticCompositionLocalOf<MutableState<PluginEffectHostState?>?> { null }

@Composable
internal fun Modifier.pluginPageBackground(): Modifier {
    if (LocalThemePageWallpaper.current != null || LocalPluginThemeBackdrop.current) return this
    val colors = MiuixTheme.colorScheme
    return background(colors.surface).background(
        Brush.verticalGradient(listOf(colors.primary.copy(alpha = 0.10f), Color.Transparent, Color.Transparent)),
    )
}

private fun PluginPanelState.reload() {
    error = null
    retry = null
    loadError = null
    loading = snapshot == null
    refresh++
}

/** The originating chat/terminal remains mounted, so insert, picker and command callbacks keep their scope. */
@Composable
internal fun PluginPanelPageHost() {
    val feedback = LocalPluginFeedbackSlot.current?.value?.feedback
    val host = LocalPluginPageSlot.current?.value
    val panel = host?.panel?.takeUnless { it.target.item.optString("presentation") == "sheet" }
    val focus = LocalFocusManager.current
    LaunchedEffect(panel) { if (panel != null) focus.clearFocus() }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = host != null && panel != null && host.confirmation == null && host.result == null && host.notice == null,
        onBackCompleted = { host?.backPanel() },
    )
    val active = if (host != null && panel != null) host to panel else null
    MapleCrossfade(state = active, modifier = Modifier.fillMaxSize()) { shown ->
        if (shown == null) return@MapleCrossfade
        val (owner, page) = shown
        CompositionLocalProvider(LocalPluginSession provides page.ownerSession) {
            ThemePageHost(route = AppRoute.Plugins, modifier = Modifier.background(MiuixTheme.colorScheme.background)) {
                ScaffoldPage(
                    title = pluginLabel(page.target.item), onBack = owner::backPanel,
                    modifier = Modifier.pluginPageBackground().imePadding()
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                    containerColor = Color.Transparent,
                    actions = {
                        TopBarActionButton(
                            icon = pluginViewIcon("refresh"),
                            contentDescription = stringResource(R.string.maple_plugin_effects_refresh),
                            onClick = page::reload,
                            enabled = !owner.busy && owner.panel === page && !page.loading,
                        )
                    },
                    overlay = {
                        Box(Modifier.fillMaxSize().navigationBarsPadding().padding(MapleDimens.PageHorizontal),
                            contentAlignment = Alignment.BottomCenter) {
                            PluginFeedback(owner.feedback?.takeIf { owner.panel === page })
                        }
                    },
                ) {
                    item(key = "panel") {
                        SettingsGroupCard {
                            Column(Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding)) {
                                PluginPanelContent(owner, page, owner.panel === page)
                            }
                        }
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(MapleDimens.PageHorizontal)
        .padding(bottom = MapleDimens.ButtonHeight), contentAlignment = Alignment.BottomCenter) {
        PluginFeedback(feedback)
    }
}

@Composable
internal fun PluginPanelSheet(host: PluginEffectHostState) {
    val slot = LocalPluginPageSlot.current
    val page = host.panel?.takeIf { slot != null && it.target.item.optString("presentation") != "sheet" }
    if (page != null && slot != null) {
        DisposableEffect(slot, host) {
            slot.value?.takeIf { it !== host }?.dismissPanel()
            slot.value = host
            onDispose { if (slot.value === host) slot.value = null }
        }
    }
    val active = host.panel?.takeUnless { it === page }
    val output = host.result
    var retained by remember { mutableStateOf(active) }
    var retainedOutput by remember { mutableStateOf(output) }
    if (active != null) retained = active
    if (output != null) retainedOutput = output
    val shown = active ?: retained
    val shownOutput = output ?: retainedOutput
    GlassBottomSheet(
        show = active != null || output != null || (page == null && host.busy && host.showProgress && host.confirmation == null && host.notice == null),
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = if (output != null) stringResource(R.string.maple_plugin_effects_command_result)
            else shown?.let { pluginLabel(it.target.item) }.orEmpty(),
        onDismissRequest = { host.result = null; if (page == null) host.dismissPanel() },
    ) { innerPadding ->
        Box(Modifier.fillMaxWidth().padding(innerPadding).navigationBarsPadding()
            .padding(horizontal = MapleDimens.CardContentPadding)
            .padding(bottom = MapleDimens.CardContentPadding)) {
            MapleCrossfade(state = output != null, modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { showOutput ->
                if (showOutput && shownOutput != null) {
                    PluginCommandOutput(host, shownOutput)
                } else if (shown != null && (active != null || !host.busy)) {
                    PluginPanelContent(host, shown, active === shown)
                } else if (host.busy) {
                    MapleLoadingState(stringResource(R.string.maple_plugin_effects_running))
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = MapleDimens.ButtonHeight)) {
                PluginFeedback(host.feedback?.takeIf { active != null })
            }
        }
    }
}

@Composable
private fun PluginPanelContent(host: PluginEffectHostState, panel: PluginPanelState, active: Boolean) {
    val snapshot = panel.snapshot
    val error = panel.error ?: panel.loadError
    val retry = panel.retry ?: panel.loadRetry
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        Row(Modifier.fillMaxWidth().heightIn(min = MapleDimens.IconSize),
            horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PluginChatMark(panel.target, panel.target.entry.icon)
            Text(panel.target.entry.title, Modifier.weight(1f), style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (panel.target.item.optString("presentation") == "sheet" || LocalPluginPageSlot.current == null) {
                io.github.mangi.eta.ui.components.maple.MapleRowIconButton(
                    icon = pluginViewIcon("refresh"),
                    contentDescription = stringResource(R.string.maple_plugin_effects_refresh),
                    onClick = panel::reload, enabled = active && !host.busy && !panel.loading,
                )
            }
        }
        if (panel.target.entry.supportsProject) {
            val selection by WorkspaceSelectionStore.state.collectAsStateWithLifecycle()
            val message = when {
                selection.unavailable != null -> R.string.maple_plugin_project_unavailable
                selection.current.path != panel.target.entry.projectPath -> R.string.maple_plugin_project_off
                else -> null
            }
            if (message != null) Text(stringResource(message), style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        MapleCrossfade(state = if (snapshot != null) "content" else if (panel.loading) "loading" else "error") { state ->
            when (state) {
                "loading" -> MapleLoadingState(stringResource(R.string.maple_plugin_effects_loading))
                "error" -> MapleErrorState(
                    message = error ?: stringResource(R.string.maple_plugin_effects_invalid_view),
                    onAction = retry,
                )
                else -> snapshot?.let {
                    PluginView(
                        entry = panel.target.entry,
                        view = it.view,
                        data = it.data,
                        showTitle = false,
                        editable = active,
                        busy = host.busy,
                        onChange = { action, value -> host.submit(panel.target, action, value, false) },
                        onAction = { action, value -> host.submit(panel.target, action, value, true) },
                    )
                }
            }
        }
        MapleExpand(visible = host.busy && host.showProgress && host.confirmation == null) {
            MapleLoadingState(stringResource(R.string.maple_plugin_effects_running))
        }
        if (snapshot != null) {
            MapleInlineError(message = error)
            MapleExpand(visible = error != null && retry != null) {
                MapleSecondaryButton(
                    text = stringResource(R.string.maple_action_retry),
                    enabled = active && !host.busy,
                    onClick = { retry?.invoke() },
                )
            }
        }
        panel.target.item.optString("micro").takeIf(String::isNotEmpty)?.let { id -> PluginMicroContent(panel.target, id) }
    }
}

@Composable
private fun PluginFeedback(feedback: PluginEffectText?) {
    MapleCrossfade(state = feedback?.text, contentAlignment = Alignment.Center) { message ->
        if (message != null) {
            Text(
                message,
                modifier = Modifier.squircleSurface(MiuixTheme.colorScheme.onSurface.copy(alpha = .91f), MapleDimens.ButtonCorner)
                    .padding(horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.PageTopSpacing),
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.surface,
                textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PluginCommandOutput(host: PluginEffectHostState, output: PluginEffectText) {
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
        SelectionContainer {
            Text(
                text = output.text,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
        MapleSecondaryButton(
            text = stringResource(R.string.maple_plugin_effects_copy),
            onClick = { host.copyResult(output) },
        )
        if (output.target.sessionId.isNotEmpty() || host.composerAvailable) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_plugin_effects_insert),
                onClick = { host.insertResult(output) },
            )
        }
        MapleSecondaryButton(
            text = stringResource(R.string.action_close),
            onClick = { host.result = null },
        )
    }
}
