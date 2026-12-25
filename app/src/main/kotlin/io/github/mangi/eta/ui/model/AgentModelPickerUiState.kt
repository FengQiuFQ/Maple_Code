package io.github.mangi.eta.ui.model

import androidx.compose.runtime.Immutable
import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.agent.subagent.SubagentActivitySnapshot
import io.github.mangi.eta.agent.subagent.SubagentUsageSnapshot
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.isUserSelectable
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import java.text.NumberFormat
import java.util.Locale

@Immutable
internal data class AgentModelPickerUiState(
    val providerGroups: List<AgentModelProviderGroupUi> = emptyList(),
    val selectedModel: AgentModelOptionUi? = null,
    val isChanging: Boolean = false,
    /** 服务商列表已至少投影过一次；此前的空列表不代表“没有可用模型”，首页不据此显示接入引导。 */
    val isLoaded: Boolean = false,
    /**
     * 没有任何可用模型、但已选模型所在的服务商（或第一个带已启用模型的服务商）只差 API Key 时，
     * 首页与顶栏直接指向它，而不是笼统地说“没有模型”。
     */
    val pendingKeyProvider: AgentModelSetupTarget? = null,
    /**
     * 当前选中的模型所在服务商还没填 API Key：顶栏照常显示这个模型，但它不在可选分组里，
     * 选择器要把它单独列出来并指向填写 Key，而不是只列其他服务商的模型。
     */
    val selectedKeyMissing: AgentModelSetupTarget? = null,
    /**
     * 全部可选的服务商（已启用、有凭据、有已启用模型），不受设置里勾选的服务商限制。
     * 模型面板据此切换服务商：默认停在当前模型所在的服务商，点别的服务商列出它的模型。
     */
    val availableProviderGroups: List<AgentModelProviderGroupUi> = emptyList(),
) {
    /** 顶栏显示的模型能否真正发送；false 时顶栏点按去补齐配置而不是弹空列表。 */
    val hasUsableModels: Boolean get() = providerGroups.isNotEmpty()
}

@Immutable
internal data class AgentModelSetupTarget(
    val providerId: String,
    val providerName: String,
    val modelName: String,
)

@Immutable
internal data class AgentModelProviderGroupUi(
    val providerId: String,
    val providerName: String,
    val providerSourceType: String,
    val models: List<AgentModelOptionUi>,
)

@Immutable
internal data class AgentModelOptionUi(
    val id: String,
    val providerId: String,
    val providerName: String,
    val providerSourceType: String,
    val modelId: String,
    val displayName: String,
    val contextWindow: Int?,
    val isImageGeneration: Boolean = false,
)

@Immutable
internal data class SessionStatsSummaryUi(
    val turns: Int = 0,
    val steps: Int = 0,
    val llmMs: Long = 0L,
    val toolMs: Long = 0L,
    val ttftMs: Long = 0L,
    val ttftSteps: Int = 0,
    val decodeMs: Long = 0L,
    val decodeTokens: Int = 0,
    val promptTokens: Int = 0,
    val uncachedInputTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
    val hasCacheWriteTokens: Boolean = false,
    val cachedTokens: Int = 0,
    val outputTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val compactionCount: Int = 0,
    val compactionPromptTokens: Int = 0,
    val compactionUncachedTokens: Int = 0,
    val compactionCacheWriteTokens: Int = 0,
    val compactionCachedTokens: Int = 0,
    val compactionOutputTokens: Int = 0,
    val lastCompactionPromptTokens: Int? = null,
    val lastCompactionCachedTokens: Int? = null,
    val lastCompactionCacheWriteTokens: Int? = null,
    val lastCompactionOutputTokens: Int? = null,
    val lastCompactionArchiveId: String = "",
    val lastCompactionPaybackTurns: Int? = null,
    val lastCompactionTurnsAfter: Int = 0,
    val lastCompactionPaidBack: Boolean = false,
    val subagentCount: Int = 0,
    val subagentPromptTokens: Int = 0,
    val subagentCachedTokens: Int = 0,
    val subagentOutputTokens: Int = 0,
    val ttlOrPrefixMissTokens: Int = 0,
    val compactionRepayTokens: Int = 0,
    val hasTokenUsage: Boolean = false,
) {
    val totalTokens: Int
        get() = promptTokens +
            outputTokens +
            compactionPromptTokens +
            compactionOutputTokens +
            subagentPromptTokens +
            subagentOutputTokens

    val hasPerformanceStats: Boolean
        get() = llmMs > 0L || toolMs > 0L || ttftSteps > 0 || (decodeMs > 0L && decodeTokens > 0)
}

