package io.github.mangi.eta.ui.components.chat

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneScreenMode
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.ui.screens.phone.rememberPhoneSettingsWriter
import io.github.mangi.eta.ui.screens.phone.rememberPhoneOperationScope
import io.github.mangi.eta.config.Prefs
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import top.yukonga.miuix.kmp.basic.BasicComponent
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.screens.permissions.BackgroundRunAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * “+”菜单里的手机操控：选中后这条消息附带 `<phone_control>` 说明（见 [AppContextPromptCodec]），
 * 要求 Agent 本轮在手机屏幕上实际操作。屏幕操作依赖无障碍服务和手机操控总开关，选用前在这里检查。
 */
internal object PhoneControlReadiness {
    /** 无障碍已在系统里开启（服务已连上，或已开启、正在重连）。 */
    fun accessibilityReady(context: Context): Boolean =
        when (BackgroundRunAccess.accessibilityState(context)) {
            BackgroundRunAccess.AccessibilityState.CONNECTED,
            BackgroundRunAccess.AccessibilityState.ENABLED_NOT_CONNECTED -> true
            BackgroundRunAccess.AccessibilityState.RESTRICTED,
            BackgroundRunAccess.AccessibilityState.OFF -> false
        }

    fun ready(context: Context): Boolean =
        accessibilityReady(context) && PhoneControlSettingsStore.current(context).enabled
}

