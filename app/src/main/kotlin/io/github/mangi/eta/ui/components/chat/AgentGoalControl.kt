package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Adjust
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.goal.AgentGoal
import io.github.mangi.eta.agent.goal.AgentGoalStatus
import io.github.mangi.eta.agent.goal.AgentPlanStepStatus
import io.github.mangi.eta.agent.goal.AgentTaskPlan
import io.github.mangi.eta.agent.goal.ConversationTaskState
import io.github.mangi.eta.agent.goal.parseGoalContinuationLimit
import io.github.mangi.eta.data.repository.ConversationTaskRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 输入栏里的目标模式状态。[available] 为 false 的会话（角色会话）不提供目标，只显示任务列表；
 * [armed] 表示下一条发出的消息会成为本会话的目标，由 AgentAppState 在发送时消费。
 */
@Immutable
internal data class AgentGoalModeUi(
    val conversationId: String? = null,
    val available: Boolean = false,
    val armed: Boolean = false,
    val draftMaxContinuations: Int = ConversationTaskState.DEFAULT_MAX_CONTINUATIONS,
)

/** 订阅当前会话的目标与任务列表；Runtime 写入后界面立即更新。 */
@Composable
internal fun rememberConversationTasks(conversationId: String?): ConversationTaskState {
    val context = LocalContext.current
    val source = remember(conversationId) {
        conversationId?.let { ConversationTaskRepository.observe(context, it) }
            ?: flowOf(ConversationTaskState.EMPTY)
    }
    val state by source.collectAsStateWithLifecycle(initialValue = ConversationTaskState.EMPTY)
    return state
}

/** 输入栏控制行的目标按钮：与访问权限按钮同尺寸；点开目标与任务面板。 */
@Composable
internal fun AgentGoalButton(
    goalMode: AgentGoalModeUi,
    goal: AgentGoal?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f
    val ink = colors.onSurface.copy(alpha = 1f)
    val accent = when {
        goalMode.armed -> MapleTone.Accent.color()
        goal?.status == AgentGoalStatus.ACTIVE -> MapleTone.Accent.color()
        goal?.status == AgentGoalStatus.BLOCKED -> MapleTone.Warning.color()
        else -> null
    }
    val contentColor by animateColorAsState(
        targetValue = accent ?: ink.copy(alpha = if (isDark) 0.58f else 0.54f),
        animationSpec = MapleMotion.fast(),
        label = "goal_content",
    )
    val bgColor by animateColorAsState(
        targetValue = accent?.copy(alpha = if (isDark) 0.18f else 0.10f)
            ?: ink.copy(alpha = if (isDark) 0.06f else 0.038f),
        animationSpec = MapleMotion.fast(),
        label = "goal_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = accent?.copy(alpha = if (isDark) 0.30f else 0.22f)
            ?: ink.copy(alpha = if (isDark) 0.10f else 0.065f),
        animationSpec = MapleMotion.fast(),
        label = "goal_border",
    )
    val stateLabel = when {
        goalMode.armed -> stringResource(R.string.goal_button_state_armed)
        goal != null -> goalStatusLabel(goal.status)
        else -> stringResource(R.string.goal_button_state_off)
    }
    val description = stringResource(R.string.goal_button, stateLabel)
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(GoalButtonSize)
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
                    onClick()
                },
            )
            .semantics { contentDescription = description },
    ) {
        MapleCrossfade(state = goal?.status == AgentGoalStatus.COMPLETE && !goalMode.armed) { complete ->
            Icon(
                imageVector = if (complete) Icons.Rounded.TaskAlt else Icons.Rounded.Flag,
                contentDescription = null,
                modifier = Modifier.size(GoalIconSize),
                tint = contentColor,
            )
        }
    }
}

/** 有目标或任务列表时在输入框上方展开进度条；收起动画期间保留最后的内容。 */
@Composable
internal fun AgentTaskStripSlot(
    tasks: ConversationTaskState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = tasks.goal != null || tasks.plan != null
    val shown = rememberLastNonNull(tasks.takeIf { visible })
    MapleExpand(visible = visible) {
        shown?.let { AgentTaskStrip(tasks = it, onClick = onClick, modifier = modifier) }
    }
}