@Immutable
internal data class AgentContextUsageUi(
    val contextTokens: Int?,
    val contextWindow: Int?,
    val sessionStats: SessionStatsSummaryUi = SessionStatsSummaryUi(),
) {
    val progress: Float?
        get() = contextUsageProgress(contextTokens, contextWindow)
}

internal object AgentModelPickerProjector {
    /** 服务商更新时准备一次；模型选择只读取已排序的选项，不重建整张目录。 */
    fun prepare(
        providers: List<ProviderSetting>,
        includeImageModels: Boolean = false,
    ): AgentModelPickerCatalog = AgentModelPickerCatalog(providers, includeImageModels)

    /**
     * [visibleProviderId] 是设置里“模型服务商”勾选的服务商：它可用（已启用、有凭据、有已启用模型）时，
     * providerGroups 只列它的模型；否则列出全部可用服务商。对话和默认模型面板还可通过
     * availableProviderGroups 预览其他服务商，选定模型后再切换。
     */
    fun project(
        providers: List<ProviderSetting>,
        selectedProviderId: String?,
        selectedModelId: String?,
        visibleProviderId: String? = selectedProviderId,
        includeImageModels: Boolean = false,
    ): AgentModelPickerUiState = prepare(providers, includeImageModels)
        .project(selectedProviderId, selectedModelId, visibleProviderId)
}

