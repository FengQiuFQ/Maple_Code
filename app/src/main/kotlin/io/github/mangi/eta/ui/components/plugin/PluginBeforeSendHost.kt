package io.github.mangi.eta.ui.components.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginHooks
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog

/** Uses the chat's existing dialog host and cancels a prompt when its session leaves. */
@Composable
internal fun PluginBeforeSendHost() {
    val sessionId = LocalPluginSession.current
    val pending by PluginHooks.prompt.collectAsStateWithLifecycle()
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    DisposableEffect(sessionId) {
        onDispose { PluginHooks.cancelPrompt(sessionId) }
    }
    LaunchedEffect(pending, installed) {
        pending?.let { prompt ->
            if (installed.none { it.name == prompt.pluginName && it.generation == prompt.generation &&
                    PluginHooks.declares(it, "before-send") }) PluginHooks.answerPrompt(prompt.id, false)
        }
    }
    val prompt = pending?.takeIf { it.sessionId == sessionId }
    GlassDialog(
        show = prompt != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_plugin_hooks_confirm_title, prompt?.pluginTitle.orEmpty()),
        summary = prompt?.message.orEmpty(),
        onDismissRequest = { prompt?.let { PluginHooks.answerPrompt(it.id, false) } },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_plugin_hooks_send),
            onCancel = { prompt?.let { PluginHooks.answerPrompt(it.id, false) } },
            onConfirm = { prompt?.let { PluginHooks.answerPrompt(it.id, true) } },
        )
    }
}
