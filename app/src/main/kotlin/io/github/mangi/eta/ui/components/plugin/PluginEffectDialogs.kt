package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginEffectDialogs(host: PluginEffectHostState) {
    val request = host.confirmation
    var retained by remember { mutableStateOf(request) }
    if (request != null) retained = request
    GlassDialog(
        show = request != null,
        title = retained?.title.orEmpty(),
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = { request?.answer?.complete(false) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Text(
                text = retained?.text.orEmpty(),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            DialogActions(
                confirmText = retained?.action.orEmpty(),
                onCancel = { request?.answer?.complete(false) },
                onConfirm = { request?.answer?.complete(true) },
            )
        }
    }
    val notice = host.notice
    var retainedNotice by remember { mutableStateOf(notice) }
    if (notice != null) retainedNotice = notice
    GlassDialog(
        show = notice != null,
        title = stringResource(R.string.maple_plugin_effects_failed),
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = { host.notice = null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            Text(
                text = retainedNotice?.text.orEmpty(),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            if (notice?.retry != null) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_action_retry),
                    cancelText = stringResource(R.string.action_close),
                    onCancel = { host.notice = null },
                    onConfirm = { host.notice = null; notice.retry.invoke() },
                )
            } else {
                MapleSecondaryButton(text = stringResource(R.string.action_close), onClick = { host.notice = null })
            }
        }
    }
}
