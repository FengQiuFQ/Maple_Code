package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.Quickreply
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.JoinLeft
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SportsBar
import androidx.compose.material.icons.rounded.SupportAgent
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.app.AgentAppViewModel
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.LanguagePreference
import io.github.mangi.eta.ui.components.MapleGroupSwitcher
import io.github.mangi.eta.ui.components.ModelPickerSheetContent
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.account.mapleAccountSummary
import io.github.mangi.eta.ui.screens.permissions.attentionCountOrNull
import io.github.mangi.eta.ui.screens.terminal.linuxEnvironmentSummary
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** 设置主页“启用网页浏览工具”对应工具列表里的浏览器工具，两处读写同一份禁用集合。 */
private const val BROWSER_TOOL_ID = "browser_use"

/**
 * 设置主页：账户与模型、上下文与扩展、工具与运行环境、应用设置四组。
 *
 * 开关默认值由 [Prefs.Keys.BOOLEAN_DEFAULTS] 统一定义。Runtime 自己消费的开关写入 App 本地配置；
 * 仅 Hook 消费的开关在“系统入口”“权限”页通过 RemotePreferences 提交到框架。
 */
@Composable
internal fun SettingsScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    SettingsPageContent(context = context, onNavigate = onNavigate, onBack = onBack)
}