internal class AgentModelPickerCatalog(
    providers: List<ProviderSetting>,
    includeImageModels: Boolean = false,
) {
    private val enabledProviders = providers
        .asSequence()
        .filter(ProviderSetting::isEnabled)
        .filter {
            it.authMode == ProviderAuthModes.API_KEY || ProviderAuthModes.isOAuth(it.authMode) ||
                it.authMode == PluginModelCatalog.AUTH_MODE
        }
        .sortedBy(ProviderSetting::sortOrder)
        .map { provider ->
            val sourceType = if (provider.authMode == PluginModelCatalog.AUTH_MODE) {
                provider.sourceType
            } else {
                ProviderSourceRegistry.resolve(provider)
            }
            val models = provider.models.filter {
                it.isEnabled && it.isUserSelectable && (includeImageModels || !ImageGenModelCatalog.isImageCapable(it))
            }
            val options = models.map { model -> provider.toOption(model, sourceType) }
            val optionsById = buildMap {
                options.forEach { option -> putIfAbsent(option.id, option) }
            }
            val orderedOptions = models.zip(options).sortedBy { it.first.sortOrder }.map { it.second }
            val missingKey = provider.authMode == ProviderAuthModes.API_KEY && provider.apiKey.isBlank()
            PreparedProvider(
                id = provider.id,
                name = provider.name,
                missingKey = missingKey,
                optionsById = optionsById,
                firstOption = orderedOptions.firstOrNull(),
                group = orderedOptions.takeIf {
                    it.isNotEmpty() && !missingKey
                }?.let { AgentModelProviderGroupUi(provider.id, provider.name, sourceType, it) },
            )
        }
        .toList()
    private val providersById = buildMap {
        enabledProviders.forEach { provider -> putIfAbsent(provider.id, provider) }
    }
    private val firstOptionsById = buildMap {
        enabledProviders.forEach { provider ->
            provider.optionsById.forEach { (id, option) -> putIfAbsent(id, option) }
        }
    }
    private val readyGroups = enabledProviders.mapNotNull { it.group }
    private val pluginProviders = providers.filter { it.authMode == PluginModelCatalog.AUTH_MODE }.map { it.id }.toSet()
    private val regularGroups = readyGroups.filterNot { it.providerId in pluginProviders }
    private val groupsByProviderId = readyGroups.groupBy { it.providerId }

    fun project(
        selectedProviderId: String?,
        selectedModelId: String?,
        visibleProviderId: String? = selectedProviderId,
        includePluginModels: Boolean = true,
    ): AgentModelPickerUiState {
        val selectedProvider = providersById[selectedProviderId]
        val selectedModel = (selectedProvider?.optionsById?.get(selectedModelId) ?: firstOptionsById[selectedModelId])
            ?.takeIf { includePluginModels || it.providerId !in pluginProviders }
        val available = if (includePluginModels) readyGroups else regularGroups
        val groups = groupsByProviderId[visibleProviderId]
            ?.takeIf { includePluginModels || visibleProviderId !in pluginProviders } ?: available
        val pendingKeyProvider = if (available.isEmpty()) {
            pendingKeyTarget(enabledProviders, selectedProvider, selectedModel)
        } else {
            null
        }
        val selectedKeyMissing = selectedModel
            ?.takeIf { model -> model.providerId !in groupsByProviderId }
            ?.let { model ->
                providersById[model.providerId]
                    ?.takeIf { it.missingKey }
                    ?.let { AgentModelSetupTarget(it.id, it.name, model.displayName) }
            }
        return AgentModelPickerUiState(
            providerGroups = groups,
            selectedModel = selectedModel,
            pendingKeyProvider = pendingKeyProvider,
            selectedKeyMissing = selectedKeyMissing,
            availableProviderGroups = available,
        )
    }

    /** 选中的服务商优先；它不缺 Key（例如被停用）时，退到第一个有已启用模型、只缺 Key 的服务商。 */
    private fun pendingKeyTarget(
        enabledProviders: List<PreparedProvider>,
        selectedProvider: PreparedProvider?,
        selectedModel: AgentModelOptionUi?,
    ): AgentModelSetupTarget? {
        val provider = selectedProvider?.takeIf { it.missingKey && it.firstOption != null }
            ?: enabledProviders.firstOrNull { it.missingKey && it.firstOption != null }
            ?: return null
        val modelName = selectedModel?.takeIf { it.providerId == provider.id }?.displayName
            ?: provider.firstOption?.displayName
            ?: ""
        return AgentModelSetupTarget(provider.id, provider.name, modelName)
    }

    private fun ProviderSetting.toOption(model: Model, sourceType: String): AgentModelOptionUi =
        AgentModelOptionUi(
            id = model.id,
            providerId = id,
            providerName = name,
            providerSourceType = sourceType,
            modelId = model.modelId,
            displayName = model.displayName.ifBlank { model.modelId },
            contextWindow = model.effectiveContextWindow,
            isImageGeneration = ImageGenModelCatalog.isImageCapable(model),
        )

    private data class PreparedProvider(
        val id: String,
        val name: String,
        val missingKey: Boolean,
        val optionsById: Map<String, AgentModelOptionUi>,
        val firstOption: AgentModelOptionUi?,
        val group: AgentModelProviderGroupUi?,
    )
}

internal val AgentModelPickerUiState.modelCount: Int
    get() = providerGroups.sumOf { it.models.size }

/** 服务商名称也参与匹配：搜索服务商时列出它的全部模型。 */
internal fun AgentModelPickerUiState.filterGroups(query: String): List<AgentModelProviderGroupUi> {
    val search = ModelSearchQuery(query)
    if (search.isEmpty) return providerGroups
    return providerGroups.mapNotNull { group ->
        val models = group.models.filter { model ->
            search.matches(model.displayName, model.modelId, group.providerName)
        }
        models.takeIf(List<*>::isNotEmpty)?.let { group.copy(models = it) }
    }
}

internal fun latestContextUsage(
    messages: List<AgentChatMessageUi>,
    selectedModel: AgentModelOptionUi?,
): AgentContextUsageUi = AgentContextUsageUi(
    contextTokens = latestContextTokens(messages),
    contextWindow = selectedModel?.contextWindow,
    sessionStats = deriveSessionStatsSummary(messages),
)

