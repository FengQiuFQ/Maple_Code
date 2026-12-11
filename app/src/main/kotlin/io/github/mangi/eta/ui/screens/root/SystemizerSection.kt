package io.github.mangi.eta.ui.screens.root

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.device.RootAccessState
import io.github.mangi.eta.agent.root.RootManagerInfo
import io.github.mangi.eta.agent.root.RootManagerKind
import io.github.mangi.eta.agent.root.SystemizerModuleState
import io.github.mangi.eta.agent.root.SystemizerPhase
import io.github.mangi.eta.agent.root.SystemizerState
import io.github.mangi.eta.agent.root.SystemizerStore
import io.github.mangi.eta.agent.root.SystemizerTarget
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 系统应用转换的状态：来自应用级 [SystemizerStore]，回到页面与 Root 状态变化时静默复查。
 */
@Composable
internal fun rememberSystemizerStates(root: RootAccessState): Map<SystemizerTarget, SystemizerState> {
    val context = LocalContext.current.applicationContext
    val states by SystemizerStore.states.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) SystemizerStore.refreshAll(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(root.status, root.isChecking) {
        if (!root.isChecking) SystemizerStore.refreshAll(context)
    }
    return states
}

/** 当前 Root 管理器的一行描述；KernelSU 附带元模块情况。 */
@Composable
internal fun rootManagerDescription(manager: RootManagerInfo): String {
    val version = manager.version.ifBlank { "" }
    return when {
        manager.kind == RootManagerKind.KERNELSU && manager.metamodule != null -> stringResource(
            R.string.maple_system_root_manager_metamodule,
            manager.kind.displayName,
            version,
            manager.metamodule,
        )
        manager.kind == RootManagerKind.KERNELSU -> stringResource(
            R.string.maple_system_root_manager_no_metamodule,
            manager.kind.displayName,
            version,
        )
        else -> stringResource(R.string.maple_system_root_manager_version, manager.kind.displayName, version)
    }.trim()
}