@Composable
private fun SettingsPageContent(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val preferenceWrites = remember { Mutex() }
    val haptics = rememberMapleHaptics()
    val enhancementHistory = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    // 本页不展示框架开关，但仍保持绑定：框架在设置页打开期间连上时，顺带对齐本地 Agent 配置与运行时配置。
    rememberFrameworkPreferences(enhancementHistory)

    // Provider / Model 选中状态展示
    val initialProviders = remember { ProviderRepository.cachedProviders() }
    val initialProviderId = remember { RuntimeConfigRepository.cachedSelectedProviderId() }
    val initialModelId = remember { RuntimeConfigRepository.cachedSelectedModelId() }
    val providersFlow = remember { ProviderRepository.providersFlow() }
    val selectedProviderIdFlow = remember { RuntimeConfigRepository.selectedProviderIdFlow() }
    val selectedModelIdFlow = remember { RuntimeConfigRepository.selectedModelIdFlow() }
    val providers by providersFlow.collectAsStateWithLifecycle(initialValue = initialProviders)
    val selectedProviderId by selectedProviderIdFlow
        .collectAsStateWithLifecycle(initialValue = initialProviderId)
    val selectedModelId by selectedModelIdFlow
        .collectAsStateWithLifecycle(initialValue = initialModelId)
    val selectedProvider = remember(providers, selectedProviderId) {
        providers.find { it.id == selectedProviderId }
    }
    val selectedModel = remember(selectedProvider, selectedModelId) {
        selectedProvider?.models?.find { it.id == selectedModelId }
    }
    val providerSummary = selectedProvider?.let { provider ->
        val providerDisplayName = BuiltinProviders.defaultNameRes(provider.id, provider.name)?.let { stringResource(it) } ?: provider.name
        "$providerDisplayName / ${selectedModel?.displayName ?: stringResource(R.string.settings_model_not_selected)}"
    } ?: stringResource(R.string.settings_not_configured)

    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val pickerState = remember(providers, selectedProviderId, selectedModelId) {
        AgentModelPickerProjector.project(providers, selectedProviderId, selectedModelId)
    }
    val effectivePrimary = remember(providers, pickerState.selectedModel?.id) {
        providers.enabledModel(pickerState.selectedModel?.id)
    }
    val effectiveCapabilities = remember(effectivePrimary) {
        effectivePrimary?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
    }
    val effortOptions = remember(effectiveCapabilities) {
        effectiveCapabilities?.selectableEfforts
            ?.filter { it != ReasoningEffort.OFF }
            .orEmpty()
    }
    val providerDefaultLabel = stringResource(R.string.conversation_title_settings_reasoning_provider_default)
    val effortLabels = remember(effortOptions, providerDefaultLabel) {
        effortOptions.map { effort ->
            when (effort) {
                ReasoningEffort.DEFAULT -> providerDefaultLabel
                else -> effort.displayName
            }
        }
    }
    val defaultThinkingKey = Prefs.Keys.AGENT_THINKING_ENABLED
    val defaultThinkingFallback = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(defaultThinkingKey)
    var defaultThinkingEnabled by remember(agentPrefs) {
        mutableStateOf(
            agentPrefs?.getBoolean(defaultThinkingKey, defaultThinkingFallback)
                ?: enhancementHistory.checked(defaultThinkingKey, defaultThinkingFallback),
        )
    }
    var savedDefaultEffort by remember(agentPrefs) {
        mutableStateOf(Prefs.defaultReasoningEffort(agentPrefs))
    }
    var savedSystemPrompt by remember(agentPrefs) {
        mutableStateOf(Prefs.globalSystemPrompt(agentPrefs))
    }
    var disabledTools by remember(agentPrefs) {
        mutableStateOf(Prefs.disabledTools(agentPrefs))
    }
    // 浏览器总开关是旧版分组键，工具列表写入时会把它复位为开启；这里只用来反映真实生效状态。
    var browserGroupEnabled by remember(agentPrefs) {
        mutableStateOf(Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS))
    }
    DisposableEffect(agentPrefs) {
        val targetPrefs = agentPrefs ?: return@DisposableEffect onDispose {}
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { changedPrefs, key ->
            when (key) {
                defaultThinkingKey -> {
                    defaultThinkingEnabled = changedPrefs.getBoolean(defaultThinkingKey, defaultThinkingFallback)
                }
                Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT -> {
                    savedDefaultEffort = Prefs.defaultReasoningEffort(changedPrefs)
                }
                Prefs.Keys.AGENT_GLOBAL_SYSTEM_PROMPT -> {
                    savedSystemPrompt = Prefs.globalSystemPrompt(changedPrefs)
                }
                Prefs.Keys.AGENT_DISABLED_TOOLS_JSON -> {
                    disabledTools = Prefs.disabledTools(changedPrefs)
                }
                Prefs.Keys.AGENT_BROWSER_TOOLS -> {
                    browserGroupEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS)
                }
            }
        }
        targetPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { targetPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val effectiveSelectedEffort = remember(effectiveCapabilities, savedDefaultEffort) {
        effectiveCapabilities?.normalize(savedDefaultEffort) ?: ReasoningEffort.DEFAULT
    }
    val selectedEffortIndex = remember(effortOptions, effectiveSelectedEffort) {
        effortOptions.indexOf(effectiveSelectedEffort).takeIf { it >= 0 } ?: 0
    }
    val onDefaultEffortSelect: (Int) -> Unit = { index ->
        val chosen = effortOptions.getOrNull(index)
        val targetPrefs = agentPrefs
        if (chosen != null && targetPrefs != null) {
            coroutineScope.launch {
                preferenceWrites.withLock {
                    val committed = withContext(Dispatchers.IO) {
                        putStringSync(targetPrefs, Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, chosen.wireValue)
                    }
                    if (committed) {
                        savedDefaultEffort = chosen
                    } else {
                        showSettingsWriteFailed(context)
                    }
                }
            }
        }
    }
    // 思考强度只在默认启用思考、且当前模型有可选档位时出现；开关或换模型时随动画收起展开。
    val showEffortSlider = defaultThinkingEnabled && effortOptions.size > 1

    // 默认模型：复用聊天页的模型选择面板，写入路径与聊天内切换默认模型一致。
    var showModelSheet by remember { mutableStateOf(false) }
    var modelSheetSession by remember { mutableIntStateOf(0) }
    val hasSelectableModels = pickerState.providerGroups.isNotEmpty() || pickerState.selectedKeyMissing != null
    val defaultModelSummary = pickerState.selectedModel?.displayName?.let { name ->
        pickerState.selectedKeyMissing?.let { stringResource(R.string.maple_model_key_missing_summary, name, it.providerName) }
            ?: name
    } ?: stringResource(R.string.settings_model_not_selected)
    val onDefaultModelSelect: (String?) -> Unit = { modelId ->
        showModelSheet = false
        if (modelId != null && modelId != pickerState.selectedModel?.id) {
            coroutineScope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        RuntimeConfigRepository.setSelectedModelId(modelId)
                        RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                    }
                }
                val failure = result.exceptionOrNull()
                when {
                    failure is CancellationException -> throw failure
                    failure != null -> {
                        haptics.reject()
                        Toast.makeText(
                            context.applicationContext,
                            context.getString(
                                R.string.maple_settings_default_model_failed,
                                failure.message ?: failure.javaClass.simpleName,
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    else -> haptics.confirm()
                }
            }
        }
    }

    // 系统提示词：全局提示词与服务商提示词在运行时配置里合并，这里只负责读写本地配置。
    var showPromptDialog by remember { mutableStateOf(false) }
    var promptDialogSession by remember { mutableIntStateOf(0) }
    var promptError by remember { mutableStateOf<String?>(null) }
    val promptInput = remember(promptDialogSession) { TextFieldState(savedSystemPrompt) }
    val promptSummary = savedSystemPrompt.takeIf { it.isNotBlank() }
        ?.lineSequence()
        ?.first()
        ?.trim()
        ?: stringResource(R.string.maple_settings_system_prompt_unset)
    val onSavePrompt: () -> Unit = {
        val prompt = promptInput.text.toString()
        coroutineScope.launch {
            val committed = preferenceWrites.withLock {
                val saved = withContext(Dispatchers.IO) { Prefs.setGlobalSystemPrompt(prompt) }
                if (saved) {
                    savedSystemPrompt = Prefs.globalSystemPrompt(agentPrefs)
                    promptError = null
                    showPromptDialog = false
                } else {
                    promptError = context.getString(R.string.settings_write_failed)
                }
                saved
            }
            if (committed) {
                // 框架侧读取的运行时配置里带着合并后的提示词，保存后重新下发一次。
                withContext(Dispatchers.IO) {
                    runCatching { RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance) }
                }
            }
        }
    }

    // 网页浏览工具：与工具列表的浏览器工具同一条写入路径（禁用集合 + 回写框架）。
    val browserToolEnabled = browserGroupEnabled && Prefs.isToolEnabledInSet(BROWSER_TOOL_ID, disabledTools)
    val onBrowserToolToggle: (Boolean) -> Unit = { enabled ->
        coroutineScope.launch {
            preferenceWrites.withLock {
                val committed = withContext(Dispatchers.IO) {
                    Prefs.setToolEnabled(BROWSER_TOOL_ID, enabled, EtaApp.serviceInstance)
                }
                if (committed) {
                    disabledTools = Prefs.disabledTools(agentPrefs)
                    browserGroupEnabled = Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS)
                } else {
                    showSettingsWriteFailed(context)
                }
            }
        }
    }

    // 权限待处理数取自应用级权限检查 Store（与主界面提醒点同一份结果）；结果未返回时不显示摘要。
    val permissionAttention = context.findViewModelStoreOwner()?.let { owner ->
        viewModel<AgentAppViewModel>(viewModelStoreOwner = owner)
            .permissionHealth
            .permissionHealthState
            .attentionCountOrNull()
    }
    val permissionSummary = permissionAttention?.let { count ->
        if (count > 0) {
            pluralStringResource(R.plurals.maple_settings_permissions_attention, count, count)
        } else {
            stringResource(R.string.status_ready)
        }
    }
    ScaffoldPage(
        title = stringResource(R.string.maple_settings_title),
        onBack = onBack,
        overlay = {
            GlassBottomSheet(
                show = showModelSheet,
                backdrop = currentGlassOverlayBackdrop(),
                progressiveBlur = false,
                title = stringResource(R.string.maple_settings_default_model),
                onDismissRequest = { showModelSheet = false },
                insideMargin = DpSize(0.dp, 0.dp),
            ) { _ ->
                key(modelSheetSession) {
                    ModelPickerSheetContent(
                        pickerState = pickerState,
                        selectedModelId = pickerState.selectedModel?.id,
                        followOption = null,
                        onSelectModel = onDefaultModelSelect,
                        // 与对话页的模型面板一致：列表里有 Maple_AI 时可在这里切换分组。
                        header = { MapleGroupSwitcher(providerGroups = pickerState.providerGroups) },
                        onFixKey = { providerId ->
                            showModelSheet = false
                            onNavigate(AppRoute.ModelProviderDetail(providerId))
                        },
                    )
                }
            }
            GlassDialog(
                show = showPromptDialog,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_settings_system_prompt),
                onDismissRequest = { showPromptDialog = false },
            ) {
                Column {
                    GlassTextField(
                        state = promptInput,
                        label = stringResource(R.string.maple_settings_system_prompt_hint),
                        useLabelAsPlaceholder = true,
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = 6,
                            maxHeightInLines = 12,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MapleInlineError(message = promptError)
                    DialogActions(
                        confirmText = stringResource(R.string.action_save),
                        onCancel = { showPromptDialog = false },
                        onConfirm = onSavePrompt,
                        modifier = Modifier.padding(top = MapleDimens.CardContentPadding),
                    )
                }
            }
        },
    ) {
        settingsGroup(
            key = "group_account_models",
            titleRes = R.string.maple_settings_group_account_models,
        ) {
            AccountSettingsPreference(onNavigate = onNavigate)
            MapleArrowPreference(
                title = stringResource(R.string.ui_model_provider_e8c7f5),
                summary = providerSummary,
                icon = Icons.Rounded.Cloud,
                onClick = { onNavigate(AppRoute.ModelProviders) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_default_model),
                summary = defaultModelSummary,
                icon = Icons.Rounded.Hub,
                onClick = {
                    // 还没有可用模型时，先去添加模型提供商。
                    if (hasSelectableModels) {
                        modelSheetSession += 1
                        showModelSheet = true
                    } else {
                        onNavigate(AppRoute.ModelProviders)
                    }
                },
            )
            SwitchPref(
                context = context,
                prefs = agentPrefs,
                title = stringResource(R.string.ui_deep_thinking_enabled_by_default_c032d6),
                key = Prefs.Keys.AGENT_THINKING_ENABLED,
                icon = Icons.Rounded.Psychology,
                history = enhancementHistory,
            )
            MapleExpand(visible = showEffortSlider) {
                SteppedSliderPreference(
                    title = stringResource(R.string.settings_default_reasoning_effort),
                    labels = effortLabels,
                    selectedIndex = selectedEffortIndex,
                    onSelectedIndexChange = onDefaultEffortSelect,
                    icon = Icons.Rounded.Tune,
                    enabled = agentPrefs != null,
                )
            }
        }

        settingsGroup(
            key = "group_context_extensions",
            titleRes = R.string.maple_settings_group_context_extensions,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_system_prompt),
                summary = promptSummary,
                icon = Icons.Rounded.Description,
                enabled = agentPrefs != null,
                onClick = {
                    promptError = null
                    promptDialogSession += 1
                    showPromptDialog = true
                },
            )
            MapleArrowPreference(
                title = stringResource(R.string.ui_memory_b55ff5),
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                onClick = { onNavigate(AppRoute.Memory) },
            )
            SwitchPref(
                context = context,
                prefs = agentPrefs,
                title = stringResource(R.string.settings_auto_compaction),
                key = Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED,
                icon = Icons.Rounded.Compress,
                history = enhancementHistory,
            )
            MapleArrowPreference(
                title = stringResource(R.string.conversation_title_settings_title),
                icon = Icons.Rounded.AutoAwesome,
                onClick = { onNavigate(AppRoute.ConversationTitleSettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.route_skills),
                icon = Icons.Rounded.Extension,
                onClick = { onNavigate(AppRoute.Skills) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.route_mcp_servers),
                icon = Icons.Rounded.AccountTree,
                onClick = { onNavigate(AppRoute.McpServers) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.conversation_dock_characters),
                icon = Icons.Rounded.SportsBar,
                onClick = { onNavigate(AppRoute.Characters) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_lore_title),
                icon = Icons.Rounded.AutoStories,
                onClick = { onNavigate(AppRoute.LoreBooks) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_regex_title),
                icon = Icons.Rounded.FindReplace,
                onClick = { onNavigate(AppRoute.RegexRules) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_quick_title),
                icon = Icons.Rounded.Quickreply,
                onClick = { onNavigate(AppRoute.QuickMessages) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.ui_misc_route_subagents),
                icon = Icons.Rounded.JoinLeft,
                onClick = { onNavigate(AppRoute.Subagents) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.route_scheduled_tasks),
                icon = Icons.Rounded.Schedule,
                onClick = { onNavigate(AppRoute.ScheduledTasks) },
            )
        }

        settingsGroup(
            key = "group_tools_runtime",
            titleRes = R.string.maple_settings_group_tools_runtime,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.settings_tools_list),
                icon = Icons.Rounded.Dashboard,
                onClick = { onNavigate(AppRoute.Tools) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_title),
                summary = stringResource(R.string.maple_phone_ui_settings_summary),
                icon = Icons.Rounded.PhoneAndroid,
                onClick = { onNavigate(AppRoute.PhoneControl()) },
            )
            // MIUIX Switch 自带切换触感，这里不再额外触发。
            SwitchPreference(
                title = stringResource(R.string.maple_settings_browser_tools),
                checked = browserToolEnabled,
                onCheckedChange = onBrowserToolToggle,
                startAction = {
                    SettingsIcon(icon = Icons.Rounded.WebAsset, enabled = agentPrefs != null)
                },
                enabled = agentPrefs != null,
            )
            MapleArrowPreference(
                title = stringResource(R.string.web_tools_settings_title),
                icon = Icons.Rounded.TravelExplore,
                onClick = { onNavigate(AppRoute.WebToolsSettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.image_gen_settings_title),
                icon = Icons.Rounded.Image,
                onClick = { onNavigate(AppRoute.ImageGenSettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.data_local_server_title),
                summary = stringResource(R.string.data_local_server_summary),
                icon = Icons.Rounded.Dns,
                onClick = { onNavigate(AppRoute.LocalChatServer) },
            )
            SwitchPref(
                context = context,
                prefs = agentPrefs,
                title = stringResource(R.string.settings_virtual_display_title),
                key = Prefs.Keys.AGENT_VIRTUAL_DISPLAY_ENABLED,
                icon = Icons.Rounded.PictureInPictureAlt,
                history = enhancementHistory,
            )
            MapleArrowPreference(
                title = stringResource(R.string.route_terminal),
                icon = Icons.Rounded.Terminal,
                onClick = { onNavigate(AppRoute.Terminal) },
            )
            LinuxEnvironmentSettingsPreference(onNavigate = onNavigate)
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_blocked_title),
                summary = stringResource(R.string.maple_system_blocked_entry_summary),
                icon = Icons.Rounded.Block,
                onClick = { onNavigate(AppRoute.BlockedPaths) },
            )
        }

        settingsGroup(
            key = "group_app",
            titleRes = R.string.maple_settings_group_app,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.appearance_title),
                icon = Icons.Rounded.Palette,
                onClick = { onNavigate(AppRoute.AppearanceSettings) },
            )
            LanguagePreference(
                startAction = { SettingsIcon(Icons.Rounded.Language) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.speech_settings_title),
                icon = Icons.Rounded.Mic,
                onClick = { onNavigate(AppRoute.SpeechSettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_system_entry),
                icon = Icons.Rounded.SupportAgent,
                onClick = { onNavigate(AppRoute.SystemEntrySettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.ui_permission_health_3048bb),
                summary = permissionSummary,
                icon = Icons.Rounded.Security,
                onClick = { onNavigate(AppRoute.Permissions) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_background_run),
                icon = Icons.Rounded.Bolt,
                onClick = { onNavigate(AppRoute.BackgroundRunSettings) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_data_management),
                icon = Icons.Rounded.FolderZip,
                onClick = { onNavigate(AppRoute.DataBackup) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.data_sync_title),
                summary = stringResource(R.string.data_sync_summary),
                icon = Icons.Rounded.CloudSync,
                onClick = { onNavigate(AppRoute.CloudSync) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.data_share_route_title),
                summary = stringResource(R.string.data_share_route_summary),
                icon = Icons.Rounded.Share,
                onClick = { onNavigate(AppRoute.ConversationShare) },
            )
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_about),
                summary = BuildConfig.VERSION_NAME,
                icon = Icons.Rounded.Info,
                onClick = { onNavigate(AppRoute.About) },
            )
        }
    }
}

@Composable
private fun AccountSettingsPreference(onNavigate: (AppRoute) -> Unit) {
    val state by MapleAccountRepository.state.collectAsStateWithLifecycle()
    MapleArrowPreference(
        title = stringResource(R.string.maple_route_account),
        summary = mapleAccountSummary(state),
        icon = Icons.Rounded.AccountCircle,
        onClick = { onNavigate(AppRoute.MapleAccount) },
    )
}

@Composable
private fun LinuxEnvironmentSettingsPreference(onNavigate: (AppRoute) -> Unit) {
    MapleArrowPreference(
        title = stringResource(R.string.maple_settings_linux_environment),
        summary = linuxEnvironmentSummary(),
        icon = Icons.Rounded.Inventory2,
        onClick = { onNavigate(AppRoute.LinuxEnvironment) },
    )
}

/** 设置页拿到的是 Activity（可能被包装），向上找到持有应用级 ViewModel 的那一层。 */
private tailrec fun Context.findViewModelStoreOwner(): ViewModelStoreOwner? = when (this) {
    is ViewModelStoreOwner -> this
    is ContextWrapper -> baseContext.findViewModelStoreOwner()
    else -> null
}
