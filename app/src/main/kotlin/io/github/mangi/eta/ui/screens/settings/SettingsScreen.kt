package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.JoinLeft
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Layers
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.app.AgentAppViewModel
import io.github.mangi.eta.ui.components.LanguagePreference
import io.github.mangi.eta.ui.components.MapleGroupSwitcher
import io.github.mangi.eta.ui.components.ModelPickerSheetContent
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroupItems
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.navigation.SettingsCategory
import io.github.mangi.eta.ui.screens.account.mapleAccountSummary
import io.github.mangi.eta.ui.screens.permissions.attentionCountOrNull
import io.github.mangi.eta.ui.screens.plugins.PluginSettingsContributions
import io.github.mangi.eta.ui.components.plugin.PluginActionHost
import io.github.mangi.eta.ui.screens.plugins.rememberPluginSettingsTargets
import io.github.mangi.eta.ui.screens.terminal.linuxEnvironmentSummary
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** 设置里的“启用网页浏览工具”对应工具列表里的浏览器工具，两处读写同一份禁用集合。 */
private const val BROWSER_TOOL_ID = "browser_use"

private val AgentCategoryRowKeys = SettingsAgentCategories.map { it.name }
private val AppCategoryRowKeys = SettingsAppRows + SettingsAppCategories.map { it.name } + SETTINGS_ABOUT_ROW

/**
 * 设置页共用的本地配置读写。设置主页与每个分类页各持一份：页面级写入作用域与锁保证行移出视口时
 * 已发起的保存仍按顺序完成；显示值经 [SettingsPreferenceState] 监听配置变化，各页之间自动对齐。
 */
@Stable
private class SettingsPageHost(
    val context: Context,
    val scope: CoroutineScope,
    val writes: Mutex,
    val history: EnhancementSettingsHistory,
    val agentPrefs: SharedPreferences?,
    val preferences: SettingsPreferenceState,
) {
    val snapshot: SettingsPreferenceSnapshot get() = preferences.snapshot

    /** 本地配置已读到且可写入时，依赖它的行才可操作。 */
    val editable: Boolean get() = agentPrefs != null && preferences.snapshot.isLoaded

    /** 网页浏览工具：与工具列表的浏览器工具同一条写入路径（禁用集合 + 回写框架）。 */
    fun setBrowserToolEnabled(enabled: Boolean) {
        scope.launch {
            writes.withLock {
                val refreshed = withContext(Dispatchers.IO) {
                    if (Prefs.setToolEnabled(BROWSER_TOOL_ID, enabled, EtaApp.serviceInstance)) {
                        readSettingsPreferenceSnapshot(agentPrefs, history)
                    } else {
                        null
                    }
                }
                if (refreshed != null) {
                    preferences.update(refreshed)
                } else {
                    showSettingsWriteFailed(context)
                }
            }
        }
    }
}

@Composable
private fun rememberSettingsPageHost(context: Context): SettingsPageHost {
    val scope = rememberCoroutineScope()
    val writes = remember { Mutex() }
    val history = remember(context.applicationContext) { EnhancementSettingsHistory(context) }
    // 设置页不展示框架开关，但仍保持绑定：框架在设置页打开期间连上时，顺带对齐本地 Agent 配置与运行时配置。
    rememberFrameworkPreferences(history)
    val agentPrefs = remember { Prefs.localAgentPreferences() }
    val preferences = rememberSettingsPreferences(agentPrefs, history, writes)
    return remember(context, scope, writes, history, agentPrefs, preferences) {
        SettingsPageHost(context, scope, writes, history, agentPrefs, preferences)
    }
}

