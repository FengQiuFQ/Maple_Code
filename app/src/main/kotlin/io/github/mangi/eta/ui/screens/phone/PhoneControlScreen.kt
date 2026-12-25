package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.automirrored.rounded.Rule
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalCategory
import io.github.mangi.eta.agent.approval.ApprovalMode
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.agent.approval.LiftableRestriction
import io.github.mangi.eta.agent.approval.PhoneTexts
import io.github.mangi.eta.agent.device.privileged.PrivilegedConnections
import io.github.mangi.eta.agent.overlay.ui.liftedLabel
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneScreenReader
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.phone.PhoneTaskNotifier
import io.github.mangi.eta.agent.phone.ScreenReadResult
import io.github.mangi.eta.agent.phone.skills.PhoneSkillDrafts
import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.PermissionHealthUiState
import io.github.mangi.eta.ui.screens.permissions.tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 手机操控各子页；同一个路由用 page 区分，主页为空串。 */
internal object PhonePages {
    const val MAIN = ""
    const val RESTRICTIONS = "restrictions"
    const val APP_RULES = "app_rules"
    const val CONNECTION = "connection"
    const val SKILLS = "skills"
    const val LOG = "log"
    const val SELF_CHECK = "self_check"
    const val VIRTUAL_DISPLAY = "virtual_display"
}

@Composable
internal fun PhoneControlScreen(
    page: String,
    context: Context,
    permissionState: PermissionHealthUiState,
    onOpenPermission: (String) -> Unit,
    onOpenPage: (String) -> Unit,
    onBack: () -> Unit,
) {
    val appContext = context.applicationContext
    LaunchedEffect(appContext) {
        withContext(Dispatchers.IO) {
            PhoneControlSettingsStore.init(appContext)
            ApprovalSettingsStore.init(appContext)
        }
    }
    when (page) {
        PhonePages.RESTRICTIONS -> PhoneRestrictionsPage(context, onBack)
        PhonePages.APP_RULES -> PhoneAppRulesPage(context, onBack)
        PhonePages.CONNECTION -> PhoneConnectionPage(context, onBack)
        PhonePages.VIRTUAL_DISPLAY -> VirtualDisplaySettingsPage(context, { onOpenPage(PhonePages.CONNECTION) }, onBack)
        PhonePages.SKILLS -> PhoneSkillsPage(context, onBack)
        PhonePages.LOG -> PhoneLogPage(onBack)
        PhonePages.SELF_CHECK -> PhoneSelfCheckPage(context, onBack)
        else -> PhoneControlMainPage(context, permissionState, onOpenPermission, onOpenPage, onBack)
    }
}

private val READINESS_IDS = listOf("accessibility", "notifications", "overlay", "background")

@Composable
internal fun PhoneConnectionPreference(onOpen: () -> Unit) {
    val connections by PrivilegedConnections.state.collectAsStateWithLifecycle()
    MapleArrowPreference(
        title = stringResource(R.string.maple_phone_ui_connection),
        summary = connections.active?.let {
            stringResource(R.string.maple_phone_ui_connection_active, AndroidShellTool.identityLabel(it))
        } ?: stringResource(R.string.maple_phone_ui_connection_none),
        icon = Icons.Rounded.Usb,
        onClick = onOpen,
    )
}

