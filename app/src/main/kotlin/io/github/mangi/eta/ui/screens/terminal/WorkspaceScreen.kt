package io.github.mangi.eta.ui.screens.terminal

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.AgentFileReferenceGateway
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import io.github.mangi.eta.agent.terminal.WorkspaceStorageStatus
import io.github.mangi.eta.agent.terminal.files.FileToolException
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.state.WorkspaceEntry
import io.github.mangi.eta.ui.state.WorkspaceFileStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.NoSuchFileException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 工作区与文件：私有工作区与公共存储（所有文件访问权限）的真实状态、授权入口，
 * 以及逐个文件给出结果的导入与导出。状态在回到本页时重新读取。
 * 点按文件在 Linux 文件页的文件检查器里打开（/workspace 下同一个文件）；Linux 环境未安装时说明状态并给出安装入口。
 */
@Composable
internal fun WorkspaceScreen(onBack: () -> Unit, onNavigate: (AppRoute) -> Unit = {}, openPath: String? = null) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val store = remember(context.applicationContext) { WorkspaceFileStore(context) }
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var path by rememberSaveable { mutableStateOf("") }
    var pendingExport by rememberSaveable { mutableStateOf<String?>(null) }
    var entries by remember { mutableStateOf<List<WorkspaceEntry>?>(null) }
    var listError by remember { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var progress by remember { mutableStateOf<TransferProgress?>(null) }
    var report by remember { mutableStateOf<TransferReport?>(null) }
    var storage by remember { mutableStateOf<WorkspaceStorageStatus?>(null) }
    var publicAccess by remember { mutableStateOf<Boolean?>(null) }
    var accessRequest by remember { mutableIntStateOf(0) }
    var accessError by remember { mutableStateOf<String?>(null) }
    /** Linux 环境未安装时，点按的文件名；非空时弹出说明与安装入口。 */
    var linuxMissingFor by remember { mutableStateOf<String?>(null) }
    var initialPathHandled by rememberSaveable { mutableStateOf(openPath == null) }
    val busy = progress != null

    val refreshAccess: () -> Unit = { accessRequest++ }
    LaunchedEffect(accessRequest) {
        val (allowed, status) = withContext(Dispatchers.IO) {
            Environment.isExternalStorageManager() to TerminalPrivateStorage.workspaceStatus(context.filesDir)
        }
        publicAccess = allowed
        storage = status
    }
    val accessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshAccess()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshAccess()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun publish(next: TransferReport) {
        report = next
        if (next.failed > 0) haptics.reject() else haptics.confirm()
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val results = mutableListOf<TransferResult>()
            try {
                uris.forEachIndexed { index, uri ->
                    val name = withContext(Dispatchers.IO) { displayName(context, uri) }
                    progress = TransferProgress(index, uris.size, name)
                    results += withContext(Dispatchers.IO) { importOne(context, uri, name) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                progress = null
            }
            val imported = results.count { it.ok }
            if (imported > 0) path = "imports"
            revision++
            publish(
                TransferReport(
                    title = when {
                        imported == results.size -> resources.getQuantityString(
                            R.plurals.maple_system_workspace_imported_all, imported, imported,
                        )
                        imported == 0 -> resources.getString(R.string.maple_system_workspace_imported_none)
                        else -> resources.getString(R.string.maple_system_workspace_imported_partial, imported, results.size)
                    },
                    results = results,
                ),
            )
        }
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val source = pendingExport
        pendingExport = null
        if (uri == null || source == null) return@rememberLauncherForActivityResult
        val name = source.substringAfterLast('/')
        scope.launch {
            progress = TransferProgress(0, 1, name, exporting = true)
            val result = try {
                store.exportFile(source, uri)
                TransferResult(name, ok = true, detail = resources.getString(R.string.maple_system_workspace_export_done))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // 导出失败时删掉已经建立的半成品文件，结果里说明原因。
                val removed = withContext(Dispatchers.IO) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)
                }
                val reason = exportFailureReason(context, failure)
                TransferResult(
                    name,
                    ok = false,
                    detail = if (removed) resources.getString(R.string.maple_system_workspace_export_removed, reason) else reason,
                )
            } finally {
                progress = null
            }
            publish(
                TransferReport(
                    title = resources.getString(
                        if (result.ok) R.string.maple_system_workspace_exported else R.string.maple_system_workspace_export_failed,
                    ),
                    results = listOf(result),
                ),
            )
        }
    }
    LaunchedEffect(path) { entries = null }
    LaunchedEffect(path, revision) {
        listError = null
        try {
            entries = store.list(path)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            entries = null
            listError = listFailureReason(context, failure)
        }
    }
    val onOpenPublicAccess: () -> Unit = {
        accessError = null
        val packageUri = Uri.parse("package:${context.packageName}")
        val attempts = listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, packageUri),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        )
        var failure: Exception? = null
        val opened = attempts.any { intent ->
            try {
                accessLauncher.launch(intent)
                true
            } catch (error: ActivityNotFoundException) {
                failure = error
                false
            } catch (error: SecurityException) {
                failure = error
                false
            }
        }
        if (!opened) {
            haptics.reject()
            accessError = resources.getString(
                R.string.maple_system_workspace_access_open_failed,
                failure?.message?.takeIf { it.isNotBlank() } ?: resources.getString(R.string.maple_system_reason_io_unknown),
            )
        }
    }

    fun startExport(entry: WorkspaceEntry) {
        pendingExport = entry.path
        exportLauncher.launch(entry.name)
    }

    // 文件检查器在当前所选的 Linux 环境里读取 /workspace；只有 proot 环境的 /workspace 就是这里的私有工作区，
    // chroot 环境挂载的是另一处目录，此时点按仍是导出。
    fun openInInspector(entry: WorkspaceEntry) {
        scope.launch {
            val (distribution, ready, backend) = withContext(Dispatchers.IO) {
                val selected = LinuxEnvironmentSettingsRepository.current(context)
                val rootfs = LinuxEnvironmentPaths.rootfsDir(context, selected).absolutePath
                Triple(selected, LinuxEnvironmentPaths.rootfsReady(rootfs), LinuxEnvironmentPaths.backendOf(rootfs))
            }
            when {
                !ready -> linuxMissingFor = entry.name
                backend == LinuxExecutionBackend.PROOT -> onNavigate(
                    AppRoute.LinuxFiles(
                        distribution = distribution.wireName,
                        openPath = "${TerminalRuntime.LINUX_WORKSPACE_PATH}/${entry.path}",
                    ),
                )
                else -> startExport(entry)
            }
        }
    }

    LaunchedEffect(openPath, revision) {
        val requested = openPath ?: return@LaunchedEffect
        if (initialPathHandled) return@LaunchedEffect
        try {
            val parent = requested.substringBeforeLast('/', "")
            // Use the same resolved-path and symlink checks as a user opening a listed entry.
            val entry = store.list(parent).firstOrNull { it.path == requested }
                ?: throw NoSuchFileException(requested)
            path = if (entry.directory) entry.path else parent
            initialPathHandled = true
            if (!entry.directory) openInInspector(entry)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            listError = listFailureReason(context, failure)
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.capability_workspace),
        onBack = onBack,
        overlay = {
            GlassDialog(
                show = linuxMissingFor != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.linux_files_not_installed),
                summary = stringResource(R.string.maple_files_workspace_linux_missing, linuxMissingFor.orEmpty()),
                onDismissRequest = { linuxMissingFor = null },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_action_install),
                    onCancel = { linuxMissingFor = null },
                    onConfirm = {
                        linuxMissingFor = null
                        onNavigate(AppRoute.LinuxEnvironment)
                    },
                )
            }
        },
    ) {
        settingsGroup(
            key = "workspace_storage",
            titleRes = R.string.maple_system_workspace_group_storage,
        ) {
            val status = storage
            BasicComponent(
                title = stringResource(R.string.capability_workspace_private),
                summary = when {
                    status == null -> stringResource(R.string.capability_workspace_private_summary)
                    !status.available -> stringResource(R.string.maple_system_workspace_private_unavailable, status.path)
                    status.writableBytes == null -> stringResource(R.string.maple_system_workspace_private_path, status.path)
                    else -> stringResource(
                        R.string.maple_system_workspace_private_space,
                        status.path,
                        Formatter.formatShortFileSize(context, status.writableBytes),
                    )
                },
                startAction = { SettingsIcon(Icons.Rounded.Lock) },
                endActions = {
                    StatusText(
                        text = stringResource(
                            when {
                                status == null -> R.string.maple_state_loading
                                status.available -> R.string.maple_system_status_available
                                else -> R.string.maple_system_status_unavailable
                            },
                        ),
                        tone = when {
                            status == null -> MapleTone.Neutral
                            status.available -> MapleTone.Positive
                            else -> MapleTone.Danger
                        },
                    )
                },
            )
            MapleArrowPreference(
                title = stringResource(R.string.capability_workspace_public),
                summary = stringResource(
                    when (publicAccess) {
                        true -> R.string.maple_system_workspace_public_granted_summary
                        false -> R.string.maple_system_workspace_public_denied_summary
                        null -> R.string.maple_state_loading
                    },
                ),
                icon = Icons.Rounded.FolderShared,
                endActions = {
                    StatusText(
                        text = stringResource(
                            when (publicAccess) {
                                true -> R.string.maple_system_status_granted
                                false -> R.string.maple_system_status_not_granted
                                null -> R.string.maple_state_loading
                            },
                        ),
                        tone = when (publicAccess) {
                            true -> MapleTone.Positive
                            false -> MapleTone.Warning
                            null -> MapleTone.Neutral
                        },
                    )
                },
                onClick = onOpenPublicAccess,
            )
            MapleInlineError(message = accessError)
        }

        settingsGroup(
            key = "workspace_transfer",
            titleRes = R.string.maple_system_workspace_group_transfer,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.capability_workspace_import),
                summary = stringResource(R.string.maple_system_workspace_import_summary),
                icon = Icons.Rounded.UploadFile,
                enabled = !busy,
                onClick = { importLauncher.launch(arrayOf("*/*")) },
            )
            MapleExpand(visible = progress != null) {
                val current = progress
                if (current != null) Column {
                    val fraction by animateMapleProgress(current.fraction)
                    MapleLoadingState(
                        text = if (current.exporting) {
                            stringResource(R.string.maple_system_workspace_exporting, current.name)
                        } else {
                            stringResource(R.string.maple_system_workspace_importing, current.index + 1, current.total, current.name)
                        },
                    )
                    if (!current.exporting && current.total > 1) {
                        LinearProgressIndicator(
                            progress = { fraction },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MapleDimens.CardContentPadding)
                                .padding(bottom = MapleDimens.CardContentPadding),
                        )
                    }
                }
            }
        }

        report?.let { current ->
            item(key = "transfer_report") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    BasicComponent(
                        title = current.title,
                        endActions = {
                            IconButton(onClick = { report = null }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    modifier = Modifier.size(18.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                )
                            }
                        },
                    )
                    current.results.forEach { result ->
                        BasicComponent(
                            title = result.name,
                            summary = result.detail,
                            endActions = {
                                StatusText(
                                    text = stringResource(
                                        if (result.ok) R.string.maple_system_workspace_result_ok
                                        else R.string.maple_system_workspace_result_failed,
                                    ),
                                    tone = if (result.ok) MapleTone.Positive else MapleTone.Danger,
                                )
                            },
                        )
                    }
                }
            }
        }

        item(key = "path") {
            val sectionText = if (path.isBlank()) stringResource(R.string.capability_workspace_files) else path
            MapleCrossfade(state = sectionText) { SmallTitle(it) }
        }
        val currentEntries = entries
        val currentError = listError
        val hasParent = path.isNotBlank()
        if (hasParent) {
            item(key = "parent") {
                PreferenceGroupItem(
                    isFirst = true,
                    isLast = currentEntries.isNullOrEmpty(),
                    modifier = mapleAnimateItem(),
                ) {
                    ArrowPreference(
                        title = stringResource(R.string.capability_workspace_parent),
                        startAction = {
                            SettingsIcon(
                                icon = Icons.Rounded.FolderOpen,
                                tint = MiuixTheme.colorScheme.primary,
                            )
                        },
                        onClick = {
                            haptics.click()
                            path = path.substringBeforeLast('/', "")
                        },
                    )
                }
            }
        }
        when {
            currentError != null -> item(key = "error") {
                MapleErrorState(
                    message = currentError,
                    title = stringResource(R.string.maple_system_workspace_list_failed),
                    actionText = stringResource(R.string.maple_action_retry),
                    onAction = { revision++ },
                    modifier = mapleAnimateItem(),
                )
            }
            currentEntries == null -> item(key = "loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_state_loading),
                    modifier = mapleAnimateItem(),
                )
            }
            currentEntries.isEmpty() -> item(key = "empty") {
                ListEmptyState(
                    title = stringResource(R.string.capability_workspace_empty),
                    summary = stringResource(R.string.capability_workspace_empty_summary),
                    icon = Icons.Rounded.FolderOpen,
                    modifier = mapleAnimateItem(),
                )
            }
            else -> itemsIndexed(currentEntries, key = { _, entry -> entry.path }) { index, entry ->
                val summary = if (entry.directory) stringResource(R.string.capability_workspace_directory)
                else stringResource(
                    R.string.maple_files_workspace_open_summary,
                    Formatter.formatShortFileSize(context, entry.size),
                )
                val icon = if (entry.directory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile
                val onEntryClick: () -> Unit = {
                    haptics.click()
                    if (entry.directory) {
                        path = entry.path
                    } else {
                        openInInspector(entry)
                    }
                }
                PreferenceGroupItem(
                    isFirst = index == 0 && !hasParent,
                    isLast = index == currentEntries.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    ArrowPreference(
                        title = entry.name,
                        summary = summary,
                        startAction = {
                            SettingsIcon(
                                icon = icon,
                                tint = if (entry.directory) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantActions,
                            )
                        },
                        endActions = {
                            // 文件名与大小占满整行，导出用行尾图标，不再挤一个文字按钮。
                            if (!entry.directory) {
                                MapleRowIconButton(
                                    icon = Icons.Rounded.IosShare,
                                    contentDescription = stringResource(R.string.action_export),
                                    onClick = { startExport(entry) },
                                    enabled = !busy,
                                )
                            }
                        },
                        enabled = !busy,
                        onClick = onEntryClick,
                    )
                }
            }
        }
    }
}

