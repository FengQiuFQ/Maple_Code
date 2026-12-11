package io.github.mangi.eta.ui.screens.lore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.lore.RegexRuleEngine
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.RegexRule
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class RegexDraft(
    val id: String,
    val name: String,
    val pattern: String,
    val replacement: String,
    val caseSensitive: Boolean,
    val user: Boolean,
    val assistant: Boolean,
    val prompt: Boolean,
    val display: Boolean,
    val enabled: Boolean,
) {
    fun toRule() = RegexRule(
        id = id,
        name = name.trim(),
        pattern = pattern,
        replacement = replacement,
        enabled = enabled,
        caseSensitive = caseSensitive,
        affectsUser = user,
        affectsAssistant = assistant,
        applyToPrompt = prompt,
        applyToDisplay = display,
    )

    companion object {
        fun from(rule: RegexRule) = RegexDraft(
            rule.id, rule.name, rule.pattern, rule.replacement, rule.caseSensitive,
            rule.affectsUser, rule.affectsAssistant, rule.applyToPrompt, rule.applyToDisplay, rule.enabled,
        )

        fun new() = RegexDraft(
            id = ContextExtensionsRepository.newId(),
            name = "",
            pattern = "",
            replacement = "",
            caseSensitive = true,
            user = false,
            assistant = true,
            prompt = false,
            display = true,
            enabled = true,
        )
    }
}

/**
 * 正则替换规则：按列表顺序作用于用户消息或 AI 回复，可改写发送给模型的内容、只改显示，或两者都改。
 * 编辑面板里可以填一段示例文字，实时看替换结果。
 */
@Composable
internal fun RegexRulesScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val data by ContextExtensionsRepository.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<RegexDraft?>(null) }
    var editorVisible by remember { mutableStateOf(false) }
    // 打开面板时定下"新建 / 编辑"，保存后收起的动画里标题不跟着变。
    var editingIsNew by remember { mutableStateOf(true) }
    var actionError by remember { mutableStateOf<String?>(null) }

    ScaffoldPage(title = stringResource(R.string.maple_regex_title), onBack = onBack) {
        item(key = "regex_intro") { LoreNote(stringResource(R.string.maple_regex_intro), modifier = mapleAnimateItem()) }
        item(key = "regex_rules_title", contentType = "settings_group_title") {
            SmallTitle(text = stringResource(R.string.maple_regex_group_rules), modifier = mapleAnimateItem())
        }
        if (data.regexRules.isEmpty()) {
            settingsGroup(key = "regex_rules") {
                ListEmptyState(
                    title = stringResource(R.string.maple_regex_empty),
                    summary = stringResource(R.string.maple_regex_empty_summary),
                    icon = Icons.Rounded.FindReplace,
                )
            }
        }
        itemsIndexed(data.regexRules, key = { _, rule -> "regex_rule_${rule.id}" }, contentType = { _, _ -> "settings_group_row" }) { index, rule ->
            PreferenceGroupItem(
                isFirst = index == 0,
                isLast = index == data.regexRules.lastIndex,
                modifier = mapleAnimateItem(),
            ) {
                BasicComponent(
                    title = rule.name.ifBlank { rule.pattern },
                    summary = regexScopeSummary(rule),
                    startAction = { SettingsIcon(Icons.Rounded.FindReplace, enabled = rule.enabled) },
                    endActions = {
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    ContextExtensionsRepository.setRegexRuleEnabled(rule.id, enabled)
                                        .onFailure { actionError = loreFailureText(resources, it) }
                                }
                            },
                        )
                    },
                    onClick = {
                        editing = RegexDraft.from(rule)
                        editingIsNew = false
                        editorVisible = true
                    },
                )
            }
        }
        settingsGroup(key = "regex_actions") {
            MapleActionRow(
                text = stringResource(R.string.maple_regex_create),
                icon = Icons.Rounded.Add,
                primary = true,
                onClick = {
                    actionError = null
                    editing = RegexDraft.new()
                    editingIsNew = true
                    editorVisible = true
                },
            )
            MapleInlineError(message = actionError)
        }
    }

    RegexRuleEditorSheet(
        show = editorVisible,
        draft = editing,
        isNew = editingIsNew,
        onDraftChange = { editing = it },
        onDismiss = { editorVisible = false },
        onSave = { draft, done ->
            scope.launch {
                ContextExtensionsRepository.upsertRegexRule(draft.toRule())
                    .onSuccess {
                        editorVisible = false
                        done(null)
                    }
                    .onFailure { done(loreFailureText(resources, it)) }
            }
        },
        onDelete = { draft, done ->
            scope.launch {
                ContextExtensionsRepository.deleteRegexRule(draft.id)
                    .onSuccess {
                        editorVisible = false
                        done(null)
                    }
                    .onFailure { done(loreFailureText(resources, it)) }
            }
        },
    )
}

