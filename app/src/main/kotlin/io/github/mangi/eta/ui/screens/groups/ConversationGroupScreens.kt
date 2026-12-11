package io.github.mangi.eta.ui.screens.groups

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.ConversationGroup
import io.github.mangi.eta.data.repository.ConversationGroupNameProblem
import io.github.mangi.eta.data.repository.ConversationGroupRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.AgentMemoryAction
import io.github.mangi.eta.ui.screens.memory.AgentMemoryScreen
import io.github.mangi.eta.ui.state.AgentMemoryStore
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 对话分组管理：新建分组，进入各分组的组内记忆页（重命名、删除也在那里）。 */
@Composable
internal fun ConversationGroupsScreen(
    onBack: () -> Unit,
    onOpenGroup: (String) -> Unit,
) {
    val state by ConversationGroupRepository.state.collectAsStateWithLifecycle()
    val haptics = rememberMapleHaptics()
    var showCreate by remember { mutableStateOf(false) }
    ScaffoldPage(
        title = stringResource(R.string.maple_group_title),
        onBack = onBack,
        overlay = {
            ConversationGroupNameDialog(
                show = showCreate,
                title = stringResource(R.string.maple_group_new),
                confirmText = stringResource(R.string.maple_group_create),
                initialName = "",
                exceptId = null,
                onDismiss = { showCreate = false },
                onConfirm = { name ->
                    if (ConversationGroupRepository.create(name) != null) {
                        haptics.confirm()
                        showCreate = false
                    }
                },
            )
        },
    ) {
        settingsGroup(key = "groups_create") {
            MapleActionRow(
                text = stringResource(R.string.maple_group_new),
                icon = Icons.Rounded.Add,
                primary = true,
                onClick = { showCreate = true },
            )
        }
        if (state.groups.isEmpty()) {
            item(key = "groups_empty") {
                ListEmptyState(
                    title = stringResource(R.string.maple_group_empty),
                    summary = stringResource(R.string.maple_group_empty_summary),
                    icon = Icons.Rounded.Folder,
                    modifier = mapleAnimateItem(),
                )
            }
        } else {
            settingsGroup(key = "groups_list", titleRes = R.string.maple_group_title) {
                state.groups.forEach { group ->
                    val count = state.conversationCount(group.id)
                    MapleArrowPreference(
                        title = group.name,
                        summary = pluralStringResource(R.plurals.maple_group_conversation_count, count, count),
                        icon = Icons.Rounded.Folder,
                        onClick = { onOpenGroup(group.id) },
                    )
                }
            }
        }
    }
}

/**
 * 某个分组的组内记忆：复用全局记忆的编辑界面，顶部换成分组信息与重命名、删除。
 * 分组已被删除时显示空状态。
 */
@Composable
internal fun ConversationGroupMemoryScreen(
    groupId: String,
    onBack: () -> Unit,
) {
    val state by ConversationGroupRepository.state.collectAsStateWithLifecycle()
    val group = state.group(groupId)
    // 删除后返回动画期间沿用最后一次的分组，页面不在转场里突然变成空状态。
    var retained by remember { mutableStateOf(group) }
    if (group != null && group != retained) retained = group
    val shown = retained
    if (shown == null) {
        ScaffoldPage(title = stringResource(R.string.maple_group_memory), onBack = onBack) {
            item(key = "group_missing") {
                ListEmptyState(
                    title = stringResource(R.string.maple_group_missing),
                    icon = Icons.Rounded.FolderOff,
                    modifier = mapleAnimateItem(),
                )
            }
        }
        return
    }
    GroupMemoryContent(group = shown, deleted = group == null, conversationCount = state.conversationCount(groupId), onBack = onBack)
}

@Composable
private fun GroupMemoryContent(
    group: ConversationGroup,
    deleted: Boolean,
    conversationCount: Int,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val memory = remember(group.id) {
        AgentMemoryStore(context, scope, ConversationGroupRepository.memorySource(group.id))
    }
    LaunchedEffect(memory) { memory.refreshMemory() }
    val memoryEnabled by remember { AgentMemoryRepository.enabledFlow() }.collectAsStateWithLifecycle(initialValue = true)
    var showRename by remember { mutableStateOf(false) }
    var showDelete by remember { mutableStateOf(false) }

    AgentMemoryScreen(
        state = memory.memoryState,
        title = group.name,
        onAction = { action ->
            when (action) {
                AgentMemoryAction.NavigateBack -> onBack()
                is AgentMemoryAction.ToggleEnabled -> Unit
                is AgentMemoryAction.DraftChanged -> memory.updateMemoryDraft(action.content)
                AgentMemoryAction.Save -> if (!deleted) memory.saveMemory()
                AgentMemoryAction.Clear -> if (!deleted) memory.clearMemory()
                AgentMemoryAction.DismissNotice -> memory.dismissMemoryNotice()
            }
        },
        header = {
            SettingsGroupCard(modifier = Modifier.padding(top = 8.dp)) {
                BasicComponent(
                    title = stringResource(R.string.maple_group_memory),
                    summary = if (memoryEnabled) {
                        stringResource(R.string.maple_group_memory_summary)
                    } else {
                        stringResource(R.string.maple_group_memory_off)
                    },
                    startAction = { SettingsIcon(Icons.Rounded.Memory) },
                    endActions = {
                        StatusText(
                            text = pluralStringResource(R.plurals.maple_group_conversation_count, conversationCount, conversationCount),
                            tone = if (memoryEnabled) MapleTone.Neutral else MapleTone.Warning,
                        )
                    },
                )
                MapleActionRow(
                    text = stringResource(R.string.maple_group_rename),
                    icon = Icons.Rounded.DriveFileRenameOutline,
                    enabled = !deleted,
                    onClick = { showRename = true },
                )
                MapleActionRow(
                    text = stringResource(R.string.maple_group_delete),
                    icon = Icons.Rounded.Delete,
                    destructive = true,
                    enabled = !deleted,
                    onClick = { showDelete = true },
                )
            }
        },
        extraOverlay = {
            ConversationGroupNameDialog(
                show = showRename,
                title = stringResource(R.string.maple_group_rename),
                confirmText = stringResource(R.string.maple_group_save),
                initialName = group.name,
                exceptId = group.id,
                onDismiss = { showRename = false },
                onConfirm = { name ->
                    if (ConversationGroupRepository.rename(group.id, name)) {
                        haptics.confirm()
                        showRename = false
                    }
                },
            )
            GlassDialog(
                show = showDelete,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_group_delete),
                summary = stringResource(R.string.maple_group_delete_summary, group.name),
                onDismissRequest = { showDelete = false },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_group_delete),
                    destructive = true,
                    onCancel = { showDelete = false },
                    onConfirm = {
                        showDelete = false
                        if (ConversationGroupRepository.delete(group.id)) {
                            haptics.confirm()
                            onBack()
                        }
                    },
                )
            }
        },
    )
}

