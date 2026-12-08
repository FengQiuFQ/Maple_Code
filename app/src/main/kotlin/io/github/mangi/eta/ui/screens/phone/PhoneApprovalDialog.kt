package io.github.mangi.eta.ui.screens.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalCenter
import io.github.mangi.eta.agent.approval.ApprovalChoice
import io.github.mangi.eta.agent.overlay.ui.ApprovalCardBody
import io.github.mangi.eta.agent.overlay.ui.HandoffCardBody
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog

/**
 * 应用内的确认卡与“需要你来操作”卡：只在屏幕浮窗无法显示（没有无障碍服务、也没有悬浮窗权限）时出现，
 * 浮窗能显示时卡片只在浮窗里，不会同时出现两次。挂在应用根部。
 */
@Composable
internal fun PhoneApprovalDialogHost() {
    val state by ApprovalCenter.state.collectAsStateWithLifecycle()
    val fallback = !state.isEmpty && !ApprovalCenter.overlayCanRender()
    val pending = state.approvals.firstOrNull().takeIf { fallback }
    val handoff = state.handoffs.firstOrNull().takeIf { fallback && pending == null }
    GlassDialog(
        show = pending != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = pending?.title,
        onDismissRequest = { pending?.let { ApprovalCenter.resolve(it.id, ApprovalChoice.CANCEL) } },
    ) {
        pending?.let { item ->
            ApprovalCardBody(item, showTitle = false) { choice -> ApprovalCenter.resolve(item.id, choice) }
        }
    }
    GlassDialog(
        show = handoff != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = handoff?.title ?: stringResource(R.string.maple_phone_handoff_title),
        onDismissRequest = {},
    ) {
        handoff?.let { item ->
            HandoffCardBody(
                handoff = item,
                onContinue = { ApprovalCenter.continueHandoff(item.id) },
                onStop = { ApprovalCenter.stopHandoff(item.id) },
                showTitle = false,
            )
        }
    }
}
