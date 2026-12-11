package io.github.mangi.eta.ui.screens.skills

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.AgentSkillsAction
import io.github.mangi.eta.ui.model.AgentSkillsUiState
import io.github.mangi.eta.ui.model.SkillItemUi
import io.github.mangi.eta.ui.model.canDeleteUserSkill
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun AgentSkillsScreen(
    state: AgentSkillsUiState,
    onAction: (AgentSkillsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showCreateGroup by remember { mutableStateOf(false) }
    var moveTarget by remember { mutableStateOf<SkillItemUi?>(null) }
    var collapsedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var deleteTarget by remember { mutableStateOf<SkillItemUi?>(null) }
    var retainedDeleteTarget by remember { mutableStateOf<SkillItemUi?>(null) }
    if (deleteTarget != null) retainedDeleteTarget = deleteTarget
    val operationPending = state.isImporting || state.busySkillId != null || state.isUpdatingGroups
    val haptics = rememberMapleHaptics()
    val zipPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) onAction(AgentSkillsAction.ImportZip(uri.toString()))
    }
    val openZipPicker = {
        zipPicker.launch(
            arrayOf(
                "application/zip",
                "application/x-zip-compressed",
                "application/octet-stream",
            ),
        )
    }

    val groupedSkills = remember(state.groups, state.skills) {
        val installedById = state.skills.filter { it.installed }.associateBy { it.id }
        state.groups.map { group ->
            group to group.skillIds.mapNotNull(installedById::get)
        }
    }
    val groupNames = remember(state.groups) { state.groups.map { it.name } }
    val removed = remember(state.skills) { state.skills.filter { !it.installed } }

    ScaffoldPage(
        title = stringResource(R.string.route_skills),
        onBack = { onAction(AgentSkillsAction.NavigateBack) },
        modifier = modifier,
        overlay = {
            val overlayBackdrop = currentGlassOverlayBackdrop()
            CreateSkillGroupDialog(
                show = showCreateGroup,
                groups = state.groups,
                enabled = !operationPending,
                onDismiss = { showCreateGroup = false },
                onCreate = { name ->
                    showCreateGroup = false
                    onAction(AgentSkillsAction.CreateGroup(name))
                },
            )
            MoveSkillGroupDialog(
                target = moveTarget,
                groups = state.groups,
                enabled = !operationPending,
                onDismiss = { moveTarget = null },
                onMove = { skillId, groupId ->
                    moveTarget = null
                    onAction(AgentSkillsAction.MoveSkill(skillId, groupId))
                },
            )
            val activeDeleteSkill = deleteTarget ?: retainedDeleteTarget
            GlassDialog(
                show = deleteTarget != null,
                backdrop = overlayBackdrop,
                title = stringResource(R.string.ui_delete_user_skills_f319a9),
                summary = activeDeleteSkill?.let { skill ->
                    stringResource(R.string.skills_delete_summary, skill.name)
                },
                onDismissRequest = { deleteTarget = null },
                onDismissFinished = { if (deleteTarget == null) retainedDeleteTarget = null },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.ui_delete_3755f5),
                    destructive = true,
                    confirmEnabled = !operationPending && activeDeleteSkill != null,
                    onCancel = { deleteTarget = null },
                    onConfirm = {
                        val target = activeDeleteSkill
                        deleteTarget = null
                        if (target != null) onAction(AgentSkillsAction.DeleteSkill(target.id))
                    },
                )
            }

            SkillInstallDialogs(state = state, onAction = onAction)
        },
    ) {
        settingsGroup(key = "zip-import", titleRes = R.string.ui_install_087db6) {
            if (state.groups.isNotEmpty()) {
                GlassDropdownPreference(
                    title = stringResource(R.string.maple_skills_group_import_target),
                    items = groupNames,
                    selectedIndex = state.groups.indexOfFirst { it.id == state.importGroupId }.coerceAtLeast(0),
                    backdrop = currentGlassOverlayBackdrop(),
                    startAction = { SettingsIcon(Icons.Rounded.Folder, enabled = !operationPending) },
                    enabled = !operationPending,
                    onSelectedIndexChange = { index ->
                        state.groups.getOrNull(index)?.let { group ->
                            onAction(AgentSkillsAction.SelectImportGroup(group.id))
                        }
                    },
                )
            }
            // Skill 库：下载安装社区 Skill（装入上面选的分组），或上传自己的 Skill 等待审核。
            MapleArrowPreference(
                title = stringResource(R.string.maple_library_skill_title),
                summary = stringResource(R.string.maple_library_skill_entry_summary),
                icon = Icons.Rounded.Storefront,
                onClick = { onAction(AgentSkillsAction.OpenLibrary) },
            )
            ArrowPreference(
                title = if (state.isImporting) stringResource(R.string.skills_checking_package) else stringResource(R.string.skills_import_zip),
                summary = if (state.isImporting) {
                    stringResource(R.string.skills_installing_package)
                } else {
                    stringResource(R.string.skills_choose_package)
                },
                endActions = {
                    if (state.isImporting) {
                        InfiniteProgressIndicator(size = MapleDimens.ButtonIconSize)
                    }
                },
                enabled = !operationPending,
                onClick = {
                    haptics.click()
                    openZipPicker()
                },
            )
            ArrowPreference(
                title = stringResource(R.string.maple_skills_group_create),
                summary = if (state.isUpdatingGroups) stringResource(R.string.maple_skills_group_updating) else null,
                startAction = { SettingsIcon(Icons.Rounded.Add, enabled = !operationPending) },
                endActions = {
                    if (state.isUpdatingGroups) {
                        InfiniteProgressIndicator(size = MapleDimens.ButtonIconSize)
                    }
                },
                enabled = !operationPending,
                onClick = {
                    haptics.click()
                    showCreateGroup = true
                },
            )
        }

        if (groupedSkills.isNotEmpty()) {
            item(key = "skill_groups_title", contentType = "settings_group_title") {
                SmallTitle(stringResource(R.string.maple_skills_groups), modifier = mapleAnimateItem())
            }
        }
        groupedSkills.forEachIndexed { groupIndex, (group, skills) ->
            val expanded = group.id !in collapsedGroups
            item(key = "skill_group:${group.id}", contentType = "skill_group_header") {
                PreferenceGroupItem(
                    isFirst = true,
                    isLast = !expanded || skills.isEmpty(),
                    modifier = mapleAnimateItem(),
                ) {
                    SkillGroupHeader(
                        group = group,
                        enabledCount = remember(skills) { skills.count { it.enabled } },
                        totalCount = skills.size,
                        expanded = expanded,
                        enabled = !operationPending,
                        canMoveUp = groupIndex > 0,
                        canMoveDown = groupIndex < groupedSkills.lastIndex,
                        onExpand = {
                            collapsedGroups = if (expanded) collapsedGroups + group.id else collapsedGroups - group.id
                        },
                        onToggle = { enabled ->
                            onAction(AgentSkillsAction.ToggleGroup(group.id, enabled))
                        },
                        onMove = { offset -> onAction(AgentSkillsAction.MoveGroup(group.id, offset)) },
                    )
                }
            }
            if (expanded) {
                itemsIndexed(
                    skills,
                    key = { _, skill -> "skill:${skill.id}" },
                    contentType = { _, _ -> "skill" },
                ) { index, skill ->
                    PreferenceGroupItem(
                        isFirst = false,
                        isLast = index == skills.lastIndex,
                        modifier = mapleAnimateItem(),
                    ) {
                        SkillSwitchRow(
                            skill = skill,
                            enabled = !operationPending,
                            onToggle = { enabled ->
                                onAction(AgentSkillsAction.ToggleSkill(skill.id, enabled))
                            },
                            onDelete = if (skill.canDeleteUserSkill) ({ deleteTarget = skill }) else null,
                            onMove = { moveTarget = skill },
                        )
                    }
                }
            }
        }

        if (removed.isNotEmpty()) {
            item(key = "removed_title", contentType = "settings_group_title") {
                SmallTitle(stringResource(R.string.ui_removed_4e5c49), modifier = mapleAnimateItem())
            }
            itemsIndexed(
                removed,
                key = { _, skill -> "removed:${skill.id}" },
                contentType = { _, _ -> "removed_skill" },
            ) { index, skill ->
                PreferenceGroupItem(
                    isFirst = index == 0,
                    isLast = index == removed.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    BasicComponent(
                        title = skill.name,
                        summary = stringResource(R.string.ui_click_to_reinstall_dc60de),
                        enabled = !operationPending,
                        onClick = {
                            haptics.click()
                            onAction(AgentSkillsAction.ReinstallBuiltin(skill.id))
                        },
                    )
                }
            }
        }

        if (state.skills.isEmpty() && state.isLoading) {
            item(key = "loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_state_loading),
                    modifier = mapleAnimateItem(),
                )
            }
        }
        if (state.skills.isEmpty() && !state.isLoading) {
            item(key = "empty") {
                ListEmptyState(
                    title = stringResource(R.string.ui_no_skills_installed_yet_4e960f),
                    summary = stringResource(R.string.skills_choose_package),
                    icon = Icons.Rounded.FolderZip,
                    modifier = mapleAnimateItem(),
                    action = {
                        MapleInlineButton(
                            text = stringResource(R.string.skills_import_zip),
                            enabled = !operationPending,
                            primary = true,
                            onClick = openZipPicker,
                        )
                    },
                )
            }
        }
    }
}