/** 统计只依赖用量、压缩记录和子代理快照；正文流式增长不重新统计或解码历史快照。 */
internal class AgentContextUsageProjector(
    private val decodeSubagentUsage: (String) -> SubagentUsageSnapshot? = { SubagentActivitySnapshot.decode(it)?.usage },
) {
    private var inputs: List<StatsInput> = emptyList()
    private val subagentUsages = mutableMapOf<String, SubagentUsageSnapshot?>()
    private var usage = AgentContextUsageUi(null, null)

    fun project(messages: List<AgentChatMessageUi>, selectedModel: AgentModelOptionUi?): AgentContextUsageUi {
        if (!hasSameInputs(messages)) {
            val nextInputs = messages.mapNotNull { message ->
                when (message) {
                    is AgentMessageUi -> message.usage?.let { StatsInput.Assistant(it) }
                    is ToolActivityMessageUi -> message.command
                        ?.takeIf { message.toolName == "subagent" && it.isNotBlank() }
                        ?.let { StatsInput.Subagent(it) }
                    is SystemNoticeMessageUi -> message.takeIf { it.code == SystemNoticeCode.ContextCompaction }
                        ?.let { StatsInput.Compaction(it) }
                    else -> null
                }
            }
            val commands = nextInputs.mapNotNull { (it as? StatsInput.Subagent)?.command }.toSet()
            subagentUsages.keys.retainAll(commands)
            val summary = deriveSessionStatsSummary(messages) { command ->
                if (command in subagentUsages) subagentUsages[command] else {
                    decodeSubagentUsage(command).also { subagentUsages[command] = it }
                }
            }
            inputs = nextInputs
            usage = AgentContextUsageUi(latestContextTokens(messages), selectedModel?.contextWindow, summary)
        } else if (usage.contextWindow != selectedModel?.contextWindow) {
            usage = usage.copy(contextWindow = selectedModel?.contextWindow)
        }
        return usage
    }

    private fun hasSameInputs(messages: List<AgentChatMessageUi>): Boolean {
        var inputIndex = 0
        for (message in messages) {
            when (message) {
                is AgentMessageUi -> if (message.usage != null) {
                    val previous = inputs.getOrNull(inputIndex++) as? StatsInput.Assistant ?: return false
                    if (previous.usage != message.usage) return false
                }
                is ToolActivityMessageUi -> if (message.toolName == "subagent" && !message.command.isNullOrBlank()) {
                    val previous = inputs.getOrNull(inputIndex++) as? StatsInput.Subagent ?: return false
                    if (previous.command != message.command) return false
                }
                is SystemNoticeMessageUi -> if (message.code == SystemNoticeCode.ContextCompaction) {
                    val previous = inputs.getOrNull(inputIndex++) as? StatsInput.Compaction ?: return false
                    if (previous.message != message) return false
                }
                else -> Unit
            }
        }
        return inputIndex == inputs.size
    }

    private sealed interface StatsInput {
        data class Assistant(val usage: TokenUsageUi) : StatsInput
        data class Subagent(val command: String) : StatsInput
        data class Compaction(val message: SystemNoticeMessageUi) : StatsInput
    }
}

internal fun latestContextTokens(messages: List<AgentChatMessageUi>): Int? {
    for (message in messages.asReversed()) {
        when (message) {
            is AgentMessageUi -> message.usage?.contextTokens?.let { return it }
            is SystemNoticeMessageUi -> if (message.code == SystemNoticeCode.ContextCompaction) return null
            else -> Unit
        }
    }
    return null
}

