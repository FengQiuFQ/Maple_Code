package io.github.mangi.eta.agent.overlay.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import top.yukonga.miuix.kmp.squircle.squircleClip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalCategory
import io.github.mangi.eta.agent.approval.ApprovalCenter
import io.github.mangi.eta.agent.approval.ApprovalChoice
import io.github.mangi.eta.agent.approval.LiftableRestriction
import io.github.mangi.eta.agent.approval.PendingApproval
import io.github.mangi.eta.agent.approval.PendingHandoff
import io.github.mangi.eta.agent.approval.PhoneTexts
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.phone.PhoneStep
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 胶囊、卡片与小球上和手机任务相关的信息；没有手机任务时为 null。 */
internal data class PhoneCapsuleInfo(
    val icon: ImageBitmap?,
    val appLabel: String?,
    val steps: Int,
    val startedAtElapsedMs: Long,
    val ended: Boolean,
    val recent: List<PhoneStep>,
    val lifted: Set<LiftableRestriction>,
)

// ───────────────────────── 确认卡与“需要你来操作”卡 ─────────────────────────

/** 浮窗里的确认卡与交还卡；同一时刻只显示最早的一张确认卡和最早的一张交还卡。 */
@Composable
internal fun PhoneApprovalOverlay(
    state: ApprovalCenter.State,
    onChoice: (String, ApprovalChoice) -> Unit,
    onContinue: (String) -> Unit,
    onStop: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.GroupSpacing),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
    ) {
        state.handoffs.firstOrNull()?.let { handoff ->
            key(handoff.id) {
                OverlayCardSurface { HandoffCardBody(handoff, onContinue = { onContinue(handoff.id) }, onStop = { onStop(handoff.id) }) }
            }
        }
        state.approvals.firstOrNull()?.let { pending ->
            key(pending.id) {
                OverlayCardSurface { ApprovalCardBody(pending) { choice -> onChoice(pending.id, choice) } }
            }
        }
    }
}

@Composable
private fun OverlayCardSurface(content: @Composable () -> Unit) {
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(visibleState = visible, enter = MapleMotion.RiseIn, exit = MapleMotion.SinkOut) {
        val shape = RoundedCornerShape(OverlayCorner)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(12.dp, shape)
                .clip(shape)
                .background(MiuixTheme.colorScheme.surfaceContainer, shape)
                .padding(MapleDimens.CardContentPadding),
        ) { content() }
    }
}

