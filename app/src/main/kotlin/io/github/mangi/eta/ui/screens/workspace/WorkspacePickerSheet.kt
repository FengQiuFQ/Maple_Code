package io.github.mangi.eta.ui.screens.workspace

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.data.workspace.WorkspaceFolder
import io.github.mangi.eta.data.workspace.WorkspaceProblem
import io.github.mangi.eta.data.workspace.WorkspaceSelectionException
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 工作区面板：查看当前工作区、切回 App 私有工作区、从最近列表切换，或用系统选择器选一个新文件夹。
 * 选择结果写入 [WorkspaceSelectionStore]，从下一次运行开始作为文件与终端工具的默认目录。
 */
@Composable
internal fun WorkspacePickerSheet(show: Boolean, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    val selection by WorkspaceSelectionStore.state.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<WorkspaceActionError?>(null) }
    val pageScope = rememberCoroutineScope()
    val writeScope = (context.applicationContext as? EtaApp)?.container?.applicationScope ?: pageScope
    val operations = remember { Mutex() }

    // 从系统设置授予权限回来后重新检查自选文件夹。
    LifecycleResumeEffect(show) {
        val refresh = if (show) pageScope.launch {
            operations.withLock { withContext(Dispatchers.IO) { WorkspaceSelectionStore.refresh() } }
        } else null
        onPauseOrDispose { refresh?.cancel() }
    }

    fun updateSelection(confirm: Boolean = true, action: () -> Unit) {
        writeScope.launch(start = CoroutineStart.UNDISPATCHED) {
            operations.withLock {
                try {
                    withContext(NonCancellable + Dispatchers.IO) { action() }
                    withContext(Dispatchers.Main) {
                        error = null
                        if (confirm) haptics.confirm()
                    }
                } catch (failure: WorkspaceSelectionException) {
                    withContext(Dispatchers.Main) {
                        error = WorkspaceActionError(failure.problem, failure.path)
                        haptics.reject()
                    }
                }
            }
        }
    }
    fun trySelect(path: String) = updateSelection { WorkspaceSelectionStore.select(path) }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            trySelect(WorkspaceSelectionStore.pathFromTreeUri(uri))
        } catch (failure: WorkspaceSelectionException) {
            error = WorkspaceActionError(failure.problem, failure.path)
            haptics.reject()
        }
    }
    val openAllFilesAccess: () -> Unit = {
        val packageUri = Uri.parse("package:${context.packageName}")
        try {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: ActivityNotFoundException) {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.maple_workspace_title),
        onDismissRequest = onDismissRequest,
        onDismissFinished = { error = null },
        insideMargin = androidx.compose.ui.unit.DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = innerPadding.calculateTopPadding())
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            SmallTitle(stringResource(R.string.maple_workspace_current))
            SettingsGroupCard {
                val unavailable = selection.unavailable
                BasicComponent(
                    title = if (selection.isDefault) {
                        stringResource(R.string.maple_home_workspace_default)
                    } else {
                        selection.current.displayName
                    },
                    summary = selection.current.path,
                    startAction = {
                        SettingsIcon(if (selection.isDefault) Icons.Rounded.FolderSpecial else Icons.Rounded.Folder)
                    },
                    endActions = {
                        StatusText(
                            text = stringResource(
                                if (unavailable == null) R.string.maple_workspace_in_use else R.string.maple_workspace_unavailable,
                            ),
                            tone = if (unavailable == null) MapleTone.Positive else MapleTone.Danger,
                        )
                    },
                )
                MapleExpand(visible = unavailable != null) {
                    Column {
                        MapleInlineError(message = unavailable?.let { problemText(it, selection.current.path) })
                        if (unavailable == WorkspaceProblem.NEEDS_ALL_FILES_ACCESS) {
                            BasicComponent(
                                title = stringResource(R.string.maple_workspace_grant_access),
                                startAction = { SettingsIcon(Icons.Rounded.FolderSpecial) },
                                onClick = openAllFilesAccess,
                            )
                        }
                    }
                }
            }

            SmallTitle(stringResource(R.string.maple_workspace_switch))
            SettingsGroupCard {
                BasicComponent(
                    title = stringResource(R.string.maple_workspace_pick_folder),
                    summary = stringResource(R.string.maple_workspace_pick_folder_summary),
                    startAction = { SettingsIcon(Icons.Rounded.CreateNewFolder) },
                    onClick = {
                        haptics.click()
                        error = null
                        try {
                            treeLauncher.launch(null)
                        } catch (_: ActivityNotFoundException) {
                            error = WorkspaceActionError(WorkspaceProblem.NOT_LOCAL_FOLDER, null)
                        }
                    },
                )
                if (!selection.isDefault) {
                    BasicComponent(
                        title = stringResource(R.string.maple_workspace_use_default),
                        summary = stringResource(R.string.maple_workspace_use_default_summary),
                        startAction = { SettingsIcon(Icons.Rounded.FolderSpecial) },
                        onClick = {
                            updateSelection { WorkspaceSelectionStore.useDefault() }
                        },
                    )
                }
                selection.recent.forEach { folder ->
                    RecentFolderRow(
                        folder = folder,
                        onSelect = { trySelect(folder.path) },
                        onForget = {
                            haptics.click()
                            updateSelection(confirm = false) { WorkspaceSelectionStore.forget(folder.path) }
                        },
                    )
                }
                val current = error
                MapleExpand(visible = current != null) {
                    Column {
                        MapleInlineError(message = current?.let { problemText(it.problem, it.path) })
                        if (current?.problem == WorkspaceProblem.NEEDS_ALL_FILES_ACCESS) {
                            BasicComponent(
                                title = stringResource(R.string.maple_workspace_grant_access),
                                startAction = { SettingsIcon(Icons.Rounded.FolderSpecial) },
                                onClick = openAllFilesAccess,
                                endActions = {
                                    current.path?.let { path ->
                                        MapleInlineButton(
                                            text = stringResource(R.string.maple_action_retry),
                                            onClick = { trySelect(path) },
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
            FooterHint(
                text = stringResource(R.string.maple_workspace_footer),
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
        }
    }
}

private data class WorkspaceActionError(val problem: WorkspaceProblem, val path: String?)

@Composable
private fun RecentFolderRow(folder: WorkspaceFolder, onSelect: () -> Unit, onForget: () -> Unit) {
    BasicComponent(
        title = folder.displayName,
        summary = folder.path,
        startAction = { SettingsIcon(Icons.Rounded.Folder) },
        onClick = onSelect,
        endActions = {
            IconButton(onClick = onForget) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.maple_workspace_forget),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        },
    )
}

@Composable
private fun problemText(problem: WorkspaceProblem, path: String?): String = when (problem) {
    WorkspaceProblem.NOT_LOCAL_FOLDER -> stringResource(R.string.maple_workspace_error_not_local)
    WorkspaceProblem.NEEDS_ALL_FILES_ACCESS -> stringResource(R.string.maple_workspace_error_needs_access)
    WorkspaceProblem.NOT_ACCESSIBLE -> stringResource(R.string.maple_workspace_error_not_accessible, path.orEmpty())
    WorkspaceProblem.BLOCKED -> stringResource(R.string.maple_workspace_error_blocked, path.orEmpty())
}
