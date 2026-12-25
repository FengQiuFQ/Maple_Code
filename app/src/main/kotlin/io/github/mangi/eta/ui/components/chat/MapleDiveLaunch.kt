package io.github.mangi.eta.ui.components.chat

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.MapleDiveSettings
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal object MapleDiveReadiness {
    fun ready(context: Context): Boolean = MapleDiveEntry.missingPermission(context) == null

    fun permissionIntent(context: Context): Intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}

/** 启动面板和完整设置中的输入显示选项共用同一组行。 */
@Composable
internal fun MapleDiveInputPreferenceRows(
    settings: MapleDiveSettings,
    onTopInputChange: (Boolean) -> Unit,
    onShowInputChange: (Boolean) -> Unit,
) {
    SwitchPreference(
        checked = settings.showInput,
        onCheckedChange = onShowInputChange,
        title = stringResource(R.string.maple_dive_show_input),
        summary = stringResource(R.string.maple_dive_show_input_summary),
        startAction = { SettingsIcon(icon = Icons.Rounded.Keyboard) },
    )
    MapleExpand(visible = settings.showInput) {
        GlassDropdownPreference(
            title = stringResource(R.string.maple_dive_top_input),
            items = listOf(
                stringResource(R.string.maple_dive_position_top),
                stringResource(R.string.maple_dive_position_bottom),
            ),
            selectedIndex = if (settings.topInput) 0 else 1,
            onSelectedIndexChange = { index -> onTopInputChange(index == 0) },
            backdrop = currentGlassOverlayBackdrop(),
            startAction = { SettingsIcon(icon = Icons.Rounded.VerticalAlignTop) },
        )
    }
}