/** 输入框上方的目标与任务进度条：一行状态、一行当前步骤或目标内容；点按打开面板。 */
@Composable
internal fun AgentTaskStrip(
    tasks: ConversationTaskState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val goal = tasks.goal
    val plan = tasks.plan
    val haptics = rememberMapleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val tone = goal?.let { goalStatusTone(it.status) } ?: MapleTone.Accent
    val toneColor = tone.color()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .maplePressScale(interactionSource)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainer,
                cornerRadius = StripCornerRadius,
            )
            .squircleBorder(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
                cornerRadius = StripCornerRadius,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptics.click()
                    onClick()
                },
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (goal != null) Icons.Rounded.Flag else Icons.Rounded.TaskAlt,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = toneColor,
            )
            Spacer(modifier = Modifier.width(6.dp))
            MapleCrossfade(state = goal?.status, modifier = Modifier.weight(1f, fill = false)) { status ->
                Text(
                    text = status?.let { stripTitle(it) } ?: stringResource(R.string.goal_strip_plan),
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium,
                    color = toneColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (goal != null && goal.status == AgentGoalStatus.ACTIVE && goal.continuationTurns > 0) {
                Text(
                    text = " · " + stringResource(R.string.goal_continuations, goal.continuationTurns),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            if (plan != null) {
                Text(
                    text = stringResource(R.string.goal_progress_short, plan.completedCount, plan.steps.size),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        val detail = plan?.currentStep?.text ?: goal?.objective
        if (!detail.isNullOrBlank()) {
            MapleCrossfade(state = detail) { text ->
                Text(
                    text = text,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (plan != null) {
            PlanProgressBar(plan = plan, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/**
 * 目标与任务面板：查看目标状态与任务列表，暂停、恢复、编辑、清除目标，设置目标模式与续跑轮数。
 * 目标状态与内容在下一次续跑判断时读取；续跑轮数由每次运行开始时冻结。
 * [resumeSubmits] 为 true（没有运行、输入栏没有草稿）时，恢复目标后立即用 [onSubmitPrompt]
 * 发出一条继续推进的消息；否则只恢复状态，由进行中的运行或下一条消息接着推进。
 */
@Composable
internal fun AgentGoalSheet(
    show: Boolean,
    goalMode: AgentGoalModeUi,
    tasks: ConversationTaskState,
    resumeSubmits: Boolean,
    onArmedChange: (Boolean) -> Unit,
    onDraftMaxContinuationsChange: (Int) -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val conversationId = goalMode.conversationId
    val maxContinuations = if (conversationId == null) goalMode.draftMaxContinuations else tasks.maxContinuations
    var actionError by remember { mutableStateOf<String?>(null) }
    var showEditDialog by rememberSaveable { mutableStateOf(false) }
    var showClearDialog by rememberSaveable { mutableStateOf(false) }
    var showRoundsDialog by rememberSaveable(conversationId) { mutableStateOf(false) }
    val editState = remember { TextFieldState() }
    val roundsState = rememberTextFieldState()
    val resumePrompt = stringResource(R.string.goal_resume_prompt)
    val failureFormat = stringResource(R.string.goal_action_failed)

    fun runAction(afterSuccess: () -> Unit = {}, action: (String) -> Unit) {
        val id = conversationId ?: return
        actionError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action(id) }
                afterSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                haptics.reject()
                actionError = failureFormat.format(
                    failure.localizedMessage?.takeIf(String::isNotBlank) ?: failure.javaClass.simpleName,
                )
            }
        }
    }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.goal_sheet_title),
        onDismissRequest = {
            actionError = null
            onDismiss()
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            val goal = tasks.goal
            // 收起动画期间沿用最后一次的内容，避免内容先消失再收起。
            val shownGoal = rememberLastNonNull(goal)
            MapleExpand(visible = goal != null) {
                shownGoal?.let { current ->
                    GoalSection(
                        goal = current,
                        resumeSubmits = resumeSubmits,
                        onPause = {
                            haptics.toggle(false)
                            runAction { ConversationTaskRepository.pauseGoal(context, it) }
                        },
                        onResume = {
                            haptics.toggle(true)
                            val submit = resumeSubmits
                            runAction(
                                afterSuccess = {
                                    if (submit) {
                                        onDismiss()
                                        // 继续推进的消息不能被当成新目标。
                                        if (goalMode.armed) onArmedChange(false)
                                        onSubmitPrompt(resumePrompt)
                                    }
                                },
                            ) { ConversationTaskRepository.resumeGoal(context, it) }
                        },
                        onEdit = {
                            editState.setTextAndPlaceCursorAtEnd(current.objective)
                            showEditDialog = true
                        },
                        onClear = { showClearDialog = true },
                    )
                }
            }
            val plan = tasks.plan
            val shownPlan = rememberLastNonNull(plan)
            MapleExpand(visible = plan != null) {
                shownPlan?.let { current ->
                    PlanSection(
                        plan = current,
                        onClear = {
                            haptics.click()
                            runAction { ConversationTaskRepository.clearPlan(context, it) }
                        },
                    )
                }
            }
            MapleInlineError(
                message = actionError,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
            if (goalMode.available) {
                SettingsGroupCard {
                    SwitchPreference(
                        checked = goalMode.armed,
                        onCheckedChange = onArmedChange,
                        title = stringResource(R.string.goal_mode_switch),
                        summary = stringResource(
                            if (goal?.isOpen == true) {
                                R.string.goal_mode_switch_summary_replace
                            } else {
                                R.string.goal_mode_switch_summary
                            },
                        ),
                        startAction = { SettingsIcon(icon = Icons.Rounded.Flag) },
                    )
                    MapleArrowPreference(
                        title = stringResource(R.string.goal_rounds_title),
                        summary = stringResource(R.string.goal_rounds_summary, maxContinuations),
                        icon = Icons.Rounded.Repeat,
                        endActions = {
                            StatusText(text = stringResource(R.string.goal_rounds_value, maxContinuations))
                        },
                        onClick = {
                            roundsState.setTextAndPlaceCursorAtEnd(maxContinuations.toString())
                            showRoundsDialog = true
                        },
                    )
                }
                Text(
                    text = stringResource(R.string.goal_sheet_footnote, maxContinuations),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding),
                )
            }
        }
    }

    val enteredRounds = roundsState.text.toString()
    val rounds = parseGoalContinuationLimit(enteredRounds)
    GlassDialog(
        show = showRoundsDialog,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.goal_rounds_title),
        summary = stringResource(R.string.goal_rounds_summary, rounds ?: maxContinuations),
        onDismissRequest = { showRoundsDialog = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            GlassTextField(
                state = roundsState,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = stringResource(R.string.goal_rounds_label),
                modifier = Modifier.fillMaxWidth(),
            )
            MapleInlineError(
                message = if (enteredRounds.isNotEmpty() && rounds == null) {
                    stringResource(R.string.goal_rounds_range, 1, Int.MAX_VALUE)
                } else {
                    null
                },
            )
            GlassDialogButton(
                onClick = {
                    val limit = rounds ?: return@GlassDialogButton
                    haptics.click()
                    showRoundsDialog = false
                    if (conversationId == null) {
                        onDraftMaxContinuationsChange(limit)
                    } else {
                        runAction { ConversationTaskRepository.setMaxContinuations(context, it, limit) }
                    }
                },
                enabled = rounds != null && rounds != maxContinuations,
                role = GlassDialogButtonRole.Primary,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.goal_edit_save),
                    style = MiuixTheme.textStyles.button,
                )
            }
            GlassDialogButton(
                onClick = {
                    haptics.click()
                    showRoundsDialog = false
                },
                role = GlassDialogButtonRole.Normal,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    style = MiuixTheme.textStyles.button,
                )
            }
        }
    }

    GlassDialog(
        show = showEditDialog,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.goal_edit_title),
        summary = stringResource(R.string.goal_edit_summary),
        onDismissRequest = { showEditDialog = false },
    ) {
        Column {
            GlassTextField(
                state = editState,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                label = stringResource(R.string.goal_edit_label),
                useLabelAsPlaceholder = true,
                modifier = Modifier.fillMaxWidth(),
            )
            val edited = editState.text.toString().trim()
            DialogActions(
                confirmText = stringResource(R.string.goal_edit_save),
                confirmEnabled = edited.isNotEmpty() && edited != tasks.goal?.objective,
                onCancel = { showEditDialog = false },
                onConfirm = {
                    showEditDialog = false
                    haptics.confirm()
                    runAction { ConversationTaskRepository.editGoal(context, it, edited) }
                },
                modifier = Modifier.padding(top = 16.dp),
            )
        }
    }

    GlassDialog(
        show = showClearDialog,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.goal_clear_title),
        summary = stringResource(R.string.goal_clear_summary),
        onDismissRequest = { showClearDialog = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.goal_clear_confirm),
            destructive = true,
            onCancel = { showClearDialog = false },
            onConfirm = {
                showClearDialog = false
                runAction { ConversationTaskRepository.clearGoal(context, it) }
            },
        )
    }
}

