package io.github.mangi.eta.ui.screens.plugins

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.plugin.PluginActionHost
import io.github.mangi.eta.ui.components.plugin.pluginPageBackground
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Existing deep links share the same detail sheet as the installed list. */
@Composable
internal fun PluginDetailScreen(name: String, onBack: () -> Unit, onNavigate: (AppRoute) -> Unit) {
    PluginActionHost {
        ScaffoldPage(
            title = stringResource(R.string.maple_plugin_settings_details),
            onBack = onBack,
            modifier = Modifier.pluginPageBackground(),
            containerColor = Color.Transparent,
            overlay = { PluginDetailSheet(name = name, onDismiss = onBack, onNavigate = onNavigate) },
        ) {}
    }
}

@Composable
internal fun PluginLogsScreen(name: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val jobs by PluginStore.jobs.collectAsStateWithLifecycle()
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val job = jobs[name]
    val entry = installed.firstOrNull { it.name == name }
    val chunks = remember(job?.log) { job?.log.orEmpty().chunked(40) }
    LaunchedEffect(context.applicationContext) { PluginStore.initialize(context.applicationContext) }
    ScaffoldPage(title = stringResource(R.string.maple_plugin_settings_logs), onBack = onBack) {
        item(key = "header") {
            SettingsGroupCard(modifier = mapleAnimateItem()) {
                BasicComponent(title = entry?.title ?: if (name == PluginStore.IMPORT_JOB) stringResource(R.string.maple_plugin_settings_import) else name)
                if (job != null) {
                    BasicComponent(title = job.stage)
                    MapleInlineError(message = job.error)
                    if (job.error != null && !job.running) {
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_plugin_settings_retry),
                            modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(bottom = MapleDimens.CardContentPadding, top = MapleDimens.PageTopSpacing),
                            onClick = { PluginStore.retry(name) },
                        )
                    }
                }
            }
        }
        if (chunks.isEmpty()) {
            item(key = "empty") {
                ListEmptyState(title = stringResource(R.string.maple_plugin_settings_logs_empty), modifier = mapleAnimateItem())
            }
        }
        items(count = chunks.size, key = { "log:$it" }, contentType = { "log" }) { index ->
            SelectionContainer(
                modifier = mapleAnimateItem().fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
                    .padding(bottom = MapleDimens.GroupSpacing),
            ) {
                Text(
                    text = chunks[index].joinToString("\n"),
                    style = MiuixTheme.textStyles.footnote1.copy(fontFamily = FontFamily.Monospace),
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
