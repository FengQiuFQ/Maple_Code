package io.github.mangi.eta.ui.screens.tools

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog

private sealed interface ResetState {
    data object Idle : ResetState
    data object Running : ResetState
    data object Done : ResetState
    data class Failed(val reason: String) : ResetState
}

/** 内置浏览器会话重置：清除 Cookie、网站存储与缓存，之后需要重新登录网站。 */
@Composable
internal fun BrowserSessionResetSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var confirm by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf<ResetState>(ResetState.Idle) }
    Column {
        SmallTitle(stringResource(R.string.data_browser_group))
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.data_browser_reset),
                summary = when (val current = state) {
                    is ResetState.Failed -> stringResource(R.string.data_browser_reset_failed, current.reason)
                    else -> stringResource(R.string.data_browser_reset_summary)
                },
                enabled = state != ResetState.Running,
                startAction = { SettingsIcon(Icons.Rounded.RestartAlt) },
                endActions = {
                    when (state) {
                        ResetState.Running -> StatusText(stringResource(R.string.data_browser_reset_running), MapleTone.Accent)
                        ResetState.Done -> StatusText(stringResource(R.string.data_browser_reset_done), MapleTone.Positive)
                        is ResetState.Failed -> StatusText(stringResource(R.string.maple_state_failed), MapleTone.Danger)
                        ResetState.Idle -> Unit
                    }
                },
                onClick = {
                    haptics.click()
                    confirm = true
                },
            )
        }
    }
    GlassDialog(
        show = confirm,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_browser_reset),
        summary = stringResource(R.string.data_browser_reset_confirm),
        onDismissRequest = { confirm = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.data_browser_reset_action),
            destructive = true,
            onCancel = { confirm = false },
            onConfirm = {
                confirm = false
                scope.launch {
                    state = ResetState.Running
                    state = try {
                        withContext(Dispatchers.IO) { BrowserSessionRegistry.clearSharedBrowsingData(context.applicationContext) }
                        ResetState.Done
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        ResetState.Failed(failure.message ?: failure.javaClass.simpleName)
                    }
                }
            },
        )
    }
}