@Composable
private fun PhoneControlMainPage(
    context: Context,
    permissionState: PermissionHealthUiState,
    onOpenPermission: (String) -> Unit,
    onOpenPage: (String) -> Unit,
    onBack: () -> Unit,
) {
    val settings by PhoneControlSettingsStore.settings.collectAsStateWithLifecycle()
    val approval by ApprovalSettingsStore.settings.collectAsStateWithLifecycle()
    val task by PhoneTaskMonitor.active.collectAsStateWithLifecycle()
    val drafts by PhoneSkillDrafts.drafts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val writer = rememberPhoneSettingsWriter(context)
    var showConsent by remember { mutableStateOf(false) }
    var reading by remember { mutableStateOf(false) }
    var readResult by remember { mutableStateOf<ScreenReadResult?>(null) }
    var draftLoadError by remember { mutableStateOf<String?>(null) }
    val appContext = context.applicationContext
    var liveAvailable by remember(appContext, settings.useLiveUpdate) {
        mutableStateOf<Boolean?>(if (settings.useLiveUpdate) null else true)
    }
    LifecycleResumeEffect(appContext, settings.useLiveUpdate) {
        val refresh = if (settings.useLiveUpdate) {
            scope.launch {
                liveAvailable = withContext(Dispatchers.IO) { PhoneTaskNotifier.liveUpdateAvailable(appContext) }
            }
        } else {
            null
        }
        onPauseOrDispose { refresh?.cancel() }
    }

    fun loadDrafts() = scope.launch {
        draftLoadError = null
        try {
            withContext(Dispatchers.IO) { PhoneSkillDrafts.init(context) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            draftLoadError = failure.message ?: failure.javaClass.simpleName
        }
    }
    LaunchedEffect(context) { loadDrafts() }

    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_title), onBack = onBack) {
        settingsGroup(key = "phone_master") {
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_master),
                summary = stringResource(
                    if (settings.enabled) R.string.maple_phone_ui_master_on else R.string.maple_phone_ui_master_off,
                ),
                checked = settings.enabled,
                onCheckedChange = { on ->
                    if (on && !settings.consentAccepted) {
                        showConsent = true
                    } else {
                        writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(enabled = on) } })
                    }
                },
                startAction = { SettingsIcon(Icons.Rounded.PhoneAndroid) },
            )
        }

        task?.let { current ->
            item(key = "phone_task") {
                PhoneTaskCard(current = current)
            }
        }

        settingsGroup(key = "phone_ready", titleRes = R.string.maple_phone_ui_group_ready) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_virtual_title),
                summary = stringResource(R.string.maple_virtual_summary),
                icon = Icons.Rounded.Layers,
                onClick = { onOpenPage(PhonePages.VIRTUAL_DISPLAY) },
            )
            RuntimeInspectionPreference(context)
            val items = permissionState.items.filter { it.id in READINESS_IDS }
            items.forEach { item ->
                MapleArrowPreference(
                    title = item.title,
                    summary = item.summary,
                    icon = when (item.id) {
                        "accessibility" -> Icons.Rounded.AccessibilityNew
                        "notifications" -> Icons.Rounded.Notifications
                        "overlay" -> Icons.Rounded.Layers
                        else -> Icons.Rounded.Bolt
                    },
                    onClick = { onOpenPermission(item.id) },
                    endActions = { StatusText(text = item.status.label(), tone = item.status.tone()) },
                )
            }
            // 标题本身就是动作：整行点按读取一次，结果写在摘要里，不再在行尾挤一个“读取”小按钮。
            MapleActionRow(
                text = stringResource(R.string.maple_phone_ui_read_test),
                summary = readSummary(reading, readResult),
                icon = Icons.Rounded.Visibility,
                loading = reading,
                onClick = {
                    reading = true
                    scope.launch {
                        readResult = withContext(Dispatchers.IO) { PhoneScreenReader.readOnce(context) }
                        reading = false
                    }
                },
            )
        }

        settingsGroup(key = "phone_confirm", titleRes = R.string.maple_phone_ui_group_confirm) {
            // 与聊天输入栏的“访问权限”是同一个设置；开启后下面的确认规则暂不生效。
            SwitchPreference(
                title = stringResource(R.string.maple_access_full),
                summary = stringResource(R.string.maple_access_full_summary),
                checked = approval.fullAccess,
                onCheckedChange = { on -> writer.submit({ ApprovalSettingsStore.setFullAccess(context, on) }) },
                // 完全访问权限统一用红色标出，与聊天输入栏的访问权限按钮一致。
                startAction = { SettingsIcon(icon = Icons.Rounded.LockOpen, tint = MapleTone.Danger.color()) },
            )
            val rulesApply = !approval.fullAccess
            SteppedSliderPreference(
                title = stringResource(R.string.maple_phone_ui_mode),
                labels = listOf(
                    stringResource(R.string.maple_phone_ui_mode_ask),
                    stringResource(R.string.maple_phone_ui_mode_task),
                    stringResource(R.string.maple_phone_ui_mode_never),
                ),
                selectedIndex = approval.mode.ordinal,
                onSelectedIndexChange = { index -> writer.submit({ ApprovalSettingsStore.setMode(context, ApprovalMode.entries[index]) }) },
                summary = stringResource(
                    when {
                        !rulesApply -> R.string.maple_access_rules_paused
                        approval.mode == ApprovalMode.ASK_EACH_TIME -> R.string.maple_phone_ui_mode_ask_summary
                        approval.mode == ApprovalMode.NO_CONFIRM_THIS_TASK -> R.string.maple_phone_ui_mode_task_summary
                        else -> R.string.maple_phone_ui_mode_never_summary
                    },
                ),
                enabled = rulesApply,
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_confirm_files),
                summary = stringResource(R.string.maple_phone_ui_confirm_files_summary),
                checked = approval.confirmFileChanges,
                onCheckedChange = { on -> writer.submit({ ApprovalSettingsStore.setCategoryConfirm(context, ApprovalCategory.FILE_WRITE, on) }) },
                enabled = rulesApply,
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_confirm_terminal),
                summary = stringResource(R.string.maple_phone_ui_confirm_terminal_summary),
                checked = approval.confirmTerminal,
                onCheckedChange = { on -> writer.submit({ ApprovalSettingsStore.setCategoryConfirm(context, ApprovalCategory.TERMINAL, on) }) },
                enabled = rulesApply,
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_confirm_mcp),
                summary = stringResource(R.string.maple_phone_ui_confirm_mcp_summary),
                checked = approval.confirmMcp,
                onCheckedChange = { on -> writer.submit({ ApprovalSettingsStore.setCategoryConfirm(context, ApprovalCategory.MCP, on) }) },
                enabled = rulesApply,
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_app_rules),
                summary = stringResource(R.string.maple_phone_ui_app_rules_summary),
                icon = Icons.AutoMirrored.Rounded.Rule,
                onClick = { onOpenPage(PhonePages.APP_RULES) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_restrictions),
                summary = if (approval.lifted.isEmpty()) {
                    stringResource(R.string.maple_phone_ui_restrictions_none)
                } else {
                    approval.lifted.map { stringResource(liftedLabel(it)) }.joinToString(" · ")
                },
                icon = if (approval.lifted.isEmpty()) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
                onClick = { onOpenPage(PhonePages.RESTRICTIONS) },
            )
        }

        settingsGroup(key = "phone_overlay", titleRes = R.string.maple_phone_ui_group_overlay) {
            val steps = listOf(0.3f, 0.5f, 0.7f, 0.85f, 1f)
            SteppedSliderPreference(
                title = stringResource(R.string.maple_phone_ui_ball_opacity),
                labels = steps.map { "${(it * 100).toInt()}%" },
                selectedIndex = steps.indexOfFirst { it >= settings.idleOpacity - 0.01f }.coerceAtLeast(0),
                onSelectedIndexChange = { index -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(idleOpacity = steps[index]) } }) },
                summary = stringResource(R.string.maple_phone_ui_ball_opacity_summary),
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_edge_glow),
                summary = stringResource(R.string.maple_phone_ui_edge_glow_summary),
                checked = settings.edgeGlow,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(edgeGlow = on) } }) },
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_auto_collapse),
                summary = stringResource(R.string.maple_phone_ui_auto_collapse_summary),
                checked = settings.autoCollapse,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(autoCollapse = on) } }) },
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_live_update),
                summary = stringResource(
                    when (liveAvailable) {
                        true -> R.string.maple_phone_ui_live_update_summary
                        false -> R.string.maple_phone_ui_live_update_unavailable
                        null -> R.string.maple_state_loading
                    },
                ),
                checked = settings.useLiveUpdate,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = on) } }) },
            )
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_return_done),
                summary = stringResource(R.string.maple_phone_ui_return_done_summary),
                checked = settings.returnWhenDone,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(returnWhenDone = on) } }) },
            )
        }

        if (draftLoadError != null) {
            item(key = "phone_drafts_error") {
                MapleErrorState(message = draftLoadError.orEmpty(), onAction = { loadDrafts() })
            }
        }
        settingsGroup(key = "phone_more", titleRes = R.string.maple_phone_ui_group_more) {
            PhoneConnectionPreference { onOpenPage(PhonePages.CONNECTION) }
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_skills),
                summary = stringResource(R.string.maple_phone_ui_skills_summary, drafts.size),
                icon = Icons.Rounded.AutoAwesome,
                onClick = { onOpenPage(PhonePages.SKILLS) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_log),
                summary = stringResource(R.string.maple_phone_ui_log_summary),
                icon = Icons.AutoMirrored.Rounded.List,
                onClick = { onOpenPage(PhonePages.LOG) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_self_check),
                summary = stringResource(R.string.maple_phone_ui_self_check_summary),
                icon = Icons.Rounded.Checklist,
                onClick = { onOpenPage(PhonePages.SELF_CHECK) },
            )
        }
    }

    GlassDialog(
        show = showConsent,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_phone_ui_consent_title),
        summary = stringResource(R.string.maple_phone_ui_consent_body),
        onDismissRequest = { showConsent = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_phone_ui_consent_confirm),
            onCancel = { showConsent = false },
            onConfirm = {
                showConsent = false
                writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(enabled = true, consentAccepted = true) } })
            },
        )
    }
}

