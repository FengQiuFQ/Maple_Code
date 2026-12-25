package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.question.QuestionAnswerStatus
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionnaire
import io.github.mangi.eta.agent.question.UserQuestionOption
import io.github.mangi.eta.agent.question.UserQuestionReply
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserQuestionDraftUi
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class UserQuestionActions(
    val drafts: Map<String, UserQuestionDraftUi>,
    val interactive: Boolean,
    val onToggle: (String, String, String) -> Unit,
    val onCustomFocus: (String, String) -> Unit,
    val onCustomText: (String, String, String) -> Unit,
    val onNavigate: (String, String) -> Unit,
    val onConfirm: (String, String, String) -> Unit,
)

internal val LocalUserQuestionActions = staticCompositionLocalOf<UserQuestionActions?> { null }

/** 在正常消息流中展示，不抢焦点、不弹面板，确认才向 Runtime 提交。 */
@Composable
internal fun UserQuestionCard(message: ToolActivityMessageUi, modifier: Modifier = Modifier) {
    val snapshot = remember(message.command) { UserQuestionSnapshot.decode(message.command) }
    if (snapshot == null) {
        ToolActivityInline(message, onOpenBrowser = {}, showBrowserShortcut = false, modifier = modifier)
        return
    }
    val actions = LocalUserQuestionActions.current
    val draft = actions?.drafts?.get(message.id) ?: UserQuestionDraftUi()
    val pending = snapshot.answer == null && message.status == ToolActivityStatusUi.Running
    val interactive = pending && actions?.interactive == true && LocalChatSelection.current?.active != true
    val request = snapshot.request
    val customInputs = request.questions.associate { question ->
        question.id to key(message.id, question.id) {
            rememberTextFieldState(initialText = snapshot.answer?.answers?.find { it.questionId == question.id }?.customText
                ?: draft.forQuestion(question.id).customText)
        }
    }
    val currentActions by rememberUpdatedState(actions)
    val currentDraft by rememberUpdatedState(draft)
    LaunchedEffect(message.id, interactive) {
        if (!interactive) return@LaunchedEffect
        snapshotFlow { customInputs.mapValues { it.value.text.toString() } }.distinctUntilChanged().collect { texts ->
            texts.forEach { (questionId, text) ->
                if (text != currentDraft.forQuestion(questionId).customText) {
                    currentActions?.onCustomText?.invoke(message.id, questionId, text)
                }
            }
        }
    }
    // 页码只改变正在展示的问题，不提交答案；整组草稿由既有会话状态持有。
    var fallbackQuestionId by rememberSaveable(message.id) { mutableStateOf(request.questions.first().id) }
    val activeIndex = request.questions.indexOfFirst {
        it.id == (if (actions == null) fallbackQuestionId else draft.activeQuestionId)
    }.coerceAtLeast(0)
    val activeQuestion = request.questions[activeIndex]
    val replies = snapshot.answer?.answers ?: request.questions.map { question ->
        UserQuestionReply(question.id, draft.forQuestion(question.id).selectedOptionIds, customInputs.getValue(question.id).text.toString())
    }
    val validReplies = remember(request, replies) {
        request.questions.zip(replies).mapNotNull { (question, reply) ->
            runCatching { question.answer(reply.selectedOptionIds, reply.customText) }.getOrNull()
        }.associateBy { it.questionId }
    }
    val completeAnswer = remember(request, replies) { runCatching { request.answer(replies) }.getOrNull() }
    val customTooLong = replies.sumOf { it.customText.length } > UserQuestionnaire.MAX_TOTAL_CUSTOM_CHARS
    val lastQuestion = activeIndex == request.questions.lastIndex
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val canBrowse = !draft.submitting && LocalChatSelection.current?.active != true
    val navigate: (Int) -> Unit = { index ->
        if (interactive) {
            // 切页前同步当前输入缓冲区，快速切题也保留最后一个字符。
            actions?.onCustomText?.invoke(message.id, activeQuestion.id, customInputs.getValue(activeQuestion.id).text.toString())
        }
        focusManager.clearFocus()
        keyboard?.hide()
        actions?.onNavigate?.invoke(message.id, request.questions[index].id)
            ?: run { fallbackQuestionId = request.questions[index].id }
    }
    Card(modifier = modifier.fillMaxWidth().padding(
        horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.IconEndPadding,
    )) {
        Column(
            modifier = Modifier.fillMaxWidth().mapleAnimateContentSize().padding(MapleDimens.GroupSpacing),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MapleCrossfade(state = activeQuestion.multiSelect) { multiSelect ->
                    QuestionBadge(stringResource(if (multiSelect) R.string.maple_question_multi_select else R.string.maple_question_single_select),
                        tone = MapleTone.Accent)
                }
                if (request.questions.size > 1) {
                    Text(stringResource(R.string.maple_question_answered_count, validReplies.size, request.questions.size),
                        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
            if (request.questions.size > 1) {
                QuestionPages(
                    count = request.questions.size, activeIndex = activeIndex,
                    answered = request.questions.map { it.id in validReplies }, enabled = canBrowse, onNavigate = navigate,
                )
            }
            MapleCrossfade(state = activeQuestion.id) { questionId ->
                val question = request.questions.first { it.id == questionId }
                val reply = replies.first { it.questionId == questionId }
                val selected = reply.selectedOptionIds
                val editable = interactive && !draft.submitting && questionId == activeQuestion.id
                Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                    Text(
                        question.question, modifier = Modifier.fillMaxWidth(), autoSize = QuestionTitleAutoSize,
                        style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold, lineHeight = 1.4.em),
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Column(
                        modifier = if (question.multiSelect) Modifier else Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                    ) {
                        question.options.filter { snapshot.answer == null || it.id in selected }.forEach { option ->
                            QuestionOption(
                                option = option, selected = option.id in selected, multiSelect = question.multiSelect,
                                enabled = editable,
                                onClick = {
                                    focusManager.clearFocus()
                                    actions?.onToggle?.invoke(message.id, question.id, option.id)
                                },
                            )
                        }
                    }
                    if (interactive && question.allowCustomAnswer) {
                        val input = customInputs.getValue(question.id)
                        val hint = stringResource(R.string.maple_question_custom_answer)
                        val colors = GlassTextFieldDefaults.textFieldColors()
                        Box(Modifier.fillMaxWidth()) {
                            GlassTextField(
                                state = input, colors = colors, enabled = editable,
                                lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                                inputTransformation = InputTransformation.maxLength(UserQuestion.MAX_CUSTOM_CHARS),
                                modifier = Modifier.fillMaxWidth().onFocusChanged { focus ->
                                    if (editable && focus.isFocused && selected.isNotEmpty()) {
                                        actions?.onCustomFocus?.invoke(message.id, question.id)
                                    }
                                }.semantics { contentDescription = hint },
                            )
                            // MIUIX 内置 label 固定字号；只对空白提示自适应，不缩小真正输入的文字。
                            Box(
                                modifier = Modifier.matchParentSize().padding(horizontal = MapleDimens.CardContentPadding),
                                contentAlignment = Alignment.CenterStart,
                            ) {
                                MapleExpand(visible = input.text.isEmpty()) {
                                    Text(
                                        hint, modifier = Modifier.fillMaxWidth(), maxLines = 1,
                                        autoSize = QuestionHintAutoSize,
                                        style = MiuixTheme.textStyles.main.copy(fontWeight = FontWeight.Medium), color = colors.labelColor,
                                    )
                                }
                            }
                        }
                    } else if (reply.customText.isNotBlank()) {
                        Text(reply.customText, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
                    }
                }
            }
            MapleExpand(visible = interactive) {
                Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                    if (customTooLong) MapleInlineError(message = stringResource(
                        R.string.maple_question_custom_too_long, UserQuestionnaire.MAX_TOTAL_CUSTOM_CHARS,
                    ))
                    MapleInlineError(message = draft.error?.let { stringResource(it.questionErrorResource()) })
                }
            }
            if (request.questions.size > 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                    MapleSecondaryButton(
                        text = stringResource(R.string.maple_question_previous), modifier = Modifier.weight(1f),
                        enabled = canBrowse && activeIndex > 0, onClick = { navigate(activeIndex - 1) },
                    )
                    MapleSecondaryButton(
                        text = stringResource(R.string.maple_question_next), modifier = Modifier.weight(1f),
                        enabled = canBrowse && !lastQuestion && (!interactive || activeQuestion.id in validReplies),
                        onClick = { navigate(activeIndex + 1) },
                    )
                }
            }
            // 确认与翻页保持独立的点击区域，连续点击“下一题”也不会转成提交。
            MapleExpand(visible = interactive && lastQuestion) {
                MaplePrimaryButton(
                    text = stringResource(R.string.maple_question_confirm_send),
                    enabled = completeAnswer != null && !draft.submitting, loading = draft.submitting,
                    onClick = {
                        // 只有最后的显式确认才发送整组；点击选项、切页都不发送。
                        actions?.onConfirm?.invoke(message.id, activeQuestion.id, customInputs.getValue(activeQuestion.id).text.toString())
                        focusManager.clearFocus()
                        keyboard?.hide()
                    },
                )
            }
            MapleCrossfade(state = when {
                snapshot.answer != null -> R.string.maple_question_sent
                draft.submitting && interactive -> R.string.maple_question_sending
                pending && completeAnswer != null -> R.string.maple_question_ready_to_submit
                pending -> R.string.maple_question_waiting
                else -> R.string.maple_question_ended
            }) { status ->
                Text(
                    stringResource(status), style = MiuixTheme.textStyles.footnote1,
                    color = if (snapshot.answer != null) MapleTone.Positive.color() else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            if (!pending && snapshot.answer == null) MapleInlineError(message = message.resultSummary)
        }
    }
}

@Composable
private fun QuestionPages(
    count: Int,
    activeIndex: Int,
    answered: List<Boolean>,
    enabled: Boolean,
    onNavigate: (Int) -> Unit,
) {
    val haptics = rememberMapleHaptics()
    Row(
        modifier = Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (count > 4) MapleDimens.IconEndPadding / 2 else MapleDimens.IconEndPadding),
    ) {
        repeat(count) { index ->
            val description = stringResource(if (answered[index]) R.string.maple_question_answered else R.string.maple_question_unanswered)
            val position = stringResource(R.string.maple_question_position, index + 1, count)
            val background by animateColorAsState(
                when {
                    index == activeIndex -> MiuixTheme.colorScheme.primary
                    answered[index] -> MiuixTheme.colorScheme.primary.copy(alpha = 0.12f)
                    else -> MiuixTheme.colorScheme.secondaryVariant
                }, animationSpec = MapleMotion.standard(), label = "questionPageBackground",
            )
            val foreground by animateColorAsState(
                when {
                    index == activeIndex -> MiuixTheme.colorScheme.onPrimary
                    answered[index] -> MiuixTheme.colorScheme.primary
                    else -> MiuixTheme.colorScheme.onSurface
                }, animationSpec = MapleMotion.standard(), label = "questionPageForeground",
            )
            Button(
                onClick = { haptics.tick(); onNavigate(index) }, enabled = enabled,
                modifier = Modifier.weight(1f).semantics {
                    selected = index == activeIndex
                    contentDescription = position
                    stateDescription = description
                },
                minWidth = MapleDimens.PageTopSpacing, minHeight = MapleDimens.ButtonHeight,
                insideMargin = PaddingValues(MapleDimens.PageTopSpacing / 2), cornerRadius = MapleDimens.ButtonCorner,
                colors = ButtonDefaults.buttonColors(
                    color = background, contentColor = foreground,
                    disabledColor = background, disabledContentColor = foreground.copy(alpha = 0.5f),
                ),
            ) {
                Text(stringResource(R.string.maple_question_tab_number, index + 1),
                    style = MiuixTheme.textStyles.body2, maxLines = 1,
                    autoSize = QuestionHintAutoSize)
            }
        }
    }
}

private val QuestionHintAutoSize = TextAutoSize.StepBased(minFontSize = 1.sp, maxFontSize = 17.sp, stepSize = 0.5.sp)

/** 优先两行，按实际宽度在 20–17sp 间逐级缩小；到下限仍很长时完整换行，不截题目。 */
private object QuestionTitleAutoSize : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        for (size in 20 downTo 18) {
            val layout = performLayout(constraints, text, size.sp)
            if (layout.lineCount <= 2 && !layout.hasVisualOverflow) return size.sp
        }
        return 17.sp
    }

    override fun equals(other: Any?): Boolean = this === other
    override fun hashCode(): Int = System.identityHashCode(this)
}

