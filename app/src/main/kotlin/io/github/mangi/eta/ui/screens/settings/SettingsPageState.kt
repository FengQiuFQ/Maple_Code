package io.github.mangi.eta.ui.screens.settings

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderModel
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.model.AgentModelPickerCatalog
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Immutable
internal data class SettingsPreferenceSnapshot(
    val isLoaded: Boolean = false,
    val defaultThinkingEnabled: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_THINKING_ENABLED),
    val defaultEffort: ReasoningEffort = ReasoningEffort.DEFAULT,
    val systemPrompt: String = "",
    val systemPromptSummary: String = "",
    val disabledTools: Set<String> = emptySet(),
    val browserGroupEnabled: Boolean = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_BROWSER_TOOLS),
)

/** 只缓存已经从配置读取的显示值；配置来源与写入路径仍由 Prefs 持有。 */
private object SettingsPreferenceCache {
    @Volatile private var entry: Pair<SharedPreferences?, SettingsPreferenceSnapshot>? = null

    fun get(preferences: SharedPreferences?): SettingsPreferenceSnapshot? =
        entry?.takeIf { it.first === preferences }?.second

    fun put(preferences: SharedPreferences?, snapshot: SettingsPreferenceSnapshot) {
        entry = preferences to snapshot
    }
}

internal fun readSettingsPreferenceSnapshot(
    preferences: SharedPreferences?,
    history: EnhancementSettingsHistory,
): SettingsPreferenceSnapshot {
    val thinkingKey = Prefs.Keys.AGENT_THINKING_ENABLED
    val thinkingDefault = Prefs.Keys.BOOLEAN_DEFAULTS.getValue(thinkingKey)
    val prompt = Prefs.globalSystemPrompt(preferences)
    return SettingsPreferenceSnapshot(
        isLoaded = true,
        defaultThinkingEnabled = preferences?.getBoolean(thinkingKey, thinkingDefault)
            ?: history.checked(thinkingKey, thinkingDefault),
        defaultEffort = Prefs.defaultReasoningEffort(preferences),
        systemPrompt = prompt,
        systemPromptSummary = prompt.lineSequence().firstOrNull()?.trim().orEmpty(),
        disabledTools = Prefs.disabledTools(preferences),
        browserGroupEnabled = preferences?.getBoolean(
            Prefs.Keys.AGENT_BROWSER_TOOLS,
            Prefs.Keys.BOOLEAN_DEFAULTS.getValue(Prefs.Keys.AGENT_BROWSER_TOOLS),
        ) ?: Prefs.isEnabled(Prefs.Keys.AGENT_BROWSER_TOOLS),
    )
}

@Stable
internal class SettingsPreferenceState(
    private val preferences: SharedPreferences?,
    private val history: EnhancementSettingsHistory,
    private val writes: Mutex,
) {
    var snapshot by mutableStateOf(SettingsPreferenceCache.get(preferences) ?: SettingsPreferenceSnapshot())
        private set

    /** 读取与已发起的保存共用锁，回到界面发布结果后才让下一次保存进入。 */
    suspend fun refresh() {
        writes.withLock {
            update(withContext(Dispatchers.IO) { readSettingsPreferenceSnapshot(preferences, history) })
        }
    }

    /** 调用方已持有页面写入锁；已提交值立刻更新缓存，下一次进入无需重新等待。 */
    fun update(value: SettingsPreferenceSnapshot) {
        snapshot = value
        SettingsPreferenceCache.put(preferences, value)
    }
}

@Composable
internal fun rememberSettingsPreferences(
    preferences: SharedPreferences?,
    history: EnhancementSettingsHistory,
    writes: Mutex,
): SettingsPreferenceState {
    val state = remember(preferences, history, writes) { SettingsPreferenceState(preferences, history, writes) }
    val updates = remember(state) { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(preferences, state) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key in SettingsSnapshotKeys) updates.trySend(Unit)
        }
        preferences?.registerOnSharedPreferenceChangeListener(listener)
        updates.trySend(Unit)
        onDispose {
            preferences?.unregisterOnSharedPreferenceChangeListener(listener)
            updates.close()
        }
    }
    LaunchedEffect(state) {
        for (ignored in updates) state.refresh()
    }
    return state
}

