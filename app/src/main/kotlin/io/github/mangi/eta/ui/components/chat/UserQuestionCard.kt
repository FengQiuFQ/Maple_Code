package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.question.QuestionAnswerStatus
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionOption
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserQuestionDraftUi
import kotlinx.coroutines.flow.distinctUntilChanged
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class UserQuestionActions(
    val drafts: Map<String, UserQuestionDraftUi>,
    val interactive: Boolean,
    val onToggle: (String, String) -> Unit,
    val onCustomText: (String, String) -> Unit,
    val onConfirm: (String, String) -> Unit,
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
    val selected = snapshot.answer?.selectedOptionIds ?: draft.selectedOptionIds
    val request = snapshot.request
    val customInput = rememberTextFieldState(initialText = snapshot.answer?.customText ?: draft.customText)
    val currentActions by rememberUpdatedState(actions)
    val currentDraftText by rememberUpdatedState(draft.customText)
    LaunchedEffect(message.id, interactive) {
        if (!interactive) return@LaunchedEffect
        snapshotFlow { customInput.text.toString() }.distinctUntilChanged().collect { text ->
            if (text != currentDraftText) currentActions?.onCustomText?.invoke(message.id, text)
        }
    }
    val preview = remember(request, selected, customInput.text.toString()) {
        runCatching { request.answer(selected, customInput.text.toString()).message }.getOrNull()
    }
    var previewExpanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    Card(modifier = modifier.fillMaxWidth().padding(
        horizontal = MapleDimens.CardContentPadding, vertical = MapleDimens.IconEndPadding,
    )) {
        Column(
            modifier = Modifier.fillMaxWidth().mapleAnimateContentSize().padding(MapleDimens.CardContentPadding),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.Top) {
                Text(
                    text = request.question,
                    style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                QuestionBadge(
                    text = stringResource(if (request.multiSelect) R.string.maple_question_multi_select else R.string.maple_question_single_select),
                    tone = MapleTone.Accent,
                )
            }
            Column(
                modifier = if (request.multiSelect) Modifier else Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            ) {
                request.options.filter { snapshot.answer == null || it.id in selected }.forEach { option ->
                    QuestionOption(
                        option = option, selected = option.id in selected, multiSelect = request.multiSelect,
                        enabled = interactive && !draft.submitting,
                        onClick = { actions?.onToggle?.invoke(message.id, option.id) },
                    )
                }
            }
            MapleExpand(visible = interactive) {
                Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
                    if (request.allowCustomAnswer) {
                        GlassTextField(
                            state = customInput,
                            label = stringResource(R.string.maple_question_custom_answer),
                            useLabelAsPlaceholder = true,
                            enabled = !draft.submitting,
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                            inputTransformation = InputTransformation.maxLength(UserQuestion.MAX_CUSTOM_CHARS),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    MapleExpand(visible = preview != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                            Text(stringResource(R.string.maple_question_preview), style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                            Text(
                                text = preview.orEmpty(), style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = if (previewExpanded) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
                            )
                            MapleInlineButton(
                                text = stringResource(if (previewExpanded) R.string.maple_question_collapse_preview else R.string.maple_question_expand_preview),
                                onClick = { previewExpanded = !previewExpanded },
                            )
                        }
                    }
                    MapleInlineError(message = draft.error?.let { stringResource(it.questionErrorResource()) })
                    MaplePrimaryButton(
                        text = stringResource(R.string.maple_question_confirm_send),
                        enabled = preview != null && !draft.submitting, loading = draft.submitting,
                        onClick = {
                            // 确认直接读取编辑缓冲区，最后一个输入字符不依赖异步草稿同步。
                            actions?.onConfirm?.invoke(message.id, customInput.text.toString())
                            focusManager.clearFocus()
                            keyboard?.hide()
                        },
                    )
                }
            }
            MapleCrossfade(state = when {
                snapshot.answer != null -> R.string.maple_question_sent
                draft.submitting && interactive -> R.string.maple_question_sending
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
private fun QuestionOption(
    option: UserQuestionOption,
    selected: Boolean,
    multiSelect: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val outline by animateColorAsState(
        if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.16f),
        animationSpec = MapleMotion.standard(), label = "questionOptionOutline",
    )
    val onSelect = { haptics.tick(); onClick() }
    val selection = if (multiSelect) {
        Modifier.toggleable(value = selected, enabled = enabled, role = Role.Checkbox, onValueChange = { onSelect() })
    } else {
        Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
    }
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(MapleDimens.ButtonCorner))
            .border(MapleDimens.SelectionBorderWidth, outline, RoundedCornerShape(MapleDimens.ButtonCorner))
            .then(selection).padding(MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (multiSelect) {
            Checkbox(state = ToggleableState(selected), onClick = null, modifier = Modifier.clearAndSetSemantics {})
        } else {
            RadioButton(selected = selected, onClick = null, modifier = Modifier.clearAndSetSemantics {})
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
            Text(option.label, style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.Medium),
                color = MiuixTheme.colorScheme.onSurface)
            if (option.description.isNotBlank()) Text(option.description, style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            if (option.recommended) QuestionBadge(stringResource(R.string.maple_question_recommended), MapleTone.Positive)
        }
    }
}

@Composable
private fun QuestionBadge(text: String, tone: MapleTone) {
    val color = tone.color()
    Text(text, style = MiuixTheme.textStyles.footnote2.copy(fontWeight = FontWeight.Medium), color = color,
        modifier = Modifier.squircleSurface(color.copy(alpha = 0.1f), cornerRadius = MapleDimens.ButtonCorner)
            .padding(horizontal = MapleDimens.IconEndPadding, vertical = MapleDimens.PageTopSpacing / 2))
}

private fun QuestionAnswerStatus.questionErrorResource(): Int = when (this) {
    QuestionAnswerStatus.InvalidAnswer -> R.string.maple_question_invalid_answer
    QuestionAnswerStatus.NotPending -> R.string.maple_question_not_pending
    QuestionAnswerStatus.AlreadyAnswered -> R.string.maple_question_already_answered
    QuestionAnswerStatus.Accepted, QuestionAnswerStatus.Unavailable -> R.string.maple_question_connection_failed
}