@Composable
private fun QuestionOption(
    option: UserQuestionOption,
    selected: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val background by animateColorAsState(
        if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.12f) else MiuixTheme.colorScheme.secondaryVariant,
        animationSpec = MapleMotion.standard(), label = "questionOptionBackground",
    )
    Button(
        onClick = { haptics.tick(); onClick() }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().semantics {
            if (multiSelect) toggleableState = ToggleableState(selected) else this.selected = selected
        },
        minHeight = MapleDimens.ButtonHeight, cornerRadius = MapleDimens.ButtonCorner,
        insideMargin = PaddingValues(MapleDimens.GroupSpacing),
        colors = ButtonDefaults.buttonColors(
            color = background, contentColor = MiuixTheme.colorScheme.onSurface,
            disabledColor = background, disabledContentColor = MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (multiSelect) {
                Checkbox(state = ToggleableState(selected), onClick = null, modifier = Modifier.clearAndSetSemantics {})
            } else {
                RadioButton(selected = selected, onClick = null, modifier = Modifier.clearAndSetSemantics {})
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing / 2)) {
                Text(option.label, style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium),
                    color = MiuixTheme.colorScheme.onSurface)
                if (option.description.isNotBlank()) Text(option.description, style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                if (option.recommended) QuestionBadge(stringResource(R.string.maple_question_recommended), MapleTone.Positive)
            }
        }
    }
}

@Composable
private fun QuestionBadge(text: String, tone: MapleTone) {
    val color = tone.color()
    Text(text, style = MiuixTheme.textStyles.footnote2.copy(fontWeight = FontWeight.Medium), color = color,
        modifier = Modifier.squircleSurface(color = color.copy(alpha = 0.1f), cornerRadius = MapleDimens.ButtonCorner)
            .padding(horizontal = MapleDimens.IconEndPadding, vertical = MapleDimens.PageTopSpacing / 2))
}

private fun QuestionAnswerStatus.questionErrorResource(): Int = when (this) {
    QuestionAnswerStatus.InvalidAnswer -> R.string.maple_question_invalid_answer
    QuestionAnswerStatus.NotPending -> R.string.maple_question_not_pending
    QuestionAnswerStatus.AlreadyAnswered -> R.string.maple_question_already_answered
    QuestionAnswerStatus.Accepted, QuestionAnswerStatus.Unavailable -> R.string.maple_question_connection_failed
}