@Composable
private fun readSummary(reading: Boolean, result: ScreenReadResult?): String = when {
    reading -> stringResource(R.string.maple_phone_ui_read_test_running)
    result is ScreenReadResult.Ok -> stringResource(
        R.string.maple_phone_ui_read_test_ok,
        result.appLabel,
        result.elementCount,
        result.textCount,
        result.maskedCount,
        result.passwordCount,
        result.elapsedMs,
    ) + if (result.sample.isNotEmpty()) "\n" + result.sample.joinToString(" · ") else ""
    result is ScreenReadResult.Failed -> stringResource(R.string.maple_phone_ui_read_test_failed, result.code)
    else -> stringResource(R.string.maple_phone_ui_read_test_summary)
}

/** “正在操作手机”卡：应用、步数与状态；运行中可停止，结束后显示真实原因。 */
@Composable
private fun PhoneTaskCard(current: io.github.mangi.eta.agent.phone.PhoneTaskState) {
    val paused by PhoneTaskMonitor.paused.collectAsStateWithLifecycle()
    val end = current.ended
    val app = current.appLabel ?: stringResource(R.string.maple_phone_unknown_app)
    io.github.mangi.eta.ui.components.maple.SettingsGroupCard {
        BasicComponent(
            title = stringResource(
                when {
                    end != null -> R.string.maple_phone_ui_task_ended
                    paused -> R.string.maple_phone_ui_task_paused
                    else -> R.string.maple_phone_ui_task_running
                },
            ),
            summary = (end?.let { stringResource(PhoneTexts.endLabel(it)) + "\n" } ?: "") +
                stringResource(R.string.maple_phone_ui_task_progress, app, current.stepCount),
            startAction = { SettingsIcon(Icons.Rounded.PhoneAndroid, tint = MiuixTheme.colorScheme.primary) },
        )
        // 停止 / 关闭单独成行，与 Root、Shizuku 卡片一样的动作行排版。
        MapleCrossfade(state = end == null, modifier = Modifier.fillMaxWidth()) { running ->
            if (running) {
                MapleActionRow(
                    text = stringResource(R.string.maple_phone_live_stop),
                    icon = Icons.Rounded.Stop,
                    onClick = { PhoneTaskMonitor.stop(current.runId, PhoneTaskEnd.USER_STOPPED) },
                )
            } else {
                MapleActionRow(
                    text = stringResource(R.string.maple_phone_ui_task_clear),
                    icon = Icons.Rounded.Close,
                    onClick = { PhoneTaskMonitor.clearEnded() },
                )
            }
        }
    }
}

