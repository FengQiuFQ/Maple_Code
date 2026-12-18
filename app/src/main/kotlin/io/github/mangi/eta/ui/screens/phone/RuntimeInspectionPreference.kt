package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.artseek.ArtseekRuntime
import io.github.mangi.eta.agent.artseek.ArtseekStatus
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun RuntimeInspectionPreference(context: Context) {
    val settings by PhoneControlSettingsStore.settings.collectAsStateWithLifecycle()
    val root by RootAccess.state.collectAsStateWithLifecycle()
    val status by ArtseekRuntime.status.collectAsStateWithLifecycle()
    val writer = rememberPhoneSettingsWriter(context)
    LaunchedEffect(settings.enabled, settings.runtimeInspectionEnabled, root.isGranted) {
        if (settings.enabled && settings.runtimeInspectionEnabled && root.isGranted) ArtseekRuntime.probe(context)
    }
    SwitchPreference(
        title = stringResource(R.string.maple_artseek_title),
        summary = stringResource(R.string.maple_artseek_summary),
        startAction = { SettingsIcon(Icons.Rounded.Visibility) },
        checked = settings.runtimeInspectionEnabled,
        enabled = settings.enabled,
        onCheckedChange = { on -> writer.submit({
            PhoneControlSettingsStore.update(context) { it.copy(runtimeInspectionEnabled = on) }
        }) },
    )
    MapleExpand(visible = settings.runtimeInspectionEnabled) {
        MapleActionRow(
            text = stringResource(R.string.maple_artseek_check),
            summary = when {
                !root.isGranted -> stringResource(R.string.maple_artseek_root)
                status is ArtseekStatus.Ready -> stringResource(R.string.maple_artseek_ready, (status as ArtseekStatus.Ready).version)
                status is ArtseekStatus.Failed -> (status as ArtseekStatus.Failed).message
                status is ArtseekStatus.Checking -> stringResource(R.string.maple_artseek_checking)
                else -> stringResource(R.string.maple_artseek_idle)
            },
            icon = Icons.Rounded.Visibility,
            loading = status is ArtseekStatus.Checking,
            enabled = settings.enabled && root.isGranted,
            onClick = { ArtseekRuntime.probe(context) },
        )
    }
}
