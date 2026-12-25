package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Captured by the action host when a terminal action starts; never executes the draft. */
internal val LocalPluginTerminalInsert = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
internal fun PluginFileActions(
    path: String,
    modifier: Modifier = Modifier,
    artifactId: String = "",
    messageId: String = "",
    diffPreview: String? = null,
    isDirectory: Boolean = false,
) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    val turnId = LocalPluginChatTurns.current[messageId]?.id.orEmpty()
    val targets = pluginFileActionTargets(installed, sessionId, path, isDirectory, artifactId, messageId, turnId, diffPreview)
    key(path, artifactId, messageId, diffPreview, isDirectory) {
        PluginActionHost { PluginSeamActionStrip(targets = targets, modifier = modifier) }
    }
}

@Composable
internal fun PluginTerminalActions(
    terminalId: String,
    cwd: String?,
    enabled: Boolean,
    onInsert: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val targets = pluginTargets(installed, "terminal.toolbar").take(6).map { target ->
        target.copy(extra = JSONObject().put("scope", JSONObject().apply {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }))
    }
    key(terminalId, cwd) {
        CompositionLocalProvider(LocalPluginTerminalInsert provides onInsert) {
            PluginActionHost {
                PluginSeamActionStrip(targets = targets, enabled = enabled, modifier = modifier)
            }
        }
    }
}

@Composable
private fun PluginSeamActionStrip(
    targets: List<PluginTarget>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val open = LocalPluginOpen.current
    MapleExpand(visible = targets.isNotEmpty()) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = MapleDimens.PageHorizontal),
            horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            targets.forEach { target ->
                Button(
                    onClick = rememberHapticClick { open(target) },
                    enabled = enabled,
                    minWidth = MapleDimens.InlineButtonHeight,
                    minHeight = MapleDimens.InlineButtonHeight,
                    insideMargin = MapleDimens.InlineButtonPadding,
                ) {
                    PluginChatMark(target)
                    Text(
                        text = stringResource(
                            R.string.maple_plugin_seams_action_label,
                            pluginLabel(target.item),
                            target.entry.title,
                        ),
                        modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
                        style = MiuixTheme.textStyles.button,
                    )
                }
            }
        }
    }
}