@Composable
private fun GoalSection(
    goal: AgentGoal,
    resumeSubmits: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onEdit: () -> Unit,
    onClear: () -> Unit,
) {
    Column {
        SmallTitle(text = stringResource(R.string.goal_section_goal))
        SettingsGroupCard {
            BasicComponent(
                title = goal.objective,
                summary = goalSummary(goal),
                endActions = {
                    StatusText(
                        text = goalStatusLabel(goal.status),
                        tone = goalStatusTone(goal.status),
                        modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
                    )
                },
            )
            MapleExpand(visible = goal.statusNote.isNotBlank()) {
                BasicComponent(
                    title = stringResource(R.string.goal_note_title),
                    summary = goal.statusNote,
                )
            }
            when (goal.status) {
                AgentGoalStatus.ACTIVE -> MapleActionRow(
                    text = stringResource(R.string.goal_action_pause),
                    summary = stringResource(R.string.goal_action_pause_summary),
                    icon = Icons.Rounded.Pause,
                    onClick = onPause,
                )
                AgentGoalStatus.PAUSED, AgentGoalStatus.BLOCKED -> MapleActionRow(
                    text = stringResource(R.string.goal_action_resume),
                    summary = stringResource(
                        if (resumeSubmits) {
                            R.string.goal_action_resume_summary_idle
                        } else {
                            R.string.goal_action_resume_summary_running
                        },
                    ),
                    icon = Icons.Rounded.PlayArrow,
                    primary = true,
                    onClick = onResume,
                )
                AgentGoalStatus.COMPLETE -> Unit
            }
            MapleActionRow(
                text = stringResource(R.string.goal_action_edit),
                summary = if (goal.status == AgentGoalStatus.COMPLETE) {
                    stringResource(R.string.goal_action_edit_summary_complete)
                } else {
                    null
                },
                icon = Icons.Rounded.Edit,
                onClick = onEdit,
            )
            MapleActionRow(
                text = stringResource(R.string.goal_action_clear),
                icon = Icons.Rounded.DeleteOutline,
                destructive = true,
                onClick = onClear,
            )
        }
    }
}