// ───────────────────────── 解除限制 ─────────────────────────

@Composable
private fun PhoneRestrictionsPage(context: Context, onBack: () -> Unit) {
    val writer = rememberPhoneSettingsWriter(context)
    val approval by ApprovalSettingsStore.settings.collectAsStateWithLifecycle()
    val task by PhoneTaskMonitor.active.collectAsStateWithLifecycle()
    val running = task?.ended == null && task != null
    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_restrictions), onBack = onBack) {
        item(key = "restrictions_intro") {
            Text(
                text = stringResource(R.string.maple_phone_ui_restrictions_intro),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                fontSize = MiuixTheme.textStyles.body2.fontSize,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + 12.dp, vertical = 8.dp),
            )
        }
        settingsGroup(key = "restrictions_list") {
            LiftableRestriction.entries.forEach { restriction ->
                val lifted = restriction in approval.lifted
                BasicComponent(
                    title = stringResource(liftedLabel(restriction)),
                    summary = stringResource(
                        when (restriction) {
                            LiftableRestriction.SYSTEM_SETTINGS -> R.string.maple_phone_ui_lift_system_summary
                            LiftableRestriction.SECRETS -> R.string.maple_phone_ui_lift_secrets_summary
                            LiftableRestriction.MAPLE_CODE -> R.string.maple_phone_ui_lift_self_summary
                        },
                    ),
                    startAction = {
                        SettingsIcon(
                            if (lifted) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                            tint = if (lifted) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onBackground,
                        )
                    },
                    endActions = {
                        if (lifted) {
                            MapleInlineButton(
                                text = stringResource(R.string.maple_phone_ui_lift_restore),
                                enabled = !running,
                                onClick = { writer.submit({ ApprovalSettingsStore.setLifted(context, restriction, false, running) }) },
                            )
                        } else {
                            HoldToLiftButton(enabled = !running) {
                                writer.submit({
                                    val current = PhoneTaskMonitor.active.value
                                    ApprovalSettingsStore.setLifted(context, restriction, true, current != null && current.ended == null)
                                })
                            }
                        }
                    },
                )
            }
        }
        item(key = "restrictions_running") {
            MapleExpand(visible = running) {
                MapleInlineError(message = stringResource(R.string.maple_phone_ui_lift_running))
            }
        }
    }
}