/**
 * ZIP 安装的同名替换确认与结果通知。Skills 页与 Skill 库共用：两处安装走 [AgentSkillsStore] 的同一条流程，
 * 替换确认和结果提示也是同一组弹窗。
 */
@Composable
internal fun SkillInstallDialogs(
    state: AgentSkillsUiState,
    onAction: (AgentSkillsAction) -> Unit,
) {
    val overlayBackdrop = currentGlassOverlayBackdrop()
    val haptics = rememberMapleHaptics()
    val operationPending = state.isImporting || state.busySkillId != null || state.isUpdatingGroups
    var retainedReplacement by remember { mutableStateOf(state.replacement) }
    if (state.replacement != null) retainedReplacement = state.replacement
    var retainedNotice by remember { mutableStateOf(state.notice) }
    if (state.notice != null) retainedNotice = state.notice
    // 安装、替换、删除的结果都以通知弹出，弹出时按成败给出确认或拒绝触感。
    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        if (notice.isError) haptics.reject() else haptics.confirm()
    }
    val activeReplacement = state.replacement ?: retainedReplacement
    GlassDialog(
        show = state.replacement != null,
        backdrop = overlayBackdrop,
        title = stringResource(R.string.ui_replace_user_skills_250e98),
        summary = activeReplacement?.let { replacement ->
            stringResource(R.string.skills_replace_summary, replacement.name, replacement.id)
        },
        onDismissRequest = { onAction(AgentSkillsAction.CancelZipReplacement) },
        onDismissFinished = { if (state.replacement == null) retainedReplacement = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.skills_replace),
            confirmEnabled = !operationPending && activeReplacement != null,
            onCancel = { onAction(AgentSkillsAction.CancelZipReplacement) },
            onConfirm = { onAction(AgentSkillsAction.ConfirmZipReplacement) },
        )
    }

    val activeNotice = state.notice ?: retainedNotice
    GlassDialog(
        show = state.notice != null,
        backdrop = overlayBackdrop,
        title = activeNotice?.title,
        summary = activeNotice?.message,
        onDismissRequest = { onAction(AgentSkillsAction.DismissNotice) },
        onDismissFinished = { if (state.notice == null) retainedNotice = null },
    ) {
        GlassDialogButton(
            onClick = {
                haptics.click()
                onAction(AgentSkillsAction.DismissNotice)
            },
            role = if (activeNotice?.isError == true) {
                GlassDialogButtonRole.Normal
            } else {
                GlassDialogButtonRole.Primary
            },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.ui_knew_cb63c6),
                style = MiuixTheme.textStyles.button,
            )
        }
    }
}
