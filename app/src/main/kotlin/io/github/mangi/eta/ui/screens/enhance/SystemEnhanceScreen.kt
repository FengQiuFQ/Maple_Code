package io.github.mangi.eta.ui.screens.enhance

import android.content.SharedPreferences
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PersonSearch
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessState
import io.github.mangi.eta.agent.device.isValidSuPath
import io.github.mangi.eta.agent.device.RootAccessStatus
import io.github.mangi.eta.agent.root.SystemizerPhase
import io.github.mangi.eta.agent.root.SystemizerState
import io.github.mangi.eta.agent.root.SystemizerTarget
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.AgentSystemEnhanceAction
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.root.SystemizerTargetBlock
import io.github.mangi.eta.ui.screens.root.rememberSystemizerStates
import io.github.mangi.eta.ui.screens.root.rootManagerDescription
import io.github.mangi.eta.ui.screens.settings.SwitchPref
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import io.github.mangi.eta.ui.state.rememberDeviceCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField

@Volatile
private var cachedVirtualDisplayEnabled: Boolean? = null

/** Root 页里 Root 授权的展示状态。PARTIAL 表示已授权但真实检查发现部分能力不可用。 */
private enum class RootUiStatus { CHECKING, GRANTED, PARTIAL, NOT_GRANTED, DENIED, TIMED_OUT, UNAVAILABLE }

/**
 * Root 与系统增强：Root 授权的真实状态、Root 解锁的能力及其当前可用性、系统应用转换，
 * 以及框架连接。各行状态都来自实时检查：su 探测、Root 管理器探测、包信息与本地开关。
 */