/**
 * 设置主页：账户与模型留在主页直接操作；其余设置按“Agent 能力”“应用设置”两组收成分类入口，
 * 每个分类进入 [SettingsCategoryScreen] 后再按小组展开，原有设置项都在分类页里。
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
    PluginActionHost { SettingsHomeContent(context, onNavigate, onBack) }
}

@Composable
private fun SettingsHomeContent(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val host = rememberSettingsPageHost(context)
    val pluginSettings = rememberPluginSettingsTargets(setOf("ai", "appearance", "general"))
    val coroutineScope = host.scope
    val haptics = rememberMapleHaptics()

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
    val selectedProvider = remember(PageDataKey(providers), selectedProviderId) {
        providers.find { it.id == selectedProviderId }
    }
    val selectedModel = remember(PageDataKey(selectedProvider), selectedModelId) {
        selectedProvider?.models?.find { it.id == selectedModelId }
    }
    val providerSummary = selectedProvider?.let { provider ->
        val providerDisplayName = BuiltinProviders.defaultNameRes(provider.id, provider.name)?.let { stringResource(it) } ?: provider.name
        "$providerDisplayName / ${selectedModel?.displayName ?: stringResource(R.string.settings_model_not_selected)}"
    } ?: stringResource(R.string.settings_not_configured)

    val agentPrefs = host.agentPrefs
    val preferenceState = host.preferences
    val preferenceSnapshot = host.snapshot
    val defaultThinkingEnabled = preferenceSnapshot.defaultThinkingEnabled
    val savedDefaultEffort = preferenceSnapshot.defaultEffort
    val modelProjection by rememberSettingsModelProjection(
        providers, selectedProviderId, selectedModelId, includeImageModels = true,
    )
    val pickerState = modelProjection.picker
    val effectiveCapabilities = modelProjection.pickerCapabilities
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
    val onDefaultThinkingToggle: (Boolean) -> Unit = { enabled ->
        val targetPrefs = agentPrefs
        if (targetPrefs != null) {
            coroutineScope.launch {
                host.writes.withLock {
                    val committed = withContext(Dispatchers.IO) { putBooleanSync(targetPrefs, defaultThinkingKey, enabled) }
                    if (committed) {
                        preferenceState.update(preferenceState.snapshot.copy(defaultThinkingEnabled = enabled))
                        withContext(Dispatchers.IO) { Prefs.reconcileAgentPreferences(EtaApp.serviceInstance) }
                    } else {
                        showSettingsWriteFailed(context)
                    }
                }
            }
        }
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
                host.writes.withLock {
                    val committed = withContext(Dispatchers.IO) {
                        putStringSync(targetPrefs, Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, chosen.wireValue)
                    }
                    if (committed) {
                        preferenceState.update(preferenceState.snapshot.copy(defaultEffort = chosen))
                    } else {
                        showSettingsWriteFailed(context)
                    }
                }
            }
        }
    }
    // 思考强度只在默认启用思考、且当前模型有可选档位时出现；开关或换模型时随动画收起展开。
    val showEffortSlider = preferenceSnapshot.isLoaded && defaultThinkingEnabled && effortOptions.size > 1

    // 默认模型：复用聊天页的模型选择面板，写入路径与聊天内切换默认模型一致。
    var showModelSheet by remember { mutableStateOf(false) }
    var modelSheetSession by remember { mutableIntStateOf(0) }
    val hasSelectableModels = pickerState.providerGroups.isNotEmpty() || pickerState.selectedKeyMissing != null
    val defaultModelSummary = pickerState.selectedModel?.displayName?.let { name ->
        pickerState.selectedKeyMissing?.let {
            val providerName = BuiltinProviders.defaultNameRes(it.providerId, it.providerName)
                ?.let { nameRes -> stringResource(nameRes) } ?: it.providerName
            stringResource(R.string.maple_model_key_missing_summary, name, providerName)
        }
            ?: name
    } ?: selectedModel?.displayName?.takeIf { !pickerState.isLoaded } ?: stringResource(R.string.settings_model_not_selected)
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

    // 权限有待处理项时，“手机与系统”入口行尾直接给出待处理数，提醒不会被收进分类页。
    val permissionAttention = permissionAttentionCount(context)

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
                        header = { groups -> MapleGroupSwitcher(providerGroups = groups) },
                        // 与对话页一致：可在面板里切换服务商，默认停在当前模型所在的服务商。
                        providerTabs = true,
                        onFixKey = { providerId ->
                            showModelSheet = false
                            onNavigate(AppRoute.ModelProviderDetail(providerId))
                        },
                    )
                }
            }
        },
    ) {
        settingsGroupItems(
            key = "group_account_models",
            titleRes = R.string.maple_settings_group_account_models,
            rowKeys = SettingsHomeRows,
        ) { rowKey ->
            when (rowKey) {
                "account" -> {
                    AccountSettingsPreference(onNavigate = onNavigate)
                }
                "providers" -> {
                    MapleArrowPreference(
                        title = stringResource(R.string.ui_model_provider_e8c7f5),
                        summary = providerSummary,
                        icon = Icons.Rounded.Cloud,
                        onClick = { onNavigate(AppRoute.ModelProviders) },
                    )
                }
                "default_model" -> {
                    MapleArrowPreference(
                        title = stringResource(R.string.maple_settings_default_model),
                        summary = defaultModelSummary,
                        icon = Icons.Rounded.Hub,
                        enabled = pickerState.isLoaded,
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
                }
                "thinking" -> {
                    Column {
                        SwitchPreference(
                            title = stringResource(R.string.ui_deep_thinking_enabled_by_default_c032d6),
                            checked = defaultThinkingEnabled,
                            onCheckedChange = onDefaultThinkingToggle,
                            startAction = {
                                SettingsIcon(Icons.Rounded.Psychology, enabled = host.editable)
                            },
                            enabled = host.editable,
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
                }
            }
        }

        settingsGroupItems(
            key = "group_agent",
            titleRes = R.string.maple_settings_group_agent,
            rowKeys = AgentCategoryRowKeys,
        ) { rowKey ->
            SettingsCategoryEntry(
                category = SettingsCategory.valueOf(rowKey),
                permissionAttention = permissionAttention,
                onNavigate = onNavigate,
            )
        }

        settingsGroupItems(
            key = "group_app",
            titleRes = R.string.maple_settings_group_app,
            rowKeys = AppCategoryRowKeys,
        ) { rowKey ->
            if (rowKey == SETTINGS_ABOUT_ROW) {
                MapleArrowPreference(
                    title = stringResource(R.string.maple_route_about),
                    summary = BuildConfig.VERSION_NAME,
                    icon = Icons.Rounded.Info,
                    onClick = { onNavigate(AppRoute.About) },
                )
            } else if (rowKey in SettingsAppRows) {
                // 外观与语言直接放在主页，行的写入与跳转与分类页里的同一行一致。
                SettingsCategoryRow(
                    rowKey = rowKey,
                    host = host,
                    permissionSummary = null,
                    onNavigate = onNavigate,
                )
            } else {
                SettingsCategoryEntry(
                    category = SettingsCategory.valueOf(rowKey),
                    permissionAttention = permissionAttention,
                    onNavigate = onNavigate,
                )
            }
        }
        if (pluginSettings.isNotEmpty()) {
            settingsGroup(key = "plugin_settings", titleRes = R.string.maple_plugin_settings_contributions) {
                PluginSettingsContributions(pluginSettings)
            }
        }
    }
}

/** 设置主页上的一个分类入口：标题、所含内容摘要，点进分类页。 */
@Composable
private fun SettingsCategoryEntry(
    category: SettingsCategory,
    permissionAttention: Int?,
    onNavigate: (AppRoute) -> Unit,
) {
    val attention = permissionAttention?.takeIf { category == SettingsCategory.PhoneSystem && it > 0 }
    MapleArrowPreference(
        title = stringResource(category.titleRes),
        summary = stringResource(category.summaryRes),
        icon = category.icon,
        onClick = { onNavigate(AppRoute.SettingsCategoryPage(category)) },
        endActions = {
            if (attention != null) {
                StatusText(
                    text = pluralStringResource(R.plurals.maple_settings_permissions_attention, attention, attention),
                    tone = MapleTone.Warning,
                )
            }
        },
    )
}

