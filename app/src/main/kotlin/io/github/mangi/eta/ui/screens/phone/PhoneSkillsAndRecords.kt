package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.PhoneTexts
import io.github.mangi.eta.agent.phone.PhoneSelfCheck
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.phone.SelfCheckItem
import io.github.mangi.eta.agent.phone.SelfCheckState
import io.github.mangi.eta.agent.phone.skills.PhoneSkillDraft
import io.github.mangi.eta.agent.phone.skills.PhoneSkillDrafts
import io.github.mangi.eta.agent.phone.skills.PhoneSkillFormat
import io.github.mangi.eta.agent.phone.skills.PhoneSkillLearning
import io.github.mangi.eta.agent.phone.skills.PhoneSkillLedger
import io.github.mangi.eta.agent.phone.skills.PhoneSkillStage
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.SwitchPreference

// ───────────────────────── 手机技能 ─────────────────────────

@Composable
internal fun PhoneSkillsPage(context: Context, onBack: () -> Unit) {
    val writer = rememberPhoneSettingsWriter(context)
    val drafts by PhoneSkillDrafts.drafts.collectAsStateWithLifecycle()
    val ledger by PhoneSkillLedger.records.collectAsStateWithLifecycle()
    val settings by PhoneControlSettingsStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var installed by remember { mutableStateOf<List<SkillIndexEntry>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    var overwrite by remember { mutableStateOf<OverwriteRequest?>(null) }
    var working by remember { mutableStateOf(false) }
    val problemText = problemLabels()
    val resources = LocalResources.current

    fun reload() = scope.launch {
        loadError = null
        try {
            installed = withContext(Dispatchers.IO) {
                PhoneSkillDrafts.init(context)
                PhoneSkillLedger.init(context)
                PhoneSkillLearning.listInstalled(context, refresh = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            loadError = failure.message ?: failure.javaClass.simpleName
        }
    }

    fun installMarkdown(markdown: String, draftId: String?, allowOverwrite: Boolean, onSaved: () -> Unit = {}) {
        if (working) return
        actionError = null
        val parsed = PhoneSkillFormat.parse(markdown)
        if (parsed is PhoneSkillFormat.Parsed.Invalid) {
            actionError = problemText(parsed.problem)
            return
        }
        val skill = (parsed as PhoneSkillFormat.Parsed.Ok).skill
        working = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    PhoneSkillLearning.install(context, skill, allowOverwrite)
                    draftId?.let { PhoneSkillDrafts.remove(context, it) }
                }
                onSaved()
                reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val error = (failure as? PhoneSkillLearning.InstallException)?.error
                if (error == PhoneSkillLearning.InstallError.EXISTS) {
                    overwrite = OverwriteRequest(markdown, draftId, skill.name)
                } else {
                    actionError = when (error) {
                        PhoneSkillLearning.InstallError.NOT_PHONE_SKILL -> resources.getString(R.string.maple_phone_ui_skill_name_taken)
                        else -> failure.cause?.message ?: failure.message ?: failure.javaClass.simpleName
                    }
                }
            } finally {
                working = false
            }
        }
    }

    fun discardDraft(draft: PhoneSkillDraft) {
        if (working) return
        working = true
        actionError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { PhoneSkillDrafts.remove(context, draft.id) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                actionError = failure.message ?: failure.javaClass.simpleName
            } finally {
                working = false
            }
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readNBytes(PhoneSkillFormat.MAX_BYTES + 1)
                        String(bytes, Charsets.UTF_8)
                    }
                }
            }.getOrElse { actionError = it.message; null } ?: return@launch
            installMarkdown(text, null, allowOverwrite = false)
        }
    }

    LaunchedEffect(Unit) {
        reload()
    }

    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_skills), onBack = onBack) {
        settingsGroup(key = "skills_learning") {
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_learning),
                summary = stringResource(R.string.maple_phone_ui_learning_summary),
                checked = settings.learningEnabled,
                onCheckedChange = { on -> writer.submit({ PhoneControlSettingsStore.update(context) { it.copy(learningEnabled = on) } }) },
                startAction = { SettingsIcon(Icons.Rounded.AutoAwesome) },
            )
            BasicComponent(
                title = stringResource(R.string.maple_phone_ui_skill_import),
                summary = stringResource(R.string.maple_phone_ui_skill_import_summary),
                startAction = { SettingsIcon(Icons.Rounded.FileOpen) },
                onClick = { importer.launch(arrayOf("text/markdown", "text/plain", "application/octet-stream")) },
                enabled = !working,
            )
        }
        item(key = "skills_action_error") {
            if (working) MapleLoadingState(text = stringResource(R.string.maple_phone_chat_working))
            MapleExpand(visible = actionError != null) { MapleInlineError(message = actionError.orEmpty()) }
        }
        settingsGroup(key = "skills_drafts", titleRes = R.string.maple_phone_ui_group_drafts) {
            if (drafts.isEmpty()) {
                ListEmptyState(
                    title = stringResource(R.string.maple_phone_ui_drafts_empty),
                    summary = stringResource(R.string.maple_phone_ui_drafts_empty_summary),
                )
            }
            drafts.forEach { draft ->
                PhoneSkillDraftRow(
                    draft = draft,
                    onKeep = { installMarkdown(draft.markdown, draft.id, allowOverwrite = false) },
                    onEdit = { editing = EditTarget(draft.id, draft.markdown) },
                    onDiscard = { discardDraft(draft) },
                    enabled = !working,
                )
            }
        }
        val list = installed
        when {
            loadError != null -> item(key = "skills_error") {
                MapleErrorState(message = loadError.orEmpty(), onAction = { reload() })
            }
            list == null -> item(key = "skills_loading") { MapleLoadingState(text = stringResource(R.string.maple_phone_ui_skills_loading)) }
            else -> settingsGroup(key = "skills_installed", titleRes = R.string.maple_phone_ui_group_installed) {
                if (list.isEmpty()) ListEmptyState(title = stringResource(R.string.maple_phone_ui_skills_empty))
                list.forEach { entry ->
                    val record = ledger[entry.id]
                    val stage = record?.stage ?: PhoneSkillStage.TRIAL
                    SwitchPreference(
                        title = entry.metadata["title"]?.takeIf(String::isNotBlank) ?: entry.name,
                        summary = entry.id + " · " + stringResource(
                            when {
                                stage == PhoneSkillStage.AUTO_DISABLED -> R.string.maple_phone_ui_stage_disabled
                                stage == PhoneSkillStage.REGULAR -> R.string.maple_phone_ui_stage_regular
                                else -> R.string.maple_phone_ui_stage_trial
                            },
                        ),
                        checked = entry.enabled,
                        onCheckedChange = { on ->
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { PhoneSkillLearning.setEnabled(context, entry.id, on) } }
                                    .onFailure { actionError = it.message }
                                reload()
                            }
                        },
                        endActions = {
                            // 编辑 / 移除用行尾图标，开关旁不再挤两个文字按钮，标题与摘要保持一两行。
                            MapleRowIconButton(
                                icon = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.maple_phone_ui_skill_edit),
                                onClick = {
                                    scope.launch {
                                        val text = runCatching { withContext(Dispatchers.IO) { PhoneSkillLearning.readMarkdown(entry) } }
                                            .getOrElse { actionError = it.message; null }
                                        if (text != null) editing = EditTarget(null, text, installedId = entry.id)
                                    }
                                },
                            )
                            MapleRowIconButton(
                                icon = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.maple_phone_ui_remove),
                                onClick = {
                                    scope.launch {
                                        val deleted = withContext(Dispatchers.IO) { runCatching { PhoneSkillLearning.delete(context, entry.id) }.getOrDefault(false) }
                                        if (!deleted) actionError = context.getString(R.string.maple_phone_ui_skill_delete_failed)
                                        reload()
                                    }
                                },
                            )
                        },
                    )
                }
            }
        }
    }

    val backdrop = currentGlassOverlayBackdrop()
    val target = editing
    val editorState = remember(target) { TextFieldState(target?.markdown.orEmpty()) }
    GlassBottomSheet(
        show = target != null,
        backdrop = backdrop,
        title = stringResource(R.string.maple_phone_ui_skill_edit),
        onDismissRequest = { if (!working) editing = null },
    ) { innerPadding ->
        Column(
            modifier = Modifier.padding(
                top = innerPadding.calculateTopPadding(),
                bottom = MapleDimens.GroupSpacing,
            ),
        ) {
            TextField(state = editorState, modifier = Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 460.dp))
            Spacer(Modifier.width(0.dp).padding(top = MapleDimens.GroupSpacing))
            MaplePrimaryButton(
                text = stringResource(R.string.maple_phone_ui_skill_save),
                loading = working,
                onClick = {
                    val markdown = editorState.text.toString()
                    val current = target ?: return@MaplePrimaryButton
                    when (val parsed = PhoneSkillFormat.parse(markdown)) {
                        is PhoneSkillFormat.Parsed.Invalid -> actionError = problemText(parsed.problem)
                        is PhoneSkillFormat.Parsed.Ok -> {
                            if (current.draftId != null) {
                                working = true
                                actionError = null
                                scope.launch {
                                    try {
                                        withContext(Dispatchers.IO) {
                                            PhoneSkillDrafts.replace(context, current.draftId, markdown, parsed.skill.title, parsed.skill.name)
                                        }
                                        editing = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        actionError = failure.message ?: failure.javaClass.simpleName
                                    } finally {
                                        working = false
                                    }
                                }
                            } else {
                                installMarkdown(markdown, null, allowOverwrite = parsed.skill.name == current.installedId) {
                                    editing = null
                                }
                            }
                        }
                    }
                },
            )
            MapleExpand(visible = actionError != null) { MapleInlineError(message = actionError.orEmpty()) }
        }
    }

    GlassDialog(
        show = overwrite != null,
        backdrop = backdrop,
        title = stringResource(R.string.maple_phone_ui_skill_exists_title),
        summary = overwrite?.let { stringResource(R.string.maple_phone_ui_skill_exists_body, it.name) },
        onDismissRequest = { overwrite = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_phone_ui_skill_replace),
            onCancel = { overwrite = null },
            onConfirm = {
                val request = overwrite
                overwrite = null
                if (request != null) installMarkdown(request.markdown, request.draftId, allowOverwrite = true) {
                    editing = null
                }
            },
        )
    }
}