@Composable
fun SystemEnhanceScreen(
    onAction: (AgentSystemEnhanceAction) -> Unit,
    modifier: Modifier = Modifier,
    onNavigate: (AppRoute) -> Unit = {},
) {
    val context = LocalContext.current
    val capabilities = rememberDeviceCapabilities()
    val root = capabilities.root
    val systemizer = rememberSystemizerStates(root)
    val selfState = systemizer[SystemizerTarget.MAPLE_CODE] ?: SystemizerState()
    val googleState = systemizer[SystemizerTarget.GOOGLE_APP] ?: SystemizerState()
    val partialReason = partialReason(root, selfState)
    val rootStatus = rootUiStatus(root, partialReason != null)
    val canRequestRoot = !root.isGranted && (
        root.suPresent ||
            root.status == RootAccessStatus.DENIED ||
            root.status == RootAccessStatus.TIMED_OUT ||
            root.status == RootAccessStatus.NOT_GRANTED
        )
    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val history = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    val linux = rememberLinuxBackendState(root.isGranted)
    val virtualDisplayOn by produceState(
        initialValue = cachedVirtualDisplayEnabled
            ?: Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED),
        agentPrefs,
    ) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED) changes.trySend(Unit)
        }
        agentPrefs?.registerOnSharedPreferenceChangeListener(listener)
        try {
            changes.trySend(Unit)
            for (ignored in changes) {
                val current = withContext(Dispatchers.IO) { Prefs.isEnabled(Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED) }
                cachedVirtualDisplayEnabled = current
                value = current
            }
        } finally {
            agentPrefs?.unregisterOnSharedPreferenceChangeListener(listener)
            changes.close()
        }
    }

    val customSuPath by RootAccess.customSuPath.collectAsStateWithLifecycle()
    var showSuPathDialog by remember { mutableStateOf(false) }

    ScaffoldPage(
        title = stringResource(R.string.capability_enhancements),
        onBack = { onAction(AgentSystemEnhanceAction.NavigateBack) },
        modifier = modifier,
        overlay = {
            SuPathDialog(
                show = showSuPathDialog,
                current = customSuPath,
                onDismiss = { showSuPathDialog = false },
                onSave = { path ->
                    showSuPathDialog = false
                    RootAccess.setCustomSuPath(context.applicationContext, path)
                },
            )
        },
    ) {
        settingsGroup(
            key = "enhance_access",
            titleRes = R.string.maple_settings_enhance_group_access,
        ) {
            BasicComponent(
                title = stringResource(R.string.maple_settings_root_title),
                summary = rootSummary(rootStatus, partialReason),
                startAction = { SettingsIcon(Icons.Rounded.AdminPanelSettings) },
                endActions = {
                    StatusText(
                        text = stringResource(rootStatusLabel(rootStatus)),
                        tone = rootStatusTone(rootStatus),
                    )
                },
            )
            // 授权 / 重新检测单独成行：不再和状态文字挤在一行，摘要也不被压成三行。
            // 授权检查进行中时这一行转圈并暂停点按，结果回来后摘要随之更新。
            MapleActionRow(
                text = stringResource(
                    if (canRequestRoot) R.string.capability_root_request else R.string.capability_root_refresh,
                ),
                icon = if (canRequestRoot) Icons.Rounded.Key else Icons.Rounded.Refresh,
                primary = canRequestRoot,
                loading = root.isChecking,
                onClick = {
                    onAction(
                        if (canRequestRoot) AgentSystemEnhanceAction.RequestRoot
                        else AgentSystemEnhanceAction.RefreshRoot,
                    )
                },
            )
            // 部分 Root 方案的 su 不在默认路径（或被隐藏），可以指定 su 的绝对路径；所有 Root 进程都用它启动。
            MapleArrowPreference(
                title = stringResource(R.string.maple_root_su_path_title),
                summary = customSuPath ?: stringResource(R.string.maple_root_su_path_auto),
                icon = Icons.Rounded.Code,
                enabled = !root.isChecking,
                onClick = { showSuPathDialog = true },
            )
            BasicComponent(
                title = stringResource(R.string.maple_system_root_manager),
                summary = when {
                    !root.isGranted -> stringResource(R.string.maple_system_root_manager_needs_root)
                    selfState.manager != null -> rootManagerDescription(selfState.manager)
                    selfState.phase == SystemizerPhase.CHECKING -> stringResource(R.string.maple_system_root_manager_checking)
                    selfState.phase == SystemizerPhase.FAILED -> selfState.reason
                    else -> stringResource(R.string.maple_system_root_manager_none)
                },
                startAction = { SettingsIcon(Icons.Rounded.Extension) },
            )
            BasicComponent(
                title = stringResource(R.string.capability_xposed_service),
                summary = stringResource(
                    if (capabilities.xposedConnected) R.string.capability_xposed_connected
                    else R.string.capability_xposed_disconnected,
                ),
                startAction = { SettingsIcon(Icons.Rounded.Hub) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            if (capabilities.xposedConnected) R.string.status_enabled else R.string.status_disabled,
                        ),
                        tone = if (capabilities.xposedConnected) MapleTone.Positive else MapleTone.Neutral,
                    )
                },
            )
            BasicComponent(
                title = stringResource(R.string.capability_xposed_help),
                summary = stringResource(R.string.capability_xposed_help_summary),
                startAction = { SettingsIcon(Icons.Rounded.Info) },
            )
        }

        settingsGroup(
            key = "enhance_root_features",
            titleRes = R.string.capability_root_features,
        ) {
            // MIUIX Switch 自带切换触感，这里不再额外触发。
            SwitchPref(
                context = context,
                prefs = agentPrefs,
                title = stringResource(R.string.maple_system_feature_personal_data),
                key = Prefs.Keys.AGENT_DEVICE_SENSITIVE_READ_TOOLS,
                icon = Icons.Rounded.PersonSearch,
                summary = stringResource(
                    if (root.isGranted) R.string.maple_system_feature_personal_data_granted
                    else R.string.maple_system_feature_personal_data_needs_root,
                ),
                history = history,
            )
            // 虚拟屏开关只在 设置 › 工具与运行环境 一处；这里只显示后端可用性与当前开关状态。
            val virtualDisplayBackend = root.isGranted || capabilities.xposedConnected
            BasicComponent(
                title = stringResource(R.string.maple_system_feature_virtual_display),
                summary = stringResource(
                    when {
                        root.isGranted -> R.string.maple_system_feature_virtual_display_root
                        capabilities.xposedConnected -> R.string.maple_system_feature_virtual_display_framework
                        else -> R.string.maple_system_feature_virtual_display_missing
                    },
                ),
                startAction = { SettingsIcon(Icons.Rounded.PictureInPictureAlt) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            when {
                                !virtualDisplayBackend -> R.string.maple_system_status_unavailable
                                virtualDisplayOn -> R.string.status_enabled
                                else -> R.string.status_disabled
                            },
                        ),
                        tone = when {
                            !virtualDisplayBackend -> MapleTone.Warning
                            virtualDisplayOn -> MapleTone.Positive
                            else -> MapleTone.Neutral
                        },
                    )
                },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_feature_chroot),
                summary = stringResource(
                    when {
                        !root.isGranted -> R.string.maple_system_feature_chroot_needs_root
                        linux.chroot && linux.ready -> R.string.maple_system_feature_chroot_in_use
                        linux.chroot -> R.string.maple_system_feature_chroot_not_installed
                        else -> R.string.maple_system_feature_chroot_proot
                    },
                ),
                icon = Icons.Rounded.Terminal,
                onClick = { onNavigate(AppRoute.LinuxEnvironment) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            when {
                                !root.isGranted -> R.string.maple_system_status_needs_root
                                linux.chroot && linux.ready -> R.string.maple_system_status_in_use
                                else -> R.string.maple_system_status_available
                            },
                        ),
                        tone = when {
                            !root.isGranted -> MapleTone.Warning
                            linux.chroot && linux.ready -> MapleTone.Positive
                            else -> MapleTone.Accent
                        },
                    )
                },
            )
            BasicComponent(
                title = stringResource(R.string.capability_root_device),
                summary = stringResource(R.string.capability_root_device_summary),
                startAction = { SettingsIcon(Icons.Rounded.Smartphone) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            if (root.isGranted) R.string.maple_system_status_available
                            else R.string.maple_system_status_needs_root,
                        ),
                        tone = if (root.isGranted) MapleTone.Positive else MapleTone.Warning,
                    )
                },
            )
        }

        settingsGroup(
            key = "enhance_systemizer",
            titleRes = R.string.maple_system_group_systemizer,
        ) {
            SystemizerTargetBlock(target = SystemizerTarget.MAPLE_CODE, state = selfState)
            SystemizerTargetBlock(target = SystemizerTarget.GOOGLE_APP, state = googleState)
        }

        settingsGroup(
            key = "enhance_hook_features",
            titleRes = R.string.capability_system_features,
        ) {
            BasicComponent(
                title = stringResource(R.string.capability_hook_google),
                summary = stringResource(R.string.capability_hook_google_summary),
                startAction = { SettingsIcon(Icons.Rounded.Search) },
            )
            BasicComponent(
                title = stringResource(R.string.capability_hook_accessibility),
                summary = stringResource(R.string.capability_hook_accessibility_summary),
                startAction = { SettingsIcon(Icons.Rounded.AccessibilityNew) },
            )
        }
    }
}

