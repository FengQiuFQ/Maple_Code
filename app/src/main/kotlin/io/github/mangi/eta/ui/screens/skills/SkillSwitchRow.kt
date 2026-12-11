package io.github.mangi.eta.ui.screens.skills

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ItemDescriptionDialog
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.SkillItemUi
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Delete
import top.yukonga.miuix.kmp.icon.glass.Info
import top.yukonga.miuix.kmp.icon.glass.More
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SkillSwitchRow(
    skill: SkillItemUi,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: (() -> Unit)? = null,
    onMove: (() -> Unit)? = null,
) {
    var showDescription by remember(skill.id) { mutableStateOf(false) }
    val description = skill.description.ifBlank { stringResource(R.string.skills_no_description) }
    var showMenu by remember { mutableStateOf(false) }
    val moreAnchor = rememberGlassPopupAnchor()
    val overlayBackdrop = currentGlassOverlayBackdrop()
    val haptics = rememberMapleHaptics()

    BasicComponent(
        enabled = enabled,
        // 点整行切换时 Switch 本身不发触感，这里补上与开关一致的切换波形。
        onClick = {
            haptics.toggle(!skill.enabled)
            onToggle(!skill.enabled)
        },
        endActions = {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterVertically)
                    .glassPopupAnchor(
                        anchor = moreAnchor,
                        cornerRadius = MapleDimens.ButtonCorner,
                    )
                    .size(MapleDimens.InlineButtonHeight)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) {
                        haptics.click()
                        showMenu = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = MiuixIcons.Glass.More,
                    contentDescription = stringResource(R.string.skills_more_named, skill.name),
                    modifier = Modifier
                        .size(MapleDimens.ButtonIconSize)
                        .glassPopupAnchorContent(moreAnchor),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                )
            }
            Spacer(modifier = Modifier.width(MapleDimens.IconEndPadding))
            Switch(
                checked = skill.enabled,
                onCheckedChange = onToggle,
                enabled = enabled,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        },
    ) {
        Text(
            text = skill.name,
            fontSize = MiuixTheme.textStyles.headline1.fontSize,
            fontWeight = FontWeight.Medium,
            color = if (enabled) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        )
        Text(
            text = description,
            style = MiuixTheme.textStyles.body2,
            color = if (enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    TopLayer {
        GlassTransformPopup(
            show = showMenu,
            onDismissRequest = { showMenu = false },
            anchor = moreAnchor,
            backdrop = overlayBackdrop,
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
                text = stringResource(R.string.ui_view_description),
                icon = MiuixIcons.Glass.Info,
                onClick = {
                    haptics.click()
                    showMenu = false
                    showDescription = true
                },
            )
            if (onMove != null) {
                GlassPopupItem(
                    text = stringResource(R.string.maple_skills_group_move_skill),
                    icon = Icons.Rounded.Folder,
                    enabled = enabled,
                    onClick = {
                        showMenu = false
                        if (enabled) {
                            haptics.click()
                            onMove()
                        }
                    },
                )
            }
            if (onDelete != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(
                        horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                        vertical = GlassPopupDefaults.DividerPaddingVertical,
                    ),
                    thickness = GlassPopupDefaults.DividerThickness,
                )
                GlassPopupItem(
                    text = stringResource(R.string.ui_delete_3755f5),
                    icon = MiuixIcons.Glass.Delete,
                    enabled = enabled,
                    contentColor = MiuixTheme.colorScheme.error,
                    onClick = {
                        haptics.click()
                        showMenu = false
                        if (enabled) onDelete()
                    },
                )
            }
        }
    }
    ItemDescriptionDialog(
        show = showDescription,
        title = skill.name,
        description = description,
        onDismiss = { showDescription = false },
    )
}