/**
 * 设置分类页：一个分类下的全部设置项按小组排列。各行的写入路径、跳转目标与原设置主页完全一致，
 * 只是从主页挪到了这里。
 */
@Composable
internal fun SettingsCategoryScreen(
    category: SettingsCategory,
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    PluginActionHost { SettingsCategoryContent(category, context, onNavigate, onBack) }
}

@Composable
private fun SettingsCategoryContent(
    category: SettingsCategory,
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val host = rememberSettingsPageHost(context)
    val pluginSettings = rememberPluginSettingsTargets(
        when (category) {
            SettingsCategory.Extensions -> setOf("plugins")
            SettingsCategory.Tools -> setOf("host")
            SettingsCategory.PhoneSystem -> setOf("phone")
            else -> emptySet()
        },
    )
    // 权限待处理数只有“手机与系统”分类用得到。
    val permissionSummary = if (category == SettingsCategory.PhoneSystem) {
        permissionAttentionCount(context)?.let { count ->
            if (count > 0) {
                pluralStringResource(R.plurals.maple_settings_permissions_attention, count, count)
            } else {
                stringResource(R.string.status_ready)
            }
        }
    } else {
        null
    }
    ScaffoldPage(
        title = stringResource(category.titleRes),
        onBack = onBack,
    ) {
        category.groups.forEach { group ->
            settingsGroupItems(
                key = "group_${group.key}",
                titleRes = group.titleRes,
                rowKeys = group.rows,
            ) { rowKey ->
                SettingsCategoryRow(
                    rowKey = rowKey,
                    host = host,
                    permissionSummary = permissionSummary,
                    onNavigate = onNavigate,
                )
            }
        }
        if (pluginSettings.isNotEmpty()) {
            settingsGroup(key = "plugin_settings", titleRes = R.string.maple_plugin_settings_contributions) {
                PluginSettingsContributions(pluginSettings)
            }
        }
    }
}