/** 一个转换目标：状态行、进度、失败原因与可执行动作。放在 `settingsGroup` 的卡片里。 */
@Composable
internal fun ColumnScope.SystemizerTargetBlock(
    target: SystemizerTarget,
    state: SystemizerState,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var showInstall by remember { mutableStateOf(false) }
    var showRemove by remember { mutableStateOf(false) }
    var showReboot by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var rebootError by remember { mutableStateOf<String?>(null) }

    // 从安装中落到结果时给一次触感：成功 confirm，失败 reject。
    var lastPhase by remember { mutableStateOf(state.phase) }
    LaunchedEffect(state.phase) {
        if (lastPhase == SystemizerPhase.INSTALLING || lastPhase == SystemizerPhase.BUILDING) {
            when (state.phase) {
                SystemizerPhase.PENDING_REBOOT -> haptics.confirm()
                SystemizerPhase.FAILED -> haptics.reject()
                else -> Unit
            }
        }
        lastPhase = state.phase
    }

    val appName = state.appLabel.ifBlank {
        if (target == SystemizerTarget.MAPLE_CODE) MapleBrand.APP_NAME else stringResource(R.string.maple_system_google_app)
    }
    val managerName = state.manager?.kind?.displayName.orEmpty()
    val (statusText, tone) = systemizerStatus(state)

    BasicComponent(
        title = stringResource(
            if (target == SystemizerTarget.MAPLE_CODE) R.string.maple_system_systemizer_self
            else R.string.maple_system_systemizer_google,
        ),
        summary = systemizerSummary(context, target, state, appName),
        startAction = {
            SettingsIcon(
                if (target == SystemizerTarget.MAPLE_CODE) Icons.Rounded.InstallMobile else Icons.Rounded.RecordVoiceOver,
            )
        },
        endActions = { StatusText(text = statusText, tone = tone) },
    )

    MapleExpand(visible = state.phase == SystemizerPhase.BUILDING || state.phase == SystemizerPhase.INSTALLING) {
        SystemizerProgress(state)
    }
    MapleInlineError(message = state.reason.takeIf { state.phase == SystemizerPhase.FAILED })
    MapleInlineError(message = rebootError)

    // 每个动作是卡片里完整的一行（图标 + 动词），与上面的状态行对齐，不再是左下角悬空的小按钮。
    val actions = systemizerActions(state)
    MapleExpand(visible = actions.isNotEmpty() || state.log.isNotBlank()) {
        Column(modifier = Modifier.fillMaxWidth().mapleAnimateContentSize()) {
            actions.forEach { action ->
                MapleActionRow(
                    text = stringResource(action.label),
                    icon = action.icon,
                    primary = action.primary,
                    enabled = !state.busy,
                    onClick = {
                        rebootError = null
                        when (action) {
                            SystemizerAction.INSTALL,
                            SystemizerAction.INSTALL_ANYWAY,
                            SystemizerAction.REINSTALL -> showInstall = true
                            SystemizerAction.REMOVE -> showRemove = true
                            SystemizerAction.REBOOT -> showReboot = true
                            SystemizerAction.AUTHORIZE -> RootAccess.request(context.applicationContext)
                            SystemizerAction.CHECK -> SystemizerStore.refresh(context, target, showProgress = true)
                        }
                    },
                )
            }
            if (state.log.isNotBlank()) {
                MapleActionRow(
                    text = stringResource(R.string.maple_system_systemizer_action_view_output),
                    icon = Icons.AutoMirrored.Rounded.Article,
                    onClick = { showLog = true },
                )
            }
        }
    }

    GlassDialog(
        show = showInstall,
        onDismissRequest = { showInstall = false },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_systemizer_install_title, appName),
        summary = stringResource(R.string.maple_system_systemizer_install_summary, appName, managerName),
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_system_systemizer_action_install),
            onCancel = { showInstall = false },
            onConfirm = {
                showInstall = false
                SystemizerStore.install(context, target)
            },
        )
    }
    GlassDialog(
        show = showRemove,
        onDismissRequest = { showRemove = false },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_systemizer_remove_title),
        summary = stringResource(R.string.maple_system_systemizer_remove_summary, appName),
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_system_systemizer_action_remove),
            onCancel = { showRemove = false },
            onConfirm = {
                showRemove = false
                SystemizerStore.remove(context, target)
            },
            destructive = true,
        )
    }
    GlassDialog(
        show = showReboot,
        onDismissRequest = { showReboot = false },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_systemizer_reboot_title),
        summary = stringResource(R.string.maple_system_systemizer_reboot_summary),
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_system_systemizer_action_reboot),
            onCancel = { showReboot = false },
            onConfirm = {
                showReboot = false
                scope.launch {
                    rebootError = SystemizerStore.reboot(context)?.let { reason ->
                        resources.getString(R.string.maple_system_reboot_failed, reason)
                    }
                }
            },
            destructive = true,
        )
    }
    SystemizerLogSheet(
        show = showLog,
        log = state.log,
        onDismiss = { showLog = false },
    )
}

private enum class SystemizerAction(val label: Int, val primary: Boolean, val icon: ImageVector) {
    INSTALL(R.string.maple_system_systemizer_action_install, true, Icons.Rounded.Download),
    INSTALL_ANYWAY(R.string.maple_system_systemizer_action_install_anyway, false, Icons.Rounded.Download),
    REINSTALL(R.string.maple_system_systemizer_action_reinstall, false, Icons.Rounded.Autorenew),
    REMOVE(R.string.maple_system_systemizer_action_remove, false, Icons.Rounded.DeleteOutline),
    REBOOT(R.string.maple_system_systemizer_action_reboot, true, Icons.Rounded.RestartAlt),
    AUTHORIZE(R.string.capability_root_request, true, Icons.Rounded.Key),
    CHECK(R.string.capability_root_refresh, false, Icons.Rounded.Refresh),
}