/** 输入框上方与已发送消息里的“手机操控”标记；[onRemove] 为空时只展示。 */
@Composable
internal fun PhoneControlChip(
    onRemove: (() -> Unit)?,
    modifier: Modifier = Modifier,
    screenMode: PhoneScreenMode = PhoneScreenMode.AUTO,
    label: String = stringResource(if (screenMode == PhoneScreenMode.VIRTUAL) R.string.maple_virtual_chip else R.string.maple_phone_ui_title),
    removeDescription: String = stringResource(R.string.maple_phone_mode_remove),
    icon: ImageVector = Icons.Rounded.TouchApp,
) {
    val haptics = rememberMapleHaptics()
    val accent = MiuixTheme.colorScheme.primary
    Row(
        modifier = modifier
            .squircleBackground(accent.copy(alpha = 0.12f), 12.dp)
            .padding(start = 10.dp, end = if (onRemove != null) 2.dp else 10.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = accent,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2,
            color = accent,
            maxLines = 1,
        )
        if (onRemove != null) {
            IconButton(
                onClick = {
                    haptics.click()
                    onRemove()
                },
                minWidth = 28.dp,
                minHeight = 28.dp,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = removeDescription,
                    modifier = Modifier.size(16.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
    }
}

/**
 * 选用手机操控前的准备：逐项显示无障碍服务与手机操控开关的真实状态，点按直接去开启；
 * 从系统设置回来时重新读取。两项都就绪后才能选用。
 */
@Composable
internal fun PhoneControlSetupDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onReady: (PhoneScreenMode) -> Unit,
    onOpenVirtualSettings: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val settings by PhoneControlSettingsStore.settings.collectAsStateWithLifecycle()
    val writer = rememberPhoneSettingsWriter(context)
    val operationScope = rememberPhoneOperationScope(context)
    val snapshot by VirtualDisplayController.snapshots.collectAsStateWithLifecycle()
    val backend by VirtualDisplayController.backendState.collectAsStateWithLifecycle()
    var screenMode by remember(show) { mutableStateOf(settings.screenMode) }
    var a11yState by remember { mutableStateOf(BackgroundRunAccess.accessibilityState(context)) }
    LifecycleResumeEffect(show) {
        if (show) a11yState = BackgroundRunAccess.accessibilityState(context)
        onPauseOrDispose { }
    }
    val a11yReady = a11yState == BackgroundRunAccess.AccessibilityState.CONNECTED ||
        a11yState == BackgroundRunAccess.AccessibilityState.ENABLED_NOT_CONNECTED
    val restricted = a11yState == BackgroundRunAccess.AccessibilityState.RESTRICTED
    val switchOn = settings.enabled
    val summary = listOfNotNull(
        stringResource(R.string.maple_phone_mode_need_a11y).takeIf { !a11yReady },
        stringResource(R.string.maple_phone_mode_need_switch).takeIf { !switchOn },
        // 第一次打开总开关等同于手机操控页的“同意说明”，说明原文一并给出。
        stringResource(R.string.maple_phone_ui_consent_body).takeIf { !switchOn && !settings.consentAccepted },
    ).joinToString("\n\n")

    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_phone_mode_setup_title),
        summary = summary.ifBlank { null },
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.heightIn(max = MapleDimens.PhoneModeDialogMaxHeight).verticalScroll(rememberScrollState())) {
            listOf(PhoneScreenMode.AUTO, PhoneScreenMode.MAIN, PhoneScreenMode.VIRTUAL).forEach { mode ->
                BasicComponent(
                    title = stringResource(when (mode) {
                        PhoneScreenMode.AUTO -> R.string.maple_virtual_screen_auto
                        PhoneScreenMode.MAIN -> R.string.maple_virtual_screen_main
                        PhoneScreenMode.VIRTUAL -> R.string.maple_virtual_screen_background
                    }),
                    onClick = { screenMode = mode },
                    enabled = !backend.starting,
                    endActions = {
                        if (screenMode == mode) StatusText(stringResource(R.string.maple_virtual_selected), MapleTone.Accent)
                    },
                )
            }
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_mode_row_a11y),
                summary = when {
                    a11yReady -> null
                    restricted -> stringResource(R.string.maple_phone_mode_a11y_restricted_action)
                    else -> stringResource(R.string.maple_phone_mode_a11y_action)
                },
                icon = Icons.Rounded.AccessibilityNew,
                enabled = !a11yReady,
                onClick = {
                    // 受限设置下系统开关是灰的，先去应用信息页“允许受限设置”；与权限页同一个入口。
                    val intent = if (restricted && !BackgroundRunAccess.isAccessibilityServiceListed(context)) {
                        BackgroundRunAccess.appDetailsSettingsIntent(context)
                    } else {
                        BackgroundRunAccess.accessibilitySettingsIntent()
                    }
                    runCatching { context.startActivity(intent) }.onFailure { failure ->
                        Toast.makeText(
                            context,
                            resources.getString(
                                R.string.maple_phone_mode_open_failed,
                                failure.message ?: failure.javaClass.simpleName,
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
                endActions = {
                    StatusText(
                        text = stringResource(
                            when {
                                a11yReady -> R.string.maple_phone_mode_state_on
                                restricted -> R.string.maple_phone_mode_state_restricted
                                else -> R.string.maple_phone_mode_state_off
                            },
                        ),
                        tone = if (a11yReady) MapleTone.Positive else MapleTone.Warning,
                    )
                },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_mode_row_switch),
                summary = if (switchOn) null else stringResource(R.string.maple_phone_mode_switch_action),
                icon = Icons.Rounded.PhoneAndroid,
                enabled = !switchOn,
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            PhoneControlSettingsStore.update(context) { it.copy(enabled = true, consentAccepted = true) }
                        }
                    }
                },
                endActions = {
                    StatusText(
                        text = stringResource(
                            if (switchOn) R.string.maple_phone_mode_state_on else R.string.maple_phone_mode_state_off,
                        ),
                        tone = if (switchOn) MapleTone.Positive else MapleTone.Warning,
                    )
                },
            )
            MapleExpand(visible = screenMode == PhoneScreenMode.VIRTUAL) {
                Column {
                    onOpenVirtualSettings?.let { open ->
                        MapleArrowPreference(
                            title = stringResource(R.string.maple_virtual_title),
                            summary = stringResource(R.string.maple_virtual_manage_connections),
                            icon = Icons.Rounded.PictureInPictureAlt,
                            onClick = open,
                        )
                    }
                    if (!snapshot.active) MapleActionRow(
                        text = stringResource(R.string.maple_virtual_start),
                        icon = Icons.Rounded.PictureInPictureAlt,
                        enabled = !backend.starting,
                        onClick = {
                            writer.submit(write = {
                                Prefs.initLocal(context)
                                check(checkNotNull(Prefs.localAgentPreferences()).edit().putBoolean(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED, true).commit())
                                Prefs.reconcileAgentPreferences(io.github.mangi.eta.EtaApp.serviceInstance)
                            }, afterWrite = {
                                operationScope.launch(Dispatchers.IO) { VirtualDisplayController.ensureVirtualDisplay(context) }
                            })
                        },
                    )
                    MapleExpand(visible = backend.starting) {
                        MapleLoadingState(text = stringResource(R.string.maple_virtual_starting))
                    }
                    MapleExpand(visible = backend.error != null) {
                        MapleInlineError(message = backend.error.orEmpty())
                    }
                }
            }
            DialogActions(
                confirmText = stringResource(R.string.maple_phone_mode_confirm),
                confirmEnabled = a11yReady && switchOn && !backend.starting &&
                    (screenMode != PhoneScreenMode.VIRTUAL || snapshot.active),
                onCancel = onDismiss,
                onConfirm = {
                    writer.submit(
                        { PhoneControlSettingsStore.update(context) { it.copy(screenMode = screenMode) } },
                        afterWrite = { onReady(screenMode) },
                    )
                },
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