internal fun deriveSessionStatsSummary(
    messages: List<AgentChatMessageUi>,
    decodeSubagentUsage: (String) -> SubagentUsageSnapshot? = { SubagentActivitySnapshot.decode(it)?.usage },
): SessionStatsSummaryUi {
    var turns = 0
    var steps = 0
    var llmMs = 0L
    var toolMs = 0L
    var ttftMs = 0L
    var ttftSteps = 0
    var decodeMs = 0L
    var decodeTokens = 0
    var promptTokens = 0
    var uncachedInputTokens = 0
    var cacheWriteTokens = 0
    var hasCacheWriteTokens = false
    var cachedTokens = 0
    var outputTokens = 0
    var reasoningTokens = 0
    var compactionCount = 0
    var compactionPromptTokens = 0
    var compactionUncachedTokens = 0
    var compactionCacheWriteTokens = 0
    var compactionCachedTokens = 0
    var compactionOutputTokens = 0
    var lastCompactionPromptTokens: Int? = null
    var lastCompactionCachedTokens: Int? = null
    var lastCompactionCacheWriteTokens: Int? = null
    var lastCompactionOutputTokens: Int? = null
    var lastCompactionArchiveId = ""
    var subagentCount = 0
    var subagentPromptTokens = 0
    var subagentCachedTokens = 0
    var subagentOutputTokens = 0
    var hasTokenUsage = false

    messages.forEach { message ->
        when (message) {
            is AgentMessageUi -> {
                val usage = message.usage ?: return@forEach
                val turnSteps = (usage.stepCount ?: 1).coerceAtLeast(1)
                turns += 1
                steps += turnSteps
                usage.llmMs?.takeIf { it > 0L }?.let { llmMs += it }
                usage.toolMs?.takeIf { it > 0L }?.let { toolMs += it }
                val recordedTtftSteps = usage.ttftSteps ?: if (usage.ttftMs != null) 1 else 0
                if (recordedTtftSteps > 0 && usage.ttftMs != null && usage.ttftMs > 0L) {
                    ttftMs += usage.ttftMs
                    ttftSteps += recordedTtftSteps
                }
                val turnDecodeTokens = usage.decodeTokens ?: usage.outputTokens
                if (usage.decodeMs != null && usage.decodeMs > 0L && turnDecodeTokens != null && turnDecodeTokens > 0) {
                    decodeMs += usage.decodeMs
                    decodeTokens += turnDecodeTokens
                }
                val rawOut = usage.outputTokens ?: 0
                val rawReasoning = usage.reasoningTokens ?: 0
                if (usage.inputTokens != null ||
                    usage.cachedTokens != null ||
                    usage.cacheWriteTokens != null ||
                    usage.outputTokens != null ||
                    usage.contextTokens != null
                ) {
                    hasTokenUsage = true
                    val breakdown = CacheUsageDiagnostics.resolvePromptBreakdown(usage)
                    if (breakdown.hasWriteTokens) hasCacheWriteTokens = true
                    promptTokens += breakdown.promptTokens
                    uncachedInputTokens += breakdown.uncachedInputTokens
                    cacheWriteTokens += breakdown.cacheWriteTokens
                    cachedTokens += breakdown.cacheReadTokens
                    outputTokens += rawOut
                    reasoningTokens += rawReasoning
                }
            }
            is SystemNoticeMessageUi -> {
                if (message.code == SystemNoticeCode.ContextCompaction && !message.running) {
                    val usage = message.usage ?: return@forEach
                    val breakdown = CacheUsageDiagnostics.resolvePromptBreakdown(usage)
                    val out = usage.outputTokens ?: 0
                    if (breakdown.promptTokens > 0 || out > 0 || breakdown.cacheReadTokens > 0) {
                        hasTokenUsage = true
                        compactionCount += 1
                        compactionPromptTokens += breakdown.promptTokens
                        compactionUncachedTokens += breakdown.uncachedInputTokens
                        compactionCacheWriteTokens += breakdown.cacheWriteTokens
                        compactionCachedTokens += breakdown.cacheReadTokens
                        compactionOutputTokens += out
                        lastCompactionPromptTokens = breakdown.promptTokens
                        lastCompactionCachedTokens = breakdown.cacheReadTokens
                        lastCompactionCacheWriteTokens = breakdown.cacheWriteTokens
                        lastCompactionOutputTokens = out
                        lastCompactionArchiveId = message.archiveId
                        usage.llmMs?.takeIf { it > 0L }?.let { llmMs += it }
                    }
                }
            }
            is ToolActivityMessageUi -> {
                val command = message.command
                if (message.toolName == "subagent" && !command.isNullOrBlank()) {
                    decodeSubagentUsage(command)?.let { subUsage ->
                        if (subUsage.inputTokens > 0 || subUsage.outputTokens > 0 || subUsage.cachedTokens > 0) {
                            hasTokenUsage = true
                            subagentCount += 1
                            subagentPromptTokens += subUsage.inputTokens
                            subagentCachedTokens += subUsage.cachedTokens
                            subagentOutputTokens += subUsage.outputTokens
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    val diagnostics = CacheUsageDiagnostics.analyze(messages)
    val payback = diagnostics.lastCompactionPayback

    return SessionStatsSummaryUi(
        turns = turns,
        steps = steps,
        llmMs = llmMs,
        toolMs = toolMs,
        ttftMs = ttftMs,
        ttftSteps = ttftSteps,
        decodeMs = decodeMs,
        decodeTokens = decodeTokens,
        promptTokens = promptTokens,
        uncachedInputTokens = uncachedInputTokens,
        cacheWriteTokens = cacheWriteTokens,
        hasCacheWriteTokens = hasCacheWriteTokens,
        cachedTokens = cachedTokens,
        outputTokens = outputTokens,
        reasoningTokens = reasoningTokens,
        compactionCount = compactionCount,
        compactionPromptTokens = compactionPromptTokens,
        compactionUncachedTokens = compactionUncachedTokens,
        compactionCacheWriteTokens = compactionCacheWriteTokens,
        compactionCachedTokens = compactionCachedTokens,
        compactionOutputTokens = compactionOutputTokens,
        lastCompactionPromptTokens = lastCompactionPromptTokens,
        lastCompactionCachedTokens = lastCompactionCachedTokens,
        lastCompactionCacheWriteTokens = lastCompactionCacheWriteTokens,
        lastCompactionOutputTokens = lastCompactionOutputTokens,
        lastCompactionArchiveId = lastCompactionArchiveId,
        lastCompactionPaybackTurns = payback?.paybackTurns,
        lastCompactionTurnsAfter = payback?.turnsAfter ?: 0,
        lastCompactionPaidBack = payback?.paidBack ?: false,
        subagentCount = subagentCount,
        subagentPromptTokens = subagentPromptTokens,
        subagentCachedTokens = subagentCachedTokens,
        subagentOutputTokens = subagentOutputTokens,
        ttlOrPrefixMissTokens = diagnostics.attribution.ttlOrPrefixMissTokens,
        compactionRepayTokens = diagnostics.attribution.compactionRepayTokens,
        hasTokenUsage = hasTokenUsage,
    )
}

internal fun contextUsageProgress(contextTokens: Int?, contextWindow: Int?): Float? {
    if (contextTokens == null || contextTokens < 0 || contextWindow == null || contextWindow <= 0) {
        return null
    }
    return (contextTokens.toFloat() / contextWindow.toFloat()).coerceIn(0f, 1f)
}

internal fun formatContextUsage(
    usage: AgentContextUsageUi,
    noUsageText: String = "No usage data yet",
    noLimitText: String = "Context window unknown, so automatic compaction is off",
    locale: Locale = Locale.getDefault(),
): String = when {
    usage.contextWindow == null || usage.contextWindow <= 0 -> noLimitText
    usage.contextTokens == null -> noUsageText
    else -> {
        val percent = usage.contextTokens.toDouble() / usage.contextWindow.toDouble() * 100.0
        val percentFormat = NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
        }
        "${formatCompactTokenCount(usage.contextTokens, locale)} / " +
            "${formatCompactTokenCount(usage.contextWindow, locale)} tokens · " +
            "${percentFormat.format(percent)}%"
    }
}

internal fun formatCompactTokenCount(value: Int, locale: Locale = Locale.getDefault()): String {
    val absolute = kotlin.math.abs(value.toLong())
    val divisor = when {
        absolute >= 1_000_000 -> 1_000_000.0
        absolute >= 1_000 -> 1_000.0
        else -> return NumberFormat.getIntegerInstance(locale).format(value)
    }
    val suffix = if (divisor == 1_000_000.0) "M" else "K"
    val formatted = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 2
        isGroupingUsed = false
    }.format(value / divisor)
    return "$formatted$suffix"
}