private fun systemizerActions(state: SystemizerState): List<SystemizerAction> = buildList {
    when (state.phase) {
        SystemizerPhase.READY -> add(SystemizerAction.INSTALL)
        SystemizerPhase.METAMODULE_MISSING -> {
            add(SystemizerAction.INSTALL_ANYWAY)
            add(SystemizerAction.CHECK)
        }
        SystemizerPhase.MODULE_NOT_MOUNTED -> {
            add(SystemizerAction.REINSTALL)
            add(SystemizerAction.REMOVE)
        }
        SystemizerPhase.PENDING_REBOOT -> {
            add(SystemizerAction.REBOOT)
            add(SystemizerAction.REMOVE)
        }
        SystemizerPhase.PENDING_REMOVAL -> add(SystemizerAction.REBOOT)
        SystemizerPhase.MODULE_DISABLED -> add(SystemizerAction.REMOVE)
        SystemizerPhase.ROOT_REQUIRED -> add(SystemizerAction.AUTHORIZE)
        SystemizerPhase.NO_MANAGER,
        SystemizerPhase.APP_MISSING -> add(SystemizerAction.CHECK)
        SystemizerPhase.FAILED -> {
            if (state.manager != null) add(SystemizerAction.INSTALL)
            add(SystemizerAction.CHECK)
        }
        SystemizerPhase.ALREADY_SYSTEM -> if (state.canRemove) add(SystemizerAction.REMOVE)
        SystemizerPhase.CHECKING,
        SystemizerPhase.BUILDING,
        SystemizerPhase.INSTALLING,
        SystemizerPhase.REMOVING -> Unit
    }
}

@Composable
private fun systemizerStatus(state: SystemizerState): Pair<String, MapleTone> = when (state.phase) {
    SystemizerPhase.CHECKING -> stringResource(R.string.maple_system_systemizer_status_checking) to MapleTone.Neutral
    SystemizerPhase.APP_MISSING -> stringResource(R.string.maple_system_systemizer_status_missing) to MapleTone.Neutral
    SystemizerPhase.ALREADY_SYSTEM -> if (state.moduleState == SystemizerModuleState.PENDING_REMOVAL) {
        stringResource(R.string.maple_system_systemizer_status_pending) to MapleTone.Warning
    } else {
        stringResource(R.string.maple_system_systemizer_status_system) to MapleTone.Positive
    }
    SystemizerPhase.ROOT_REQUIRED -> stringResource(R.string.maple_system_status_needs_root) to MapleTone.Warning
    SystemizerPhase.NO_MANAGER -> stringResource(R.string.maple_system_systemizer_status_unsupported) to MapleTone.Neutral
    SystemizerPhase.METAMODULE_MISSING -> stringResource(R.string.maple_system_systemizer_status_no_metamodule) to MapleTone.Warning
    SystemizerPhase.READY -> stringResource(R.string.maple_system_systemizer_status_user) to MapleTone.Neutral
    SystemizerPhase.BUILDING,
    SystemizerPhase.INSTALLING,
    SystemizerPhase.REMOVING -> stringResource(R.string.maple_system_systemizer_status_working) to MapleTone.Accent
    SystemizerPhase.PENDING_REBOOT,
    SystemizerPhase.PENDING_REMOVAL -> stringResource(R.string.maple_system_systemizer_status_pending) to MapleTone.Warning
    SystemizerPhase.MODULE_DISABLED -> stringResource(R.string.maple_system_systemizer_status_disabled) to MapleTone.Warning
    SystemizerPhase.MODULE_NOT_MOUNTED -> stringResource(R.string.maple_system_systemizer_status_user) to MapleTone.Warning
    SystemizerPhase.FAILED -> stringResource(R.string.maple_system_systemizer_status_failed) to MapleTone.Danger
}

