package io.github.mangi.eta.ui.screens.scheduled

import io.github.mangi.eta.ui.components.MapleIcons
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.scheduler.ScheduledTaskRunner
import io.github.mangi.eta.agent.scheduler.ScheduledTaskScheduleCalculator
import io.github.mangi.eta.data.model.ScheduledTask
import io.github.mangi.eta.data.model.ScheduledTaskRun
import io.github.mangi.eta.data.model.ScheduledTaskRunStatus
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.ScheduledTaskRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ScheduledTaskDetailScreen(
    taskId: String,
    onNavigate: (AppRoute) -> Unit,
    onOpenRun: (ScheduledTaskRun, ScheduledTask, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val task by remember(context, taskId) { ScheduledTaskRepository.observeTask(taskId, context) }
        .collectAsStateWithLifecycle(initialValue = null)
    val runs by remember(context, taskId) { ScheduledTaskRepository.observeRuns(taskId, limit = 50, context = context) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val activeTaskIds by ScheduledTaskRunner.activeTaskIds.collectAsStateWithLifecycle()
    val providers by ProviderRepository.providersFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showClearMemoConfirm by remember { mutableStateOf(false) }

    val isRunning = taskId in activeTaskIds
    val currentTask = task
    val nowMs = System.currentTimeMillis()

    val customModelId = currentTask?.modelId?.takeIf { it.isNotBlank() }
    val resolvedModel = remember(providers, customModelId) {
        customModelId?.let { providers.enabledModel(it) }
    }
    val modelDisplay = when {
        customModelId == null -> stringResource(R.string.scheduled_model_follow_default)
        resolvedModel != null -> {
            val providerName = BuiltinProviders.defaultNameRes(resolvedModel.provider.id, resolvedModel.provider.name)
                ?.let { stringResource(it) } ?: resolvedModel.provider.name
            "$providerName / ${resolvedModel.model.displayName}"
        }
        else -> stringResource(R.string.scheduled_model_unavailable_fallback)
    }

    val onRunOrStop: () -> Unit = {
        if (isRunning) {
            ScheduledTaskRunner.cancelRunningTask(context, taskId)
            Toast.makeText(
                context,
                resources.getString(R.string.scheduled_toast_stopping),
                Toast.LENGTH_SHORT,
            ).show()
        } else {
            scope.launch {
                val res = withContext(Dispatchers.IO) {
                    ScheduledTaskRunner.triggerManualRun(context, taskId)
                }
                when (res) {
                    ScheduledTaskRunner.ManualTriggerResult.Started -> {
                        haptics.confirm()
                        Toast.makeText(
                            context,
                            resources.getString(R.string.scheduled_toast_manual_started),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    ScheduledTaskRunner.ManualTriggerResult.AlreadyRunning -> {
                        haptics.reject()
                        Toast.makeText(
                            context,
                            resources.getString(R.string.scheduled_toast_already_running),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    ScheduledTaskRunner.ManualTriggerResult.NotFound -> {
                        haptics.reject()
                        Toast.makeText(
                            context,
                            resources.getString(R.string.scheduled_toast_task_not_found),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    val onToggleEnabled: (Boolean) -> Unit = { enabled ->
        scope.launch {
            withContext(Dispatchers.IO) {
                ScheduledTaskRepository.setEnabled(taskId, enabled, context = context)
            }
        }
    }

    val onConfirmDelete: () -> Unit = {
        showDeleteConfirm = false
        scope.launch {
            ScheduledTaskRunner.cancelRunningTask(context, taskId)
            withContext(Dispatchers.IO) {
                ScheduledTaskRepository.deleteTask(taskId, rescheduleAlarm = true, context = context)
            }
            onBack()
        }
    }

    val onConfirmClearMemo: () -> Unit = {
        showClearMemoConfirm = false
        scope.launch {
            withContext(Dispatchers.IO) {
                ScheduledTaskRepository.updateMemo(taskId, "", context = context)
            }
            haptics.confirm()
            Toast.makeText(
                context,
                resources.getString(R.string.scheduled_toast_memo_cleared),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    val title = currentTask?.name?.ifBlank { stringResource(R.string.route_scheduled_task_detail) }
        ?: stringResource(R.string.route_scheduled_task_detail)

    ScaffoldPage(
        title = title,
        onBack = onBack,
        actions = {
            if (currentTask != null) {
                TopBarActionButton(
                    icon = MapleIcons.Edit,
                    contentDescription = stringResource(R.string.route_scheduled_task_edit),
                    onClick = { onNavigate(AppRoute.ScheduledTaskEditor(taskId = taskId)) },
                )
            }
        },
    ) {
        if (currentTask == null) {
            item(key = "missing") {
                ListEmptyState(
                    title = stringResource(R.string.scheduled_detail_missing),
                    modifier = mapleAnimateItem(),
                )
            }
        } else {
            item(key = "hero") {
                TaskControlCard(
                    task = currentTask,
                    isRunning = isRunning,
                    nowMs = nowMs,
                    onRunOrStop = onRunOrStop,
                    onToggleEnabled = onToggleEnabled,
                    modifier = mapleAnimateItem(),
                )
            }
            settingsGroup(key = "prompt_card", titleRes = R.string.scheduled_detail_section_config) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.CardContentPadding, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = currentTask.prompt,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(
                            R.string.scheduled_detail_model_meta,
                            modelDisplay,
                            ScheduledTaskUiFormatting.deliveryBadge(currentTask.deliveryMode),
                            stringResource(
                                if (currentTask.showRunningNotification) {
                                    R.string.scheduled_progress_badge_show_full
                                } else {
                                    R.string.scheduled_progress_badge_silent
                                },
                            ),
                        ),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    Text(
                        text = stringResource(
                            R.string.scheduled_detail_capabilities_meta,
                            buildCapabilitiesSummary(currentTask),
                        ),
                        fontSize = 12.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            if (currentTask.memo.isNotBlank()) {
                settingsGroup(key = "memo_card", titleRes = R.string.scheduled_detail_memo_title) {
                    Text(
                        text = currentTask.memo,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 8,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MapleDimens.CardContentPadding)
                            .padding(top = 14.dp, bottom = 4.dp),
                    )
                    // 清除是卡片里的一整行，不再是备忘正文下面左对齐的小按钮。
                    MapleActionRow(
                        text = stringResource(R.string.scheduled_action_clear_memo),
                        icon = null,
                        destructive = true,
                        onClick = { showClearMemoConfirm = true },
                    )
                }
            }
            item(key = "history_section") {
                SmallTitle(
                    text = stringResource(R.string.scheduled_detail_section_timeline),
                    modifier = mapleAnimateItem(),
                )
            }
            if (runs.isEmpty()) {
                item(key = "history_empty") {
                    Text(
                        text = stringResource(R.string.scheduled_detail_timeline_empty),
                        fontSize = 13.sp,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = mapleAnimateItem().padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
            } else {
                itemsIndexed(items = runs, key = { _, run -> run.id }) { _, run ->
                    val runIsLive = isRunning && run.status == ScheduledTaskRunStatus.RUNNING
                    RunTimelineItem(
                        run = run,
                        isLive = runIsLive,
                        nowMs = nowMs,
                        onOpenConversation = {
                            haptics.click()
                            onOpenRun(run, currentTask, runIsLive)
                        },
                        modifier = mapleAnimateItem(),
                    )
                }
            }
            item(key = "danger_zone") {
                Box(
                    modifier = mapleAnimateItem()
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal, vertical = 16.dp),
                ) {
                    TextButton(
                        text = stringResource(R.string.scheduled_action_delete_task),
                        modifier = Modifier.fillMaxWidth(),
                        cornerRadius = MapleDimens.ButtonCorner,
                        minHeight = MapleDimens.ButtonHeight,
                        colors = ButtonDefaults.textButtonColors(
                            textColor = MiuixTheme.colorScheme.error,
                        ),
                        onClick = {
                            haptics.click()
                            showDeleteConfirm = true
                        },
                    )
                }
            }
        }
    }

    // 弹窗常驻组合、由 show 控制显隐，关闭时能播放退出动画。
    GlassDialog(
        show = showDeleteConfirm,
        title = stringResource(R.string.scheduled_action_delete_task),
        summary = stringResource(
            R.string.scheduled_delete_dialog_message,
            currentTask?.name.orEmpty(),
        ),
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = { showDeleteConfirm = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onCancel = { showDeleteConfirm = false },
            onConfirm = onConfirmDelete,
        )
    }
    GlassDialog(
        show = showClearMemoConfirm,
        title = stringResource(R.string.scheduled_clear_memo_dialog_title),
        summary = stringResource(R.string.scheduled_clear_memo_dialog_message),
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = { showClearMemoConfirm = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.scheduled_action_clear),
            destructive = true,
            onCancel = { showClearMemoConfirm = false },
            onConfirm = onConfirmClearMemo,
        )
    }
}

@Composable
private fun TaskControlCard(
    task: ScheduledTask,
    isRunning: Boolean,
    nowMs: Long,
    onRunOrStop: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val scheduleText = ScheduledTaskScheduleCalculator.describeSchedule(task.schedule)
    val nextText = if (task.enabled && task.nextRunAt != null) {
        stringResource(
            R.string.scheduled_next_run_prefix,
            ScheduledTaskScheduleCalculator.formatNextRunLabel(task.nextRunAt, nowMs),
        )
    } else if (!task.autoDisabledReason.isNullOrBlank()) {
        task.autoDisabledReason
    } else {
        stringResource(R.string.scheduled_status_currently_paused)
    }

    SettingsGroupCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MapleDimens.CardContentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = scheduleText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            MapleCrossfade(state = nextText) { line ->
                Text(
                    text = line,
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(
                text = if (isRunning) stringResource(R.string.scheduled_action_stop)
                else stringResource(R.string.scheduled_action_run_now),
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = MapleDimens.ButtonCorner,
                minHeight = MapleDimens.ButtonHeight,
                colors = if (isRunning) {
                    ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error)
                } else {
                    ButtonDefaults.textButtonColorsPrimary()
                },
                onClick = {
                    haptics.click()
                    onRunOrStop()
                },
            )
        }
        SwitchPreference(
            title = stringResource(R.string.scheduled_detail_enable_schedule_title),
            summary = stringResource(
                if (task.enabled) {
                    R.string.scheduled_detail_enable_schedule_on_summary
                } else {
                    R.string.scheduled_detail_enable_schedule_off_summary
                },
            ),
            checked = task.enabled,
            onCheckedChange = onToggleEnabled,
        )
    }
}

@Composable
private fun RunTimelineItem(
    run: ScheduledTaskRun,
    isLive: Boolean,
    nowMs: Long,
    onOpenConversation: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val canOpen = !run.archiveConversationKey.isNullOrBlank() &&
        (isLive || (run.status != ScheduledTaskRunStatus.RUNNING && run.status != ScheduledTaskRunStatus.SKIPPED))
    // 运行结束时圆点从运行色过渡到结果色。
    val dotColor by animateColorAsState(
        targetValue = ScheduledTaskUiFormatting.statusDotColor(
            status = run.status,
            runningNow = isLive,
            autoDisabled = false,
        ),
        animationSpec = MapleMotion.fast(),
        label = "scheduled_run_dot",
    )
    val headline = buildString {
        append(ScheduledTaskUiFormatting.statusLabel(run.status, runningNow = isLive))
        append(" · ")
        append(ScheduledTaskUiFormatting.triggerSourceLabel(run.triggerSource))
        val dur = ScheduledTaskUiFormatting.formatDuration(run.durationMs)
        if (dur.isNotEmpty()) append(" · ").append(dur)
    }
    val timeText = ScheduledTaskUiFormatting.formatTimestamp(run.startedAt, nowMs)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal, vertical = 4.dp),
    ) {
        BasicComponent(
            onClick = if (canOpen) onOpenConversation else null,
            title = headline,
            summary = run.summary.ifBlank {
                when {
                    isLive -> stringResource(R.string.scheduled_timeline_tap_live)
                    canOpen -> stringResource(R.string.scheduled_timeline_tap_conversation)
                    else -> ""
                }
            },
            startAction = {
                Box(
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            },
            endActions = {
                Text(
                    text = timeText,
                    fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            },
        )
    }
}

@Composable
private fun buildCapabilitiesSummary(task: ScheduledTask): String {
    val caps = task.capabilities
    val list = buildList {
        if (caps.browserTools) add(stringResource(R.string.scheduled_cap_short_browser))
        if (caps.deviceReadTools) add(stringResource(R.string.scheduled_cap_device_read_title))
        if (caps.deviceActionTools) add(stringResource(R.string.scheduled_cap_device_action_title))
        if (caps.terminalTools) add(stringResource(R.string.scheduled_cap_short_terminal))
        if (caps.mcpTools) add("MCP")
        if (caps.guiTools) add(stringResource(R.string.scheduled_cap_short_gui))
    }
    return if (list.isEmpty()) stringResource(R.string.scheduled_cap_none) else list.joinToString(" · ")
}