/** 按住 1.5 秒才生效的解除按钮；提前松手不生效，进度环回落。 */
@Composable
private fun HoldToLiftButton(enabled: Boolean, onLifted: () -> Unit) {
    val haptics = rememberMapleHaptics()
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val danger = MiuixTheme.colorScheme.error
    val track = MiuixTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(MapleDimens.ButtonCorner))
            .background(track)
            .drawBehind {
                drawRect(danger.copy(alpha = 0.25f), size = size.copy(width = size.width * progress.value))
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    var done = false
                    val job = scope.launch {
                        progress.animateTo(1f, tween(HOLD_LIFT_MS, easing = MapleMotion.Standard))
                        done = true
                        haptics.confirm()
                        onLifted()
                    }
                    tryAwaitRelease()
                    if (!done) job.cancel()
                    scope.launch { progress.animateTo(0f, MapleMotion.spatial()) }
                })
            }
            .padding(MapleDimens.InlineButtonPadding),
    ) {
        Text(
            text = stringResource(R.string.maple_phone_ui_lift_hold),
            color = if (enabled) danger else MiuixTheme.colorScheme.disabledOnSecondaryVariant,
            fontSize = MiuixTheme.textStyles.body2.fontSize,
        )
    }
}

private const val HOLD_LIFT_MS = 1_500

@Composable
internal fun phoneEndText(end: PhoneTaskEnd): String = stringResource(PhoneTexts.endLabel(end))

@Composable
internal fun PhoneSectionNote(text: String) {
    Column(Modifier.padding(horizontal = MapleDimens.PageHorizontal + 12.dp, vertical = 8.dp)) {
        Text(text = text, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, fontSize = MiuixTheme.textStyles.body2.fontSize)
    }
}
