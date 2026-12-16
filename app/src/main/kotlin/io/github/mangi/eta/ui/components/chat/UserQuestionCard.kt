package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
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
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class UserQuestionActions(
    val drafts: Map<String, UserQuestionDraftUi>,
    val interactive: Boolean,
    val onToggle: (String, String, String) -> Unit,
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
    val preview = if (lastQuestion) completeAnswer?.message else validReplies[activeQuestion.id]?.let(activeQuestion::answerMessage)
    var previewExpanded by rememberSaveable(message.id, activeQuestion.id) { mutableStateOf(false) }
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
            if (request.questions.size > 1) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(stringResource(R.string.maple_question_position, activeIndex + 1, request.questions.size),
                        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                    Text(stringResource(R.string.maple_question_answered_count, validReplies.size, request.questions.size),
                        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.Top) {
                        Text(question.question, style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
                            color = MiuixTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
                        QuestionBadge(stringResource(if (question.multiSelect) R.string.maple_question_multi_select else R.string.maple_question_single_select),
                            tone = MapleTone.Accent)
                    }
                    Column(
                        modifier = if (question.multiSelect) Modifier else Modifier.selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                    ) {
                        question.options.filter { snapshot.answer == null || it.id in selected }.forEach { option ->
                            QuestionOption(
                                option = option, selected = option.id in selected, multiSelect = question.multiSelect,
                                enabled = editable,
                                onClick = { actions?.onToggle?.invoke(message.id, question.id, option.id) },
                            )
                        }
                    }
                    if (interactive && question.allowCustomAnswer) {
                        GlassTextField(
                            state = customInputs.getValue(question.id),
                            label = stringResource(R.string.maple_question_custom_answer),
                            useLabelAsPlaceholder = true,
                            enabled = editable,
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 3),
                            inputTransformation = InputTransformation.maxLength(UserQuestion.MAX_CUSTOM_CHARS),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (reply.customText.isNotBlank()) {
                        Text(reply.customText, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
                    }
                }
            }
            MapleExpand(visible = interactive && preview != null) {
                Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                    MapleSecondaryButton(
                        text = stringResource(if (previewExpanded) R.string.maple_question_collapse_preview else R.string.maple_question_expand_preview),
                        enabled = !draft.submitting, onClick = { previewExpanded = !previewExpanded },
                    )
                    MapleExpand(visible = previewExpanded) {
                        Text(preview.orEmpty(), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurface)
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
                        // 只有最后的显式确认才发送整组；点击选项、切页、展开预览都不发送。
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
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val haptics = rememberMapleHaptics()
    LaunchedEffect(activeIndex) {
        val offset = with(density) { ((MapleDimens.ButtonHeight + MapleDimens.IconEndPadding) * activeIndex.toFloat()).roundToPx() }
        scroll.animateScrollTo(offset, animationSpec = MapleMotion.spatial())
    }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        repeat(count) { index ->
            val description = stringResource(if (answered[index]) R.string.maple_question_answered else R.string.maple_question_unanswered)
            Button(
                onClick = { haptics.tick(); onNavigate(index) }, enabled = enabled,
                modifier = Modifier.width(MapleDimens.ButtonHeight).semantics {
                    selected = index == activeIndex
                    stateDescription = description
                },
                minWidth = MapleDimens.ButtonHeight, minHeight = MapleDimens.ButtonHeight,
                insideMargin = PaddingValues(MapleDimens.PageTopSpacing / 2), cornerRadius = MapleDimens.ButtonCorner,
                colors = if (index == activeIndex) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
            ) {
                Text(stringResource(if (answered[index]) R.string.maple_question_tab_answered else R.string.maple_question_tab_number, index + 1),
                    style = MiuixTheme.textStyles.body2)
            }
        }
    }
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
