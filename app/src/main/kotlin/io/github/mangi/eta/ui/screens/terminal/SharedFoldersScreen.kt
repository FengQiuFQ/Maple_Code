package io.github.mangi.eta.ui.screens.terminal

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.linux.AlpineEnvironmentPaths
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.linux.LinuxEnvironmentPaths
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMount
import io.github.mangi.eta.agent.terminal.linux.SharedFolderMounts
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.TerminalEnvironment
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.terminal.runOneShotShell
import io.github.mangi.eta.agent.terminal.shellQuote
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SharedFoldersScreen(
    context: Context,
    onBack: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val shellSupervisor = remember { ShellProcessSupervisor() }
    DisposableEffect(Unit) {
        onDispose { shellSupervisor.beginClosing() }
    }
    var rootfsPaths by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadedMounts by remember { mutableStateOf<List<SharedFolderMount>?>(null) }
    val mounts = loadedMounts.orEmpty()
    LaunchedEffect(context.applicationContext) {
        val (paths, currentMounts) = withContext(Dispatchers.IO) {
            listOf(
                AlpineEnvironmentPaths.rootfsDir(context.applicationContext).absolutePath,
                LinuxEnvironmentPaths.rootfsDir(context.applicationContext, LinuxDistribution.DEBIAN).absolutePath,
            ) to SharedFolderMounts.current()
        }
        rootfsPaths = paths
        loadedMounts = currentMounts
    }
    var sourceExists by remember { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var showPicker by remember { mutableStateOf(false) }
    var pickerSession by remember { mutableIntStateOf(0) }
    var removeTarget by remember { mutableStateOf<SharedFolderMount?>(null) }
    var retainedRemoveTarget by remember { mutableStateOf<SharedFolderMount?>(null) }
    if (removeTarget != null) retainedRemoveTarget = removeTarget
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val haptics = rememberMapleHaptics()
    val publicAccessLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        coroutineScope.launch {
            if (withContext(Dispatchers.IO) { Environment.isExternalStorageManager() }) {
                pickerSession += 1
                showPicker = true
            } else {
                notice = context.getString(R.string.capability_workspace_public_denied)
            }
        }
    }

    LaunchedEffect(mounts) {
        sourceExists = if (mounts.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
            probeSources(shellSupervisor, mounts)
        }
    }

    val onAddMountClick: () -> Unit = {
        coroutineScope.launch {
            if (withContext(Dispatchers.IO) { TerminalRuntime.rootAvailable || Environment.isExternalStorageManager() }) {
                pickerSession += 1
                showPicker = true
            } else {
                try {
                    publicAccessLauncher.launch(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:${context.packageName}"),
                        ),
                    )
                } catch (_: android.content.ActivityNotFoundException) {
                    notice = context.getString(R.string.capability_workspace_public_denied)
                }
            }
        }
    }
    val onConfirmPicker: (String, String) -> Unit = { source, name ->
        if (!saving) {
            saving = true
            val updated = mounts + SharedFolderMount(name = name, sourcePath = source)
            coroutineScope.launch {
                try {
                    if (withContext(Dispatchers.IO) { SharedFolderMounts.save(updated) }) {
                        haptics.confirm()
                        loadedMounts = updated
                        showPicker = false
                    } else {
                        haptics.reject()
                        notice = context.getString(R.string.shared_folders_error_save)
                    }
                } finally {
                    saving = false
                }
            }
        }
    }
    val activeRemoveTarget = removeTarget ?: retainedRemoveTarget
    val onConfirmRemove: (SharedFolderMount) -> Unit = { target ->
        if (!saving) {
            saving = true
            val updated = mounts.filterNot { it.name == target.name }
            coroutineScope.launch {
                try {
                    if (withContext(Dispatchers.IO) { SharedFolderMounts.save(updated) }) {
                        loadedMounts = updated
                        removeTarget = null
                        coroutineScope.launch(Dispatchers.IO) {
                            runOneShotShell(
                                processSupervisor = shellSupervisor,
                                identity = TerminalRuntime.defaultIdentity(TerminalEnvironment.ANDROID),
                                command = "rmdir " +
                                    shellQuote("${SharedFolderMounts.ANDROID_MOUNTS_ROOT}/${target.name}") +
                                    " 2>/dev/null",
                                timeoutSeconds = 10,
                            )
                        }
                    } else {
                        notice = context.getString(R.string.shared_folders_error_save)
                        removeTarget = null
                    }
                } finally {
                    saving = false
                }
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.shared_folders_title),
        onBack = onBack,
        overlay = {
            SharedFolderPickerDialog(
                show = showPicker,
                session = pickerSession,
                context = context,
                supervisor = shellSupervisor,
                existing = mounts,
                extraForbiddenRoots = rootfsPaths,
                saving = saving,
                onDismiss = { showPicker = false },
                onConfirm = onConfirmPicker,
            )
            GlassDialog(
                show = removeTarget != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.shared_folders_remove_title),
                summary = activeRemoveTarget?.let { target ->
                    stringResource(R.string.shared_folders_remove_message, target.name, target.sourcePath)
                },
                onDismissRequest = { removeTarget = null },
                onDismissFinished = { if (removeTarget == null) retainedRemoveTarget = null },
            ) {
                DialogActions(
                    confirmText = stringResource(if (saving) R.string.ui_misc_saving else R.string.action_delete),
                    destructive = true,
                    confirmEnabled = activeRemoveTarget != null && !saving,
                    onCancel = { removeTarget = null },
                    onConfirm = { activeRemoveTarget?.let(onConfirmRemove) },
                )
            }
        },
    ) {
        item(key = "mounts-card") {
            // 增删挂载时卡片高度平滑过渡。
            SettingsGroupCard(
                modifier = Modifier
                    .padding(top = 8.dp)
                    .mapleAnimateContentSize(),
            ) {
                if (loadedMounts == null) {
                    MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                }
                MapleExpand(visible = loadedMounts != null && mounts.isEmpty()) {
                    BasicComponent(
                        title = stringResource(R.string.shared_folders_empty),
                        summary = stringResource(R.string.shared_folders_entry_summary),
                    )
                }
                mounts.forEach { mount ->
                    // probeSources 按挂载名回报结果（挂载名经过校验，不含空白）。
                    val missing = sourceExists[mount.name] == false
                    BasicComponent(
                        title = mount.name,
                        summary = buildString {
                            append(mount.sourcePath)
                            append("\n")
                            append(
                                context.getString(
                                    R.string.shared_folders_mount_point,
                                    "${SharedFolderMounts.LINUX_MOUNTS_ROOT}/${mount.name}",
                                ),
                            )
                            if (missing) {
                                append(" · ")
                                append(context.getString(R.string.shared_folders_source_missing))
                            }
                        },
                        summaryColor = BasicComponentDefaults.summaryColor(
                            color = if (missing) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        ),
                        endActions = {
                            IconButton(
                                enabled = !saving,
                                onClick = {
                                    haptics.click()
                                    removeTarget = mount
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_delete),
                                    modifier = Modifier.size(20.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                )
                            }
                        },
                    )
                }
                BasicComponent(
                    title = stringResource(R.string.shared_folders_add),
                    enabled = loadedMounts != null && !saving,
                    titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.primary),
                    startAction = {
                        SettingsIcon(icon = Icons.Rounded.Add, tint = MiuixTheme.colorScheme.primary)
                    },
                    onClick = {
                        haptics.click()
                        onAddMountClick()
                    },
                )
            }
        }
        notice?.let { message ->
            item(key = "notice-card") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    BasicComponent(
                        title = message,
                        titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                        endActions = {
                            IconButton(
                                onClick = {
                                    haptics.click()
                                    notice = null
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.action_close),
                                    modifier = Modifier.size(18.dp),
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                )
                            }
                        },
                    )
                }
            }
        }
        item(key = "footer-note") {
            Text(
                text = stringResource(R.string.shared_folders_footer),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = mapleAnimateItem()
                    .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding),
            )
        }
    }
}

