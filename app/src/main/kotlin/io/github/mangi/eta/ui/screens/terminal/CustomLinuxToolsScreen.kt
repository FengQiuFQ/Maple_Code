package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTool
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxToolParameter
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Add
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class ParameterDraft(
    val key: String = UUID.randomUUID().toString(),
    val name: String = "",
    val description: String = "",
    val required: Boolean = true,
)

private data class ToolDraft(
    val id: String,
    val isNew: Boolean,
    val name: String = "",
    val description: String = "",
    val template: String = "",
    val timeout: String = CustomLinuxTools.DEFAULT_TIMEOUT_SECONDS.toString(),
    val enabled: Boolean = true,
    val parameters: List<ParameterDraft> = emptyList(),
) {
    fun toTool(): CustomLinuxTool = CustomLinuxTool(
        id = id,
        name = name.trim(),
        description = description.trim(),
        commandTemplate = template,
        parameters = parameters.map { CustomLinuxToolParameter(it.name.trim(), it.description.trim(), it.required) },
        timeoutSeconds = timeout.trim().toIntOrNull() ?: -1,
        enabled = enabled,
    )

    companion object {
        fun of(tool: CustomLinuxTool) = ToolDraft(
            id = tool.id,
            isNew = false,
            name = tool.name,
            description = tool.description,
            template = tool.commandTemplate,
            timeout = tool.timeoutSeconds.toString(),
            enabled = tool.enabled,
            parameters = tool.parameters.map { ParameterDraft(name = it.name, description = it.description, required = it.required) },
        )
    }
}

/**
 * 自定义 Linux 工具：列表、添加、编辑、删除。定义保存在本机设置里，Agent 下一轮组装工具时读取；
 * 模型以 `linux_tool_<名称>` 调用，参数值引用后代入命令模板，经终端工具在 Linux 环境执行。
 */