@Composable
private fun PlanSection(
    plan: AgentTaskPlan,
    onClear: () -> Unit,
) {
    Column {
        SmallTitle(text = stringResource(R.string.goal_section_plan))
        SettingsGroupCard {
            Column(
                modifier = Modifier.padding(
                    horizontal = MapleDimens.CardContentPadding,
                    vertical = 12.dp,
                ),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.goal_plan_progress, plan.completedCount, plan.steps.size),
                        style = MiuixTheme.textStyles.body2,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (plan.isFinished) {
                        StatusText(text = stringResource(R.string.goal_plan_finished), tone = MapleTone.Positive)
                    }
                }
                PlanProgressBar(plan = plan, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                if (plan.explanation.isNotBlank()) {
                    Text(
                        text = plan.explanation,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                plan.steps.forEachIndexed { index, step ->
                    PlanStepRow(
                        index = index,
                        text = step.text,
                        status = step.status,
                    )
                }
            }
            MapleActionRow(
                text = stringResource(R.string.goal_plan_clear),
                icon = Icons.Rounded.DeleteOutline,
                destructive = true,
                onClick = onClear,
            )
        }
    }
}

@Composable
private fun PlanStepRow(
    index: Int,
    text: String,
    status: AgentPlanStepStatus,
) {
    val label = stringResource(
        R.string.goal_plan_step_description,
        index + 1,
        text,
        stringResource(
            when (status) {
                AgentPlanStepStatus.PENDING -> R.string.goal_plan_step_pending
                AgentPlanStepStatus.IN_PROGRESS -> R.string.goal_plan_step_in_progress
                AgentPlanStepStatus.COMPLETED -> R.string.goal_plan_step_completed
            },
        ),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.Top,
    ) {
        MapleCrossfade(state = status) { shownStatus ->
            val (icon, tint) = planStepIcon(shownStatus)
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(16.dp),
                tint = tint,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MiuixTheme.textStyles.body2,
            fontWeight = if (status == AgentPlanStepStatus.IN_PROGRESS) FontWeight.Medium else FontWeight.Normal,
            color = if (status == AgentPlanStepStatus.COMPLETED) {
                MiuixTheme.colorScheme.onSurfaceVariantSummary
            } else {
                MiuixTheme.colorScheme.onSurface
            },
        )
    }
}

/** 返回最近一次非空的值；只用于收起动画期间保留内容，不触发重组。 */
@Composable
private fun <T : Any> rememberLastNonNull(value: T?): T? {
    val holder = remember { arrayOfNulls<Any>(1) }
    if (value != null) holder[0] = value
    @Suppress("UNCHECKED_CAST")
    return holder[0] as T?
}

@Composable
private fun PlanProgressBar(plan: AgentTaskPlan, modifier: Modifier = Modifier) {
    val target = if (plan.steps.isEmpty()) 0f else plan.completedCount.toFloat() / plan.steps.size
    val progress by animateMapleProgress(target)
    LinearProgressIndicator(progress = { progress }, modifier = modifier.fillMaxWidth())
}

@Composable
private fun planStepIcon(status: AgentPlanStepStatus): Pair<ImageVector, Color> = when (status) {
    AgentPlanStepStatus.COMPLETED -> Icons.Rounded.CheckCircle to MapleTone.Positive.color()
    AgentPlanStepStatus.IN_PROGRESS -> Icons.Rounded.Adjust to MapleTone.Accent.color()
    AgentPlanStepStatus.PENDING -> Icons.Rounded.RadioButtonUnchecked to MiuixTheme.colorScheme.onSurfaceVariantSummary
}

@Composable
private fun goalSummary(goal: AgentGoal): String {
    val turns = goal.continuationTurns
    return if (turns > 0) {
        stringResource(R.string.goal_continuations, turns)
    } else {
        stringResource(R.string.goal_summary_no_continuation)
    }
}

@Composable
private fun goalStatusLabel(status: AgentGoalStatus): String = stringResource(
    when (status) {
        AgentGoalStatus.ACTIVE -> R.string.goal_status_active
        AgentGoalStatus.PAUSED -> R.string.goal_status_paused
        AgentGoalStatus.BLOCKED -> R.string.goal_status_blocked
        AgentGoalStatus.COMPLETE -> R.string.goal_status_complete
    },
)

@Composable
private fun stripTitle(status: AgentGoalStatus): String = stringResource(
    when (status) {
        AgentGoalStatus.ACTIVE -> R.string.goal_strip_active
        AgentGoalStatus.PAUSED -> R.string.goal_strip_paused
        AgentGoalStatus.BLOCKED -> R.string.goal_strip_blocked
        AgentGoalStatus.COMPLETE -> R.string.goal_strip_complete
    },
)

private fun goalStatusTone(status: AgentGoalStatus): MapleTone = when (status) {
    AgentGoalStatus.ACTIVE -> MapleTone.Accent
    AgentGoalStatus.PAUSED -> MapleTone.Neutral
    AgentGoalStatus.BLOCKED -> MapleTone.Warning
    AgentGoalStatus.COMPLETE -> MapleTone.Positive
}

private val GoalButtonSize = 30.dp
private val GoalIconSize = 16.dp
private val StripCornerRadius = 16.dp