/** 确认卡正文：标题、要做的事（命令与路径原样显示）、执行身份、倒计时和固定的三个选择。 */
@Composable
internal fun ApprovalCardBody(pending: PendingApproval, showTitle: Boolean = true, onChoice: (ApprovalChoice) -> Unit) {
    val remaining by produceState(secondsLeft(pending.deadlineElapsedMs), pending.id) {
        while (value > 0) {
            delay(250)
            value = secondsLeft(pending.deadlineElapsedMs)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showTitle) Text(
            text = pending.title,
            fontWeight = FontWeight.SemiBold,
            fontSize = MiuixTheme.textStyles.title4.fontSize,
            color = MiuixTheme.colorScheme.onSurface,
        )
        val code = pending.category == ApprovalCategory.ANDROID_SHELL || pending.category == ApprovalCategory.TERMINAL
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MiuixTheme.colorScheme.surfaceContainerHigh)
                .verticalScroll(rememberScrollState())
                .padding(10.dp),
        ) {
            Text(
                text = pending.detail,
                fontFamily = if (code) FontFamily.Monospace else FontFamily.Default,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
        pending.identity?.let {
            Text(text = it, fontSize = MiuixTheme.textStyles.body2.fontSize, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Text(
            text = stringResource(R.string.maple_phone_confirm_countdown, remaining),
            fontSize = MiuixTheme.textStyles.footnote1.fontSize,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        MaplePrimaryButton(text = stringResource(R.string.maple_phone_confirm_allow_once), onClick = { onChoice(ApprovalChoice.ALLOW_ONCE) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_phone_confirm_allow_round),
                onClick = { onChoice(ApprovalChoice.ALLOW_ROUND) },
                modifier = Modifier.weight(1f),
            )
            MapleSecondaryButton(
                text = stringResource(R.string.maple_phone_confirm_cancel),
                onClick = { onChoice(ApprovalChoice.CANCEL) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** “需要你来操作”卡：说明交还的原因，用户做完点继续，或者直接停止任务。 */
@Composable
internal fun HandoffCardBody(handoff: PendingHandoff, onContinue: () -> Unit, onStop: () -> Unit, showTitle: Boolean = true) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showTitle) Text(
            text = handoff.title,
            fontWeight = FontWeight.SemiBold,
            fontSize = MiuixTheme.textStyles.title4.fontSize,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Text(text = handoff.detail, fontSize = MiuixTheme.textStyles.body2.fontSize, color = MiuixTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MapleSecondaryButton(
                text = stringResource(R.string.maple_phone_handoff_stop),
                onClick = onStop,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.weight(1f)) {
                MaplePrimaryButton(text = stringResource(R.string.maple_phone_handoff_continue), onClick = onContinue)
            }
        }
    }
}

private fun secondsLeft(deadline: Long): Int =
    ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)

// ───────────────────────── 胶囊上的手机任务信息 ─────────────────────────

/**
 * 正在操作的应用图标（连续曲率圆角方块，位图由 PhoneApps.iconBitmap 铺满），
 * 右下角的小点表示运行、暂停或结束。
 */
@Composable
internal fun PhoneAppIcon(icon: ImageBitmap?, phase: AgentOverlayPhase, accent: Color, size: androidx.compose.ui.unit.Dp = 26.dp) {
    Box(modifier = Modifier.size(size)) {
        if (icon != null) {
            Image(
                bitmap = icon,
                contentDescription = null,
                modifier = Modifier.size(size).squircleClip(size * PhoneAppIconCornerRatio),
            )
        } else {
            Box(
                Modifier
                    .size(size)
                    .squircleClip(size * PhoneAppIconCornerRatio)
                    .background(accent.copy(alpha = 0.18f)),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(size * 0.34f)
                .clip(CircleShape)
                .background(MiuixTheme.colorScheme.surfaceContainer)
                .padding(1.5.dp)
                .clip(CircleShape)
                .background(if (phase == AgentOverlayPhase.PAUSED) MiuixTheme.colorScheme.onSurfaceVariantSummary else accent),
        )
    }
}

/** 应用图标圆角占边长的比例，与桌面图标的圆角观感相近。 */
private const val PhoneAppIconCornerRatio = 0.3f

/** 第二行：应用 · 第 N 步 · 用时；结束后时间不再走。 */
@Composable
internal fun PhoneProgressLine(info: PhoneCapsuleInfo) {
    val elapsed by produceState(SystemClock.elapsedRealtime() - info.startedAtElapsedMs, info.startedAtElapsedMs, info.ended) {
        while (!info.ended) {
            value = SystemClock.elapsedRealtime() - info.startedAtElapsedMs
            delay(1_000)
        }
    }
    val seconds = (elapsed / 1000).coerceAtLeast(0)
    val time = "%d:%02d".format(seconds / 60, seconds % 60)
    val app = info.appLabel ?: stringResource(R.string.maple_phone_unknown_app)
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (info.lifted.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = stringResource(R.string.maple_phone_overlay_lifted),
                tint = MiuixTheme.colorScheme.error,
                modifier = Modifier.size(11.dp),
            )
            Spacer(Modifier.width(3.dp))
        }
        Text(
            text = stringResource(R.string.maple_phone_overlay_progress, app, info.steps, time),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 卡片里最近几步：新的一步从下方滑入。 */
@Composable
internal fun PhoneRecentSteps(recent: List<PhoneStep>) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        recent.takeLast(4).forEach { step ->
            key(step.id) {
                val shown = remember { MutableTransitionState(false).apply { targetState = true } }
                AnimatedVisibility(visibleState = shown, enter = MapleMotion.RiseIn, exit = MapleMotion.SinkOut) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(MiuixTheme.colorScheme.onSurfaceVariantSummary),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(PhoneTexts.kindLabel(step.kind)) +
                                (step.appLabel?.let { " · $it" } ?: "") +
                                " · " + stringResource(PhoneTexts.outcomeLabel(step.outcome)),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 已解除限制的提示行，列出解除了哪几项。 */
@Composable
internal fun PhoneLiftedNotice(lifted: Set<LiftableRestriction>) {
    if (lifted.isEmpty()) return
    val names = lifted.map { stringResource(liftedLabel(it)) }.joinToString(" · ")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Lock, contentDescription = null, tint = MiuixTheme.colorScheme.error, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.maple_phone_overlay_lifted) + "：" + names,
            color = MiuixTheme.colorScheme.error,
            fontSize = 11.sp,
            maxLines = 2,
        )
    }
}

internal fun liftedLabel(restriction: LiftableRestriction): Int = when (restriction) {
    LiftableRestriction.SYSTEM_SETTINGS -> R.string.maple_phone_lift_system
    LiftableRestriction.SECRETS -> R.string.maple_phone_lift_secrets
    LiftableRestriction.MAPLE_CODE -> R.string.maple_phone_lift_self
}

/**
 * 暂停/继续键，按住 1 秒停止：按下后外圈逐渐画满，满了即停止；提前松手则按普通点按处理。
 */
@Composable
internal fun HoldToStopButton(
    paused: Boolean,
    onToggle: () -> Unit,
    onHoldStop: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 36.dp,
) {
    val haptics = rememberMapleHaptics()
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val danger = MiuixTheme.colorScheme.error
    val label = stringResource(R.string.maple_phone_overlay_hold_stop)
    Box(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = label }
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .holdToStop(progress, scope, onTap = { haptics.click(); onToggle() }, onComplete = { haptics.confirm(); onHoldStop() })
            .drawBehind {
                val stroke = 2.5.dp.toPx()
                if (progress.value > 0f) {
                    drawArc(
                        color = danger,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.value,
                        useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(this.size.width - stroke, this.size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
            contentDescription = null,
            tint = if (paused) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(18.dp),
        )
    }
}

private fun Modifier.holdToStop(
    progress: Animatable<Float, AnimationVector1D>,
    scope: kotlinx.coroutines.CoroutineScope,
    onTap: () -> Unit,
    onComplete: () -> Unit,
): Modifier = pointerInput(Unit) {
    detectTapGestures(
        onPress = {
            var completed = false
            val started = SystemClock.elapsedRealtime()
            val job: Job = scope.launch {
                progress.snapTo(0f)
                progress.animateTo(1f, tween(HOLD_MS.toInt(), easing = MapleMotion.Standard))
                completed = true
                onComplete()
            }
            tryAwaitRelease()
            if (!completed) {
                job.cancel()
                scope.launch { progress.animateTo(0f, MapleMotion.spatial()) }
                if (SystemClock.elapsedRealtime() - started < TAP_MAX_MS) onTap()
            } else {
                scope.launch { progress.animateTo(0f, MapleMotion.spatial()) }
            }
        },
    )
}

// ───────────────────────── 小球 ─────────────────────────

/**
 * 小球：应用图标与状态点；闲置时按设定的不透明度变淡，贴边时滑出去半个（由窗口位置决定）。
 * 点按回到胶囊，按住 1 秒停止，拖动移动、松手贴边。
 * 出现时从胶囊图标的大小放大淡入；[leaving] 为 true 时收小淡出（窗口同时移向胶囊图标）。
 */
@Composable
internal fun PhoneBall(
    info: PhoneCapsuleInfo?,
    phase: AgentOverlayPhase,
    accent: Color,
    idleOpacity: Float,
    idle: Boolean,
    onTap: () -> Unit,
    onHoldStop: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    leaving: Boolean = false,
) {
    val haptics = rememberMapleHaptics()
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val alpha by animateFloatAsState(if (idle) idleOpacity else 1f, MapleMotion.standard(), label = "ball_alpha")
    val presenceScale = remember { Animatable(BALL_PRESENCE_SCALE) }
    val presenceAlpha = remember { Animatable(0f) }
    LaunchedEffect(leaving) {
        coroutineScope {
            launch { presenceScale.animateTo(if (leaving) BALL_PRESENCE_SCALE else 1f, MapleMotion.spatial()) }
            launch {
                presenceAlpha.animateTo(
                    if (leaving) 0f else 1f,
                    if (leaving) MapleMotion.exit<Float>() else MapleMotion.standard<Float>(),
                )
            }
        }
    }
    val danger = MiuixTheme.colorScheme.error
    val label = stringResource(R.string.maple_phone_overlay_ball)
    Box(
        modifier = Modifier
            .padding(10.dp)
            .size(BallSize)
            .graphicsLayer {
                this.alpha = alpha * presenceAlpha.value
                scaleX = presenceScale.value
                scaleY = presenceScale.value
            }
            .semantics { contentDescription = label }
            .shadow(8.dp, CircleShape, ambientColor = accent, spotColor = accent)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.surfaceContainer)
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { change, amount ->
                    change.consume()
                    onDrag(amount.x, amount.y)
                }
            }
            .holdToStop(progress, scope, onTap = { haptics.click(); onTap() }, onComplete = { haptics.confirm(); onHoldStop() })
            .drawBehind {
                val stroke = 2.5.dp.toPx()
                drawCircle(accent.copy(alpha = 0.35f), radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke / 2))
                if (progress.value > 0f) {
                    drawArc(
                        color = danger,
                        startAngle = -90f,
                        sweepAngle = 360f * progress.value,
                        useCenter = false,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(this.size.width - stroke, this.size.height - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        PhoneAppIcon(icon = info?.icon, phase = phase, accent = accent, size = 30.dp)
        if (info?.lifted?.isNotEmpty() == true) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(danger),
            )
        }
    }
}

internal val BallSize = 48.dp

/** 小球出现前与离开后的缩放：约等于胶囊里应用图标相对小球的大小，衔接时尺寸不跳。 */
private const val BALL_PRESENCE_SCALE = 0.55f
internal const val BALL_WINDOW_DP = 68
private val OverlayCorner = 24.dp
private const val HOLD_MS = 1_000L
private const val TAP_MAX_MS = 300L