@Composable
internal fun CustomLinuxToolsScreen(onBack: () -> Unit) {
    val resources = LocalResources.current
    val haptics = rememberMapleHaptics()
    val coroutineScope = rememberCoroutineScope()
    val tools by CustomLinuxTools.tools.collectAsStateWithLifecycle()
    var loadAttempt by remember { mutableIntStateOf(0) }
    var storageAvailable by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(loadAttempt) {
        storageAvailable = null
        storageAvailable = withContext(Dispatchers.IO) {
            (Prefs.localAgentPreferences() != null).also { if (it) CustomLinuxTools.current() }
        }
    }

    var draft by remember { mutableStateOf<ToolDraft?>(null) }
    var showIssues by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    fun openEditor(next: ToolDraft) {
        draft = next
        showIssues = false
        saveError = null
    }

    fun closeEditor() {
        draft = null
        confirmDelete = false
    }

    fun persist(updated: List<CustomLinuxTool>) {
        saving = true
        coroutineScope.launch {
            val saved = withContext(Dispatchers.IO) { CustomLinuxTools.save(updated) }
            saving = false
            if (saved) {
                haptics.confirm()
                closeEditor()
            } else {
                haptics.reject()
                saveError = resources.getString(R.string.maple_custom_tools_save_failed)
            }
        }
    }

    val editorBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = editorBackState,
        isBackEnabled = draft != null,
        onBackCompleted = { closeEditor() },
    )

    val current = draft
    val currentTools = tools.orEmpty()
    val issues = current?.let { CustomLinuxTools.validate(it.toTool(), currentTools) }.orEmpty()

    ScaffoldPage(
        title = when {
            current == null -> stringResource(R.string.maple_custom_tools_title)
            current.isNew -> stringResource(R.string.maple_custom_tools_new_title)
            else -> stringResource(R.string.maple_custom_tools_edit_title)
        },
        onBack = { if (draft != null) closeEditor() else onBack() },
        actions = {
            if (draft == null && storageAvailable == true) {
                TopBarActionButton(
                    icon = MiuixIcons.Glass.Add,
                    contentDescription = stringResource(R.string.maple_custom_tools_add),
                    enabled = currentTools.size < CustomLinuxTools.MAX_TOOLS,
                    onClick = { openEditor(ToolDraft(id = UUID.randomUUID().toString(), isNew = true)) },
                )
            }
        },
        overlay = {
            GlassDialog(
                show = confirmDelete && current != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_custom_tools_delete_title),
                summary = current?.name?.let { stringResource(R.string.maple_custom_tools_delete_message, it) },
                onDismissRequest = { confirmDelete = false },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.action_delete),
                    destructive = true,
                    onCancel = { confirmDelete = false },
                    onConfirm = {
                        draft?.let { target ->
                            confirmDelete = false
                            persist(currentTools.filterNot { it.id == target.id })
                        }
                    },
                )
            }
        },
    ) {
        when {
            storageAvailable == null || (storageAvailable == true && tools == null) -> item(key = "loading") {
                MapleLoadingState(text = stringResource(R.string.maple_state_loading), modifier = mapleAnimateItem())
            }
            storageAvailable == false -> item(key = "storage-error") {
                MapleErrorState(
                    message = stringResource(R.string.maple_custom_tools_storage_unavailable),
                    actionText = stringResource(R.string.maple_action_retry),
                    onAction = { loadAttempt += 1 },
                    modifier = mapleAnimateItem(),
                )
            }
            current != null -> customToolEditor(
                draft = current,
                issues = if (showIssues) issues else emptyList(),
                saveError = saveError,
                saving = saving,
                onChange = { draft = it },
                onSave = {
                    showIssues = true
                    saveError = null
                    if (issues.isEmpty()) {
                        val tool = current.toTool()
                        persist(if (current.isNew) currentTools + tool else currentTools.map { if (it.id == tool.id) tool else it })
                    } else {
                        haptics.reject()
                    }
                },
                onDelete = { confirmDelete = true },
            )
            currentTools.isEmpty() -> item(key = "empty") {
                ListEmptyState(
                    title = stringResource(R.string.maple_custom_tools_empty_title),
                    summary = stringResource(R.string.maple_custom_tools_empty_summary),
                    icon = Icons.Rounded.Terminal,
                    modifier = mapleAnimateItem(),
                    action = {
                        MaplePrimaryButton(
                            text = stringResource(R.string.maple_custom_tools_add),
                            onClick = { openEditor(ToolDraft(id = UUID.randomUUID().toString(), isNew = true)) },
                        )
                    },
                )
            }
            else -> {
                settingsGroup(key = "tools") {
                    currentTools.forEach { tool ->
                        val invalid = CustomLinuxTools.validate(tool, currentTools).isNotEmpty()
                        MapleArrowPreference(
                            title = tool.name,
                            summary = listOfNotNull(
                                tool.description.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() },
                                tool.modelName,
                                when {
                                    invalid -> stringResource(R.string.maple_custom_tools_state_invalid)
                                    !tool.enabled -> stringResource(R.string.maple_custom_tools_state_disabled)
                                    else -> null
                                },
                            ).joinToString("\n"),
                            onClick = { openEditor(ToolDraft.of(tool)) },
                        )
                    }
                }
                item(key = "footer") {
                    FooterText(stringResource(R.string.maple_custom_tools_footer), modifier = mapleAnimateItem())
                }
            }
        }
    }
}

