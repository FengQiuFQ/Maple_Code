package io.github.mangi.eta.agent.voice.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 单行屏上输入栏；字幕由独立窗口绘制，草稿和执行状态由宿主持有。 */
@Composable
internal fun MapleDiveComposer(
    input: TextFieldState,
    lastInput: String,
    speech: EtaSpeechState,
    speechLevel: Float,
    running: Boolean,
    recognitionEnabled: Boolean,
    onExpand: (focus: Boolean) -> Unit,
    onCollapse: () -> Unit,
    onSubmit: () -> Unit,
    onMic: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    focusInput: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    val labelStyle = MiuixTheme.textStyles.body2
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val windowInfo = LocalWindowInfo.current
    var requestInputFocus by remember { mutableStateOf(false) }
    val editing = expanded && (!running || focusInput || speech.active)
    val availableWidth = (LocalConfiguration.current.screenWidthDp.dp - MapleDimens.PageHorizontal * 2)
        .coerceIn(0.dp, MapleDiveComposerDimens.MaxWidth)
    val shape = remember { GlassShape(MapleDiveComposerDimens.CornerRadius) }
    val canSend = editing && input.text.isNotBlank() && !speech.active
    val activateInput = rememberHapticClick {
        requestInputFocus = true
        onExpand(true)
    }
    val collapse = rememberHapticClick {
        requestInputFocus = false
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        onCollapse()
    }
    val close = rememberHapticClick {
        requestInputFocus = false
        keyboard?.hide()
        focusManager.clearFocus(force = true)
        onClose()
    }
    LaunchedEffect(editing, focusInput, speech.active, requestInputFocus) {
        if (!editing || speech.active) {
            requestInputFocus = false
            keyboard?.hide()
            focusManager.clearFocus(force = true)
            return@LaunchedEffect
        }
        if (!focusInput) {
            keyboard?.hide()
            focusManager.clearFocus(force = true)
            return@LaunchedEffect
        }
        // 只有明确点过输入区域才请求键盘；宿主更新窗口焦点标记本身不触发输入。
        if (!requestInputFocus) return@LaunchedEffect
        withFrameNanos { }
        snapshotFlow { windowInfo.isWindowFocused }.first { it }
        focusRequester.requestFocus()
        withFrameNanos { }
        keyboard?.show()
        requestInputFocus = false
    }
    val action = when {
        speech.phase == EtaSpeechPhase.STARTING -> DiveComposerAction.Starting
        speech.phase == EtaSpeechPhase.LISTENING -> DiveComposerAction.Listening
        speech.phase == EtaSpeechPhase.RECOGNIZING -> DiveComposerAction.Recognizing
        running -> DiveComposerAction.Send
        input.text.isNotBlank() || !recognitionEnabled -> DiveComposerAction.Send
        else -> DiveComposerAction.Microphone
    }
    val actionClick = rememberHapticClick {
        if (!editing) return@rememberHapticClick
        when (action) {
            DiveComposerAction.Stop -> onStop()
            DiveComposerAction.Send -> if (canSend) onSubmit()
            DiveComposerAction.Microphone, DiveComposerAction.Listening -> {
                requestInputFocus = false
                keyboard?.hide()
                focusManager.clearFocus(force = true)
                onMic()
            }
            DiveComposerAction.Starting, DiveComposerAction.Recognizing -> Unit
        }
    }
    val collapsedLabel = when {
        speech.phase == EtaSpeechPhase.STARTING -> stringResource(R.string.maple_dive_composer_speech_starting)
        speech.phase == EtaSpeechPhase.RECOGNIZING -> stringResource(R.string.maple_dive_composer_speech_recognizing)
        speech.active -> stringResource(R.string.voice_listening)
        lastInput.isBlank() -> stringResource(R.string.maple_dive_title)
        else -> lastInput.take(160).replace('\n', ' ').replace('\r', ' ')
    }
    val measurer = rememberTextMeasurer()
    val hint = stringResource(R.string.maple_dive_composer_input_hint)
    val inputStyle = MiuixTheme.textStyles.body1
    val labelWidth = remember(measurer, collapsedLabel, labelStyle, inputStyle, hint) {
        maxOf(
            measurer.measure(collapsedLabel, style = labelStyle, maxLines = 1).size.width,
            measurer.measure(hint, style = inputStyle, maxLines = 1).size.width,
        )
    }
    val padding = MapleDimens.CardContentPadding + MapleDimens.PageTopSpacing
    val editorWidth = (availableWidth - padding - MapleDimens.CommandRowHeight * 3).coerceAtLeast(0.dp)
    val compactWidth = (with(LocalDensity.current) { labelWidth.toDp() } + padding +
        MapleDimens.IconEndPadding + MapleDimens.CommandRowHeight * 3)
        .coerceAtMost((availableWidth - MapleDimens.PageHorizontal * 2).coerceAtLeast(0.dp))
    // 窗口保持不动；只有这一条弹簧改变胶囊宽度。文字按终态排版，不随每一帧重新截断。
    val barWidth = animateDpAsState(
        if (editing) availableWidth else compactWidth, MapleMotion.spatial(), label = "dive_composer",
    )
    Row(
        modifier = modifier
            .layout { measurable, constraints ->
                val width = constraints.constrainWidth(barWidth.value.roundToPx())
                val row = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                layout(width, row.height) { row.place(0, 0) }
            }
            .height(MapleDimens.ButtonHeight)
            .clip(shape)
            .background(colors.surfaceContainer)
            .border(MapleDiveComposerDimens.SurfaceStroke, colors.outline.copy(alpha = 0.3f), shape)
            .padding(start = MapleDimens.CardContentPadding, end = MapleDimens.PageTopSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MapleCrossfade(
            state = editing,
            modifier = Modifier.weight(1f).clipToBounds(),
            transform = if (editing) ExpandComposer else CollapseComposer,
        ) { editor ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (editor) {
                    Box(
                        modifier = Modifier.weight(1f).height(MapleDimens.CommandRowHeight)
                            .clipToBounds().wrapContentWidth(Alignment.Start, unbounded = true).width(editorWidth),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        BasicTextField(
                            state = input,
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                            enabled = editing && !speech.active,
                            readOnly = !focusInput,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            textStyle = inputStyle.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            onKeyboardAction = { if (canSend) actionClick() },
                            decorator = { field ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (input.text.isEmpty()) {
                                        Text(
                                            text = stringResource(when (speech.phase) {
                                                EtaSpeechPhase.IDLE -> if (running) R.string.overlay_supplement else R.string.maple_dive_composer_input_hint
                                                EtaSpeechPhase.STARTING -> R.string.maple_dive_composer_speech_starting
                                                EtaSpeechPhase.LISTENING -> R.string.maple_dive_composer_speech_listening
                                                EtaSpeechPhase.RECOGNIZING -> R.string.maple_dive_composer_speech_recognizing
                                            }),
                                            style = inputStyle,
                                            color = colors.onSurfaceVariantSummary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                        )
                                    }
                                    field()
                                }
                            },
                        )
                        if (editing && !focusInput && !speech.active && !running) {
                            val description = stringResource(R.string.maple_dive_composer_edit)
                            Box(Modifier.matchParentSize().clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = activateInput,
                            ).semantics { contentDescription = description })
                        }
                    }
                    DiveComposerActionButton(action, speechLevel, canSend, actionClick)
                    DiveComposerIconButton(
                        description = stringResource(R.string.maple_dive_composer_collapse),
                        onClick = collapse,
                        enabled = editing,
                    ) { Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(MapleDimens.ButtonIconSize)) }
                } else {
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier.weight(1f).height(MapleDimens.CommandRowHeight)
                            .maplePressScale(interaction)
                            .clickable(
                                enabled = !editing,
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Button,
                                onClickLabel = stringResource(if (running) R.string.overlay_supplement else R.string.maple_dive_composer_expand),
                                onClick = if (running) activateInput else rememberHapticClick { onExpand(false) },
                            )
                            .padding(end = MapleDimens.IconEndPadding)
                            .clipToBounds().wrapContentWidth(Alignment.Start, unbounded = true)
                            .width((compactWidth - padding - MapleDimens.IconEndPadding - MapleDimens.CommandRowHeight * 3)
                                .coerceAtLeast(0.dp)),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Text(
                            text = collapsedLabel,
                            style = labelStyle,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DiveComposerIconButton(
                        description = stringResource(R.string.maple_dive_composer_edit),
                        onClick = activateInput,
                        enabled = !editing,
                    ) { Icon(Icons.Rounded.Keyboard, null, Modifier.size(MapleDimens.ButtonIconSize)) }
                    if (speech.active) {
                        DiveComposerActionButton(action, speechLevel, false, rememberHapticClick(onMic))
                    } else DiveComposerIconButton(
                        description = stringResource(R.string.maple_dive_composer_speech_start),
                        onClick = rememberHapticClick(onMic),
                        enabled = !editing && recognitionEnabled,
                    ) { Icon(Icons.Rounded.Mic, null, Modifier.size(MapleDimens.ButtonIconSize)) }
                }
            }
        }
        if (running) {
            DiveComposerActionButton(DiveComposerAction.Stop, speechLevel, false, rememberHapticClick(onStop))
        } else {
            DiveComposerIconButton(
                description = stringResource(R.string.maple_dive_composer_close),
                onClick = close,
            ) { Icon(Icons.Rounded.Close, null, Modifier.size(MapleDimens.ButtonIconSize)) }
        }
    }
}

