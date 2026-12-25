package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import io.github.mangi.eta.ui.theme.PluginThemeChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent

/** These entries live alongside installed packages in the existing theme picker. */
@Composable
internal fun PluginThemeRows(choices: List<PluginThemeChoice>) {
    val selected = LocalAppearanceSettings.current.pluginThemeId
    val scope = rememberCoroutineScope()
    var applying by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    Column {
        choices.forEach { choice ->
            val inUse = selected == choice.spec.id
            BasicComponent(
                title = choice.label,
                summary = listOf(choice.owner, choice.description).filter { it.isNotBlank() }.joinToString(" · "),
                startAction = { SettingsIcon(Icons.Rounded.Palette) },
                endActions = {
                    StatusText(
                        text = stringResource(if (inUse) R.string.theme_state_in_use else R.string.theme_action_apply_short),
                        tone = if (inUse) MapleTone.Positive else MapleTone.Accent,
                    )
                },
                enabled = !applying,
                onClick = rememberHapticClick {
                    if (!inUse && !applying) {
                        applying = true
                        failure = null
                        scope.launch {
                            try {
                                AppearanceSettingsRepository.update { it.copy(pluginThemeId = choice.spec.id) }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                failure = error.message ?: error.javaClass.simpleName
                            } finally {
                                applying = false
                            }
                        }
                    }
                },
            )
        }
        MapleExpand(visible = applying) {
            MapleLoadingState(text = stringResource(R.string.maple_plugin_themes_applying))
        }
        MapleInlineError(message = failure?.let { stringResource(R.string.maple_plugin_themes_save_failed, it) })
    }
}

/** Restoring only removes the selected overlay; the existing theme and appearance were never overwritten. */
@Composable
internal fun PluginThemeSelection() {
    val selected = LocalAppearanceSettings.current.pluginThemeId
    val theme = LocalPluginTheme.current
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    MapleExpand(visible = selected != null) {
        Column {
            MapleActionRow(
                text = stringResource(R.string.maple_plugin_themes_restore),
                summary = theme?.choice?.label ?: stringResource(R.string.maple_plugin_themes_unavailable),
                icon = Icons.AutoMirrored.Rounded.Undo,
                loading = restoring,
                onClick = {
                    restoring = true
                    failure = null
                    scope.launch {
                        try {
                            AppearanceSettingsRepository.update { it.copy(pluginThemeId = null) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            failure = error.message ?: error.javaClass.simpleName
                        } finally {
                            restoring = false
                        }
                    }
                },
            )
            MapleInlineError(message = failure?.let { stringResource(R.string.maple_plugin_themes_save_failed, it) })
        }
    }
}