private data class LinuxBackendState(val chroot: Boolean, val ready: Boolean)

/** 当前发行版选用的执行方式，以及该方式下的环境是否已安装（读 rootfs 就绪标记）。 */
@Composable
private fun rememberLinuxBackendState(rootGranted: Boolean): LinuxBackendState {
    val context = LocalContext.current.applicationContext
    val selectedFlow = remember(context) { LinuxEnvironmentSettingsRepository.selectedFlow(context) }
    val distribution by selectedFlow.collectAsStateWithLifecycle(
        initialValue = LinuxEnvironmentSettingsRepository.current(context),
    )
    val backendFlow = remember(context, distribution) {
        LinuxEnvironmentSettingsRepository.backendFlow(context, distribution)
    }
    val backend by backendFlow.collectAsStateWithLifecycle(
        initialValue = LinuxEnvironmentSettingsRepository.backend(context, distribution),
    )
    val ready by produceState(initialValue = false, context, distribution, backend, rootGranted) {
        value = withContext(Dispatchers.IO) {
            LinuxEnvironmentPaths.rootfsReady(
                LinuxEnvironmentPaths.rootfsDir(context, distribution, backend).absolutePath,
            ) || (
                backend == LinuxExecutionBackend.CHROOT &&
                    LinuxEnvironmentPaths.rootfsReady(
                        LinuxEnvironmentPaths.legacyRootfsDir(context, distribution).absolutePath,
                    )
                )
        }
    }
    return LinuxBackendState(chroot = backend == LinuxExecutionBackend.CHROOT, ready = ready)
}

/** 已授权时，Root 管理器探测给出的真实缺口；没有缺口返回 null。 */
private fun partialReason(root: RootAccessState, self: SystemizerState): Int? {
    if (!root.isGranted || self.rootStatus != RootAccessStatus.GRANTED) return null
    val manager = self.manager
    return when {
        manager == null -> R.string.maple_system_partial_no_manager
        manager.needsMetamodule -> R.string.maple_system_partial_no_metamodule
        else -> null
    }
}