private data class EditTarget(val draftId: String?, val markdown: String, val installedId: String? = null)

private data class OverwriteRequest(val markdown: String, val draftId: String?, val name: String)

@Composable
private fun problemLabels(): (PhoneSkillFormat.Problem) -> String {
    val labels = PhoneSkillFormat.Problem.entries.associateWith { problem ->
        stringResource(
            when (problem) {
                PhoneSkillFormat.Problem.TOO_LARGE -> R.string.maple_phone_ui_skill_problem_size
                PhoneSkillFormat.Problem.NO_FRONTMATTER -> R.string.maple_phone_ui_skill_problem_frontmatter
                PhoneSkillFormat.Problem.BAD_NAME -> R.string.maple_phone_ui_skill_problem_name
                PhoneSkillFormat.Problem.MISSING_TITLE -> R.string.maple_phone_ui_skill_problem_title
                PhoneSkillFormat.Problem.MISSING_DESCRIPTION -> R.string.maple_phone_ui_skill_problem_description
                PhoneSkillFormat.Problem.MISSING_TRIGGER -> R.string.maple_phone_ui_skill_problem_trigger
                PhoneSkillFormat.Problem.BAD_PACKAGES -> R.string.maple_phone_ui_skill_problem_packages
                PhoneSkillFormat.Problem.MISSING_ENTRY -> R.string.maple_phone_ui_skill_problem_entry
                PhoneSkillFormat.Problem.MISSING_STEPS -> R.string.maple_phone_ui_skill_problem_steps
                PhoneSkillFormat.Problem.MISSING_PITFALLS -> R.string.maple_phone_ui_skill_problem_pitfalls
                PhoneSkillFormat.Problem.MISSING_DONE_WHEN -> R.string.maple_phone_ui_skill_problem_done
                PhoneSkillFormat.Problem.MISSING_HAND_BACK_WHEN -> R.string.maple_phone_ui_skill_problem_hand_back
            },
        )
    }
    return { labels.getValue(it) }
}

