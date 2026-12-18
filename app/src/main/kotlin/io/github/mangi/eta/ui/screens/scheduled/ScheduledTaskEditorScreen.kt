package io.github.mangi.eta.ui.screens.scheduled

import io.github.mangi.eta.ui.components.MapleIcons
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.scheduler.ScheduledTaskScheduleCalculator
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.ScheduledTask
import io.github.mangi.eta.data.model.ScheduledTaskCapabilities
import io.github.mangi.eta.data.model.ScheduledTaskDeliveryMode
import io.github.mangi.eta.data.model.ScheduledTaskMisfirePolicy
import io.github.mangi.eta.data.model.ScheduledTaskPresets
import io.github.mangi.eta.data.model.ScheduledTaskQuietHours
import io.github.mangi.eta.data.model.ScheduledTaskSchedule
import io.github.mangi.eta.data.model.ScheduledTaskSessionMode
import io.github.mangi.eta.data.model.ScheduledTaskTriggerKind
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.data.repository.ScheduledTaskRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.OptionalModelPickerContent
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.screens.settings.rememberSettingsModelProjection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.UUID

private data class SchedulePreview(val error: String?, val nextRunAt: Long?)

@Composable
internal fun ScheduledTaskEditorScreen(
    taskId: String? = null,
    presetId: String? = null,
    onSaved: (String) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val isEditing = !taskId.isNullOrBlank()
    val preset = remember(presetId) { ScheduledTaskPresets.find(presetId) }

    val providers by ProviderRepository.providersFlow().collectAsStateWithLifecycle(initialValue = emptyList())
    val primaryProviderId by RuntimeConfigRepository.selectedProviderIdFlow().collectAsStateWithLifecycle(initialValue = null)
    val primaryModelId by RuntimeConfigRepository.selectedModelIdFlow().collectAsStateWithLifecycle(initialValue = null)

    var loadedExisting by remember(taskId) { mutableStateOf<ScheduledTask?>(null) }
    var initialized by remember(taskId, presetId) { mutableStateOf(false) }

    val presetDefaultName = preset?.let { stringResource(it.defaultNameRes) }.orEmpty()
    val presetPrompt = preset?.let { stringResource(it.promptRes) }.orEmpty()
    val nameState = remember(taskId, presetId) { TextFieldState(presetDefaultName) }
    val promptState = remember(taskId, presetId) { TextFieldState(presetPrompt) }
    var triggerKind by remember { mutableStateOf(preset?.schedule?.kind ?: ScheduledTaskTriggerKind.DAILY) }
    var hour by remember { mutableIntStateOf(preset?.schedule?.hour ?: 9) }
    var minute by remember { mutableIntStateOf(preset?.schedule?.minute ?: 0) }
    var daysOfWeek by remember { mutableStateOf(preset?.schedule?.daysOfWeek ?: setOf(1, 2, 3, 4, 5)) }
    var intervalMinutes by remember { mutableIntStateOf(preset?.schedule?.intervalMinutes ?: 120) }
    var onceDelayMinutes by remember { mutableIntStateOf(60) }
    var onceTriggerAtMs by remember { mutableLongStateOf(System.currentTimeMillis() + 60 * 60_000L) }
    val cronExpressionState = remember { TextFieldState("0 9 * * 1-5") }
    var deliveryMode by remember { mutableStateOf(preset?.deliveryMode ?: ScheduledTaskDeliveryMode.ALWAYS) }
    var showRunningNotification by remember { mutableStateOf(false) }
    var sessionMode by remember { mutableStateOf(preset?.sessionMode ?: ScheduledTaskSessionMode.ISOLATED) }
    var misfirePolicy by remember { mutableStateOf(ScheduledTaskMisfirePolicy.RUN_ONCE_WITHIN_WINDOW) }
    var quietHoursEnabled by remember { mutableStateOf(false) }
    var selectedModelId by remember { mutableStateOf<String?>(null) }
    var selectedReasoningEffort by remember { mutableStateOf<String?>(null) }
    var capabilities by remember { mutableStateOf(preset?.capabilities ?: ScheduledTaskCapabilities()) }
    var timeoutSeconds by remember { mutableIntStateOf(ScheduledTask.DEFAULT_TIMEOUT_SECONDS) }

    var showAdvanced by remember { mutableStateOf(false) }
    var showModelSheet by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
    }

    LaunchedEffect(taskId) {
        if (!taskId.isNullOrBlank()) {
            val existing = withContext(Dispatchers.IO) {
                ScheduledTaskRepository.getTask(taskId, context)
            }
            if (existing != null) {
                loadedExisting = existing
                nameState.setTextAndPlaceCursorAtEnd(existing.name)
                promptState.setTextAndPlaceCursorAtEnd(existing.prompt)
                triggerKind = existing.schedule.kind
                hour = existing.schedule.hour
                minute = existing.schedule.minute
                daysOfWeek = existing.schedule.daysOfWeek
                intervalMinutes = existing.schedule.intervalMinutes
                existing.schedule.triggerAtEpochMs?.let { onceTriggerAtMs = it }
                cronExpressionState.setTextAndPlaceCursorAtEnd(existing.schedule.cronExpression.ifBlank { "0 9 * * 1-5" })
                deliveryMode = existing.deliveryMode
                showRunningNotification = existing.showRunningNotification
                sessionMode = existing.sessionMode
                misfirePolicy = existing.misfirePolicy
                quietHoursEnabled = existing.quietHours.enabled
                selectedModelId = existing.modelId
                selectedReasoningEffort = existing.reasoningEffort
                capabilities = existing.capabilities
                timeoutSeconds = existing.timeoutSeconds
            }
        }
        initialized = true
    }

    val currentSchedule = remember(
        triggerKind, hour, minute, daysOfWeek, intervalMinutes, onceTriggerAtMs, cronExpressionState.text
    ) {
        ScheduledTaskSchedule(
            kind = triggerKind,
            triggerAtEpochMs = if (triggerKind == ScheduledTaskTriggerKind.ONCE) onceTriggerAtMs else null,
            hour = hour,
            minute = minute,
            daysOfWeek = daysOfWeek,
            intervalMinutes = intervalMinutes,
            cronExpression = cronExpressionState.text.toString().trim(),
        )
    }

    val previewNowMs = remember(currentSchedule, quietHoursEnabled) { System.currentTimeMillis() }
    val previewQuietHours = remember(quietHoursEnabled) { ScheduledTaskQuietHours(enabled = quietHoursEnabled) }
    var schedulePreview by remember(currentSchedule, previewNowMs, previewQuietHours) {
        mutableStateOf<SchedulePreview?>(null)
    }
    LaunchedEffect(currentSchedule, previewNowMs, previewQuietHours) {
        schedulePreview = withContext(Dispatchers.Default) {
            val error = ScheduledTaskScheduleCalculator.validateSchedule(currentSchedule, previewNowMs)
            SchedulePreview(
                error = error,
                nextRunAt = if (error != null) null else ScheduledTaskScheduleCalculator.computeNextRunAt(
                    schedule = currentSchedule,
                    afterMs = previewNowMs,
                    quietHours = previewQuietHours,
                ),
            )
        }
    }
    val scheduleError = schedulePreview?.error
    val nextRunPreview = if (schedulePreview == null) stringResource(R.string.maple_state_loading) else scheduleError
        ?: stringResource(
            R.string.scheduled_next_run_prefix,
            ScheduledTaskScheduleCalculator.formatNextRunLabel(schedulePreview?.nextRunAt, previewNowMs),
        )

    val modelProjection by rememberSettingsModelProjection(providers, primaryProviderId, primaryModelId, selectedModelId)
    val pickerState = modelProjection.picker
    val resolvedCustom = modelProjection.customModel
    val primaryModelName = pickerState.selectedModel?.displayName
    val followTitle = stringResource(R.string.scheduled_model_follow_default)
    val followSubtitle = if (primaryModelName != null) {
        stringResource(R.string.scheduled_model_current_default, primaryModelName)
    } else {
        stringResource(R.string.scheduled_model_use_global_default)
    }
    val modelSummary = when {
        resolvedCustom != null -> {
            val providerName = BuiltinProviders.defaultNameRes(resolvedCustom.provider.id, resolvedCustom.provider.name)
                ?.let { stringResource(it) } ?: resolvedCustom.provider.name
            "$providerName / ${resolvedCustom.model.displayName}"
        }
        !primaryModelName.isNullOrBlank() ->
            stringResource(R.string.scheduled_model_follow_default_named, primaryModelName)
        else -> followTitle
    }
    val effectiveCapabilities = modelProjection.capabilities
    val effortOptions = remember(effectiveCapabilities) {
        listOf<ReasoningEffort?>(null) + effectiveCapabilities?.selectableEfforts.orEmpty()
    }
    val effortLabels = effortOptions.map { effort ->
        when (effort) {
            null -> stringResource(R.string.scheduled_effort_follow_default)
            ReasoningEffort.DEFAULT -> stringResource(R.string.scheduled_effort_model_default)
            else -> effort.displayName
        }
    }
    val selectedEffortIndex = remember(effortOptions, selectedReasoningEffort) {
        val current = selectedReasoningEffort?.let(ReasoningEffort::fromWireValue)
        effortOptions.indexOf(current).takeIf { it >= 0 } ?: 0
    }

    val canSave = initialized && schedulePreview != null && !saving && nameState.text.isNotBlank() && promptState.text.isNotBlank() && scheduleError == null
    val onSaveClick: () -> Unit = {
        if (canSave) {
            saving = true
            scope.launch {
                val nowMs = System.currentTimeMillis()
                val existing = loadedExisting
                val finalSchedule = if (triggerKind == ScheduledTaskTriggerKind.ONCE && onceTriggerAtMs <= nowMs) {
                    currentSchedule.copy(triggerAtEpochMs = nowMs + onceDelayMinutes.coerceAtLeast(1) * 60_000L)
                } else {
                    currentSchedule
                }
                val taskToSave = (existing ?: ScheduledTask(
                    id = UUID.randomUUID().toString(),
                    name = nameState.text.toString().trim(),
                    prompt = promptState.text.toString().trim(),
                )).copy(
                    name = nameState.text.toString().trim(),
                    prompt = promptState.text.toString().trim(),
                    enabled = existing?.enabled ?: true,
                    schedule = finalSchedule,
                    misfirePolicy = misfirePolicy,
                    quietHours = ScheduledTaskQuietHours(enabled = quietHoursEnabled),
                    deliveryMode = deliveryMode,
                    showRunningNotification = showRunningNotification,
                    sessionMode = sessionMode,
                    modelId = selectedModelId,
                    reasoningEffort = selectedReasoningEffort,
                    capabilities = capabilities,
                    timeoutSeconds = timeoutSeconds,
                )
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        ScheduledTaskRepository.saveTask(
                            task = taskToSave,
                            nowMs = nowMs,
                            rescheduleAlarm = true,
                            context = context,
                        )
                    }
                }
                saving = false
                result.fold(
                    onSuccess = { saved ->
                        haptics.confirm()
                        onSaved(saved.id)
                    },
                    onFailure = { failure ->
                        haptics.reject()
                        Toast.makeText(
                            context,
                            failure.message ?: resources.getString(R.string.scheduled_toast_save_failed),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }

    val pageTitle = stringResource(
        if (isEditing) R.string.route_scheduled_task_edit else R.string.route_scheduled_task_new,
    )

    val triggerTabs = listOf(
        ScheduledTaskTriggerKind.DAILY to stringResource(R.string.scheduled_trigger_daily),
        ScheduledTaskTriggerKind.WEEKDAYS to stringResource(R.string.scheduled_trigger_weekdays),
        ScheduledTaskTriggerKind.WEEKLY to stringResource(R.string.scheduled_trigger_weekly),
        ScheduledTaskTriggerKind.INTERVAL to stringResource(R.string.scheduled_trigger_interval),
        ScheduledTaskTriggerKind.ONCE to stringResource(R.string.scheduled_trigger_once),
        ScheduledTaskTriggerKind.CRON to stringResource(R.string.scheduled_trigger_cron),
    )
    val deliveryOptions = listOf(
        ScheduledTaskDeliveryMode.ALWAYS to stringResource(R.string.scheduled_delivery_option_always),
        ScheduledTaskDeliveryMode.ON_CHANGE to stringResource(R.string.scheduled_delivery_option_on_change),
        ScheduledTaskDeliveryMode.SILENT to stringResource(R.string.scheduled_delivery_option_silent),
    )
    val sessionOptions = listOf(
        ScheduledTaskSessionMode.ISOLATED to stringResource(R.string.scheduled_session_option_isolated),
        ScheduledTaskSessionMode.DEDICATED to stringResource(R.string.scheduled_session_option_dedicated),
    )
    val misfireOptions = listOf(
        ScheduledTaskMisfirePolicy.RUN_ONCE_WITHIN_WINDOW to stringResource(R.string.scheduled_misfire_option_catchup),
        ScheduledTaskMisfirePolicy.SKIP to stringResource(R.string.scheduled_misfire_option_skip),
    )
    val timeoutChoices = remember { listOf(120, 300, 600, 900) }
    val timeoutLabels = listOf(
        stringResource(R.string.scheduled_timeout_2m),
        stringResource(R.string.scheduled_timeout_5m_recommended),
        stringResource(R.string.scheduled_timeout_10m),
        stringResource(R.string.scheduled_timeout_15m),
    )
    val intervalChoices = remember { listOf(15, 30, 60, 120, 240, 360, 720) }
    val onceDelayChoices = remember { listOf(15, 30, 60, 120, 360, 1440) }
    val onceDelayOptions = onceDelayChoices.map { mins ->
        mins to when {
            mins >= 1440 -> pluralStringResource(R.plurals.scheduled_delay_days, mins / 1440, mins / 1440)
            mins >= 60 -> pluralStringResource(R.plurals.scheduled_delay_hours, mins / 60, mins / 60)
            else -> pluralStringResource(R.plurals.scheduled_delay_minutes, mins, mins)
        }
    }

    var showTimePicker by remember { mutableStateOf(false) }
    var pickerDaysOfWeek by remember { mutableStateOf(daysOfWeek) }
    var pickerHour by remember { mutableIntStateOf(hour) }
    var pickerMinute by remember { mutableIntStateOf(minute) }
    ScaffoldPage(
        title = pageTitle,
        onBack = onBack,
        modifier = Modifier.imePadding(),
        actions = {
            TopBarActionButton(
                icon = MapleIcons.Ok,
                contentDescription = stringResource(R.string.action_save),
                enabled = canSave,
                onClick = onSaveClick,
            )
        },
        overlay = {
            GlassBottomSheet(
                show = showModelSheet,
                backdrop = currentGlassOverlayBackdrop(),
                progressiveBlur = false,
                title = stringResource(R.string.scheduled_field_model),
                onDismissRequest = { showModelSheet = false },
                insideMargin = DpSize(0.dp, 0.dp),
            ) { _ ->
                OptionalModelPickerContent(
                    pickerState = pickerState,
                    selectedSecondaryModelId = resolvedCustom?.model?.id,
                    followTitle = followTitle,
                    followSubtitle = followSubtitle,
                    onSelectModel = { id ->
                        showModelSheet = false
                        selectedModelId = id
                    },
                )
            }
            GlassDialog(
                show = showTimePicker,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.scheduled_editor_trigger_time),
                onDismissRequest = { showTimePicker = false },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NumberPicker(
                        value = pickerHour,
                        onValueChange = { pickerHour = it },
                        range = 0..23,
                        label = { it.toString().padStart(2, '0') },
                        wrapAround = true,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = ":",
                        style = MiuixTheme.textStyles.title1,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    NumberPicker(
                        value = pickerMinute,
                        onValueChange = { pickerMinute = it },
                        range = 0..59,
                        label = { it.toString().padStart(2, '0') },
                        wrapAround = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (triggerKind == ScheduledTaskTriggerKind.WEEKLY) {
                    WeekdaySelectorRow(
                        selectedDays = pickerDaysOfWeek,
                        onToggleDay = { day ->
                            pickerDaysOfWeek = if (day in pickerDaysOfWeek && pickerDaysOfWeek.size > 1) {
                                pickerDaysOfWeek - day
                            } else {
                                pickerDaysOfWeek + day
                            }
                        },
                        horizontalPadding = 0.dp,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                DialogActions(
                    confirmText = stringResource(R.string.action_confirm),
                    onCancel = { showTimePicker = false },
                    onConfirm = {
                        hour = pickerHour
                        minute = pickerMinute
                        if (triggerKind == ScheduledTaskTriggerKind.WEEKLY) {
                            daysOfWeek = pickerDaysOfWeek
                        }
                        showTimePicker = false
                    },
                )
            }
        },
    ) {
        settingsGroup(key = "basic_content", titleRes = R.string.scheduled_editor_section_content) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.CardContentPadding, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TextField(
                    state = nameState,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    inputTransformation = InputTransformation.maxLengthTrim(80),
                    label = stringResource(R.string.scheduled_editor_name_label_with_example),
                )
                TextField(
                    state = promptState,
                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4, maxHeightInLines = 10),
                    inputTransformation = InputTransformation.maxLengthTrim(8000),
                    label = stringResource(R.string.scheduled_editor_prompt_label),
                )
            }
        }

        item(key = "schedule_section") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallTitle(
                    text = stringResource(R.string.scheduled_editor_section_schedule),
                    insideMargin = PaddingValues(start = 28.dp, top = 6.dp, end = 8.dp, bottom = 0.dp),
                )
                // 下次运行时间随每次调整变化，淡入淡出而不是硬切。
                MapleCrossfade(
                    state = nextRunPreview to (scheduleError != null),
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier
                        .weight(1f)
                        .padding(top = 6.dp),
                ) { (previewText, isError) ->
                    Text(
                        text = previewText,
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (isError) {
                            MiuixTheme.colorScheme.error
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                    )
                }
            }
            QuickOptionPillsRow(
                title = "",
                options = triggerTabs,
                selected = triggerKind,
                onSelect = { next ->
                    triggerKind = next
                    if (next == ScheduledTaskTriggerKind.ONCE && onceTriggerAtMs <= System.currentTimeMillis()) {
                        onceTriggerAtMs = System.currentTimeMillis() + onceDelayMinutes * 60_000L
                    }
                },
            )
            SettingsGroupCard(modifier = Modifier.fillMaxWidth().mapleAnimateContentSize()) {
                when (triggerKind) {
                    ScheduledTaskTriggerKind.DAILY,
                    ScheduledTaskTriggerKind.WEEKDAYS -> {
                        ArrowPreference(
                            title = stringResource(R.string.scheduled_editor_trigger_time),
                            summary = ScheduledTaskScheduleCalculator.formatHourMinute(hour, minute),
                            onClick = {
                                haptics.click()
                                pickerHour = hour
                                pickerMinute = minute
                                showTimePicker = true
                            },
                        )
                    }
                    ScheduledTaskTriggerKind.WEEKLY -> {
                        val weekdaySummary = ScheduledTaskScheduleCalculator.describeSchedule(currentSchedule)
                        ArrowPreference(
                            title = stringResource(R.string.scheduled_editor_trigger_time),
                            summary = weekdaySummary,
                            onClick = {
                                haptics.click()
                                pickerHour = hour
                                pickerMinute = minute
                                pickerDaysOfWeek = daysOfWeek
                                showTimePicker = true
                            },
                        )
                    }
                    ScheduledTaskTriggerKind.INTERVAL -> {
                        QuickOptionPillsRow(
                            title = stringResource(R.string.scheduled_editor_interval_label),
                            options = intervalChoices.map { it to ScheduledTaskScheduleCalculator.formatInterval(it) },
                            selected = intervalMinutes,
                            onSelect = { intervalMinutes = it },
                        )
                    }
                    ScheduledTaskTriggerKind.ONCE -> {
                        QuickOptionPillsRow(
                            title = stringResource(R.string.scheduled_editor_once_delay_label),
                            options = onceDelayOptions,
                            selected = onceDelayMinutes,
                            onSelect = { mins ->
                                onceDelayMinutes = mins
                                onceTriggerAtMs = System.currentTimeMillis() + mins * 60_000L
                            },
                        )
                    }
                    ScheduledTaskTriggerKind.CRON -> {
                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            TextField(
                                state = cronExpressionState,
                                lineLimits = TextFieldLineLimits.SingleLine,
                                inputTransformation = InputTransformation.maxLengthTrim(80),
                                label = stringResource(R.string.scheduled_editor_cron_label),
                            )
                        }
                    }
                }
            }
        }

        settingsGroup(key = "delivery_section", titleRes = R.string.scheduled_editor_section_delivery) {
            GlassDropdownPreference(
                title = stringResource(R.string.scheduled_editor_result_notification),
                items = deliveryOptions.map { it.second },
                selectedIndex = deliveryOptions.indexOfFirst { it.first == deliveryMode }.coerceAtLeast(0),
                onSelectedIndexChange = { idx -> deliveryMode = deliveryOptions[idx].first },
                backdrop = currentGlassOverlayBackdrop(),
            )
            SwitchPreference(
                title = stringResource(R.string.scheduled_editor_show_progress_title),
                summary = stringResource(R.string.scheduled_editor_show_progress_summary),
                checked = showRunningNotification,
                onCheckedChange = { showRunningNotification = it },
            )
        }

        settingsGroup(key = "advanced_toggle") {
            ArrowPreference(
                title = stringResource(
                    if (showAdvanced) {
                        R.string.scheduled_editor_advanced_collapse
                    } else {
                        R.string.scheduled_editor_advanced_expand
                    },
                ),
                summary = if (showAdvanced) null else stringResource(R.string.scheduled_editor_advanced_summary),
                onClick = {
                    haptics.click()
                    showAdvanced = !showAdvanced
                },
            )
        }

        // 高级分组随展开状态增删，settingsGroup 自带的条目动画负责淡入与下方位移。
        if (showAdvanced) {
            settingsGroup(key = "advanced_model", titleRes = R.string.scheduled_editor_section_model) {
                ArrowPreference(
                    title = stringResource(R.string.scheduled_field_model),
                    summary = modelSummary,
                    onClick = {
                        haptics.click()
                        showModelSheet = true
                    },
                )
                if (effortOptions.size > 1) {
                    // 思考强度是有序的少量档位，用拉条逐档选择；跨档触感由 MIUIX Slider 给出。
                    SteppedSliderPreference(
                        title = stringResource(R.string.scheduled_editor_reasoning_effort),
                        labels = effortLabels,
                        selectedIndex = selectedEffortIndex,
                        onSelectedIndexChange = { idx ->
                            selectedReasoningEffort = effortOptions[idx]?.wireValue
                        },
                    )
                }
            }

            settingsGroup(key = "advanced_caps", titleRes = R.string.scheduled_editor_section_capabilities) {
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_browser_title),
                    summary = stringResource(R.string.scheduled_cap_browser_summary),
                    checked = capabilities.browserTools,
                    onCheckedChange = { capabilities = capabilities.copy(browserTools = it) },
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_device_read_title),
                    summary = stringResource(R.string.scheduled_cap_device_read_summary),
                    checked = capabilities.deviceReadTools,
                    onCheckedChange = { capabilities = capabilities.copy(deviceReadTools = it) },
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_device_action_title),
                    summary = stringResource(R.string.scheduled_cap_device_action_summary),
                    checked = capabilities.deviceActionTools,
                    onCheckedChange = { capabilities = capabilities.copy(deviceActionTools = it) },
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_terminal_title),
                    summary = stringResource(R.string.scheduled_cap_terminal_summary),
                    checked = capabilities.terminalTools,
                    onCheckedChange = { capabilities = capabilities.copy(terminalTools = it) },
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_mcp_title),
                    summary = stringResource(R.string.scheduled_cap_mcp_summary),
                    checked = capabilities.mcpTools,
                    onCheckedChange = { capabilities = capabilities.copy(mcpTools = it) },
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_cap_gui_title),
                    summary = stringResource(R.string.scheduled_cap_gui_summary),
                    checked = capabilities.guiTools,
                    onCheckedChange = { capabilities = capabilities.copy(guiTools = it) },
                )
            }

            settingsGroup(key = "advanced_session", titleRes = R.string.scheduled_editor_section_session_policy) {
                GlassDropdownPreference(
                    title = stringResource(R.string.scheduled_editor_session_mode),
                    items = sessionOptions.map { it.second },
                    selectedIndex = sessionOptions.indexOfFirst { it.first == sessionMode }.coerceAtLeast(0),
                    onSelectedIndexChange = { idx -> sessionMode = sessionOptions[idx].first },
                    backdrop = currentGlassOverlayBackdrop(),
                )
                GlassDropdownPreference(
                    title = stringResource(R.string.scheduled_editor_misfire_policy),
                    items = misfireOptions.map { it.second },
                    selectedIndex = misfireOptions.indexOfFirst { it.first == misfirePolicy }.coerceAtLeast(0),
                    onSelectedIndexChange = { idx -> misfirePolicy = misfireOptions[idx].first },
                    backdrop = currentGlassOverlayBackdrop(),
                )
                SwitchPreference(
                    title = stringResource(R.string.scheduled_editor_quiet_hours_title),
                    summary = stringResource(R.string.scheduled_editor_quiet_hours_summary),
                    checked = quietHoursEnabled,
                    onCheckedChange = { quietHoursEnabled = it },
                )
                // 超时是有序的少量档位，按约定用拉条而不是下拉。
                SteppedSliderPreference(
                    title = stringResource(R.string.scheduled_editor_timeout),
                    labels = timeoutLabels,
                    // 不在档位里的旧值才回落到推荐档（5 分钟）；选中 2 分钟时必须显示 2 分钟。
                    selectedIndex = timeoutChoices.indexOf(timeoutSeconds).takeIf { it >= 0 } ?: 1,
                    onSelectedIndexChange = { idx -> timeoutSeconds = timeoutChoices[idx] },
                )
            }
        }
    }
}

