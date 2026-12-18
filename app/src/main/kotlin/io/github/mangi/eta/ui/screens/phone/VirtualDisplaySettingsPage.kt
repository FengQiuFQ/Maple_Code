package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import io.github.mangi.eta.agent.device.adb.WirelessDebugging
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.device.privileged.ShizukuStatus
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplaySettingsStore
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayStartup
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.app.rememberLocalNetworkPermissionRequest
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.settingsGroup
import top.yukonga.miuix.kmp.glass.GlassTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun VirtualDisplaySettingsPage(context: Context, onOpenConnection: () -> Unit, onBack: () -> Unit) {
    val writer = rememberPhoneSettingsWriter(context)
    val operationScope = rememberPhoneOperationScope(context)
    val startup by VirtualDisplaySettingsStore.startup.collectAsStateWithLifecycle()
    val snapshot by VirtualDisplayController.snapshots.collectAsStateWithLifecycle()
    val backend by VirtualDisplayController.backendState.collectAsStateWithLifecycle()
    val connections by PrivilegedConnections.state.collectAsStateWithLifecycle()
    val root by RootAccess.state.collectAsStateWithLifecycle()
    val wireless by WirelessDebugging.state.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED)) }
    val busy = backend.starting || wireless.busy
    LifecycleResumeEffect(context) {
        writer.submit({
            VirtualDisplaySettingsStore.init(context)
            PrivilegedConnections.init(context)
            PrivilegedConnections.refresh()
            WirelessDebugging.init(context)
        })
        enabled = Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED)
        onPauseOrDispose { }
    }

    fun start() { operationScope.launch(Dispatchers.IO) { VirtualDisplayController.ensureVirtualDisplay(context) } }

    ScaffoldPage(title = stringResource(R.string.maple_virtual_title), onBack = onBack) {
        settingsGroup(key = "virtual_enabled") {
            SwitchPreference(
                title = stringResource(R.string.settings_virtual_display_title),
                summary = stringResource(R.string.maple_virtual_summary),
                checked = enabled,
                enabled = !busy,
                startAction = { SettingsIcon(Icons.Rounded.PictureInPictureAlt) },
                onCheckedChange = { on ->
                    writer.submit({
                        Prefs.initLocal(context)
                        check(checkNotNull(Prefs.localAgentPreferences()).edit().putBoolean(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED, on).commit())
                        Prefs.reconcileAgentPreferences(EtaApp.serviceInstance)
                        if (!on) VirtualDisplayController.release(context)
                    }, afterWrite = { enabled = Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED) })
                },
            )
        }
        settingsGroup(key = "virtual_startup", titleRes = R.string.maple_virtual_startup) {
            VirtualDisplayStartup.entries.forEach { option ->
                BasicComponent(
                    title = stringResource(startupLabel(option)),
                    summary = when (option) {
                        VirtualDisplayStartup.AUTO -> stringResource(R.string.maple_virtual_auto_summary)
                        VirtualDisplayStartup.ROOT -> stringResource(if (root.isGranted) R.string.maple_phone_ui_connected else R.string.maple_phone_ui_root_missing)
                        VirtualDisplayStartup.SHIZUKU -> stringResource(
                            if (connections.shizuku == ShizukuStatus.READY) R.string.maple_phone_ui_connected else R.string.maple_virtual_shizuku_setup,
                        )
                        VirtualDisplayStartup.WIRELESS -> stringResource(wirelessLabel(wireless.phase))
                        VirtualDisplayStartup.FRAMEWORK -> stringResource(R.string.maple_virtual_framework_summary)
                    },
                    enabled = !snapshot.active && !busy,
                    onClick = { writer.submit({ VirtualDisplaySettingsStore.select(context, option) }) },
                    endActions = {
                        if (option == startup) StatusText(stringResource(R.string.maple_virtual_selected), MapleTone.Accent)
                    },
                )
            }
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_connection),
                summary = stringResource(R.string.maple_virtual_manage_connections),
                icon = Icons.Rounded.Usb,
                onClick = onOpenConnection,
            )
            if (startup == VirtualDisplayStartup.ROOT && !root.isGranted) {
                MapleActionRow(
                    text = stringResource(R.string.maple_virtual_grant_root),
                    icon = null,
                    enabled = !root.isChecking,
                    onClick = { RootAccess.request(context) },
                )
            }
        }
        if (startup == VirtualDisplayStartup.WIRELESS || startup == VirtualDisplayStartup.AUTO) {
            settingsGroup(key = "virtual_wireless", titleRes = R.string.maple_virtual_wireless) {
                WirelessDebuggingControls(context)
            }
        }
        settingsGroup(key = "virtual_state", titleRes = R.string.maple_virtual_status) {
            BasicComponent(
                title = stringResource(if (snapshot.active) R.string.maple_virtual_running else R.string.maple_virtual_stopped),
                summary = if (snapshot.active) stringResource(
                    R.string.maple_virtual_display_info, snapshot.displayId, snapshot.width, snapshot.height,
                    stringResource(startupLabel(backend.source ?: VirtualDisplayStartup.FRAMEWORK)),
                ) else stringResource(R.string.maple_virtual_start_summary),
            )
            if (Build.VERSION.SDK_INT == 33) BasicComponent(
                title = stringResource(R.string.maple_virtual_android13_title),
                summary = stringResource(R.string.maple_virtual_android13_framework),
            )
            MapleExpand(visible = backend.starting) {
                MapleLoadingState(text = stringResource(R.string.maple_virtual_starting))
            }
            if (snapshot.active) {
                MapleActionRow(
                    text = stringResource(R.string.maple_virtual_stop),
                    icon = Icons.Rounded.Stop,
                    onClick = { operationScope.launch(Dispatchers.IO) { VirtualDisplayController.release(context) } },
                    enabled = !busy,
                )
            } else {
                MapleActionRow(
                    text = stringResource(R.string.maple_virtual_start),
                    icon = Icons.Rounded.PlayArrow,
                    primary = true,
                    enabled = enabled && !busy,
                    onClick = ::start,
                )
            }
        }
        backend.error?.let { error ->
            item(key = "virtual_error") {
                MapleErrorState(message = error, onAction = ::start)
            }
        }
    }
}

