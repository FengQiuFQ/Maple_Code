package io.github.mangi.eta.ui.screens.lore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Quickreply
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.QuickMessage
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog

/**
 * 快捷消息：输入框为空时显示在输入框上方，点按把内容填入输入框（不直接发送）。
 * 这里新建、编辑、排序和删除；没有快捷消息时输入框上方不出现任何东西。
 */
@Composable
internal fun QuickMessagesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val data by ContextExtensionsRepository.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<QuickMessage?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<QuickMessage?>(null) }

    fun perform(block: suspend () -> Result<*>) {
        actionError = null
        scope.launch {
            block().onFailure {
                haptics.reject()
                actionError = loreFailureText(resources, it)
            }
        }
    }

    ScaffoldPage(title = stringResource(R.string.maple_quick_title), onBack = onBack) {
        item(key = "quick_intro") { LoreNote(stringResource(R.string.maple_quick_intro), modifier = mapleAnimateItem()) }
        item(key = "quick_list_title", contentType = "settings_group_title") {
            SmallTitle(text = stringResource(R.string.maple_quick_group), modifier = mapleAnimateItem())
        }
        if (data.quickMessages.isEmpty()) {
            settingsGroup(key = "quick_list") {
                ListEmptyState(
                    title = stringResource(R.string.maple_quick_empty),
                    summary = stringResource(R.string.maple_quick_empty_summary),
                    icon = Icons.Rounded.Quickreply,
                )
            }
        }
        itemsIndexed(data.quickMessages, key = { _, message -> "quick_message_${message.id}" }, contentType = { _, _ -> "settings_group_row" }) { index, message ->
            PreferenceGroupItem(
                isFirst = index == 0,
                isLast = index == data.quickMessages.lastIndex,
                modifier = mapleAnimateItem(),
            ) {
                BasicComponent(
                    title = message.title,
                    summary = message.content.lineSequence().take(2).joinToString("\n"),
                    endActions = {
                        MapleRowIconButton(
                            icon = Icons.Rounded.KeyboardArrowUp,
                            contentDescription = stringResource(R.string.maple_quick_move_up),
                            enabled = index > 0,
                            onClick = { perform { ContextExtensionsRepository.moveQuickMessage(message.id, -1) } },
                        )
                        MapleRowIconButton(
                            icon = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.maple_quick_move_down),
                            enabled = index < data.quickMessages.lastIndex,
                            onClick = { perform { ContextExtensionsRepository.moveQuickMessage(message.id, 1) } },
                        )
                        MapleRowIconButton(
                            icon = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.maple_lore_delete),
                            onClick = { confirmDelete = message },
                        )
                    },
                    onClick = { editing = message },
                )
            }
        }
        settingsGroup(key = "quick_actions") {
            MapleActionRow(
                text = stringResource(R.string.maple_quick_create),
                icon = Icons.Rounded.Add,
                primary = true,
                onClick = { editing = QuickMessage(id = ContextExtensionsRepository.newId(), title = "", content = "") },
            )
            MapleInlineError(message = actionError)
        }
    }

    QuickMessageDialog(
        message = editing,
        isNew = editing?.let { current -> data.quickMessages.none { it.id == current.id } } ?: true,
        onDismiss = { editing = null },
        onSave = { saved ->
            editing = null
            perform { ContextExtensionsRepository.upsertQuickMessage(saved) }
        },
    )
    GlassDialog(
        show = confirmDelete != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_quick_delete_title),
        summary = confirmDelete?.title,
        onDismissRequest = { confirmDelete = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_lore_delete),
            onCancel = { confirmDelete = null },
            onConfirm = {
                val target = confirmDelete
                confirmDelete = null
                if (target != null) perform { ContextExtensionsRepository.deleteQuickMessage(target.id) }
            },
            destructive = true,
        )
    }
}

@Composable
private fun QuickMessageDialog(
    message: QuickMessage?,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (QuickMessage) -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    LaunchedEffect(message?.id) {
        title = message?.title.orEmpty()
        content = message?.content.orEmpty()
    }
    GlassDialog(
        show = message != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(if (isNew) R.string.maple_quick_create else R.string.maple_quick_edit),
        onDismissRequest = onDismiss,
    ) {
        Column {
            LoreTextField(
                label = stringResource(R.string.maple_quick_field_title),
                value = title,
                onChange = { title = it },
                singleLine = true,
                horizontalPadding = 0.dp,
            )
            LoreTextField(
                label = stringResource(R.string.maple_quick_field_content),
                value = content,
                onChange = { content = it },
                minLines = 3,
                maxLines = 8,
                horizontalPadding = 0.dp,
            )
            DialogActions(
                confirmText = stringResource(R.string.maple_lore_save),
                onCancel = onDismiss,
                onConfirm = {
                    val current = message ?: return@DialogActions
                    onSave(current.copy(title = title.trim(), content = content.trim()))
                },
                confirmEnabled = title.isNotBlank() && content.isNotBlank(),
            )
        }
    }
}