@Composable
private fun WeekdaySelectorRow(
    selectedDays: Set<Int>,
    onToggleDay: (Int) -> Unit,
    horizontalPadding: Dp = 16.dp,
) {
    val labels = listOf(
        1 to stringResource(R.string.scheduled_weekday_narrow_mon),
        2 to stringResource(R.string.scheduled_weekday_narrow_tue),
        3 to stringResource(R.string.scheduled_weekday_narrow_wed),
        4 to stringResource(R.string.scheduled_weekday_narrow_thu),
        5 to stringResource(R.string.scheduled_weekday_narrow_fri),
        6 to stringResource(R.string.scheduled_weekday_narrow_sat),
        7 to stringResource(R.string.scheduled_weekday_narrow_sun),
    )
    val accent = MiuixTheme.colorScheme.primary
    val inactiveBg = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val inactiveFg = MiuixTheme.colorScheme.onSurface
    val haptics = rememberMapleHaptics()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        labels.forEach { (day, label) ->
            val selected = day in selectedDays
            // 选中态颜色过渡而不是硬切，与胶囊选项的节奏一致。
            val background by animateColorAsState(
                targetValue = if (selected) accent else inactiveBg,
                animationSpec = MapleMotion.fast(),
                label = "weekday_background",
            )
            val foreground by animateColorAsState(
                targetValue = if (selected) androidx.compose.ui.graphics.Color.White else inactiveFg,
                animationSpec = MapleMotion.fast(),
                label = "weekday_foreground",
            )
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(background)
                    .clickable(role = Role.Checkbox) {
                        haptics.step()
                        onToggleDay(day)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = foreground,
                )
            }
        }
    }
}

@Composable
private fun <T> QuickOptionPillsRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    val accent = MiuixTheme.colorScheme.primary
    val inactiveBg = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    val inactiveFg = MiuixTheme.colorScheme.onSurface
    val haptics = rememberMapleHaptics()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title.isNotBlank()) {
            Text(
                text = title,
                fontSize = 13.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { (value, label) ->
                val isSelected = value == selected
                val background by animateColorAsState(
                    targetValue = if (isSelected) accent else inactiveBg,
                    animationSpec = MapleMotion.fast(),
                    label = "quick_option_background",
                )
                val foreground by animateColorAsState(
                    targetValue = if (isSelected) androidx.compose.ui.graphics.Color.White else inactiveFg,
                    animationSpec = MapleMotion.fast(),
                    label = "quick_option_foreground",
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(background)
                        .clickable(role = Role.RadioButton) {
                            // 同组互斥选项切换用步进触感；点已选中项不重复震动。
                            if (!isSelected) haptics.step()
                            onSelect(value)
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        color = foreground,
                    )
                }
            }
        }
    }
}
