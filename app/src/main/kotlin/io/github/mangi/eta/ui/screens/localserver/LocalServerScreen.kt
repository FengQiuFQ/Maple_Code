package io.github.mangi.eta.ui.screens.localserver

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.localserver.LocalChatServer
import io.github.mangi.eta.agent.localserver.LocalChatServerService
import io.github.mangi.eta.agent.localserver.LocalServerConfig
import io.github.mangi.eta.agent.localserver.LocalServerSettings
import io.github.mangi.eta.agent.localserver.LocalServerStatus
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 本机对话服务：开关、监听范围、端口、访问令牌、运行状态与请求记录。 */
@Composable
internal fun LocalServerScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val haptics = rememberMapleHaptics()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val serverState by LocalChatServer.state.collectAsStateWithLifecycle()
    val appContext = context.applicationContext
    val pageScope = rememberCoroutineScope()
    val saveScope = (appContext as? EtaApp)?.container?.applicationScope ?: pageScope
    var loadedConfig by remember { mutableStateOf(LocalServerSettings.cachedForUi()) }
    var configRevision by remember { mutableIntStateOf(0) }
    LaunchedEffect(appContext) {
        val revision = configRevision
        val fresh = withContext(Dispatchers.IO) {
            LocalServerSettings.uiWriteMutex.withLock { LocalServerSettings.load(appContext) }
        }
        if (configRevision == revision) loadedConfig = fresh
    }
    var showToken by remember { mutableStateOf(false) }
    var showRegenerate by remember { mutableStateOf(false) }
    var showPortDialog by remember { mutableStateOf(false) }
    var copiedMessage by remember { mutableStateOf<String?>(null) }
    val config = loadedConfig
    if (config == null) {
        ScaffoldPage(title = stringResource(R.string.data_local_server_title), onBack = onBack) {
            item(key = "loading") { MapleLoadingState(text = stringResource(R.string.maple_state_loading)) }
        }
        return
    }

    fun applyConfig(next: LocalServerConfig, regenerateToken: Boolean = false) {
        loadedConfig = next
        val revision = ++configRevision
        // 保存由应用作用域持有，退出页面仍按点击顺序落盘并应用到服务。
        saveScope.launch(start = CoroutineStart.UNDISPATCHED) {
            LocalServerSettings.uiWriteMutex.withLock {
                val saved = withContext(NonCancellable + Dispatchers.IO) {
                    val ready = if (regenerateToken || next.enabled && next.token.isBlank()) {
                        next.copy(token = LocalServerSettings.newToken())
                    } else next
                    LocalServerSettings.save(appContext, ready)
                    if (ready.enabled) LocalChatServerService.start(appContext) else LocalChatServerService.stop(appContext)
                    ready
                }
                withContext(Dispatchers.Main) {
                    if (configRevision == revision) loadedConfig = saved
                }
            }
        }
    }

    val status = serverState.status
    val (statusLabel, statusTone) = when (status) {
        LocalServerStatus.Stopped -> stringResource(R.string.data_local_server_status_stopped) to MapleTone.Neutral
        LocalServerStatus.Starting -> stringResource(R.string.data_local_server_status_starting) to MapleTone.Accent
        is LocalServerStatus.Running -> stringResource(R.string.data_local_server_status_running) to MapleTone.Positive
        is LocalServerStatus.Failed -> stringResource(R.string.data_local_server_status_failed) to MapleTone.Danger
    }
    val baseUrls = (status as? LocalServerStatus.Running)?.let { running ->
        running.addresses.map { "http://$it:${running.port}/v1" }
    }.orEmpty()

    ScaffoldPage(title = stringResource(R.string.data_local_server_title), onBack = onBack) {
        settingsGroup(key = "local_server_main") {
            SwitchPreference(
                title = stringResource(R.string.data_local_server_enable),
                summary = stringResource(R.string.data_local_server_enable_summary),
                checked = config.enabled,
                startAction = { SettingsIcon(Icons.Rounded.Dns) },
                onCheckedChange = { enabled ->
                    if (enabled && config.token.isBlank()) showToken = true
                    applyConfig(config.copy(enabled = enabled))
                },
            )
            BasicComponent(
                title = stringResource(R.string.data_local_server_status),
                summary = when (status) {
                    is LocalServerStatus.Running -> baseUrls.joinToString("\n")
                    is LocalServerStatus.Failed -> if (status.portInUse) {
                        stringResource(R.string.data_local_server_port_in_use, config.port, status.reason)
                    } else {
                        status.reason
                    }
                    else -> null
                },
                endActions = { StatusText(text = statusLabel, tone = statusTone) },
                onClick = if (baseUrls.isNotEmpty()) {
                    {
                        @Suppress("DEPRECATION")
                        clipboard.setText(AnnotatedString(baseUrls.first()))
                        haptics.confirm()
                        copiedMessage = resources.getString(R.string.data_local_server_url_copied, baseUrls.first())
                    }
                } else {
                    null
                },
            )
            MapleInlineError(message = (status as? LocalServerStatus.Failed)?.takeIf { config.enabled }?.let {
                stringResource(R.string.data_local_server_failed_hint)
            })
        }
        settingsGroup(key = "local_server_access", titleRes = R.string.data_local_server_access_group) {
            SwitchPreference(
                title = stringResource(R.string.data_local_server_lan),
                summary = stringResource(
                    if (config.lanAccess) R.string.data_local_server_lan_on else R.string.data_local_server_lan_off,
                ),
                checked = config.lanAccess,
                startAction = { SettingsIcon(Icons.Rounded.Lan) },
                onCheckedChange = { applyConfig(config.copy(lanAccess = it)) },
            )
            BasicComponent(
                title = stringResource(R.string.data_local_server_port),
                summary = config.port.toString(),
                startAction = { SettingsIcon(Icons.Rounded.Numbers) },
                onClick = {
                    haptics.click()
                    showPortDialog = true
                },
            )
            BasicComponent(
                title = stringResource(R.string.data_local_server_token),
                summary = when {
                    config.token.isBlank() -> stringResource(R.string.data_local_server_token_missing)
                    showToken -> config.token
                    else -> config.token.take(6) + "••••••••" + config.token.takeLast(4)
                },
                startAction = { SettingsIcon(Icons.Rounded.Key) },
                onClick = { showToken = !showToken },
                endActions = {
                    if (config.token.isNotBlank()) {
                        MapleInlineButton(
                            text = stringResource(R.string.maple_action_copy),
                            onClick = {
                                @Suppress("DEPRECATION")
                                clipboard.setText(AnnotatedString(config.token))
                                copiedMessage = resources.getString(R.string.data_local_server_token_copied)
                            },
                        )
                    }
                },
            )
            BasicComponent(
                title = stringResource(R.string.data_local_server_token_regenerate),
                summary = stringResource(R.string.data_local_server_token_regenerate_summary),
                onClick = {
                    haptics.click()
                    showRegenerate = true
                },
            )
            copiedMessage?.let {
                Text(
                    text = it,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MapleTone.Positive.color(),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        settingsGroup(key = "local_server_usage", titleRes = R.string.data_local_server_usage_group) {
            Text(
                text = stringResource(R.string.data_local_server_usage),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(16.dp),
            )
        }
        settingsGroup(key = "local_server_log", titleRes = R.string.data_local_server_log_group) {
            if (serverState.log.isEmpty()) {
                ListEmptyState(title = stringResource(R.string.data_local_server_log_empty))
            } else {
                val format = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
                serverState.log.take(50).forEach { entry ->
                    BasicComponent(
                        title = "${entry.method} ${entry.path}",
                        summary = listOf(
                            format.format(Date(entry.at)),
                            entry.client,
                            entry.model,
                            "${entry.durationMs} ms",
                            entry.detail,
                        ).filter(String::isNotBlank).joinToString(" · "),
                        endActions = {
                            StatusText(
                                text = entry.status.toString(),
                                tone = when (entry.status) {
                                    in 200..299 -> MapleTone.Positive
                                    401, 404, 405 -> MapleTone.Warning
                                    else -> MapleTone.Danger
                                },
                            )
                        },
                    )
                }
                BasicComponent(
                    title = stringResource(R.string.data_local_server_log_clear),
                    onClick = { LocalChatServer.clearLog() },
                )
            }
        }
    }

    GlassDialog(
        show = showRegenerate,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_local_server_token_regenerate),
        summary = stringResource(R.string.data_local_server_token_regenerate_confirm),
        onDismissRequest = { showRegenerate = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.data_local_server_token_regenerate_action),
            onCancel = { showRegenerate = false },
            onConfirm = {
                showRegenerate = false
                showToken = true
                applyConfig(config, regenerateToken = true)
            },
        )
    }

    val portState = rememberTextFieldState()
    var portError by remember { mutableStateOf<String?>(null) }
    GlassDialog(
        show = showPortDialog,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.data_local_server_port),
        summary = stringResource(
            R.string.data_local_server_port_summary,
            LocalServerSettings.MIN_PORT,
            LocalServerSettings.MAX_PORT,
        ),
        onDismissRequest = { showPortDialog = false },
    ) {
        androidx.compose.runtime.LaunchedEffect(Unit) {
            portState.setTextAndPlaceCursorAtEnd(config.port.toString())
            portError = null
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = portState,
                label = stringResource(R.string.data_local_server_port),
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            MapleInlineError(message = portError)
            DialogActions(
                confirmText = stringResource(R.string.data_action_save),
                onCancel = { showPortDialog = false },
                onConfirm = {
                    val port = portState.text.toString().trim().toIntOrNull()
                    if (port == null || port !in LocalServerSettings.MIN_PORT..LocalServerSettings.MAX_PORT) {
                        haptics.reject()
                        portError = resources.getString(
                            R.string.data_local_server_port_summary,
                            LocalServerSettings.MIN_PORT,
                            LocalServerSettings.MAX_PORT,
                        )
                    } else {
                        showPortDialog = false
                        applyConfig(config.copy(port = port))
                    }
                },
            )
        }
    }
}