private data class TransferProgress(
    val index: Int,
    val total: Int,
    val name: String,
    val exporting: Boolean = false,
) {
    val fraction: Float get() = if (total <= 0) 0f else index.toFloat() / total
}

private data class TransferResult(val name: String, val ok: Boolean, val detail: String)

private data class TransferReport(val title: String, val results: List<TransferResult>) {
    val failed: Int get() = results.count { !it.ok }
}

/** 文档提供方给出的文件名与大小；查询失败时退回 Uri 的最后一段。 */
private fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "?" }

private fun declaredSize(context: Context, uri: Uri): Long? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
    }
}.getOrNull()?.takeIf { it >= 0L }

/** 导入单个文档并给出这一个文件的真实结果。阻塞执行，调用方放在 IO 线程。 */
private fun importOne(context: Context, uri: Uri, name: String): TransferResult {
    return when (val resolution = AgentFileReferenceGateway.importDocumentUri(context, uri)) {
        is AgentFileReferenceGateway.Resolution.Success -> {
            val workspace = TerminalPrivateStorage.workspace(context.filesDir).absolutePath
            val stored = resolution.reference.absolutePath.removePrefix(workspace).trimStart(File.separatorChar)
            TransferResult(name, ok = true, detail = context.getString(R.string.maple_system_workspace_import_done, stored))
        }
        is AgentFileReferenceGateway.Resolution.Failure -> {
            val detail = when (resolution.error) {
                AgentFileReferenceGateway.Error.InsufficientStorage -> {
                    val free = TerminalPrivateStorage.workspaceStatus(context.filesDir).writableBytes
                    val size = declaredSize(context, uri)
                    when {
                        size != null && free != null -> context.getString(
                            R.string.maple_system_workspace_import_too_large,
                            Formatter.formatShortFileSize(context, size),
                            Formatter.formatShortFileSize(context, free),
                        )
                        free != null -> context.getString(
                            R.string.maple_system_workspace_import_no_space,
                            Formatter.formatShortFileSize(context, free),
                        )
                        else -> context.getString(R.string.maple_system_workspace_import_no_space_unknown)
                    }
                }
                AgentFileReferenceGateway.Error.AccessDenied ->
                    context.getString(R.string.maple_system_workspace_import_denied)
                else -> context.getString(R.string.maple_system_workspace_import_failed)
            }
            TransferResult(name, ok = false, detail = detail)
        }
    }
}