// 保持内外同宽，避免在外层宽度弹簧上再叠加尺寸过渡。新旧字行错开半行交接。
private fun composerSwap(direction: Int) = ContentTransform(
    targetContentEnter = fadeIn(MapleMotion.fast()) +
        slideInVertically(MapleMotion.spatial()) { it * direction / 2 },
    initialContentExit = fadeOut(MapleMotion.fast()) +
        slideOutVertically(MapleMotion.spatial()) { -it * direction / 2 },
    sizeTransform = null,
)

private val ExpandComposer = composerSwap(1)
private val CollapseComposer = composerSwap(-1)

private enum class DiveComposerAction { Microphone, Starting, Listening, Recognizing, Send, Stop }

@Composable
private fun DiveComposerActionButton(action: DiveComposerAction, speechLevel: Float, canSend: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val enabled = when (action) {
        DiveComposerAction.Starting, DiveComposerAction.Recognizing -> false
        DiveComposerAction.Send -> canSend
        else -> true
    }
    val description = stringResource(when (action) {
        DiveComposerAction.Microphone -> R.string.maple_dive_composer_speech_start
        DiveComposerAction.Starting -> R.string.maple_dive_composer_speech_starting
        DiveComposerAction.Listening -> R.string.maple_dive_composer_speech_finish
        DiveComposerAction.Recognizing -> R.string.maple_dive_composer_speech_recognizing
        DiveComposerAction.Send -> R.string.maple_dive_composer_send
        DiveComposerAction.Stop -> R.string.maple_dive_composer_stop
    })
    val emphasized = enabled && (action == DiveComposerAction.Send || action == DiveComposerAction.Stop)
    val background by animateColorAsState(
        targetValue = when {
            emphasized -> colors.primary
            action == DiveComposerAction.Listening -> colors.primary.copy(alpha = 0.12f)
            else -> colors.surfaceContainerHigh
        },
        animationSpec = MapleMotion.fast(),
        label = "dive_action_background",
    )
    val tint by animateColorAsState(
        targetValue = when {
            emphasized -> colors.onPrimary
            !enabled -> colors.disabledOnSecondaryVariant
            else -> colors.onSurfaceVariantActions
        },
        animationSpec = MapleMotion.fast(),
        label = "dive_action_tint",
    )
    val level by animateMapleProgress(if (speechLevel.isFinite()) speechLevel else 0f)
    DiveComposerIconButton(description, onClick, enabled, background) {
        MapleCrossfade(state = action, contentAlignment = Alignment.Center) { target ->
            when (target) {
                DiveComposerAction.Starting, DiveComposerAction.Recognizing -> InfiniteProgressIndicator(
                    color = colors.primary,
                    size = MapleDimens.ButtonIconSize,
                )
                DiveComposerAction.Listening -> Canvas(Modifier.size(MapleDimens.ButtonIconSize)) {
                    val stroke = size.width / 10f
                    DiveSpeechBarWeights.forEachIndexed { index, weight ->
                        val x = size.width * (index + 0.5f) / DiveSpeechBarWeights.size
                        val halfHeight = (stroke + (size.height - stroke) * level * weight) / 2f
                        drawLine(colors.primary, Offset(x, center.y - halfHeight), Offset(x, center.y + halfHeight), stroke, StrokeCap.Round)
                    }
                }
                else -> Icon(
                    imageVector = when (target) {
                        DiveComposerAction.Microphone -> Icons.Rounded.Mic
                        DiveComposerAction.Send -> Icons.Rounded.ArrowUpward
                        else -> Icons.Rounded.Stop
                    },
                    contentDescription = null,
                    modifier = Modifier.size(MapleDimens.ButtonIconSize),
                    tint = tint,
                )
            }
        }
    }
}

@Composable
private fun DiveComposerIconButton(
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    background: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        minWidth = MapleDimens.CommandRowHeight,
        minHeight = MapleDimens.CommandRowHeight,
        modifier = Modifier.size(MapleDimens.CommandRowHeight).semantics { contentDescription = description },
    ) {
        Box(
            modifier = Modifier.size(MapleDimens.InlineButtonHeight).clip(CircleShape)
                .then(if (background != Color.Unspecified) Modifier.background(background) else Modifier),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

private val DiveSpeechBarWeights = floatArrayOf(0.45f, 0.8f, 1f, 0.7f, 0.4f)
