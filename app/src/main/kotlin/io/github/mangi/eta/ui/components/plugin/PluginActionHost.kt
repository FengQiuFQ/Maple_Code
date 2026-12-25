package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.agent.plugin.PluginStore
import kotlinx.coroutines.delay

/** One effect owner per native chat/settings surface; all callbacks retain the initiating scope. */
@Composable
internal fun PluginActionHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val installed by PluginStore.installed.collectAsState()
    val currentInstalled by rememberUpdatedState(installed)
    val sessionId = LocalPluginSession.current
    val currentSession by rememberUpdatedState(sessionId)
    val navigate = LocalPluginNavigate.current
    val terminalInsert = LocalPluginTerminalInsert.current
    val composerAvailable = LocalPluginComposerAvailable.current
    val activeComposerSession = LocalPluginActiveComposerSession.current
    val command = LocalPluginCommand.current
    val attach = LocalPluginAttach.current
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val picker = rememberPluginPicker()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val host = remember(context, scope) { PluginEffectHostState(context, scope) }
    SideEffect {
        host.installed = { currentInstalled }
        host.session = { currentSession }
        host.navigate = navigate
        host.terminalInsert = terminalInsert
        host.composerAvailable = composerAvailable
        host.activeComposerSession = activeComposerSession
        host.command = command
        host.attach = attach
        host.locale = locale
        host.pick = picker::execute
    }
    val instances = installed.map { listOf(it.name, it.version, it.generation, it.enabled, it.error, it.native.optString("state"), it.disabledSurfaces) }
    LaunchedEffect(host, sessionId, instances, locale) { host.invalidateIfStale() }
    DisposableEffect(host) { onDispose { host.close() } }
    val feedback = host.feedback
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(2_000L)
            if (host.feedback === feedback) host.feedback = null
        }
    }
    val panel = host.panel
    val feedbackSlot = LocalPluginFeedbackSlot.current
    if (feedbackSlot != null && feedback != null && panel == null) {
        DisposableEffect(feedbackSlot, feedback) {
            feedbackSlot.value = host
            onDispose { if (feedbackSlot.value === host) feedbackSlot.value = null }
        }
    }
    if (panel?.target?.entry?.supportsProject == true) {
        val selection by WorkspaceSelectionStore.state.collectAsStateWithLifecycle()
        val access = installed.firstOrNull { it.name == panel.target.entry.name }?.projectPath
        val initial = remember(panel) { selection.current to selection.unavailable }
        LaunchedEffect(panel, selection.current, selection.unavailable, access) {
            if (initial != (selection.current to selection.unavailable) || access != panel.target.entry.projectPath) host.dismissPanel()
        }
    }
    LaunchedEffect(host, panel, panel?.refresh, lifecycle) {
        val shown = panel ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            do {
                val live = host.loadPanel(shown)
                if (!live) break
                delay(500L)
            } while (host.panel === shown)
        }
    }
    // An action can be owned by a narrow toolbar or a list row. Captions belong to the page,
    // never to the initiating layout (where they would resize the row and clip the close button).
    val slot = LocalPluginOverlaySlot.current
    val overlay = host.overlay
    if (slot != null && overlay != null) {
        DisposableEffect(slot, host, overlay) {
            slot.value?.takeIf { it !== host }?.let { previous ->
                previous.overlay?.let { previous.closeOverlay(it, "replaced") }
            }
            slot.value = host
            onDispose {
                if (slot.value === host) slot.value = null
                host.closeOverlay(overlay, "disposed")
            }
        }
    }
    CompositionLocalProvider(LocalPluginOpen provides host::open, LocalPluginActionBusy provides host.busy, content = content)
    PluginPanelSheet(host)
    PluginEffectDialogs(host)
}
