package io.github.mangi.eta.ui.screens.permissions

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AccessibilityProtectionClient
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.LOCAL_NETWORK_PERMISSION_ITEM_ID
import io.github.mangi.eta.ui.model.PermissionHealthAction
import io.github.mangi.eta.ui.model.PermissionHealthItemUi
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.screens.settings.rememberFrameworkPreferences
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.SwitchPreference

private data class AccessibilitySystemStatus(
    val accessibilityGranted: Boolean = false,
    val accessibilityProtectionEnabled: Boolean = false,
)

@Volatile
private var cachedAccessibilitySystemStatus: AccessibilitySystemStatus? = null

/** 顶部“无障碍与增强”组已经给出的项，下方健康列表不再重复。 */
private const val ROOT_ITEM_ID = "root"
private const val ACCESSIBILITY_ITEM_ID = "accessibility"
private val TopGroupItemIds = setOf(ROOT_ITEM_ID, ACCESSIBILITY_ITEM_ID)

/**
 * 权限页：上方是无障碍服务、强制保持无障碍与能力增强入口，下方是权限健康检查列表。
 * 列表由 PermissionHealthStore 提供；无障碍与框架状态在本页自行查询，回到前台时刷新。
 */
@Composable
fun PermissionHealthScreen(
    state: PermissionHealthUiState,
    onAction: (PermissionHealthAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val coroutineScope = rememberCoroutineScope()
    val enhancementHistory = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    val framework = rememberFrameworkPreferences(enhancementHistory)
    val frameworkPrefs = framework.prefs
    val showFrameworkRows = frameworkPrefs != null || framework.hasConnectedFramework

    // 无障碍状态走异步查询，避免首帧进入页面时在主线程触发同步 Binder IPC。
    var systemStatus by remember {
        mutableStateOf(cachedAccessibilitySystemStatus ?: AccessibilitySystemStatus())
    }
    var accessibilityProtectionPending by remember { mutableStateOf(false) }
    var statusRefreshJob by remember { mutableStateOf<Job?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val refreshSystemStatuses: () -> Unit = {
        statusRefreshJob?.cancel()
        statusRefreshJob = coroutineScope.launch {
            val snapshot = withContext(Dispatchers.IO) {
                AccessibilitySystemStatus(
                    accessibilityGranted = BackgroundRunAccess.isAccessibilityServiceEnabled(context),
                    accessibilityProtectionEnabled = AccessibilityProtectionClient.isEnabled(context),
                )
            }
            cachedAccessibilitySystemStatus = snapshot
            systemStatus = snapshot
        }
    }
    LaunchedEffect(Unit) {
        refreshSystemStatuses()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshSystemStatuses()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val onAccessibilityProtectionToggle: (Boolean) -> Unit = { enabled ->
        if (!accessibilityProtectionPending) {
            accessibilityProtectionPending = true
            statusRefreshJob?.cancel()
            AccessibilityProtectionClient.setEnabled(
                context = context,
                enabled = enabled,
            ) { result ->
                accessibilityProtectionPending = false
                val updated = systemStatus.copy(
                    accessibilityProtectionEnabled = result.enabled,
                )
                cachedAccessibilitySystemStatus = updated
                systemStatus = updated
                refreshSystemStatuses()
                val failureMessage = when (result.status) {
                    AccessibilityProtectionClient.ControlStatus.APPLIED -> null
                    AccessibilityProtectionClient.ControlStatus.UNAVAILABLE ->
                        resources.getString(R.string.accessibility_protection_unavailable)
                    AccessibilityProtectionClient.ControlStatus.REJECTED ->
                        resources.getString(R.string.accessibility_protection_rejected)
                }
                if (failureMessage != null) {
                    Toast.makeText(
                        context.applicationContext,
                        failureMessage,
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        }
    }

    val accessibilityEnabled = systemStatus.accessibilityGranted
    val rootItem = state.items.firstOrNull { it.id == ROOT_ITEM_ID }
    val healthItems = state.items.filterNot { it.id in TopGroupItemIds }

    ScaffoldPage(
        title = stringResource(R.string.ui_permission_health_3048bb),
        onBack = { onAction(PermissionHealthAction.NavigateBack) },
        modifier = modifier,
    ) {
        settingsGroup(
            key = "permission_enhance",
            titleRes = R.string.maple_settings_permissions_group_enhance,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.ui_accessibility_enhancement_tools_8fd257),
                icon = Icons.Rounded.AccessibilityNew,
                endActions = {
                    StatusText(
                        text = stringResource(
                            if (accessibilityEnabled) R.string.status_enabled else R.string.status_disabled,
                        ),
                        tone = if (accessibilityEnabled) MapleTone.Neutral else MapleTone.Accent,
                    )
                },
                onClick = { onAction(PermissionHealthAction.OpenItemAction(ACCESSIBILITY_ITEM_ID)) },
            )
            // 强制保持无障碍依赖框架：从未连上过框架时不出现，暂时断开时保留但不可改。
            MapleExpand(visible = showFrameworkRows) {
                val enforceEnabled = frameworkPrefs != null && !accessibilityProtectionPending
                SwitchPreference(
                    title = stringResource(R.string.ui_enforce_accessibility_55e838),
                    checked = systemStatus.accessibilityProtectionEnabled,
                    onCheckedChange = onAccessibilityProtectionToggle,
                    startAction = {
                        SettingsIcon(icon = Icons.Rounded.Lock, enabled = enforceEnabled)
                    },
                    enabled = enforceEnabled,
                )
            }
            MapleArrowPreference(
                title = stringResource(R.string.capability_enhancements),
                icon = Icons.Rounded.AdminPanelSettings,
                endActions = {
                    rootItem?.let { item ->
                        StatusText(text = item.status.label(), tone = item.status.tone())
                    }
                },
                onClick = { onAction(PermissionHealthAction.OpenItemAction(ROOT_ITEM_ID)) },
            )
        }

        settingsGroup(
            key = "permission_items",
            titleRes = R.string.ui_permissions_and_status_35f368,
        ) {
            // 健康检查在后台线程完成，首次进入时列表为空：先给加载态，结果回来后整体过渡。
            MapleCrossfade(
                state = healthItems.isEmpty(),
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { loading ->
                if (loading) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        healthItems.forEach { item ->
                            PermissionItemRow(
                                item = item,
                                onActionClick = { onAction(PermissionHealthAction.OpenItemAction(item.id)) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionItemRow(
    item: PermissionHealthItemUi,
    onActionClick: () -> Unit,
) {
    MapleArrowPreference(
        title = item.title,
        summary = item.summary.takeIf { it.isNotBlank() },
        icon = permissionItemIcon(item.id),
        endActions = {
            StatusText(text = item.status.label(), tone = item.status.tone())
        },
        onClick = onActionClick,
    )
}

private fun permissionItemIcon(id: String): ImageVector = when (id) {
    "background" -> Icons.Rounded.Bolt
    "overlay" -> Icons.Rounded.Layers
    "app_list" -> Icons.Rounded.Apps
    LOCAL_NETWORK_PERMISSION_ITEM_ID -> Icons.Rounded.Wifi
    "calendar" -> Icons.Rounded.CalendarMonth
    "notification_policy" -> Icons.Rounded.Tune
    "location" -> Icons.Rounded.LocationOn
    "notification_history" -> Icons.AutoMirrored.Rounded.Notes
    "usage_access" -> Icons.Rounded.Insights
    ACCESSIBILITY_ITEM_ID -> Icons.Rounded.AccessibilityNew
    "notifications" -> Icons.Rounded.Notifications
    else -> Icons.Rounded.Security
}
