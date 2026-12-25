package io.github.mangi.eta.agent.overlay.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.coroutineScope
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplaySnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.localizedText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 顶部状态胶囊：收起时只显示一句当前步骤（后台虚拟屏激活时右侧镶嵌 18×32.dp 实时微缩镜），
 * 点击展开补充、暂停、停止及画廊装裱式虚拟屏交互视窗。
 * 位置固定在状态栏下方居中，不随 Agent 的点击位置移动，避免和目标控件重叠。
 * 状态文字只在语义变化时以上滑淡入切换，流式正文不进入胶囊。
 */
@Composable
internal fun AgentOverlayCapsule(
    state: AgentOverlayState,
    expanded: Boolean,
    yielded: Boolean,
    onToggleExpanded: () -> Unit,
    onCollapsedSettled: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onSupplementModeChange: (Boolean) -> Unit,
    onSupplement: (String) -> Unit,
    virtualDisplay: VirtualDisplaySnapshot = VirtualDisplaySnapshot.Inactive,
    onTakeOverVirtualDisplay: () -> Unit = {},
    onResumeVirtualDisplay: () -> Unit = {},
    onFullscreenVirtualDisplay: () -> Unit = {},
    onTapVirtualCanvas: (Float, Float, Boolean) -> Unit = { _, _, _ -> },
    onSwipeVirtualCanvas: (Float, Float, Float, Float, Int) -> Unit = { _, _, _, _, _ -> },
    phone: PhoneCapsuleInfo? = null,
    onCollapseToBall: () -> Unit = {},
    onReturnToApp: () -> Unit = {},
    onDrag: (Float, Float) -> Unit = { _, _ -> },
    onDragEnd: () -> Unit = {},
    /** 收成小球：胶囊朝应用图标收拢并淡出，结束后回调 [onDissolved]，宿主再移除窗口。 */
    dissolving: Boolean = false,
    onDissolved: () -> Unit = {},
    /** 从小球展开时传入：胶囊从应用图标处放大出现；为 null 时照常从顶部滑入。 */
    enterOrigin: TransformOrigin? = null,
    diveInput: String? = null,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    var supplementMode by remember { mutableStateOf(false) }
    val supplementText = remember { TextFieldState() }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    fun setSupplementMode(enabled: Boolean) {
        onSupplementModeChange(enabled)
        supplementMode = enabled
        if (!enabled) supplementText.clearText()
    }

    // 收起键盘后再切换窗口焦点，避免输入法在窗口失焦瞬间闪退或残留。
    fun leaveSupplementMode(then: () -> Unit = {}) {
        focusManager.clearFocus(force = true)
        keyboard?.hide()
        scope.launch {
            delay(80)
            setSupplementMode(false)
            then()
        }
    }

    LaunchedEffect(expanded) {
        if (!expanded && supplementMode) leaveSupplementMode()
    }

    // 为 Agent 手势让路：使用平滑减速曲线，不用弹簧回弹。
    val clearance by animateFloatAsState(
        targetValue = if (yielded) 1f else 0f,
        animationSpec = if (yielded) {
            tween(durationMillis = 180, easing = FastOutLinearInEasing)
        } else {
            tween(durationMillis = 240, easing = SmoothOutEasing)
        },
        label = "capsule_clearance",
    )
    val accent by animateColorAsState(overlayPhaseAccent(state.phase), tween(240), label = "capsule_accent")
    val statusText = state.status.localizedText()
    val expandDescription = stringResource(R.string.overlay_capsule_toggle, statusText)
    // 展开进度只驱动绘制层的透明度与位移，不参与测量；控制区用 AnimatedVisibility 只在两端各测一次。
    val expansion by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = tween(durationMillis = 260, easing = SmoothOutEasing),
        label = "capsule_expansion",
        finishedListener = { value -> if (value == 0f) onCollapsedSettled() },
    )

    val targetCapsuleWidth by animateDpAsState(
        targetValue = when {
            virtualDisplay.active && expanded -> StageCapsuleWidth
            virtualDisplay.active -> MicroLensCapsuleWidth
            else -> DefaultCapsuleWidth
        },
        animationSpec = tween(durationMillis = 260, easing = SmoothOutEasing),
        label = "capsule_width",
    )
    val targetCapsuleCorner by animateDpAsState(
        targetValue = if (virtualDisplay.active && expanded) StageOuterCorner else CapsuleCorner,
        animationSpec = tween(durationMillis = 260, easing = SmoothOutEasing),
        label = "capsule_corner",
    )

    // 收拢的支点是收起态里应用图标的中心；按实际测得的胶囊区域换算成比例。
    val density = LocalDensity.current
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    val iconOrigin = remember(hostSize, virtualDisplay.active, density) {
        if (hostSize.width <= 0 || hostSize.height <= 0) {
            enterOrigin ?: TransformOrigin.Center
        } else {
            with(density) {
                val center = capsuleIconCenter(hostSize.width.toDp(), virtualDisplay.active)
                TransformOrigin(
                    (center.x.toPx() / hostSize.width).coerceIn(0f, 1f),
                    (center.y.toPx() / hostSize.height).coerceIn(0f, 1f),
                )
            }
        }
    }
    val dissolveScale = remember { Animatable(1f) }
    val dissolveAlpha = remember { Animatable(1f) }
    val currentOnDissolved by rememberUpdatedState(onDissolved)
    LaunchedEffect(dissolving) {
        if (!dissolving) return@LaunchedEffect
        coroutineScope {
            launch { dissolveScale.animateTo(CAPSULE_DISSOLVE_SCALE, MapleMotion.spatial()) }
            launch { dissolveAlpha.animateTo(0f, MapleMotion.exit()) }
        }
        currentOnDissolved()
    }
    val haptics = rememberMapleHaptics()

    AnimatedVisibility(
        visible = visible && !virtualDisplay.materializingToMain,
        enter = if (enterOrigin != null) {
            scaleIn(MapleMotion.spatial(), initialScale = CAPSULE_DISSOLVE_SCALE, transformOrigin = enterOrigin) +
                fadeIn(MapleMotion.standard())
        } else {
            slideInVertically(tween(durationMillis = 260, easing = SmoothOutEasing)) { -it } +
                fadeIn(tween(180))
        },
        exit = slideOutVertically(tween(durationMillis = 200, easing = FastOutSlowInEasing)) { -it } +
            fadeOut(tween(140)),
    ) {
        val capsuleShape = RoundedCornerShape(targetCapsuleCorner)
        val capsuleBg = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.95f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { hostSize = it }
                .graphicsLayer {
                    scaleX = dissolveScale.value
                    scaleY = dissolveScale.value
                    alpha = dissolveAlpha.value
                    transformOrigin = iconOrigin
                },
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .width(targetCapsuleWidth)
                    .graphicsLayer {
                        val shrink = 1f - 0.08f * clearance
                        scaleX = shrink
                        scaleY = shrink
                        translationY = -12.dp.toPx() * clearance
                        alpha = 1f - clearance
                        transformOrigin = TransformOrigin(0.5f, 0f)
                    }
                    .shadow(
                        elevation = 10.dp,
                        shape = capsuleShape,
                        ambientColor = accent,
                        spotColor = accent,
                    )
                    .clip(capsuleShape)
                    .background(capsuleBg, capsuleShape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        // 拖动胶囊：松手后由宿主吸附到左、中、右并记住位置。
                        .pointerInput(Unit) {
                            detectDragGestures(onDragEnd = onDragEnd, onDragCancel = onDragEnd) { change, amount ->
                                change.consume()
                                onDrag(amount.x, amount.y)
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onToggleExpanded,
                        )
                        .semantics { contentDescription = expandDescription }
                        .padding(
                            start = 13.dp,
                            end = if (virtualDisplay.active && !expanded) 10.dp else 16.dp,
                            top = 9.5.dp,
                            bottom = 9.5.dp,
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (phone != null) {
                        // 点左端的应用图标收成小球：胶囊收进图标，小球从原地弹到近侧屏幕边。
                        Box(
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {
                                    haptics.click()
                                    onCollapseToBall()
                                },
                            ),
                        ) {
                            PhoneAppIcon(icon = phone.icon, phase = state.phase, accent = accent)
                        }
                    } else {
                        PhaseIndicator(phase = state.phase, accent = accent)
                    }
                    Spacer(Modifier.width(9.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        AnimatedContent(
                            targetState = statusText,
                            transitionSpec = {
                                (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220))) togetherWith
                                    (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(160))) using
                                    SizeTransform(clip = true) { _, _ -> snap() }
                            },
                            label = "capsule_status",
                        ) { text ->
                            Text(
                                text = text,
                                color = MiuixTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!expanded && !diveInput.isNullOrBlank() && state.phase == AgentOverlayPhase.RUNNING) {
                            ThoughtLine(thought = diveInput)
                        } else if (phone != null) {
                            PhoneProgressLine(info = phone)
                        } else {
                            ThoughtLine(thought = state.thought.takeIf { state.phase == AgentOverlayPhase.RUNNING }.orEmpty())
                        }
                    }
                    AnimatedVisibility(
                        visible = virtualDisplay.active && !expanded,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(120)),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(8.dp))
                            VirtualDisplayMicroLens(
                                snapshot = virtualDisplay,
                                accent = accent,
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically(tween(durationMillis = 260, easing = SmoothOutEasing), clip = true) +
                        fadeIn(tween(180, delayMillis = 40)),
                    exit = shrinkVertically(tween(durationMillis = 220, easing = SmoothOutEasing), clip = true) +
                        fadeOut(tween(110)),
                ) {
                    Column(
                        modifier = Modifier
                            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                            .graphicsLayer { translationY = (1f - expansion) * -6.dp.toPx() },
                    ) {
                        if (virtualDisplay.active && !supplementMode) {
                            VirtualDisplayStageSection(
                                snapshot = virtualDisplay,
                                accent = accent,
                                isPaused = state.phase == AgentOverlayPhase.PAUSED,
                                onTakeOver = onTakeOverVirtualDisplay,
                                onResumeAuto = onResumeVirtualDisplay,
                                onFullscreen = onFullscreenVirtualDisplay,
                                onTapCanvas = onTapVirtualCanvas,
                                onSwipeCanvas = onSwipeVirtualCanvas,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        if (supplementMode) {
                            OverlaySupplementInput(
                                state = supplementText,
                                onCancel = { leaveSupplementMode() },
                                onSend = {
                                    val text = supplementText.text.toString().trim()
                                    if (text.isNotBlank()) leaveSupplementMode { onSupplement(text) }
                                },
                            )
                        } else if (phone != null) {
                            PhoneExpandedSection(
                                state = state,
                                phone = phone,
                                onSupplementMode = { setSupplementMode(true) },
                                onPause = onPause,
                                onResume = onResume,
                                onStop = onStop,
                                onCollapseToBall = onCollapseToBall,
                                onReturnToApp = onReturnToApp,
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                            ) {
                                CapsuleAction(
                                    icon = Icons.Rounded.Edit,
                                    label = stringResource(R.string.overlay_supplement),
                                    tint = MiuixTheme.colorScheme.onSurface,
                                    onClick = { setSupplementMode(true) },
                                )
                                if (state.phase == AgentOverlayPhase.RUNNING) {
                                    CapsuleAction(
                                        icon = Icons.Rounded.Pause,
                                        label = stringResource(R.string.overlay_pause),
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        onClick = onPause,
                                    )
                                } else if (state.phase == AgentOverlayPhase.PAUSED) {
                                    CapsuleAction(
                                        icon = Icons.Rounded.PlayArrow,
                                        label = stringResource(R.string.overlay_resume),
                                        tint = MiuixTheme.colorScheme.primary,
                                        onClick = onResume,
                                    )
                                }
                                CapsuleAction(
                                    icon = Icons.Rounded.Stop,
                                    label = stringResource(R.string.action_stop),
                                    tint = MiuixTheme.colorScheme.error,
                                    onClick = onStop,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 手机任务的卡片：想法、最近几步、已解除限制，以及插话、暂停（按住停止）、收成小球、回到 Maple_Code、停止。 */
@Composable
private fun PhoneExpandedSection(
    state: AgentOverlayState,
    phone: PhoneCapsuleInfo,
    onSupplementMode: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    onCollapseToBall: () -> Unit,
    onReturnToApp: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (state.thought.isNotBlank()) {
            Text(
                text = state.thought,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                maxLines = 3,
                overflow = TextOverflow.StartEllipsis,
            )
        }
        if (phone.recent.isNotEmpty()) PhoneRecentSteps(recent = phone.recent)
        PhoneLiftedNotice(lifted = phone.lifted)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CapsuleAction(
                icon = Icons.Rounded.Edit,
                label = stringResource(R.string.overlay_supplement),
                tint = MiuixTheme.colorScheme.onSurface,
                onClick = onSupplementMode,
            )
            if (state.phase == AgentOverlayPhase.RUNNING || state.phase == AgentOverlayPhase.PAUSED) {
                HoldToStopButton(
                    paused = state.phase == AgentOverlayPhase.PAUSED,
                    onToggle = if (state.phase == AgentOverlayPhase.PAUSED) onResume else onPause,
                    onHoldStop = onStop,
                )
            }
            CapsuleAction(
                icon = Icons.Rounded.KeyboardArrowDown,
                label = stringResource(R.string.maple_phone_overlay_collapse),
                tint = MiuixTheme.colorScheme.onSurface,
                onClick = onCollapseToBall,
            )
            CapsuleAction(
                icon = Icons.Rounded.Home,
                label = stringResource(R.string.maple_phone_overlay_return),
                tint = MiuixTheme.colorScheme.onSurface,
                onClick = onReturnToApp,
            )
            CapsuleAction(
                icon = Icons.Rounded.Stop,
                label = stringResource(R.string.action_stop),
                tint = MiuixTheme.colorScheme.error,
                onClick = onStop,
            )
        }
        Text(
            text = stringResource(R.string.maple_phone_overlay_hold_hint),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            fontSize = 10.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/** 运行中是旋转的弧形光点，暂停为静止空心环，结束为实心点；只在运行时持有帧动画。 */
@Composable
private fun PhaseIndicator(phase: AgentOverlayPhase, accent: Color) {
    val size = 14.dp
    if (phase != AgentOverlayPhase.RUNNING) {
        Box(
            modifier = Modifier
                .size(size)
                .drawBehind {
                    val radius = this.size.minDimension / 2f
                    if (phase == AgentOverlayPhase.PAUSED) {
                        drawCircle(accent, radius * 0.78f, style = androidx.compose.ui.graphics.drawscope.Stroke(radius * 0.32f))
                    } else {
                        drawCircle(accent, radius * 0.6f)
                    }
                },
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "capsule_indicator")
    val rotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = androidx.compose.animation.core.LinearEasing)),
        label = "capsule_indicator_rotation",
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "capsule_indicator_breathe",
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer { rotationZ = rotation }
            .drawBehind {
                val radius = this.size.minDimension / 2f
                val center = Offset(radius, radius)
                drawCircle(accent.copy(alpha = 0.18f), radius)
                drawArc(
                    brush = Brush.sweepGradient(listOf(Color.Transparent, accent), center),
                    startAngle = 0f,
                    sweepAngle = 300f,
                    useCenter = false,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(radius * 0.34f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                )
                drawCircle(accent.copy(alpha = breathe), radius * 0.26f, center)
            },
    )
}

/**
 * 思考尾句：单行、从左侧裁掉旧内容，让最新的字始终可见。
 * 流式增量只改文字，不做逐字动画；行的出现与消失用高度不变的淡入淡出，避免胶囊上下跳动。
 */
@Composable
private fun ThoughtLine(thought: String) {
    val shown = thought.isNotBlank()
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(220), label = "thought_alpha")
    var lastThought by remember { mutableStateOf("") }
    if (shown) lastThought = thought
    Text(
        text = lastThought,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        maxLines = 1,
        // 起始端省略：保留尾部最新的推理，像滚动字幕一样向前推进。
        overflow = TextOverflow.StartEllipsis,
        modifier = Modifier
            .padding(top = 1.dp)
            .graphicsLayer { this.alpha = alpha },
    )
}

@Composable
private fun CapsuleAction(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        backgroundColor = MiuixTheme.colorScheme.surfaceContainerHigh,
        minWidth = 40.dp,
        minHeight = 34.dp,
        cornerRadius = 17.dp,
    ) {
        Icon(imageVector = icon, contentDescription = label, modifier = Modifier.size(17.dp), tint = tint)
    }
}

private val CapsuleCorner = 22.dp

/** 胶囊外框与第一行的内边距、图标尺寸；[capsuleIconCenter] 按它们算图标位置，改布局时同步。 */
private val CapsuleOuterHorizontal = 12.dp
private val CapsuleOuterVertical = 6.dp
private val CapsuleRowStart = 13.dp
private val CapsuleRowTop = 9.5.dp
private val CapsuleIconSize = 26.dp

/** 收成小球时胶囊缩到的比例（从小球展开时也从这个比例放大）。 */
private const val CAPSULE_DISSOLVE_SCALE = 0.3f

/**
 * 收起态胶囊里应用图标中心相对胶囊窗口左上角的位置。胶囊在窗口里水平居中，
 * 收成小球、从小球展开的动画都以这里为起止点。
 */
internal fun capsuleIconCenter(windowWidth: Dp, virtualDisplayActive: Boolean): DpOffset {
    val capsuleWidth = if (virtualDisplayActive) MicroLensCapsuleWidth else DefaultCapsuleWidth
    val capsuleLeft = (windowWidth - capsuleWidth - CapsuleOuterHorizontal * 2) / 2 + CapsuleOuterHorizontal
    return DpOffset(
        x = capsuleLeft + CapsuleRowStart + CapsuleIconSize / 2,
        y = CapsuleOuterVertical + CapsuleRowTop + CapsuleIconSize / 2,
    )
}
private val StageOuterCorner = 28.dp
private val SmoothOutEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
