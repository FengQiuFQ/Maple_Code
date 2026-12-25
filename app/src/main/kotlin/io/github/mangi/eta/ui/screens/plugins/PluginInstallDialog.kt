package io.github.mangi.eta.ui.screens.plugins

import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginOffer
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.screens.account.rememberRetained
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.labelRes
import io.github.mangi.eta.ui.state.titleRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class PluginInstallRequest(val offer: PluginOffer? = null, val uri: Uri? = null)

/** 确认指向所选精确版本、直链或本地文档；安装器才读取、校验与执行归档。 */
@Composable
internal fun PluginInstallDialog(request: PluginInstallRequest?, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { DependencyInstallStore.get(context) }
    val states by store.states.collectAsStateWithLifecycle()
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val shown = rememberRetained(request)
    val previous = installed.firstOrNull { it.name == shown?.offer?.name }
    val targets = remember { listOf(DependencyTarget.BASE, DependencyTarget.NODE).map { DependencyTargetId(LinuxDistribution.DEBIAN, it) } }
    val document by produceState<Pair<Uri?, String?>>(null to null, shown?.uri) {
        val uri = shown?.uri ?: return@produceState
        if (uri.scheme == "https") return@produceState
        val name = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            }.getOrNull()
        }
        value = uri to name
    }
    LaunchedEffect(request) {
        if (request != null) store.refreshNow(targets)
    }
    GlassDialog(
        show = request != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_plugin_settings_install_confirm),
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            val offer = shown?.offer
            if (offer != null) {
                BasicComponent(title = offer.title, summary = "${offer.name} @ ${offer.version}")
                if (offer.features.isNotEmpty()) {
                    Text(text = offer.features.joinToString(" · "), style = MiuixTheme.textStyles.body2)
                }
            } else if (shown?.uri?.scheme == "https") {
                BasicComponent(title = stringResource(R.string.maple_plugin_archive_url_import), summary = shown.uri.toString())
            } else {
                BasicComponent(
                    title = document.takeIf { it.first == shown?.uri }?.second ?: stringResource(R.string.maple_plugin_settings_selected_archive),
                    summary = stringResource(R.string.maple_plugin_settings_local_source),
                )
            }
            Text(
                text = stringResource(
                    when {
                        previous == null -> R.string.maple_plugin_settings_install_execution
                        previous.enabled -> R.string.maple_plugin_settings_update_execution
                        else -> R.string.maple_plugin_settings_update_disabled
                    },
                ),
                style = MiuixTheme.textStyles.body2,
            )
            Text(text = stringResource(R.string.maple_plugin_settings_runtime), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            targets.forEach { id ->
                val state = states[id.value]
                val status = when (state) {
                    null -> stringResource(R.string.maple_state_loading)
                    is DependencyInstallState.Installed -> stringResource(R.string.maple_plugin_settings_installed) + state.version?.let { " · $it" }.orEmpty()
                    is DependencyInstallState.Failed -> state.reason
                    is DependencyInstallState.Installing -> stringResource(state.stage.labelRes())
                    DependencyInstallState.Queued -> stringResource(R.string.maple_dependencies_state_queued)
                    DependencyInstallState.NotInstalled -> stringResource(R.string.maple_state_not_installed)
                }
                Text(text = stringResource(id.target.titleRes) + " · " + status, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            DialogActions(
                confirmText = if (previous != null && shown?.offer != null) pluginInstallLabel(shown.offer, previous) else stringResource(R.string.maple_plugin_settings_install_enable),
                onCancel = onDismiss,
                onConfirm = {
                    request?.offer?.let(PluginStore::install)
                    request?.uri?.let(PluginStore::importArchive)
                    onDismiss()
                },
            )
        }
    }
}