@Composable
private fun SharedFolderPickerDialog(
    show: Boolean,
    session: Int,
    context: Context,
    supervisor: ShellProcessSupervisor,
    existing: List<SharedFolderMount>,
    extraForbiddenRoots: List<String>,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (sourcePath: String, name: String) -> Unit,
) {
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.shared_folders_picker_title),
        onDismissRequest = onDismiss,
    ) {
        key(session) {
            SharedFolderPickerBody(
                show = show,
                context = context,
                supervisor = supervisor,
                existing = existing,
                extraForbiddenRoots = extraForbiddenRoots,
                saving = saving,
                onDismiss = onDismiss,
                onConfirm = onConfirm,
            )
        }
    }
}

@Composable
private fun SharedFolderPickerBody(
    show: Boolean,
    context: Context,
    supervisor: ShellProcessSupervisor,
    existing: List<SharedFolderMount>,
    extraForbiddenRoots: List<String>,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (sourcePath: String, name: String) -> Unit,
) {
    var path by remember { mutableStateOf("/sdcard") }
    val pathInputState = remember { TextFieldState("/sdcard") }
    var entries by remember { mutableStateOf<List<String>?>(null) }
    var browseError by remember { mutableStateOf<String?>(null) }
    var nameInput by remember { mutableStateOf("sdcard") }
    var nameTouched by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    val haptics = rememberMapleHaptics()

    val nameState = rememberDraftTextFieldState(nameInput) {
        nameInput = it
        nameTouched = true
        formError = null
    }

    fun navigateTo(target: String) {
        val normalized = SharedFolderMounts.normalizeSourcePath(target) ?: "/"
        path = normalized
        pathInputState.setTextAndPlaceCursorAtEnd(normalized)
        browseError = null
        formError = null
        if (!nameTouched) nameInput = SharedFolderMounts.defaultName(normalized)
    }

    LaunchedEffect(show, path) {
        if (!show) return@LaunchedEffect
        entries = null
        val directories = withContext(Dispatchers.IO) {
            val result = runOneShotShell(
                processSupervisor = supervisor,
                identity = TerminalRuntime.defaultIdentity(TerminalEnvironment.ANDROID),
                command = "cd ${shellQuote(path)} && find . -mindepth 1 -maxdepth 1 -type d",
                timeoutSeconds = 15,
            )
            if (result.exitCode != 0) null else result.output.decodeToString().lineSequence()
                .map { it.removePrefix("./") }
                .filter { it.isNotBlank() && !it.startsWith(".") }
                .sorted()
                .toList()
        }
        if (directories == null) {
            browseError = context.getString(R.string.shared_folders_browse_unavailable)
            entries = emptyList()
        } else {
            browseError = null
            entries = directories
        }
    }

    val onValidateAndConfirm: () -> Unit = {
        val sourceError = SharedFolderMounts.validateSource(path, existing, extraForbiddenRoots)
        val errorText = when (sourceError) {
            SharedFolderMounts.SourceError.INVALID_PATH ->
                context.getString(R.string.shared_folders_error_path_invalid)
            SharedFolderMounts.SourceError.FORBIDDEN_ROOT ->
                context.getString(R.string.shared_folders_error_path_forbidden)
            SharedFolderMounts.SourceError.DUPLICATE ->
                context.getString(R.string.shared_folders_error_path_duplicate)
            null -> when (SharedFolderMounts.validateName(nameInput, existing)) {
                SharedFolderMounts.NameError.INVALID ->
                    context.getString(R.string.shared_folders_error_name_invalid)
                SharedFolderMounts.NameError.DUPLICATE ->
                    context.getString(R.string.shared_folders_error_name_duplicate)
                null -> if (existing.size >= SharedFolderMounts.MAX_MOUNTS) {
                    context.getString(
                        R.string.shared_folders_error_limit,
                        SharedFolderMounts.MAX_MOUNTS,
                    )
                } else {
                    null
                }
            }
        }
        if (errorText != null) {
            formError = errorText
        } else {
            onConfirm(path, nameInput.trim())
        }
    }

    Column {
        GlassTextField(
            state = pathInputState,
            lineLimits = TextFieldLineLimits.SingleLine,
            label = stringResource(R.string.shared_folders_path_label),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            onKeyboardAction = { navigateTo(pathInputState.text.toString()) },
            modifier = Modifier.fillMaxWidth(),
        )
        MapleExpand(visible = browseError != null) {
            Text(
                text = browseError.orEmpty(),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 240.dp)
                .padding(top = 8.dp),
        ) {
            if (path != "/") {
                item(key = "..") {
                    PickerRow(
                        label = "../",
                        onClick = {
                            haptics.click()
                            navigateTo(path.trimEnd('/').substringBeforeLast('/').ifBlank { "/" })
                        },
                        modifier = mapleAnimateItem(),
                    )
                }
            }
            when {
                entries == null -> item(key = "loading") {
                    MapleLoadingState(
                        text = stringResource(R.string.maple_state_loading),
                        modifier = mapleAnimateItem(),
                    )
                }
                entries.orEmpty().isEmpty() && browseError == null -> item(key = "empty") {
                    Text(
                        text = stringResource(R.string.shared_folders_picker_no_subfolders),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = mapleAnimateItem().padding(horizontal = 4.dp, vertical = 12.dp),
                    )
                }
                else -> items(entries.orEmpty(), key = { it }) { entry ->
                    PickerRow(
                        label = entry,
                        onClick = {
                            haptics.click()
                            navigateTo(path.trimEnd('/') + "/" + entry)
                        },
                        modifier = mapleAnimateItem(),
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.shared_folders_selected_source, path),
            style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = 8.dp),
        )
        GlassTextField(
            lineLimits = TextFieldLineLimits.SingleLine,
            state = nameState,
            label = stringResource(R.string.shared_folders_name_label),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
        MapleExpand(visible = formError != null) {
            Text(
                text = formError.orEmpty(),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        DialogActions(
            confirmText = stringResource(if (saving) R.string.ui_misc_saving else R.string.shared_folders_add),
            confirmEnabled = !saving,
            onCancel = onDismiss,
            onConfirm = onValidateAndConfirm,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

private fun probeSources(
    supervisor: ShellProcessSupervisor,
    mounts: List<SharedFolderMount>,
): Map<String, Boolean> {
    val script = mounts.joinToString("\n") { mount ->
        "if [ -d ${shellQuote(mount.sourcePath)} ]; then echo '${mount.name} 1'; else echo '${mount.name} 0'; fi"
    }
    val result = runOneShotShell(
        processSupervisor = supervisor,
        identity = TerminalRuntime.defaultIdentity(TerminalEnvironment.ANDROID),
        command = script,
        timeoutSeconds = 15,
    )
    if (result.exitCode != 0) return emptyMap()
    return result.output.decodeToString().lineSequence().mapNotNull { line ->
        val parts = line.trim().split(" ")
        if (parts.size == 2) parts[0] to (parts[1] == "1") else null
    }.toMap()
}

@Composable
private fun PickerRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Folder,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
        Text(
            text = label,
            style = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