private fun LazyListScope.customToolEditor(
    draft: ToolDraft,
    issues: List<CustomLinuxTools.ValidationIssue>,
    saveError: String?,
    saving: Boolean,
    onChange: (ToolDraft) -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    item(key = "editor-basics-title") { SmallTitle(stringResource(R.string.maple_custom_tools_section_tool), modifier = mapleAnimateItem()) }
    item(key = "editor-name") {
        Column(modifier = mapleAnimateItem()) {
            FormField(
                label = stringResource(R.string.maple_custom_tools_field_name),
                value = draft.name,
                onChange = { onChange(draft.copy(name = it)) },
                singleLine = true,
            )
            FooterText(
                stringResource(R.string.maple_custom_tools_model_name, CustomLinuxTools.MODEL_NAME_PREFIX + draft.name.trim()),
            )
        }
    }
    item(key = "editor-description") {
        FormField(
            label = stringResource(R.string.maple_custom_tools_field_description),
            value = draft.description,
            onChange = { onChange(draft.copy(description = it)) },
            minLines = 2,
            modifier = mapleAnimateItem(),
        )
    }
    item(key = "editor-command") {
        Column(modifier = mapleAnimateItem()) {
            FormField(
                label = stringResource(R.string.maple_custom_tools_field_command),
                value = draft.template,
                onChange = { onChange(draft.copy(template = it)) },
                minLines = 3,
                monospace = true,
            )
            val placeholders = CustomLinuxTools.placeholders(draft.template)
            FooterText(
                if (placeholders.isEmpty()) {
                    stringResource(R.string.maple_custom_tools_command_hint)
                } else {
                    stringResource(
                        R.string.maple_custom_tools_command_placeholders,
                        placeholders.joinToString(", ") { "{{$it}}" },
                    )
                },
            )
        }
    }
    item(key = "editor-timeout") {
        FormField(
            label = stringResource(R.string.maple_custom_tools_field_timeout, CustomLinuxTools.MAX_TIMEOUT_SECONDS),
            value = draft.timeout,
            onChange = { onChange(draft.copy(timeout = it.filter(Char::isDigit).take(3))) },
            singleLine = true,
            keyboardType = KeyboardType.Number,
            modifier = mapleAnimateItem(),
        )
    }
    settingsGroup(key = "editor-enabled") {
        SwitchPreference(
            title = stringResource(R.string.maple_custom_tools_field_enabled),
            summary = stringResource(R.string.maple_custom_tools_field_enabled_summary),
            checked = draft.enabled,
            onCheckedChange = { onChange(draft.copy(enabled = it)) },
        )
    }
    item(key = "editor-parameters-title") {
        SmallTitle(stringResource(R.string.maple_custom_tools_section_parameters), modifier = mapleAnimateItem())
    }
    if (draft.parameters.isEmpty()) {
        item(key = "editor-parameters-empty") {
            FooterText(stringResource(R.string.maple_custom_tools_parameters_empty), modifier = mapleAnimateItem())
        }
    }
    draft.parameters.forEach { parameter ->
        item(key = "parameter-${parameter.key}") {
            SettingsGroupCard(modifier = mapleAnimateItem()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = MapleDimens.CardContentPadding),
                ) {
                    fun update(next: ParameterDraft) {
                        onChange(draft.copy(parameters = draft.parameters.map { if (it.key == next.key) next else it }))
                    }
                    FormField(
                        label = stringResource(R.string.maple_custom_tools_parameter_name),
                        value = parameter.name,
                        onChange = { update(parameter.copy(name = it)) },
                        singleLine = true,
                        monospace = true,
                        horizontalPadding = MapleDimens.CardContentPadding,
                    )
                    FormField(
                        label = stringResource(R.string.maple_custom_tools_parameter_description),
                        value = parameter.description,
                        onChange = { update(parameter.copy(description = it)) },
                        minLines = 1,
                        horizontalPadding = MapleDimens.CardContentPadding,
                    )
                    SwitchPreference(
                        title = stringResource(R.string.maple_custom_tools_parameter_required),
                        summary = stringResource(
                            if (parameter.required) {
                                R.string.maple_custom_tools_parameter_required_on
                            } else {
                                R.string.maple_custom_tools_parameter_required_off
                            },
                        ),
                        checked = parameter.required,
                        onCheckedChange = { update(parameter.copy(required = it)) },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = MapleDimens.CardContentPadding,
                                end = MapleDimens.CardContentPadding,
                                bottom = MapleDimens.CardContentPadding,
                            ),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MapleInlineButton(
                            text = stringResource(R.string.action_remove),
                            onClick = { onChange(draft.copy(parameters = draft.parameters.filterNot { it.key == parameter.key })) },
                        )
                    }
                }
            }
        }
    }
    item(key = "editor-add-parameter") {
        MapleSecondaryButton(
            text = stringResource(R.string.maple_custom_tools_add_parameter),
            onClick = {
                val unused = CustomLinuxTools.placeholders(draft.template)
                    .firstOrNull { name -> draft.parameters.none { it.name.trim() == name } }
                onChange(draft.copy(parameters = draft.parameters + ParameterDraft(name = unused.orEmpty())))
            },
            enabled = draft.parameters.size < CustomLinuxTools.MAX_PARAMETERS,
            modifier = mapleAnimateItem()
                .padding(horizontal = MapleDimens.PageHorizontal)
                .padding(top = MapleDimens.GroupSpacing),
        )
    }
    item(key = "editor-issues") {
        val messages = issues.map { issueMessage(it) } + listOfNotNull(saveError)
        Column(
            modifier = mapleAnimateItem()
                .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
                .mapleAnimateContentSize(),
        ) {
            MapleInlineError(message = messages.joinToString("\n").ifBlank { null })
        }
    }
    item(key = "editor-actions") {
        Column(
            modifier = mapleAnimateItem()
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.GroupSpacing),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            MaplePrimaryButton(
                text = stringResource(R.string.action_save),
                onClick = onSave,
                loading = saving,
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!draft.isNew) {
                MapleSecondaryButton(
                    text = stringResource(R.string.action_delete),
                    onClick = onDelete,
                    enabled = !saving,
                )
            }
        }
    }
}