/**
 * 一份技能草稿：标题、名称与创建时间，保留 / 编辑 / 丢弃。
 * 对话里的草稿卡也用它（按会话从 [PhoneSkillDrafts.forConversation] 取）。
 */
@Composable
internal fun PhoneSkillDraftRow(
    draft: PhoneSkillDraft,
    onKeep: () -> Unit,
    onEdit: () -> Unit,
    onDiscard: () -> Unit,
    enabled: Boolean = true,
) {
    val created = DateFormat.getMediumDateFormat(androidx.compose.ui.platform.LocalContext.current).format(draft.createdAtEpochMs)
    BasicComponent(
        title = draft.title.ifBlank { draft.name },
        summary = stringResource(R.string.maple_phone_ui_draft_summary, draft.name, created),
        bottomAction = {
            Row(modifier = Modifier.padding(top = MapleDimens.InlineButtonPadding.calculateTopPadding())) {
                MapleInlineButton(text = stringResource(R.string.maple_phone_ui_draft_keep), onClick = onKeep, primary = true, enabled = enabled)
                Spacer(Modifier.width(MapleDimens.IconEndPadding))
                MapleInlineButton(text = stringResource(R.string.maple_phone_ui_skill_edit), onClick = onEdit, enabled = enabled)
                Spacer(Modifier.width(MapleDimens.IconEndPadding))
                MapleInlineButton(text = stringResource(R.string.maple_phone_ui_draft_discard), onClick = onDiscard, enabled = enabled)
            }
        },
    )
}

