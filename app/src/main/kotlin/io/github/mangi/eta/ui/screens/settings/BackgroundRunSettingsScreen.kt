package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.Intent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.permissions.BackgroundRunAccess
import io.github.mangi.eta.ui.screens.permissions.tone
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 权限页里与保活相关、在本页列入清单的项。 */
private const val BATTERY_ITEM_ID = "background"
private const val NOTIFICATIONS_ITEM_ID = "notifications"
private const val NOTIFICATION_LISTENER_ITEM_ID = "notification_history"
private const val ACCESSIBILITY_ITEM_ID = "accessibility"

/**
 * 后台运行：电池优化豁免、厂商自启动、厂商耗电管理（Root + 支持的机型）、执行通知、
 * 通知使用权、无障碍服务与运行时屏幕常亮。
 *
 * 与权限页重合的几项（电池优化、执行通知、通知使用权、无障碍）读 [permissionState] 里同一份状态，
 * 点按走同一个 [onOpenPermission]；自启动与厂商耗电管理只在本页出现，状态在本页查询，回到前台时重新读取。
 */
@Composable
internal fun BackgroundRunSettingsScreen(
    context: Context,
    permissionState: PermissionHealthUiState,
    onOpenPermission: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val enhancementHistory = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val rootState by RootAccess.state.collectAsStateWithLifecycle()
    val vendorPowerControlAvailable = BackgroundRunAccess.isVendorPowerControlAvailable(rootState.isGranted)

    /** 本机能打开的自启动管理页面；null 表示还在查询，为空表示没有找到，点按时改开应用详情。 */
    var autoStartIntents by remember { mutableStateOf<List<Intent>?>(null) }
    var vendorPending by remember { mutableStateOf(false) }
    var vendorError by remember { mutableStateOf<String?>(null) }
    var autoStartNote by remember { mutableStateOf<String?>(null) }
    val refreshStatus: () -> Unit = {
        coroutineScope.launch {
            autoStartIntents = withContext(Dispatchers.IO) {
                BackgroundRunAccess.autoStartIntents(context)
            }
        }
    }
    LaunchedEffect(Unit) {
        refreshStatus()
    }
    // 自启动页面列表回到本页时重新读取；权限项由应用级 PermissionHealthStore 在回到前台时刷新。
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val openVendorPowerControl: () -> Unit = {
        if (!vendorPending) {
            vendorPending = true
            vendorError = null
            coroutineScope.launch {
                val failure = withContext(Dispatchers.IO) {
                    runCatching { BackgroundRunAccess.openVendorPowerControl(context) }
                        .getOrElse { error ->
                            error.message?.takeIf { it.isNotBlank() }
                                ?: context.getString(R.string.maple_system_reason_io_unknown)
                        }
                }
                vendorPending = false
                vendorError = failure
                if (failure != null) haptics.reject()
            }
        }
    }
    // 自启动页面因机型而异：依次尝试已知页面，都打不开时改开应用详情，并在行下如实说明结果。
    val openAutoStart: (List<Intent>) -> Unit = { candidates ->
        autoStartNote = when (
            val result = BackgroundRunAccess.openFirst(
                context,
                candidates,
                listOf(BackgroundRunAccess.appDetailsIntent(context)),
            )
        ) {
            BackgroundRunAccess.OpenResult.Opened -> null
            BackgroundRunAccess.OpenResult.OpenedFallback ->
                if (candidates.isEmpty()) null
                else context.getString(R.string.maple_system_keep_alive_opened_app_details)
            is BackgroundRunAccess.OpenResult.Failed -> {
                haptics.reject()
                context.getString(R.string.maple_system_keep_alive_open_failed, result.reason)
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_route_background_run),
        onBack = onBack,
    ) {
        settingsGroup(
            key = "background_keep_alive",
            titleRes = R.string.maple_settings_background_group_keep_alive,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_battery_optimization),
                summary = stringResource(R.string.maple_settings_battery_optimization_summary),
                icon = Icons.Rounded.Bolt,
                endActions = { PermissionItemStatus(permissionState, BATTERY_ITEM_ID) },
                onClick = { onOpenPermission(BATTERY_ITEM_ID) },
            )
            val autoStartPages = autoStartIntents
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_keep_alive_auto_start),
                summary = stringResource(
                    when {
                        autoStartPages == null -> R.string.maple_system_keep_alive_auto_start_checking
                        autoStartPages.isEmpty() -> R.string.maple_system_keep_alive_auto_start_fallback
                        else -> R.string.maple_system_keep_alive_auto_start_summary
                    },
                ),
                icon = Icons.Rounded.RestartAlt,
                enabled = autoStartPages != null,
                endActions = {
                    StatusText(
                        text = stringResource(
                            if (autoStartPages == null) R.string.maple_state_loading
                            else R.string.maple_system_keep_alive_not_reported,
                        ),
                        tone = MapleTone.Neutral,
                    )
                },
                onClick = { openAutoStart(autoStartPages.orEmpty()) },
            )
            MapleInlineError(message = autoStartNote)
            MapleExpand(visible = vendorPowerControlAvailable) {
                MapleArrowPreference(
                    title = stringResource(R.string.maple_settings_vendor_background),
                    summary = stringResource(R.string.maple_settings_vendor_background_summary),
                    icon = Icons.Rounded.Smartphone,
                    enabled = !vendorPending,
                    onClick = openVendorPowerControl,
                )
            }
            MapleInlineError(message = vendorError)
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_execution_notification),
                summary = stringResource(R.string.maple_settings_execution_notification_summary),
                icon = Icons.Rounded.Notifications,
                endActions = { PermissionItemStatus(permissionState, NOTIFICATIONS_ITEM_ID) },
                onClick = { onOpenPermission(NOTIFICATIONS_ITEM_ID) },
            )
        }

        settingsGroup(
            key = "background_services",
            titleRes = R.string.maple_system_keep_alive_group_services,
        ) {
            // 与权限页同名、同图标、同状态、同跳转：这两项属于权限页，这里只列入保活清单。
            MapleArrowPreference(
                title = stringResource(R.string.state_notice_of_use_rights_1ae29a),
                summary = stringResource(R.string.maple_system_keep_alive_notification_listener_summary),
                icon = Icons.AutoMirrored.Rounded.Notes,
                endActions = { PermissionItemStatus(permissionState, NOTIFICATION_LISTENER_ITEM_ID) },
                onClick = { onOpenPermission(NOTIFICATION_LISTENER_ITEM_ID) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.ui_accessibility_enhancement_tools_8fd257),
                summary = stringResource(R.string.maple_system_keep_alive_accessibility_summary),
                icon = Icons.Rounded.AccessibilityNew,
                endActions = { PermissionItemStatus(permissionState, ACCESSIBILITY_ITEM_ID) },
                onClick = { onOpenPermission(ACCESSIBILITY_ITEM_ID) },
            )
        }

        settingsGroup(
            key = "background_screen",
            titleRes = R.string.maple_settings_background_group_screen,
        ) {
            SwitchPref(
                context = context,
                prefs = agentPrefs,
                title = stringResource(R.string.settings_keep_screen_on),
                key = Prefs.Keys.AGENT_KEEP_SCREEN_ON_ENABLED,
                icon = Icons.Rounded.BrightnessHigh,
                history = enhancementHistory,
            )
        }
    }
}

/** 行尾状态：与权限页同一项的状态文字与色调；健康检查首次返回前显示“加载中”。 */
@Composable
private fun PermissionItemStatus(state: PermissionHealthUiState, itemId: String) {
    val item = state.items.firstOrNull { it.id == itemId }
    if (item == null) {
        StatusText(text = stringResource(R.string.maple_state_loading), tone = MapleTone.Neutral)
    } else {
        StatusText(text = item.status.label(), tone = item.status.tone())
    }
}
