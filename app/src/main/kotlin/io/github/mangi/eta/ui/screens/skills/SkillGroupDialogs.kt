package io.github.mangi.eta.ui.screens.skills

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.SkillGroupUi
import io.github.mangi.eta.ui.model.SkillItemUi
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.More
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SkillGroupHeader(
    group: SkillGroupUi,
    enabledCount: Int,
    totalCount: Int,
    expanded: Boolean,
    enabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onExpand: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
) {
    var showMenu by remember(group.id) { mutableStateOf(false) }
    val moreAnchor = rememberGlassPopupAnchor()
    val backdrop = currentGlassOverlayBackdrop()
    val haptics = rememberMapleHaptics()
    val expansionState = stringResource(
        if (expanded) R.string.maple_skills_group_expanded else R.string.maple_skills_group_collapsed,
    )
    val toggleDescription = stringResource(R.string.maple_skills_group_toggle_named, group.name)
    BasicComponent(
        title = group.name,
        summary = stringResource(R.string.maple_skills_group_count, enabledCount, totalCount),
        modifier = Modifier.semantics { stateDescription = expansionState },
        onClick = {
            haptics.click()
            onExpand()
        },
        startAction = {
            MapleCrossfade(state = expanded) { isExpanded ->
                SettingsIcon(if (isExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight)
            }
        },
        endActions = {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .glassPopupAnchor(anchor = moreAnchor, cornerRadius = MapleDimens.ButtonCorner)
                    .size(MapleDimens.InlineButtonHeight)
                    .clip(CircleShape)
                    .clickable(enabled = enabled, role = Role.Button) {
                        haptics.click()
                        showMenu = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Glass.More,
                    contentDescription = stringResource(R.string.skills_more_named, group.name),
                    modifier = Modifier
                        .size(MapleDimens.ButtonIconSize)
                        .glassPopupAnchorContent(moreAnchor),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            }
            Spacer(Modifier.width(MapleDimens.IconEndPadding))
            Switch(
                checked = enabledCount > 0,
                enabled = enabled && totalCount > 0,
                onCheckedChange = onToggle,
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .semantics { contentDescription = toggleDescription },
            )
        },
    )
    TopLayer {
        GlassTransformPopup(
            show = showMenu,
            onDismissRequest = { showMenu = false },
            anchor = moreAnchor,
            backdrop = backdrop,
            anchorContent = {
                Icon(
                    imageVector = MiuixIcons.Glass.More,
                    contentDescription = null,
                    modifier = Modifier.size(MapleDimens.ButtonIconSize),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            },
        ) {
            GlassPopupItem(
                text = stringResource(R.string.maple_skills_group_move_up),
                icon = Icons.Rounded.KeyboardArrowUp,
                enabled = enabled && canMoveUp,
                onClick = {
                    showMenu = false
                    if (enabled && canMoveUp) {
                        haptics.click()
                        onMove(-1)
                    }
                },
            )
            GlassPopupItem(
                text = stringResource(R.string.maple_skills_group_move_down),
                icon = Icons.Rounded.KeyboardArrowDown,
                enabled = enabled && canMoveDown,
                onClick = {
                    showMenu = false
                    if (enabled && canMoveDown) {
                        haptics.click()
                        onMove(1)
                    }
                },
            )
        }
    }
}

@Composable
internal fun CreateSkillGroupDialog(
    show: Boolean,
    groups: List<SkillGroupUi>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    val input = remember { TextFieldState() }
    LaunchedEffect(show) {
        if (show) input.setTextAndPlaceCursorAtEnd("")
    }
    val name = input.text.toString().trim()
    val duplicate = name.isNotEmpty() && groups.any { it.name.equals(name, ignoreCase = true) }
    val nameTooLong = name.length > 80
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_skills_group_create_title),
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassTextField(
                state = input,
                lineLimits = TextFieldLineLimits.SingleLine,
                label = stringResource(R.string.maple_skills_group_name),
                enabled = enabled,
                inputTransformation = InputTransformation.maxLengthTrim(80),
                modifier = Modifier.fillMaxWidth(),
            )
            MapleInlineError(
                message = when {
                    nameTooLong -> stringResource(R.string.maple_skills_group_name_too_long)
                    duplicate -> stringResource(R.string.maple_skills_group_name_duplicate)
                    else -> null
                },
            )
            SkillGroupDialogActions(
                confirmText = stringResource(R.string.maple_skills_group_create),
                confirmEnabled = enabled && name.isNotEmpty() && !duplicate && !nameTooLong,
                onConfirm = { onCreate(name) },
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
internal fun MoveSkillGroupDialog(
    target: SkillItemUi?,
    groups: List<SkillGroupUi>,
    enabled: Boolean,
    onDismiss: () -> Unit,
    onMove: (String, String) -> Unit,
) {
    var retainedTarget by remember { mutableStateOf<SkillItemUi?>(null) }
    if (target != null) retainedTarget = target
    val activeTarget = target ?: retainedTarget
    val currentGroupId = activeTarget?.id?.let { skillId ->
        groups.firstOrNull { skillId in it.skillIds }?.id
    }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(target?.id) {
        if (target != null) selectedGroupId = currentGroupId ?: groups.firstOrNull()?.id
    }
    val backdrop = currentGlassOverlayBackdrop()
    val selectedIndex = groups.indexOfFirst { it.id == selectedGroupId }
    val groupNames = remember(groups) { groups.map { it.name } }
    GlassDialog(
        show = target != null,
        backdrop = backdrop,
        title = activeTarget?.let { stringResource(R.string.maple_skills_group_move_title, it.name) },
        onDismissRequest = onDismiss,
        onDismissFinished = { if (target == null) retainedTarget = null },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassDropdownPreference(
                title = stringResource(R.string.maple_skills_group_move_target),
                items = groupNames,
                selectedIndex = selectedIndex.coerceAtLeast(0),
                backdrop = backdrop,
                enabled = enabled && groups.isNotEmpty(),
                onSelectedIndexChange = { index ->
                    groups.getOrNull(index)?.let { selectedGroupId = it.id }
                },
            )
            SkillGroupDialogActions(
                confirmText = stringResource(R.string.maple_skills_group_move_confirm),
                confirmEnabled = enabled && activeTarget != null && selectedIndex >= 0 && selectedGroupId != currentGroupId,
                onConfirm = {
                    val skillId = activeTarget?.id
                    val groupId = selectedGroupId
                    if (skillId != null && groupId != null) onMove(skillId, groupId)
                },
                onDismiss = onDismiss,
            )
        }
    }
}

@Composable
private fun SkillGroupDialogActions(
    confirmText: String,
    confirmEnabled: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        GlassDialogButton(
            onClick = {
                haptics.click()
                onConfirm()
            },
            enabled = confirmEnabled,
            role = GlassDialogButtonRole.Primary,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = confirmText,
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        GlassDialogButton(
            onClick = {
                haptics.click()
                onDismiss()
            },
            role = GlassDialogButtonRole.Normal,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.action_cancel),
                style = MiuixTheme.textStyles.button,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
