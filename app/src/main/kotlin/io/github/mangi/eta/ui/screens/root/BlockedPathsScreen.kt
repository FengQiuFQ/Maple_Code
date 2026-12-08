package io.github.mangi.eta.ui.screens.root

import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.AgentFileReferenceGateway
import io.github.mangi.eta.agent.terminal.files.BlockedPaths
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField

/**
 * “AI 禁止访问的路径”：用户维护的路径规则，Agent 的文件工具（读、写、编辑、列目录、搜索）
 * 访问规则路径及其下任何内容时直接拒绝并点名规则。规则存于本地 Agent 配置，运行时每次调用都重新读取。
 */
@Composable
internal fun BlockedPathsScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var rules by remember { mutableStateOf<List<String>?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var showAdd by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        rules = withContext(Dispatchers.IO) { BlockedPaths.current() }
    }

    fun persist(next: List<String>, onSaved: () -> Unit = {}) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) { BlockedPaths.save(next) }
            if (saved) {
                rules = next
                saveError = null
                haptics.confirm()
                onSaved()
            } else {
                saveError = resources.getString(R.string.maple_system_blocked_save_failed)
                haptics.reject()
            }
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_system_blocked_title),
        onBack = onBack,
    ) {
        val current = rules
        if (current == null) {
            item(key = "blocked_loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_system_blocked_loading),
                    modifier = mapleAnimateItem(),
                )
            }
            return@ScaffoldPage
        }
        settingsGroup(key = "blocked_add") {
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_blocked_add),
                summary = stringResource(R.string.maple_system_blocked_summary),
                icon = Icons.Rounded.Add,
                onClick = { showAdd = true },
            )
            MapleInlineError(message = saveError)
        }
        if (current.isEmpty()) {
            item(key = "blocked_empty") {
                ListEmptyState(
                    title = stringResource(R.string.maple_system_blocked_empty),
                    summary = stringResource(R.string.maple_system_blocked_empty_summary),
                    icon = Icons.Rounded.FolderOff,
                    modifier = mapleAnimateItem(),
                )
            }
        } else {
            item(key = "blocked_rules_title") {
                SmallTitle(
                    text = stringResource(R.string.maple_system_blocked_rules, current.size),
                    modifier = mapleAnimateItem(),
                )
            }
            current.forEach { rule ->
                item(key = "blocked_rule_$rule") {
                    SettingsGroupCard(modifier = mapleAnimateItem()) {
                        BasicComponent(
                            title = rule,
                            summary = stringResource(
                                if (BlockedPaths.isSharedStorage(rule)) R.string.maple_system_blocked_rule_shared
                                else R.string.maple_system_blocked_rule_exact,
                            ),
                            startAction = { SettingsIcon(Icons.Rounded.Block) },
                            endActions = {
                                // 路径往往很长，行尾用图标动作，给路径留出整行宽度。
                                MapleRowIconButton(
                                    icon = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.action_remove),
                                    onClick = { persist(current - rule) },
                                )
                            },
                        )
                    }
                }
            }
        }
    }

    AddBlockedPathDialog(
        show = showAdd,
        existing = rules.orEmpty(),
        onDismiss = { showAdd = false },
        onAdd = { rule ->
            persist(rules.orEmpty() + rule) { showAdd = false }
        },
    )
}

@Composable
private fun AddBlockedPathDialog(
    show: Boolean,
    existing: List<String>,
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
) {
    val input = remember(show) { TextFieldState() }
    val text = input.text.toString()
    val error = if (text.isBlank()) null else BlockedPaths.validate(text, existing)
    var pickerUnsupported by remember(show) { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // 只有主共享存储的目录能换算成文件系统路径；其他文档提供方如实提示。
        val path = runCatching {
            AgentFileReferenceGateway.mapPrimaryStorageDocument(uri.authority, DocumentsContract.getTreeDocumentId(uri))
        }.getOrNull()
        if (path != null) input.setTextAndPlaceCursorAtEnd(path) else pickerUnsupported = true
    }

    GlassDialog(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_blocked_add),
        summary = stringResource(R.string.maple_system_blocked_add_summary),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassTextField(
                state = input,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.maple_system_blocked_add_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            MapleInlineError(
                message = when (error) {
                    null -> if (pickerUnsupported) stringResource(R.string.maple_system_blocked_picker_unsupported) else null
                    BlockedPaths.RuleError.INVALID_PATH -> stringResource(R.string.maple_system_blocked_error_invalid)
                    BlockedPaths.RuleError.WHOLE_FILESYSTEM -> stringResource(R.string.maple_system_blocked_error_root)
                    BlockedPaths.RuleError.DUPLICATE -> stringResource(R.string.maple_system_blocked_error_duplicate)
                    BlockedPaths.RuleError.TOO_MANY -> stringResource(R.string.maple_system_blocked_error_too_many, BlockedPaths.MAX_RULES)
                },
            )
            MapleSecondaryButton(
                text = stringResource(R.string.maple_system_blocked_pick_folder),
                onClick = {
                    pickerUnsupported = false
                    runCatching { picker.launch(null) }.onFailure { pickerUnsupported = true }
                },
            )
            Spacer(modifier = Modifier.height(MapleDimens.IconEndPadding))
            DialogActions(
                confirmText = stringResource(R.string.action_add),
                confirmEnabled = text.isNotBlank() && error == null,
                onCancel = onDismiss,
                onConfirm = {
                    BlockedPaths.normalize(text)?.let(onAdd)
                },
            )
        }
    }
}