/** 新建或重命名分组：实时校验名称（空、过长、重名），通过后才能确认。 */
@Composable
internal fun ConversationGroupNameDialog(
    show: Boolean,
    title: String,
    confirmText: String,
    initialName: String,
    exceptId: String?,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val fieldState = rememberTextFieldState()
    LaunchedEffect(show) {
        if (show) fieldState.setTextAndPlaceCursorAtEnd(initialName)
    }
    val name = fieldState.text.toString()
    val groups by ConversationGroupRepository.state.collectAsStateWithLifecycle()
    val problem = remember(name, exceptId, groups) { ConversationGroupRepository.nameProblem(name, exceptId) }
    val unchanged = exceptId != null && name.trim() == initialName
    val message = when (problem) {
        // 空名称只禁用确认，不在刚打开时就提示错误。
        ConversationGroupNameProblem.Blank, null -> null
        ConversationGroupNameProblem.TooLong ->
            stringResource(R.string.maple_group_name_too_long, ConversationGroupRepository.MAX_NAME_CHARS)
        ConversationGroupNameProblem.Duplicate -> stringResource(R.string.maple_group_name_duplicate)
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column {
            GlassTextField(
                state = fieldState,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.maple_group_name_hint),
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            MapleInlineError(message = message, modifier = Modifier.padding(top = 8.dp))
            DialogActions(
                confirmText = confirmText,
                confirmEnabled = problem == null && !unchanged,
                onCancel = onDismiss,
                onConfirm = { onConfirm(name) },
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }
}

/**
 * “移到分组”面板：列出全部分组（当前所在分组打勾）、不分组和新建分组。
 * 新建的分组创建后直接把对话移进去。
 */
@Composable
internal fun ConversationGroupPickerSheet(
    conversationId: String?,
    onDismiss: () -> Unit,
) {
    val state by ConversationGroupRepository.state.collectAsStateWithLifecycle()
    val haptics = rememberMapleHaptics()
    var retainedId by remember { mutableStateOf(conversationId) }
    if (conversationId != null && conversationId != retainedId) retainedId = conversationId
    val targetId = retainedId
    val current = targetId?.let { state.assignments[it] }
    var showCreate by remember { mutableStateOf(false) }

    fun move(groupId: String?) {
        val id = targetId ?: return
        ConversationGroupRepository.assign(id, groupId)
        haptics.confirm()
        onDismiss()
    }

    GlassBottomSheet(
        show = conversationId != null,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(R.string.maple_group_move),
        onDismissRequest = onDismiss,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = innerPadding.calculateTopPadding(), bottom = 16.dp),
        ) {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                item(key = "ungrouped") {
                    GroupPickerRow(
                        title = stringResource(R.string.maple_group_ungrouped),
                        icon = Icons.Rounded.FolderOff,
                        selected = current == null,
                        onClick = { move(null) },
                        modifier = mapleAnimateItem(),
                    )
                }
                items(state.groups, key = { it.id }) { group ->
                    GroupPickerRow(
                        title = group.name,
                        icon = Icons.Rounded.Folder,
                        selected = current == group.id,
                        onClick = { move(group.id) },
                        modifier = mapleAnimateItem(),
                    )
                }
                item(key = "create") {
                    BasicComponent(
                        title = stringResource(R.string.maple_group_new),
                        startAction = {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = MiuixTheme.colorScheme.primary,
                                modifier = Modifier.size(MapleDimens.IconSize),
                            )
                        },
                        onClick = { showCreate = true },
                        modifier = mapleAnimateItem(),
                    )
                }
            }
        }
    }
    ConversationGroupNameDialog(
        show = showCreate,
        title = stringResource(R.string.maple_group_new),
        confirmText = stringResource(R.string.maple_group_create),
        initialName = "",
        exceptId = null,
        onDismiss = { showCreate = false },
        onConfirm = { name ->
            ConversationGroupRepository.create(name)?.let { created ->
                showCreate = false
                move(created.id)
            }
        },
    )
}

@Composable
private fun GroupPickerRow(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BasicComponent(
        title = title,
        startAction = { SettingsIcon(icon) },
        endActions = {
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = stringResource(R.string.maple_group_current),
                    tint = MiuixTheme.colorScheme.primary,
                    modifier = Modifier.size(MapleDimens.IconSize),
                )
            }
        },
        onClick = onClick,
        modifier = modifier,
    )
}