@Composable
private fun systemizerSummary(
    context: Context,
    target: SystemizerTarget,
    state: SystemizerState,
    appName: String,
): String {
    val managerName = state.manager?.kind?.displayName.orEmpty()
    val base = when (state.phase) {
        SystemizerPhase.CHECKING -> stringResource(R.string.maple_system_systemizer_checking)
        SystemizerPhase.APP_MISSING -> stringResource(R.string.maple_system_systemizer_app_missing)
        SystemizerPhase.ALREADY_SYSTEM -> when (state.moduleState) {
            SystemizerModuleState.INSTALLED -> stringResource(R.string.maple_system_systemizer_already_system_module, appName)
            SystemizerModuleState.PENDING_REMOVAL -> stringResource(R.string.maple_system_systemizer_pending_removal)
            else -> stringResource(R.string.maple_system_systemizer_already_system, appName)
        }
        SystemizerPhase.ROOT_REQUIRED -> stringResource(R.string.maple_system_systemizer_root_required)
        SystemizerPhase.NO_MANAGER -> stringResource(R.string.maple_system_systemizer_no_manager)
        SystemizerPhase.METAMODULE_MISSING -> stringResource(
            R.string.maple_system_systemizer_metamodule_missing,
            state.manager?.version.orEmpty(),
            stringResource(
                if (state.manager?.kernelOverlay == true) R.string.maple_system_overlay_supported
                else R.string.maple_system_overlay_not_listed,
            ),
        )
        SystemizerPhase.READY -> stringResource(R.string.maple_system_systemizer_ready, managerName)
        SystemizerPhase.BUILDING -> stringResource(
            R.string.maple_system_systemizer_building,
            Formatter.formatShortFileSize(context, state.copiedBytes),
            Formatter.formatShortFileSize(context, state.totalBytes),
        )
        SystemizerPhase.INSTALLING -> stringResource(R.string.maple_system_systemizer_installing, managerName)
        SystemizerPhase.PENDING_REBOOT -> stringResource(R.string.maple_system_systemizer_pending_reboot, managerName, appName)
        SystemizerPhase.PENDING_REMOVAL -> stringResource(R.string.maple_system_systemizer_pending_removal)
        SystemizerPhase.MODULE_DISABLED -> stringResource(R.string.maple_system_systemizer_module_disabled, managerName)
        SystemizerPhase.MODULE_NOT_MOUNTED -> stringResource(R.string.maple_system_systemizer_not_mounted, appName)
        SystemizerPhase.REMOVING -> stringResource(R.string.maple_system_systemizer_removing)
        SystemizerPhase.FAILED -> stringResource(R.string.maple_system_systemizer_failed)
    }
    return if (target == SystemizerTarget.GOOGLE_APP) {
        base + "\n" + stringResource(R.string.maple_system_systemizer_google_note)
    } else {
        base
    }
}

@Composable
private fun SystemizerProgress(state: SystemizerState) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding)
            .padding(bottom = MapleDimens.IconEndPadding),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        val fraction = if (state.phase == SystemizerPhase.BUILDING && state.totalBytes > 0L) {
            (state.copiedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
        MapleCrossfade(state = fraction != null, modifier = Modifier.fillMaxWidth()) { determinate ->
            if (determinate) {
                val animated = animateMapleProgress(fraction ?: 1f)
                LinearProgressIndicator(progress = { animated.value }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        val lastLine = state.log.lineSequence().map(String::trim).lastOrNull { it.isNotEmpty() }
        MapleCrossfade(state = lastLine.orEmpty(), modifier = Modifier.fillMaxWidth()) { line ->
            if (line.isNotEmpty()) {
                Text(
                    text = line,
                    style = MiuixTheme.textStyles.footnote1,
                    fontFamily = FontFamily.Monospace,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 2,
                )
            }
        }
    }
}

/** 安装命令的真实输出，可复制。 */
@Composable
private fun SystemizerLogSheet(
    show: Boolean,
    log: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    GlassBottomSheet(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_systemizer_log_title),
        endAction = {
            MapleInlineButton(
                text = stringResource(R.string.maple_action_copy),
                enabled = log.isNotBlank(),
                onClick = { copyText(context, log) },
            )
        },
    ) { padding: PaddingValues ->
        Text(
            text = log.ifBlank { stringResource(R.string.maple_system_systemizer_log_empty) },
            style = MiuixTheme.textStyles.footnote1,
            fontFamily = FontFamily.Monospace,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState())
                .padding(padding),
        )
    }
}

internal fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(MapleBrand.APP_NAME, text))
    Toast.makeText(context.applicationContext, context.getString(R.string.maple_action_copied), Toast.LENGTH_SHORT).show()
}