@Composable
private fun WirelessDebuggingControls(context: Context) {
    val operationScope = rememberPhoneOperationScope(context)
    val state by WirelessDebugging.state.collectAsStateWithLifecycle()
    val display by VirtualDisplayController.snapshots.collectAsStateWithLifecycle()
    val pairAddress = remember { TextFieldState() }
    val code = remember { TextFieldState() }
    val connectAddress = remember { TextFieldState(state.endpoint) }
    val controlsEnabled = !state.busy && !display.active
    var networkDenied by remember { mutableStateOf(LocalNetworkPermission.accessState(context) == LocalNetworkPermission.AccessState.DENIED) }
    val requestNetwork = rememberLocalNetworkPermissionRequest {
        networkDenied = LocalNetworkPermission.accessState(context) == LocalNetworkPermission.AccessState.DENIED
    }
    LifecycleResumeEffect(context) {
        networkDenied = LocalNetworkPermission.accessState(context) == LocalNetworkPermission.AccessState.DENIED
        onPauseOrDispose { }
    }
    LaunchedEffect(state.endpoint) {
        if (state.endpoint.isNotBlank()) connectAddress.edit { replace(0, length, state.endpoint) }
    }
    BasicComponent(
        title = stringResource(wirelessLabel(state.phase)),
        summary = stringResource(R.string.maple_virtual_pair_guide),
    )
    if (networkDenied) MapleActionRow(
        text = stringResource(R.string.permission_local_network_title),
        icon = null,
        enabled = controlsEnabled,
        onClick = requestNetwork,
    )
    MapleActionRow(
        text = stringResource(R.string.maple_virtual_open_debugging),
        icon = null,
        enabled = controlsEnabled,
        onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
    )
    Column(Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding)) {
        GlassTextField(
            state = pairAddress,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = stringResource(R.string.maple_virtual_pair_address),
            modifier = Modifier.fillMaxWidth(),
        )
        GlassTextField(
            state = code,
            lineLimits = TextFieldLineLimits.SingleLine,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            label = stringResource(R.string.maple_virtual_pair_code),
            modifier = Modifier.fillMaxWidth().padding(top = MapleDimens.PageTopSpacing),
        )
    }
    MapleActionRow(
        text = stringResource(R.string.maple_virtual_pair),
        icon = null,
        primary = true,
        enabled = controlsEnabled && !networkDenied && code.text.length == 6 && code.text.all { it in '0'..'9' } && pairAddress.text.isNotBlank(),
        onClick = {
            val address = pairAddress.text.toString()
            val password = code.text.toString()
            code.edit { replace(0, length, "") }
            operationScope.launch(Dispatchers.IO) { WirelessDebugging.pair(context, address, password) }
        },
    )
    Column(Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding)) {
        GlassTextField(
            state = connectAddress,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = stringResource(R.string.maple_virtual_connect_address),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    MapleActionRow(
        text = stringResource(R.string.maple_virtual_connect),
        icon = null,
        enabled = controlsEnabled && !networkDenied && state.paired,
        onClick = {
            val address = connectAddress.text.toString()
            operationScope.launch(Dispatchers.IO) { WirelessDebugging.connect(context, address) }
        },
    )
    if (state.paired) MapleActionRow(
        text = stringResource(R.string.maple_virtual_forget),
        icon = null,
        enabled = controlsEnabled,
        onClick = { operationScope.launch(Dispatchers.IO) { WirelessDebugging.forget(context) } },
    )
    MapleExpand(visible = state.busy) { MapleLoadingState(text = stringResource(wirelessLabel(state.phase))) }
    MapleExpand(visible = state.error != null) { MapleInlineError(message = state.error.orEmpty()) }
}

internal fun startupLabel(value: VirtualDisplayStartup): Int = when (value) {
    VirtualDisplayStartup.AUTO -> R.string.maple_virtual_auto
    VirtualDisplayStartup.ROOT -> R.string.maple_phone_conn_root
    VirtualDisplayStartup.SHIZUKU -> R.string.maple_phone_conn_shizuku
    VirtualDisplayStartup.WIRELESS -> R.string.maple_virtual_wireless
    VirtualDisplayStartup.FRAMEWORK -> R.string.maple_virtual_framework
}

private fun wirelessLabel(value: WirelessDebugging.Phase): Int = when (value) {
    WirelessDebugging.Phase.IDLE -> R.string.maple_virtual_not_paired
    WirelessDebugging.Phase.PAIRING -> R.string.maple_virtual_pairing
    WirelessDebugging.Phase.PAIRED -> R.string.maple_virtual_paired
    WirelessDebugging.Phase.CONNECTING -> R.string.maple_virtual_connecting
    WirelessDebugging.Phase.CONNECTED -> R.string.maple_phone_ui_connected
    WirelessDebugging.Phase.FAILED -> R.string.maple_virtual_connection_failed
}