@Composable
private fun regexScopeSummary(rule: RegexRule): String {
    val targets = buildList {
        if (rule.affectsUser) add(stringResource(R.string.maple_regex_scope_user))
        if (rule.affectsAssistant) add(stringResource(R.string.maple_regex_scope_assistant))
    }
    val effects = buildList {
        if (rule.applyToPrompt) add(stringResource(R.string.maple_regex_apply_prompt_short))
        if (rule.applyToDisplay) add(stringResource(R.string.maple_regex_apply_display_short))
    }
    val separator = stringResource(R.string.maple_list_separator)
    return stringResource(
        R.string.maple_regex_rule_summary,
        targets.joinToString(separator).ifBlank { stringResource(R.string.maple_regex_scope_none) },
        effects.joinToString(separator).ifBlank { stringResource(R.string.maple_regex_scope_none) },
    )
}

private data class RegexPreview(val problem: RegexRuleEngine.Problem?, val result: String?)

@Composable
private fun RegexRuleEditorSheet(
    show: Boolean,
    draft: RegexDraft?,
    isNew: Boolean,
    onDraftChange: (RegexDraft) -> Unit,
    onDismiss: () -> Unit,
    onSave: (RegexDraft, (String?) -> Unit) -> Unit,
    onDelete: (RegexDraft, (String?) -> Unit) -> Unit,
) {
    val haptics = rememberMapleHaptics()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sample by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }
    // 每次打开另一条规则（或新建）时清掉上一次的错误与示例文字。
    LaunchedEffect(draft?.id) {
        error = null
        sample = ""
    }
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = false,
        title = stringResource(if (isNew) R.string.maple_regex_create else R.string.maple_regex_edit),
        allowDismiss = !working,
        onDismissRequest = { if (!working) onDismiss() },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { innerPadding ->
        val current = draft ?: return@GlassBottomSheet
        var evaluation by remember(current.pattern, current.replacement, current.caseSensitive, sample) {
            mutableStateOf<RegexPreview?>(null)
        }
        LaunchedEffect(current.pattern, current.replacement, current.caseSensitive, sample) {
            evaluation = withContext(Dispatchers.Default) {
                val problem = RegexRuleEngine.validate(current.pattern, current.replacement, current.caseSensitive)
                RegexPreview(
                    problem = problem,
                    result = if (problem != null || sample.isEmpty() || current.pattern.isEmpty()) null
                    else RegexRuleEngine.preview(current.pattern, current.replacement, current.caseSensitive, sample),
                )
            }
        }
        val problem = evaluation?.problem
        val missing = when {
            current.pattern.isEmpty() -> stringResource(R.string.maple_regex_need_pattern)
            !current.user && !current.assistant -> stringResource(R.string.maple_regex_need_scope)
            !current.prompt && !current.display -> stringResource(R.string.maple_regex_need_effect)
            else -> null
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(
                    PaddingValues(
                        top = innerPadding.calculateTopPadding(),
                        bottom = innerPadding.calculateBottomPadding() + MapleDimens.CardContentPadding,
                    ),
                ),
        ) {
            LoreTextField(
                label = stringResource(R.string.maple_regex_field_name),
                value = current.name,
                onChange = { onDraftChange(current.copy(name = it)) },
                singleLine = true,
            )
            LoreTextField(
                label = stringResource(R.string.maple_regex_field_pattern),
                value = current.pattern,
                onChange = { onDraftChange(current.copy(pattern = it)) },
                minLines = 1,
                maxLines = 4,
                monospace = true,
            )
            LoreTextField(
                label = stringResource(R.string.maple_regex_field_replacement),
                value = current.replacement,
                onChange = { onDraftChange(current.copy(replacement = it)) },
                minLines = 1,
                maxLines = 4,
                monospace = true,
            )
            LoreNote(stringResource(R.string.maple_regex_replacement_hint))
            SmallTitle(stringResource(R.string.maple_regex_group_scope))
            SettingsGroupCard {
                CheckboxPreference(
                    title = stringResource(R.string.maple_regex_scope_user),
                    checked = current.user,
                    onCheckedChange = { onDraftChange(current.copy(user = it)) },
                )
                CheckboxPreference(
                    title = stringResource(R.string.maple_regex_scope_assistant),
                    checked = current.assistant,
                    onCheckedChange = { onDraftChange(current.copy(assistant = it)) },
                )
            }
            SmallTitle(stringResource(R.string.maple_regex_group_effect))
            SettingsGroupCard {
                CheckboxPreference(
                    title = stringResource(R.string.maple_regex_apply_prompt),
                    summary = stringResource(R.string.maple_regex_apply_prompt_summary),
                    checked = current.prompt,
                    onCheckedChange = { onDraftChange(current.copy(prompt = it)) },
                )
                CheckboxPreference(
                    title = stringResource(R.string.maple_regex_apply_display),
                    summary = stringResource(R.string.maple_regex_apply_display_summary),
                    checked = current.display,
                    onCheckedChange = { onDraftChange(current.copy(display = it)) },
                )
                SwitchPreference(
                    title = stringResource(R.string.maple_regex_case),
                    checked = current.caseSensitive,
                    onCheckedChange = { onDraftChange(current.copy(caseSensitive = it)) },
                )
                SwitchPreference(
                    title = stringResource(R.string.maple_regex_enabled),
                    checked = current.enabled,
                    onCheckedChange = { onDraftChange(current.copy(enabled = it)) },
                )
            }
            SmallTitle(stringResource(R.string.maple_regex_group_preview))
            LoreTextField(
                label = stringResource(R.string.maple_regex_field_sample),
                value = sample,
                onChange = { sample = it },
                minLines = 2,
                maxLines = 6,
            )
            if (sample.isNotEmpty() && problem == null && current.pattern.isNotEmpty()) {
                val result = evaluation?.result
                SettingsGroupCard {
                    SelectionContainer {
                        Text(
                            text = if (evaluation == null) stringResource(R.string.maple_state_loading)
                                else result ?: stringResource(R.string.maple_regex_preview_failed),
                            style = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
                            color = if (evaluation != null && result == null) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.fillMaxWidth().padding(MapleDimens.CardContentPadding),
                        )
                    }
                }
            }
            MapleInlineError(
                message = when (problem) {
                    is RegexRuleEngine.Problem.Syntax -> stringResource(R.string.maple_regex_invalid, problem.reason)
                    is RegexRuleEngine.Problem.MissingGroup ->
                        stringResource(R.string.maple_regex_missing_group, problem.group, problem.available)
                    null -> missing?.takeIf { current.pattern.isNotEmpty() || current.replacement.isNotEmpty() }
                },
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
            )
            MapleInlineError(message = error, modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal))
            DialogActions(
                confirmText = stringResource(R.string.maple_lore_save),
                onCancel = onDismiss,
                onConfirm = {
                    working = true
                    error = null
                    onSave(current) { failure ->
                        working = false
                        if (failure == null) haptics.confirm() else haptics.reject()
                        error = failure
                    }
                },
                confirmEnabled = !working && evaluation != null && problem == null && missing == null,
                cancelEnabled = !working,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.IconEndPadding),
            )
            if (!isNew) {
                SettingsGroupCard {
                    MapleActionRow(
                        text = stringResource(R.string.maple_regex_delete),
                        icon = Icons.Rounded.DeleteOutline,
                        destructive = true,
                        enabled = !working,
                        onClick = { confirmDelete = true },
                    )
                }
            }
        }
    }
    GlassDialog(
        show = confirmDelete,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_regex_delete_title),
        summary = draft?.let { it.name.ifBlank { it.pattern } },
        onDismissRequest = { confirmDelete = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_lore_delete),
            onCancel = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                val current = draft ?: return@DialogActions
                working = true
                onDelete(current) { failure ->
                    working = false
                    error = failure
                }
            },
            destructive = true,
        )
    }
}