private fun rootUiStatus(root: RootAccessState, partial: Boolean): RootUiStatus = when {
    root.isChecking || root.status == RootAccessStatus.UNKNOWN -> RootUiStatus.CHECKING
    root.status == RootAccessStatus.GRANTED -> if (partial) RootUiStatus.PARTIAL else RootUiStatus.GRANTED
    root.status == RootAccessStatus.DENIED -> RootUiStatus.DENIED
    root.status == RootAccessStatus.TIMED_OUT -> RootUiStatus.TIMED_OUT
    root.status == RootAccessStatus.UNAVAILABLE -> RootUiStatus.UNAVAILABLE
    else -> RootUiStatus.NOT_GRANTED
}

@Composable
private fun rootSummary(status: RootUiStatus, partialReason: Int?): String = when (status) {
    RootUiStatus.CHECKING -> stringResource(R.string.capability_root_checking)
    RootUiStatus.GRANTED -> stringResource(R.string.maple_system_root_summary_granted)
    RootUiStatus.PARTIAL -> stringResource(
        R.string.maple_system_root_summary_partial,
        stringResource(partialReason ?: R.string.maple_system_partial_no_manager),
    )
    RootUiStatus.NOT_GRANTED -> stringResource(R.string.maple_system_root_summary_not_granted)
    RootUiStatus.DENIED -> stringResource(R.string.maple_system_root_summary_denied)
    RootUiStatus.TIMED_OUT -> stringResource(R.string.maple_system_root_summary_timed_out)
    RootUiStatus.UNAVAILABLE -> stringResource(R.string.maple_system_root_summary_unavailable)
}

private fun rootStatusLabel(status: RootUiStatus): Int = when (status) {
    RootUiStatus.CHECKING -> R.string.maple_system_root_status_checking
    RootUiStatus.GRANTED -> R.string.maple_system_root_status_granted
    RootUiStatus.PARTIAL -> R.string.maple_system_root_status_partial
    RootUiStatus.NOT_GRANTED -> R.string.maple_system_root_status_not_granted
    RootUiStatus.DENIED -> R.string.maple_system_root_status_denied
    RootUiStatus.TIMED_OUT -> R.string.maple_system_root_status_timed_out
    RootUiStatus.UNAVAILABLE -> R.string.maple_system_root_status_unavailable
}

private fun rootStatusTone(status: RootUiStatus): MapleTone = when (status) {
    RootUiStatus.CHECKING -> MapleTone.Neutral
    RootUiStatus.GRANTED -> MapleTone.Positive
    RootUiStatus.PARTIAL, RootUiStatus.TIMED_OUT, RootUiStatus.NOT_GRANTED -> MapleTone.Warning
    RootUiStatus.DENIED -> MapleTone.Danger
    RootUiStatus.UNAVAILABLE -> MapleTone.Neutral
}

/** 编辑自定义 su 路径：留空恢复自动查找；保存后按显式申请重新检测 Root。 */
@Composable
private fun SuPathDialog(
    show: Boolean,
    current: String?,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    val fieldState = rememberTextFieldState()
    LaunchedEffect(show) {
        if (show) fieldState.setTextAndPlaceCursorAtEnd(current.orEmpty())
    }
    val text = fieldState.text.toString().trim()
    val valid = text.isEmpty() || isValidSuPath(text)
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_root_su_path_title),
        summary = stringResource(R.string.maple_root_su_path_dialog_summary),
        onDismissRequest = onDismiss,
    ) {
        Column {
            GlassTextField(
                state = fieldState,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.ui_absolute_path_9ac6fc),
                useLabelAsPlaceholder = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            if (!valid) {
                MapleInlineError(
                    message = stringResource(R.string.maple_root_su_path_invalid),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (current != null) {
                MapleActionRow(
                    text = stringResource(R.string.maple_root_su_path_reset),
                    icon = Icons.Rounded.Refresh,
                    onClick = { onSave(null) },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            DialogActions(
                confirmText = stringResource(R.string.maple_root_su_path_save),
                confirmEnabled = valid && text != current.orEmpty(),
                onCancel = onDismiss,
                onConfirm = { onSave(text.ifEmpty { null }) },
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}