@Composable
private fun issueMessage(issue: CustomLinuxTools.ValidationIssue): String {
    val subject = issue.subject.orEmpty()
    return when (issue.problem) {
        CustomLinuxTools.Problem.NAME_INVALID -> stringResource(R.string.maple_custom_tools_issue_name_invalid, CustomLinuxTools.MAX_NAME_LENGTH)
        CustomLinuxTools.Problem.NAME_DUPLICATE -> stringResource(R.string.maple_custom_tools_issue_name_duplicate)
        CustomLinuxTools.Problem.DESCRIPTION_MISSING -> stringResource(R.string.maple_custom_tools_issue_description_missing)
        CustomLinuxTools.Problem.DESCRIPTION_TOO_LONG ->
            stringResource(R.string.maple_custom_tools_issue_description_too_long, CustomLinuxTools.MAX_DESCRIPTION_LENGTH)
        CustomLinuxTools.Problem.TEMPLATE_MISSING -> stringResource(R.string.maple_custom_tools_issue_command_missing)
        CustomLinuxTools.Problem.TEMPLATE_TOO_LONG ->
            stringResource(R.string.maple_custom_tools_issue_command_too_long, CustomLinuxTools.MAX_TEMPLATE_LENGTH)
        CustomLinuxTools.Problem.TOO_MANY_PARAMETERS ->
            stringResource(R.string.maple_custom_tools_issue_too_many_parameters, CustomLinuxTools.MAX_PARAMETERS)
        CustomLinuxTools.Problem.PARAMETER_NAME_INVALID ->
            stringResource(R.string.maple_custom_tools_issue_parameter_invalid, subject.ifBlank { "—" })
        CustomLinuxTools.Problem.PARAMETER_DUPLICATE -> stringResource(R.string.maple_custom_tools_issue_parameter_duplicate, subject)
        CustomLinuxTools.Problem.PARAMETER_UNUSED -> stringResource(R.string.maple_custom_tools_issue_parameter_unused, subject)
        CustomLinuxTools.Problem.PLACEHOLDER_UNDECLARED ->
            stringResource(R.string.maple_custom_tools_issue_placeholder_undeclared, "{{$subject}}")
        CustomLinuxTools.Problem.TIMEOUT_OUT_OF_RANGE ->
            stringResource(R.string.maple_custom_tools_issue_timeout, CustomLinuxTools.MAX_TIMEOUT_SECONDS)
        CustomLinuxTools.Problem.TOO_MANY_TOOLS -> stringResource(R.string.maple_custom_tools_issue_too_many_tools, CustomLinuxTools.MAX_TOOLS)
    }
}

@Composable
private fun FormField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 2,
    monospace: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    horizontalPadding: Dp = MapleDimens.PageHorizontal,
) {
    val fieldState = rememberDraftTextFieldState(value, onChange)
    TextField(
        state = fieldState,
        lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = minLines),
        label = label,
        useLabelAsPlaceholder = !singleLine,
        textStyle = if (monospace) MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace) else MiuixTheme.textStyles.main,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(bottom = MapleDimens.GroupSpacing),
    )
}

@Composable
private fun FooterText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
            .padding(bottom = MapleDimens.GroupSpacing),
    )
}