/** 把导出异常换成本地说明；系统给出的 I/O 原因原样保留，内部代码一律不外露。 */
private fun exportFailureReason(context: Context, failure: Exception): String = when {
    failure is SecurityException -> context.getString(R.string.maple_system_workspace_export_denied)
    failure is NoSuchFileException -> context.getString(R.string.maple_system_workspace_export_missing)
    failure is FileNotFoundException -> context.getString(R.string.maple_system_workspace_export_destination)
    failure.message == "EXPORT_UNAVAILABLE" -> context.getString(R.string.maple_system_workspace_export_destination)
    failure.message == "WORKSPACE_NOT_FILE" -> context.getString(R.string.maple_system_workspace_export_not_file)
    failure.message == "WORKSPACE_FILE_CHANGED" -> context.getString(R.string.maple_system_workspace_export_changed)
    failure.message == "WORKSPACE_PATH_OUTSIDE_ROOT" -> context.getString(R.string.maple_system_workspace_export_outside)
    failure is FileToolException -> context.getString(R.string.maple_system_workspace_export_read_failed)
    failure is IOException && !failure.message.isNullOrBlank() -> failure.message!!
    else -> context.getString(R.string.maple_system_workspace_export_read_failed)
}

private fun listFailureReason(context: Context, failure: Exception): String = when {
    failure.message == "WORKSPACE_DIRECTORY_UNAVAILABLE" -> context.getString(R.string.maple_system_workspace_list_no_directory)
    failure.message == "WORKSPACE_PATH_OUTSIDE_ROOT" -> context.getString(R.string.maple_system_workspace_export_outside)
    failure is SecurityException -> context.getString(R.string.maple_system_workspace_export_denied)
    failure is NoSuchFileException -> context.getString(R.string.maple_system_workspace_list_missing)
    failure is FileToolException -> context.getString(R.string.maple_system_workspace_list_read_failed)
    failure is IOException && !failure.message.isNullOrBlank() -> failure.message!!
    else -> context.getString(R.string.maple_system_workspace_list_read_failed)
}