/** 当前对话的技能草稿，继续使用技能管理页编辑和现有技能存储。 */
@Composable
internal fun PhoneSkillDraftCard(conversationId: String, context: Context, onOpenSkills: () -> Unit) {
    val drafts by PhoneSkillDrafts.drafts.collectAsStateWithLifecycle()
    val drafting by PhoneSkillLearning.drafting.collectAsStateWithLifecycle()
    val draftErrors by PhoneSkillLearning.draftErrors.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val resources = LocalResources.current
    val problemText = problemLabels()
    var working by remember(conversationId) { mutableStateOf(false) }
    var actionError by remember(conversationId) { mutableStateOf<String?>(null) }
    LaunchedEffect(context) {
        try {
            withContext(Dispatchers.IO) { PhoneSkillDrafts.init(context) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            actionError = failure.message ?: failure.javaClass.simpleName
        }
    }
    fun updateDraft(draft: PhoneSkillDraft, keep: Boolean) {
        if (working) return
        if (keep) {
            val parsed = PhoneSkillFormat.parse(draft.markdown)
            if (parsed is PhoneSkillFormat.Parsed.Invalid) {
                actionError = problemText(parsed.problem)
                haptics.reject()
                return
            }
        }
        working = true
        actionError = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (keep) PhoneSkillLearning.keepDraft(context, draft)
                    else PhoneSkillDrafts.remove(context, draft.id)
                }
                haptics.confirm()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                actionError = when ((failure as? PhoneSkillLearning.InstallException)?.error) {
                    PhoneSkillLearning.InstallError.EXISTS -> resources.getString(R.string.maple_phone_chat_exists)
                    PhoneSkillLearning.InstallError.NOT_PHONE_SKILL -> resources.getString(R.string.maple_phone_ui_skill_name_taken)
                    else -> failure.cause?.message ?: failure.message ?: failure.javaClass.simpleName
                }
                haptics.reject()
            } finally {
                working = false
            }
        }
    }
    val mine = drafts.filter { it.conversationId == conversationId }
    val error = actionError ?: draftErrors[conversationId]
    MapleExpand(visible = mine.isNotEmpty() || conversationId in drafting || working || error != null) {
        SettingsGroupCard {
            if (conversationId in drafting) {
                MapleLoadingState(text = stringResource(R.string.maple_phone_ui_drafting))
            }
            if (working) {
                MapleLoadingState(text = stringResource(R.string.maple_phone_chat_working))
            }
            mine.forEach { draft ->
                PhoneSkillDraftRow(
                    draft = draft,
                    onKeep = { updateDraft(draft, keep = true) },
                    onEdit = onOpenSkills,
                    onDiscard = { updateDraft(draft, keep = false) },
                    enabled = !working,
                )
            }
            MapleInlineError(message = error)
        }
    }
}

// ───────────────────────── 操作记录 ─────────────────────────