private val SettingsSnapshotKeys = setOf(
    Prefs.Keys.AGENT_THINKING_ENABLED,
    Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT,
    Prefs.Keys.AGENT_GLOBAL_SYSTEM_PROMPT,
    Prefs.Keys.AGENT_DISABLED_TOOLS_JSON,
    Prefs.Keys.AGENT_BROWSER_TOOLS,
)

@Immutable
internal data class SettingsModelProjection(
    val picker: AgentModelPickerUiState = AgentModelPickerUiState(),
    val capabilities: ModelReasoningCapabilities? = null,
    val customModel: ProviderModel? = null,
    val pickerCapabilities: ModelReasoningCapabilities? = null,
)

/** 目录和投影均为不可变显示数据，服务商未改变时重用排序与索引。 */
internal class SettingsModelProjectionCache {
    @Volatile private var catalogEntry: CatalogEntry? = null
    @Volatile private var projectionEntry: ProjectionEntry? = null

    fun cached(
        providers: List<ProviderSetting>,
        providerId: String?,
        modelId: String?,
        customModelId: String? = null,
        visibleProviderId: String? = providerId,
        includeImageModels: Boolean = false,
    ): SettingsModelProjection? =
        projectionEntry?.takeIf {
            it.providers === providers && it.providerId == providerId && it.modelId == modelId &&
                it.customModelId == customModelId && it.visibleProviderId == visibleProviderId &&
                it.includeImageModels == includeImageModels
        }?.projection

    fun prepare(
        providers: List<ProviderSetting>,
        providerId: String?,
        modelId: String?,
        customModelId: String? = null,
        visibleProviderId: String? = providerId,
        includeImageModels: Boolean = false,
    ): SettingsModelProjection {
        cached(providers, providerId, modelId, customModelId, visibleProviderId, includeImageModels)?.let { return it }
        val catalog = catalogEntry?.takeIf {
            it.providers === providers && it.includeImageModels == includeImageModels
        }?.catalog ?: AgentModelPickerProjector.prepare(providers, includeImageModels).also {
            catalogEntry = CatalogEntry(providers, includeImageModels, it)
        }
        val picker = catalog.project(providerId, modelId, visibleProviderId).copy(isLoaded = true)
        val customModel = providers.enabledModel(customModelId)
        val primary = providers.enabledModel(modelId)
        val picked = providers.enabledModel(picker.selectedModel?.id)
        val effective = customModel ?: primary
        val capabilities = effective?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        val pickerCapabilities = if (picked == effective) capabilities else picked?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        return SettingsModelProjection(picker, capabilities, customModel, pickerCapabilities).also {
            projectionEntry = ProjectionEntry(
                providers, providerId, modelId, customModelId, visibleProviderId, includeImageModels, it,
            )
        }
    }

    private data class CatalogEntry(
        val providers: List<ProviderSetting>,
        val includeImageModels: Boolean,
        val catalog: AgentModelPickerCatalog,
    )

    private data class ProjectionEntry(
        val providers: List<ProviderSetting>,
        val providerId: String?,
        val modelId: String?,
        val customModelId: String?,
        val visibleProviderId: String?,
        val includeImageModels: Boolean,
        val projection: SettingsModelProjection,
    )
}

private val SettingsModels = SettingsModelProjectionCache()

@Composable
internal fun rememberSettingsModelProjection(
    providers: List<ProviderSetting>,
    providerId: String?,
    modelId: String?,
    customModelId: String? = null,
    visibleProviderId: String? = providerId,
    includeImageModels: Boolean = false,
): State<SettingsModelProjection> = key(
    PageDataKey(providers),
    providerId,
    modelId,
    customModelId,
    visibleProviderId,
    includeImageModels,
) {
    produceState(
        initialValue = SettingsModels.cached(
            providers, providerId, modelId, customModelId, visibleProviderId, includeImageModels,
        )
            ?: SettingsModelProjection(),
    ) {
        value = withContext(Dispatchers.Default) {
            SettingsModels.prepare(providers, providerId, modelId, customModelId, visibleProviderId, includeImageModels)
        }
    }
}
