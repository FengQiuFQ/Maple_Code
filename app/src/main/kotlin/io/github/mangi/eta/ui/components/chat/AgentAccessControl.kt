package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 聊天输入栏的访问权限：线性图标按钮，点开面板在“默认权限”与“完全访问权限”之间切换。
 * 完全访问权限在按钮与面板里都用红色（[MapleTone.Danger]）标出。
 * 写入的是手机操控页“确认规则”里的同一个设置（[ApprovalSettingsStore.setFullAccess]），
 * 运行中的任务在下一次需要确认时就按新设置判断。
 */
@Composable
internal fun AgentAccessControl(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    LaunchedEffect(context) {
        withContext(Dispatchers.IO) { ApprovalSettingsStore.init(context) }
    }
    val settings by ApprovalSettingsStore.settings.collectAsStateWithLifecycle()
    val fullAccess = settings.fullAccess
    val haptics = rememberMapleHaptics()
    var showSheet by rememberSaveable { mutableStateOf(false) }

    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val ink = colors.onSurface.copy(alpha = 1f)
    val danger = MapleTone.Danger.color()
    val contentColor by animateColorAsState(
        targetValue = if (fullAccess) danger else ink.copy(alpha = if (isDark) 0.58f else 0.54f),
        animationSpec = MapleMotion.fast(),
        label = "access_content",
    )
    val bgColor by animateColorAsState(
        targetValue = if (fullAccess) {
            danger.copy(alpha = if (isDark) 0.18f else 0.10f)
        } else {
            ink.copy(alpha = if (isDark) 0.06f else 0.038f)
        },
        animationSpec = MapleMotion.fast(),
        label = "access_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (fullAccess) {
            danger.copy(alpha = if (isDark) 0.30f else 0.22f)
        } else {
            ink.copy(alpha = if (isDark) 0.10f else 0.065f)
        },
        animationSpec = MapleMotion.fast(),
        label = "access_border",
    )
    val description = stringResource(
        R.string.maple_access_button,
        stringResource(if (fullAccess) R.string.maple_access_full else R.string.maple_access_default),
    )
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(AccessButtonSize)
            .clip(CircleShape)
            .background(bgColor, CircleShape)
            .border(0.5.dp, borderColor, CircleShape)
            .glassPress(interactionSource)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptics.click()
                    showSheet = true
                },
            )
            .semantics { contentDescription = description },
    ) {
        MapleCrossfade(state = fullAccess) { open ->
            Icon(
                imageVector = if (open) Icons.Outlined.LockOpen else Icons.Outlined.Shield,
                contentDescription = null,
                modifier = Modifier.size(AccessIconSize),
                tint = contentColor,
            )
        }
    }

    GlassBottomSheet(
        show = showSheet,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_access_title),
        onDismissRequest = { showSheet = false },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .navigationBarsPadding()
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            SettingsGroupCard {
                AccessOption(
                    title = stringResource(R.string.maple_access_default),
                    summary = stringResource(R.string.maple_access_default_summary),
                    icon = Icons.Outlined.Shield,
                    selected = !fullAccess,
                    onClick = {
                        if (fullAccess) {
                            haptics.toggle(false)
                            ApprovalSettingsStore.setFullAccess(context, false)
                        }
                        showSheet = false
                    },
                )
                AccessOption(
                    title = stringResource(R.string.maple_access_full),
                    summary = stringResource(R.string.maple_access_full_summary),
                    icon = Icons.Outlined.LockOpen,
                    selected = fullAccess,
                    accent = danger,
                    onClick = {
                        if (!fullAccess) {
                            haptics.toggle(true)
                            ApprovalSettingsStore.setFullAccess(context, true)
                        }
                        showSheet = false
                    },
                )
            }
            Text(
                text = stringResource(R.string.maple_access_footnote),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding),
            )
        }
    }
}

@Composable
private fun AccessOption(
    title: String,
    summary: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    accent: androidx.compose.ui.graphics.Color? = null,
) {
    BasicComponent(
        title = title,
        titleColor = if (accent != null) BasicComponentDefaults.titleColor(color = accent) else BasicComponentDefaults.titleColor(),
        summary = summary,
        startAction = { SettingsIcon(icon = icon, tint = accent ?: androidx.compose.ui.graphics.Color.Unspecified) },
        endActions = {
            MapleCrossfade(state = selected) { checked ->
                if (checked) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = accent ?: MiuixTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(start = MapleDimens.IconEndPadding)
                            .size(MapleDimens.IconSize),
                    )
                }
            }
        },
        onClick = onClick,
    )
}

private val AccessButtonSize = 30.dp
private val AccessIconSize = 16.dp