@Composable
internal fun PhoneLogPage(onBack: () -> Unit) {
    val log by PhoneTaskMonitor.log.collectAsStateWithLifecycle()
    var all by remember { mutableStateOf(false) }
    val shown = if (all) log else log.take(RECENT_LOG)
    val context = androidx.compose.ui.platform.LocalContext.current
    val timeFormat by produceState<java.text.DateFormat?>(null, context) {
        value = withContext(Dispatchers.IO) { DateFormat.getTimeFormat(context) }
    }
    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_log), onBack = onBack) {
        item(key = "log_note") { PhoneSectionNote(stringResource(R.string.maple_phone_ui_log_note)) }
        if (log.isEmpty()) {
            item(key = "log_empty") { ListEmptyState(title = stringResource(R.string.maple_phone_ui_log_empty)) }
            return@ScaffoldPage
        }
        settingsGroup(key = "log_scope") {
            SwitchPreference(
                title = stringResource(R.string.maple_phone_ui_log_all),
                summary = stringResource(R.string.maple_phone_ui_log_count, log.size),
                checked = all,
                onCheckedChange = { all = it },
            )
        }
        shown.forEach { step ->
            item(key = "log_${step.id}") {
                SettingsGroupCard(modifier = mapleAnimateItem()) {
                    BasicComponent(
                        title = stringResource(PhoneTexts.kindLabel(step.kind)) + (step.appLabel?.let { " · $it" } ?: ""),
                        summary = timeFormat?.format(step.atEpochMs).orEmpty() +
                            (if (step.role.isNotBlank()) " · ${step.role}" else ""),
                        endActions = {
                            StatusText(
                                text = stringResource(PhoneTexts.outcomeLabel(step.outcome)),
                                tone = when (step.outcome) {
                                    io.github.mangi.eta.agent.phone.PhoneStepOutcome.DONE -> MapleTone.Positive
                                    io.github.mangi.eta.agent.phone.PhoneStepOutcome.FAILED -> MapleTone.Danger
                                    io.github.mangi.eta.agent.phone.PhoneStepOutcome.USER_HANDLED -> MapleTone.Accent
                                    else -> MapleTone.Warning
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

private const val RECENT_LOG = 30

// ───────────────────────── 自检 ─────────────────────────

@Composable
internal fun PhoneSelfCheckPage(context: Context, onBack: () -> Unit) {
    val results = remember { mutableStateMapOf<SelfCheckItem, SelfCheckState>() }
    var running by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    ScaffoldPage(title = stringResource(R.string.maple_phone_ui_self_check), onBack = onBack) {
        item(key = "check_note") { PhoneSectionNote(stringResource(R.string.maple_phone_ui_self_check_note)) }
        settingsGroup(key = "check_list") {
            SelfCheckItem.entries.forEach { item ->
                val state = results[item] ?: SelfCheckState.NotRun
                BasicComponent(
                    title = stringResource(
                        when (item) {
                            SelfCheckItem.SERVICE -> R.string.maple_phone_ui_check_service
                            SelfCheckItem.SCREENSHOT -> R.string.maple_phone_ui_check_screenshot
                            SelfCheckItem.GESTURE -> R.string.maple_phone_ui_check_gesture
                            SelfCheckItem.OVERLAY -> R.string.maple_phone_ui_check_overlay
                            SelfCheckItem.NOTIFICATIONS -> R.string.maple_phone_ui_check_notifications
                            SelfCheckItem.CONNECTION -> R.string.maple_phone_ui_check_connection
                        },
                    ),
                    summary = when (state) {
                        is SelfCheckState.Passed -> state.detail.takeIf(String::isNotBlank)
                        is SelfCheckState.Failed -> state.reason
                        is SelfCheckState.Skipped -> state.reason
                        else -> null
                    },
                    endActions = {
                        val (text, tone) = when (state) {
                            SelfCheckState.NotRun -> stringResource(R.string.maple_phone_ui_check_not_run) to MapleTone.Neutral
                            SelfCheckState.Running -> stringResource(R.string.maple_phone_ui_check_running) to MapleTone.Accent
                            is SelfCheckState.Passed -> stringResource(R.string.maple_phone_ui_check_passed) to MapleTone.Positive
                            is SelfCheckState.Failed -> stringResource(R.string.maple_phone_ui_check_failed) to MapleTone.Danger
                            is SelfCheckState.Skipped -> stringResource(R.string.maple_phone_ui_check_skipped) to MapleTone.Warning
                        }
                        StatusText(text = text, tone = tone)
                    },
                )
            }
        }
        item(key = "check_run") {
            Column(Modifier.padding(horizontal = MapleDimens.PageHorizontal)) {
                MaplePrimaryButton(
                    text = stringResource(R.string.maple_phone_ui_check_run),
                    loading = running,
                    onClick = {
                        running = true
                        results.clear()
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                PhoneSelfCheck.run(context) { item, state -> scope.launch { results[item] = state } }
                            }
                            running = false
                        }
                    },
                )
            }
        }
    }
}
