package io.github.mangi.eta.ui.screens.terminal

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.LinuxFileExplorer
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.plugin.PluginFileActions
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.files.FileInspectorCopyAction
import io.github.mangi.eta.ui.screens.files.FileInspectorExtractDialog
import io.github.mangi.eta.ui.screens.files.fileInspectorContent
import io.github.mangi.eta.ui.screens.files.rememberFileInspector
import io.github.mangi.eta.ui.screens.files.titleOrNull
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LinuxFilesScreen(
    context: Context,
    distribution: String,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit = {},
    initialFilePath: String? = null,
) {
    val appContext = context.applicationContext
    val linuxDistribution = remember(distribution) {
        LinuxDistribution.entries.firstOrNull { it.wireName == distribution }
    }
    var listAttempt by remember { mutableIntStateOf(0) }
    val environment by produceState<Pair<File?, Boolean>?>(null, appContext, linuxDistribution, listAttempt) {
        value = withContext(Dispatchers.IO) {
            val directory = linuxDistribution?.let { LinuxEnvironmentPaths.rootfsDir(appContext, it) }
            directory to (directory != null && LinuxEnvironmentPaths.rootfsReady(directory.absolutePath))
        }
    }
    val rootfsDir = environment?.first
    val installed = environment?.second == true

    val shellSupervisor = remember { ShellProcessSupervisor() }
    DisposableEffect(Unit) {
        onDispose { shellSupervisor.beginClosing() }
    }

    // 从工作区跳来时目录停在文件所在处，文件直接打开；返回时先回到这个目录。
    var currentPath by remember {
        mutableStateOf(initialFilePath?.substringBeforeLast('/', "")?.ifBlank { "/" } ?: "/")
    }
    var entries by remember { mutableStateOf<List<LinuxFileExplorer.Entry>?>(null) }
    var listError by remember { mutableStateOf<Int?>(null) }
    var openFilePath by remember { mutableStateOf(initialFilePath) }
    var fileResult by remember { mutableStateOf<LinuxFileExplorer.ReadResult?>(null) }
    // 重试只是让读取副作用重新执行一次，不改读取逻辑。
    var fileAttempt by remember { mutableIntStateOf(0) }
    val haptics = rememberMapleHaptics()
    val coroutineScope = rememberCoroutineScope()
    // 编辑态：草稿与已打开内容分开保存；保存成功后已打开内容换成草稿。
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val openText = fileResult as? LinuxFileExplorer.ReadResult.Text
    val dirty = editing && openText != null && draft != openText.content
    val inspectorEnvironment = remember(linuxDistribution, rootfsDir) {
        if (linuxDistribution != null && rootfsDir != null) LinuxFileInspector.Environment(linuxDistribution, rootfsDir) else null
    }
    // 二进制文件用检查器查看：识别类型、列出视图、在 Linux 环境里执行对应工具。
    val inspectedPath = openFilePath?.takeIf { fileResult == LinuxFileExplorer.ReadResult.Binary }
    val inspector = if (inspectedPath != null && inspectorEnvironment != null) {
        rememberFileInspector(inspectedPath, inspectorEnvironment, shellSupervisor)
    } else {
        null
    }

    LaunchedEffect(currentPath, linuxDistribution, rootfsDir, installed, listAttempt) {
        val dir = rootfsDir ?: return@LaunchedEffect
        if (!installed) return@LaunchedEffect
        entries = null
        listError = null
        val result = withContext(Dispatchers.IO) {
            LinuxFileExplorer.list(shellSupervisor, dir, currentPath)
        }
        when (result) {
            is LinuxFileExplorer.ListResult.Success -> entries = result.entries
            LinuxFileExplorer.ListResult.NotDirectory ->
                listError = R.string.linux_files_error_not_directory
            LinuxFileExplorer.ListResult.Unreadable,
            LinuxFileExplorer.ListResult.CommandFailed,
            LinuxFileExplorer.ListResult.NotInstalled ->
                listError = R.string.linux_files_error_unreadable
        }
    }

    LaunchedEffect(openFilePath, rootfsDir, fileAttempt) {
        val path = openFilePath ?: return@LaunchedEffect
        val dir = rootfsDir ?: return@LaunchedEffect
        fileResult = null
        fileResult = withContext(Dispatchers.IO) {
            LinuxFileExplorer.readText(shellSupervisor, dir, path)
        }
    }

    fun closeFile() {
        openFilePath = null
        fileResult = null
        editing = false
        saveError = null
    }

    fun leaveEditor() {
        editing = false
        saveError = null
        confirmDiscard = false
    }

    // 返回：有未保存修改时先确认；编辑中退回查看；检查器视图退回概览；查看中退回目录。
    fun handleBack() {
        when {
            dirty -> confirmDiscard = true
            inspector?.selectedView != null -> inspector.closeView()
            editing -> leaveEditor()
            openFilePath != null -> closeFile()
            else -> onBack()
        }
    }

    fun save() {
        val path = openFilePath ?: return
        val distributionValue = linuxDistribution ?: return
        val dir = rootfsDir ?: return
        val content = draft
        saving = true
        saveError = null
        coroutineScope.launch {
            val result = withContext(Dispatchers.IO) {
                LinuxFileExplorer.writeText(
                    supervisor = shellSupervisor,
                    environment = LinuxFileInspector.Environment(distributionValue, dir),
                    linuxPath = path,
                    content = content,
                )
            }
            saving = false
            when (result) {
                LinuxFileExplorer.WriteResult.Saved -> {
                    haptics.confirm()
                    fileResult = LinuxFileExplorer.ReadResult.Text(content = content, truncated = false)
                    leaveEditor()
                }
                else -> {
                    haptics.reject()
                    saveError = when (result) {
                        LinuxFileExplorer.WriteResult.ReadOnly -> context.getString(R.string.maple_files_save_read_only)
                        LinuxFileExplorer.WriteResult.NotFile -> context.getString(R.string.linux_files_error_not_file)
                        LinuxFileExplorer.WriteResult.NotInstalled -> context.getString(R.string.linux_files_not_installed)
                        LinuxFileExplorer.WriteResult.TooLarge -> context.getString(R.string.maple_files_save_too_large)
                        is LinuxFileExplorer.WriteResult.Failed -> result.message.ifBlank {
                            context.getString(R.string.maple_files_save_failed)
                        }
                        LinuxFileExplorer.WriteResult.Saved -> null
                    }
                }
            }
        }
    }

    val viewerBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = viewerBackState,
        isBackEnabled = openFilePath != null,
        onBackCompleted = { handleBack() },
    )

    ScaffoldPage(
        title = inspector?.titleOrNull()
            ?: stringResource(if (editing) R.string.maple_files_edit_title else R.string.linux_files_title),
        onBack = { handleBack() },
        actions = {
            if (openFilePath != null && !editing && openText != null && !openText.truncated) {
                TopBarActionButton(
                    icon = MapleIcons.Edit,
                    contentDescription = stringResource(R.string.action_edit),
                    onClick = {
                        draft = openText.content
                        saveError = null
                        editing = true
                    },
                )
            }
            inspector?.let { FileInspectorCopyAction(it) }
        },
        overlay = {
            inspector?.let { FileInspectorExtractDialog(it) }
            GlassDialog(
                show = confirmDiscard,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_files_discard_title),
                summary = stringResource(R.string.maple_files_discard_message),
                onDismissRequest = { confirmDiscard = false },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_files_discard_confirm),
                    destructive = true,
                    onCancel = { confirmDiscard = false },
                    onConfirm = { leaveEditor() },
                )
            }
        },
    ) {
        when {
            linuxDistribution == null -> {
                item(key = "invalid-distribution") {
                    ErrorMessage(stringResource(R.string.linux_files_invalid_distribution), modifier = mapleAnimateItem())
                }
            }
            environment == null -> {
                item(key = "loading-environment") {
                    MapleLoadingState(
                        text = stringResource(R.string.maple_state_loading),
                        modifier = mapleAnimateItem(),
                    )
                }
            }
            !installed -> {
                item(key = "not-installed") {
                    ListEmptyState(
                        title = stringResource(R.string.linux_files_not_installed),
                        summary = stringResource(R.string.maple_files_linux_missing_summary),
                        icon = Icons.Rounded.Terminal,
                        modifier = mapleAnimateItem(),
                        action = {
                            MapleInlineButton(
                                text = stringResource(R.string.maple_action_install),
                                onClick = { onNavigate(AppRoute.LinuxEnvironment) },
                                primary = true,
                            )
                        },
                    )
                }
            }
            openFilePath != null -> {
                item(key = "viewer-path") {
                    PathBar(openFilePath.orEmpty(), modifier = mapleAnimateItem())
                }
                if (!editing && (fileResult is LinuxFileExplorer.ReadResult.Text || fileResult == LinuxFileExplorer.ReadResult.Binary)) {
                    item(key = "viewer-plugin-actions") {
                        PluginFileActions(path = openFilePath.orEmpty(), modifier = mapleAnimateItem())
                    }
                }
                when (val result = fileResult) {
                    is LinuxFileExplorer.ReadResult.Text -> if (editing) {
                        item(key = "editor-field") {
                            FileTextEditor(
                                initial = result.content,
                                onChange = { draft = it },
                                enabled = !saving,
                                modifier = mapleAnimateItem(),
                            )
                        }
                        item(key = "editor-error") {
                            MapleInlineError(
                                message = saveError,
                                modifier = mapleAnimateItem().padding(horizontal = TextInset),
                            )
                        }
                        item(key = "editor-actions") {
                            Column(
                                modifier = mapleAnimateItem()
                                    .fillMaxWidth()
                                    .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.GroupSpacing),
                                verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                            ) {
                                MaplePrimaryButton(
                                    text = stringResource(R.string.action_save),
                                    onClick = { save() },
                                    enabled = !saving && dirty,
                                    loading = saving,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                MapleSecondaryButton(
                                    text = stringResource(R.string.action_cancel),
                                    onClick = { handleBack() },
                                    enabled = !saving,
                                )
                            }
                        }
                    } else {
                        if (result.truncated) {
                            item(key = "viewer-truncated") {
                                HintText(stringResource(R.string.linux_files_truncated_hint), modifier = mapleAnimateItem())
                            }
                        }
                        item(key = "viewer-content") {
                            SettingsGroupCard(modifier = mapleAnimateItem()) {
                                SelectionContainer {
                                    Text(
                                        text = result.content,
                                        style = MiuixTheme.textStyles.footnote1
                                            .copy(fontFamily = EtaMonospace),
                                        modifier = Modifier.padding(MapleDimens.CardContentPadding),
                                    )
                                }
                            }
                        }
                    }
                    LinuxFileExplorer.ReadResult.Binary -> if (inspector != null) {
                        fileInspectorContent(
                            state = inspector,
                            onOpenFile = { extracted ->
                                fileResult = null
                                openFilePath = extracted
                            },
                            onNavigate = onNavigate,
                        )
                    } else {
                        item(key = "viewer-binary") {
                            StateMessage(stringResource(R.string.linux_files_binary_hint), Icons.AutoMirrored.Rounded.InsertDriveFile, modifier = mapleAnimateItem())
                        }
                    }
                    LinuxFileExplorer.ReadResult.NotFile -> {
                        item(key = "viewer-not-file") {
                            ErrorMessage(stringResource(R.string.linux_files_error_not_file), modifier = mapleAnimateItem())
                        }
                    }
                    LinuxFileExplorer.ReadResult.Unreadable,
                    LinuxFileExplorer.ReadResult.CommandFailed,
                    LinuxFileExplorer.ReadResult.NotInstalled -> {
                        item(key = "viewer-error") {
                            ErrorMessage(
                                message = stringResource(R.string.linux_files_error_unreadable),
                                modifier = mapleAnimateItem(),
                                onRetry = { fileAttempt += 1 },
                            )
                        }
                    }
                    null -> item(key = "viewer-loading") { LoadingRow(modifier = mapleAnimateItem()) }
                }
            }
            else -> {
                item(key = "path-bar") {
                    PathBar(currentPath, modifier = mapleAnimateItem())
                }
                val currentEntries = entries
                if (currentEntries != null && listError == null) {
                    item(key = "directory-plugin-actions") {
                        PluginFileActions(path = currentPath, isDirectory = true, modifier = mapleAnimateItem())
                    }
                }
                val hasParent = currentPath != "/"
                if (hasParent) {
                    item(key = "..") {
                        FileRow(
                            name = "../",
                            isDir = true,
                            summary = null,
                            isFirst = true,
                            isLast = currentEntries.isNullOrEmpty() || listError != null,
                            onClick = {
                                haptics.click()
                                currentPath = currentPath.trimEnd('/')
                                    .substringBeforeLast('/')
                                    .ifBlank { "/" }
                            },
                            modifier = mapleAnimateItem(),
                        )
                    }
                }
                when {
                    listError != null -> {
                        item(key = "list-error") {
                            val errorRes = listError ?: R.string.linux_files_error_unreadable
                            // “不是目录”重读也不会变，只给可恢复的读取失败提供重试。
                            val retryable = errorRes != R.string.linux_files_error_not_directory
                            val retry: () -> Unit = { listAttempt += 1 }
                            ErrorMessage(
                                message = stringResource(errorRes),
                                modifier = mapleAnimateItem(),
                                onRetry = if (retryable) retry else null,
                            )
                        }
                    }
                    currentEntries == null -> {
                        item(key = "list-loading") { LoadingRow(modifier = mapleAnimateItem()) }
                    }
                    currentEntries.isEmpty() -> {
                        item(key = "list-empty") {
                            StateMessage(stringResource(R.string.linux_files_empty), Icons.Rounded.FolderOpen, modifier = mapleAnimateItem())
                        }
                    }
                    else -> {
                        itemsIndexed(currentEntries, key = { _, entry -> entry.name }) { index, entry ->
                            FileRow(
                                name = entry.name,
                                isDir = entry.isDir,
                                isFirst = index == 0 && !hasParent,
                                isLast = index == currentEntries.lastIndex,
                                summary = if (entry.isDir) {
                                    null
                                } else {
                                    Formatter.formatShortFileSize(appContext, entry.sizeBytes)
                                },
                                onClick = {
                                    haptics.click()
                                    val target = currentPath.trimEnd('/') + "/" + entry.name
                                    if (entry.isDir) {
                                        currentPath = target
                                    } else {
                                        openFilePath = target
                                    }
                                },
                                modifier = mapleAnimateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}

// 路径与提示文字和卡片内文字左对齐：页边距 + 卡片内边距。
private val TextInset = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding

@Composable
private fun PathBar(path: String, modifier: Modifier = Modifier) {
    Text(
        text = path,
        style = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier
            .padding(horizontal = TextInset)
            .padding(top = 4.dp, bottom = 8.dp),
    )
}

@Composable
private fun StateMessage(message: String, icon: ImageVector, modifier: Modifier = Modifier) {
    ListEmptyState(title = message, icon = icon, modifier = modifier)
}

@Composable
private fun ErrorMessage(message: String, modifier: Modifier = Modifier, onRetry: (() -> Unit)? = null) {
    MapleErrorState(message = message, modifier = modifier, onAction = onRetry)
}

@Composable
private fun LoadingRow(modifier: Modifier = Modifier) {
    MapleLoadingState(text = stringResource(R.string.maple_state_loading), modifier = modifier)
}

@Composable
private fun HintText(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier
            .padding(horizontal = TextInset)
            .padding(bottom = 8.dp),
    )
}

@Composable
private fun FileRow(
    name: String,
    isDir: Boolean,
    summary: String?,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon = if (isDir) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile
    PreferenceGroupItem(isFirst = isFirst, isLast = isLast, modifier = modifier) {
        BasicComponent(
            title = name,
            summary = summary,
            startAction = {
                SettingsIcon(
                    icon = icon,
                    tint = if (isDir) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
            onClick = onClick,
        )
    }
}

/** 文本编辑框：等宽字体，最少显示若干行；草稿交给调用方保存。 */
@Composable
private fun FileTextEditor(
    initial: String,
    onChange: (String) -> Unit,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val fieldState = rememberDraftTextFieldState(initial, onChange)
    TextField(
        state = fieldState,
        lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 12),
        enabled = enabled,
        textStyle = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal),
    )
}