/** 分类页里的一行；行键见 [SettingsCategory.groups]。 */
@Composable
private fun SettingsCategoryRow(
    rowKey: String,
    host: SettingsPageHost,
    permissionSummary: String?,
    onNavigate: (AppRoute) -> Unit,
) {
    val snapshot = host.snapshot
    when (rowKey) {
        // 对话与上下文
        "system_prompt" -> {
            // 系统提示词的编辑、提示词库与投稿都在提示词页；这里显示当前的系统提示词。
            val promptSummary = if (!snapshot.isLoaded) {
                stringResource(R.string.maple_state_loading)
            } else {
                snapshot.systemPromptSummary.takeIf { it.isNotBlank() }
                    ?.let { stringResource(R.string.maple_prompts_row_summary_set, it) }
                    ?: stringResource(R.string.maple_prompts_row_summary_unset)
            }
            MapleArrowPreference(
                title = stringResource(R.string.maple_prompts_title),
                summary = promptSummary,
                icon = Icons.Rounded.Description,
                onClick = { onNavigate(AppRoute.Prompts) },
            )
        }
        "memory" -> {
            MapleArrowPreference(
                title = stringResource(R.string.ui_memory_b55ff5),
                icon = Icons.AutoMirrored.Rounded.MenuBook,
                onClick = { onNavigate(AppRoute.Memory) },
            )
        }
        "conversation_groups" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_group_title),
                summary = stringResource(R.string.maple_group_settings_summary),
                icon = Icons.Rounded.Folder,
                onClick = { onNavigate(AppRoute.ConversationGroups) },
            )
        }
        "auto_compaction" -> {
            SwitchPref(
                context = host.context,
                prefs = host.agentPrefs,
                title = stringResource(R.string.settings_auto_compaction),
                key = Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED,
                icon = Icons.Rounded.Compress,
                history = host.history,
                writeScope = host.scope,
                writeMutex = host.writes,
            )
        }
        "conversation_title" -> {
            MapleArrowPreference(
                title = stringResource(R.string.conversation_title_settings_title),
                icon = Icons.Rounded.AutoAwesome,
                onClick = { onNavigate(AppRoute.ConversationTitleSettings) },
            )
        }
        "quick_messages" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_quick_title),
                icon = Icons.Rounded.Quickreply,
                onClick = { onNavigate(AppRoute.QuickMessages) },
            )
        }
        "characters" -> {
            MapleArrowPreference(
                title = stringResource(R.string.conversation_dock_characters),
                icon = Icons.Rounded.SportsBar,
                onClick = { onNavigate(AppRoute.Characters) },
            )
        }
        "lore_books" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_lore_title),
                icon = Icons.Rounded.AutoStories,
                onClick = { onNavigate(AppRoute.LoreBooks) },
            )
        }
        "regex_rules" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_regex_title),
                icon = Icons.Rounded.FindReplace,
                onClick = { onNavigate(AppRoute.RegexRules) },
            )
        }

        // 扩展与自动化
        "skills" -> {
            MapleArrowPreference(
                title = stringResource(R.string.route_skills),
                icon = Icons.Rounded.Extension,
                onClick = { onNavigate(AppRoute.Skills) },
            )
        }
        "mcp" -> {
            MapleArrowPreference(
                title = stringResource(R.string.route_mcp_servers),
                icon = Icons.Rounded.AccountTree,
                onClick = { onNavigate(AppRoute.McpServers) },
            )
        }
        "plugins" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_plugin_settings_title),
                summary = stringResource(R.string.maple_plugin_settings_entry_summary),
                icon = Icons.Rounded.Extension,
                onClick = { onNavigate(AppRoute.Plugins) },
            )
        }
        "subagents" -> {
            MapleArrowPreference(
                title = stringResource(R.string.ui_misc_route_subagents),
                icon = Icons.Rounded.JoinLeft,
                onClick = { onNavigate(AppRoute.Subagents) },
            )
        }
        "scheduled_tasks" -> {
            MapleArrowPreference(
                title = stringResource(R.string.route_scheduled_tasks),
                icon = Icons.Rounded.Schedule,
                onClick = { onNavigate(AppRoute.ScheduledTasks) },
            )
        }

        // 工具与运行环境
        "tools" -> {
            MapleArrowPreference(
                title = stringResource(R.string.settings_tools_list),
                icon = Icons.Rounded.Dashboard,
                onClick = { onNavigate(AppRoute.Tools) },
            )
        }
        "browser_tools" -> {
            // MIUIX Switch 自带切换触感，这里不再额外触发。
            SwitchPreference(
                title = stringResource(R.string.maple_settings_browser_tools),
                checked = snapshot.browserGroupEnabled &&
                    Prefs.isToolEnabledInSet(BROWSER_TOOL_ID, snapshot.disabledTools),
                onCheckedChange = host::setBrowserToolEnabled,
                startAction = {
                    SettingsIcon(icon = Icons.Rounded.WebAsset, enabled = host.editable)
                },
                enabled = host.editable,
            )
        }
        "web_tools" -> {
            MapleArrowPreference(
                title = stringResource(R.string.web_tools_settings_title),
                icon = Icons.Rounded.TravelExplore,
                onClick = { onNavigate(AppRoute.WebToolsSettings) },
            )
        }
        "image_generation" -> {
            MapleArrowPreference(
                title = stringResource(R.string.image_gen_settings_title),
                icon = Icons.Rounded.Image,
                onClick = { onNavigate(AppRoute.ImageGenSettings) },
            )
        }
        "blocked_paths" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_blocked_title),
                summary = stringResource(R.string.maple_system_blocked_entry_summary),
                icon = Icons.Rounded.Block,
                onClick = { onNavigate(AppRoute.BlockedPaths) },
            )
        }
        "terminal" -> {
            MapleArrowPreference(
                title = stringResource(R.string.route_terminal),
                icon = Icons.Rounded.Terminal,
                onClick = { onNavigate(AppRoute.Terminal()) },
            )
        }
        "linux_environment" -> {
            LinuxEnvironmentSettingsPreference(onNavigate = onNavigate)
        }
        "local_server" -> {
            MapleArrowPreference(
                title = stringResource(R.string.data_local_server_title),
                summary = stringResource(R.string.data_local_server_summary),
                icon = Icons.Rounded.Dns,
                onClick = { onNavigate(AppRoute.LocalChatServer) },
            )
        }

        // 手机与系统
        "phone" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_phone_ui_title),
                summary = stringResource(R.string.maple_phone_ui_settings_summary),
                icon = Icons.Rounded.PhoneAndroid,
                onClick = { onNavigate(AppRoute.PhoneControl()) },
            )
        }
        "maple_dive" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_dive_title),
                summary = stringResource(R.string.maple_dive_settings_summary),
                icon = Icons.Rounded.Layers,
                onClick = { onNavigate(AppRoute.MapleDive) },
            )
        }
        "virtual_display" -> {
            MapleArrowPreference(
                title = stringResource(R.string.settings_virtual_display_title),
                summary = stringResource(R.string.maple_virtual_summary),
                icon = Icons.Rounded.PictureInPictureAlt,
                onClick = { onNavigate(AppRoute.PhoneControl(io.github.mangi.eta.ui.screens.phone.PhonePages.VIRTUAL_DISPLAY)) },
            )
        }
        "system_entry" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_system_entry),
                icon = Icons.Rounded.SupportAgent,
                onClick = { onNavigate(AppRoute.SystemEntrySettings) },
            )
        }
        "permissions" -> {
            MapleArrowPreference(
                title = stringResource(R.string.ui_permission_health_3048bb),
                summary = permissionSummary,
                icon = Icons.Rounded.Security,
                onClick = { onNavigate(AppRoute.Permissions) },
            )
        }
        "background_run" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_route_background_run),
                icon = Icons.Rounded.Bolt,
                onClick = { onNavigate(AppRoute.BackgroundRunSettings) },
            )
        }

        // 外观与语言（设置主页直接展示）
        "appearance" -> {
            MapleArrowPreference(
                title = stringResource(R.string.appearance_title),
                icon = Icons.Rounded.Palette,
                onClick = { onNavigate(AppRoute.AppearanceSettings) },
            )
        }
        "language" -> {
            LanguagePreference(
                startAction = { SettingsIcon(Icons.Rounded.Language) },
            )
        }
        // 语音（工具与运行环境）
        "speech" -> {
            MapleArrowPreference(
                title = stringResource(R.string.speech_settings_title),
                icon = Icons.Rounded.Mic,
                onClick = { onNavigate(AppRoute.SpeechSettings) },
            )
        }

        // 数据与同步
        "data_backup" -> {
            MapleArrowPreference(
                title = stringResource(R.string.maple_settings_data_management),
                icon = Icons.Rounded.FolderZip,
                onClick = { onNavigate(AppRoute.DataBackup) },
            )
        }
        "cloud_sync" -> {
            MapleArrowPreference(
                title = stringResource(R.string.data_sync_title),
                summary = stringResource(R.string.data_sync_summary),
                icon = Icons.Rounded.CloudSync,
                onClick = { onNavigate(AppRoute.CloudSync) },
            )
        }
        "conversation_share" -> {
            MapleArrowPreference(
                title = stringResource(R.string.data_share_route_title),
                summary = stringResource(R.string.data_share_route_summary),
                icon = Icons.Rounded.Share,
                onClick = { onNavigate(AppRoute.ConversationShare) },
            )
        }
    }
}

/** 权限待处理数取自应用级权限检查 Store（与主界面提醒点同一份结果）；结果未返回时为 null。 */
@Composable
private fun permissionAttentionCount(context: Context): Int? =
    context.findViewModelStoreOwner()?.let { owner ->
        viewModel<AgentAppViewModel>(viewModelStoreOwner = owner)
            .permissionHealth
            .permissionHealthState
            .attentionCountOrNull()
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
