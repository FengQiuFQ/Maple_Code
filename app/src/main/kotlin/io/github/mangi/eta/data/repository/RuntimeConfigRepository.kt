package io.github.mangi.eta.data.repository

import android.content.SharedPreferences
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.AssistantOverlaySettings
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderModel
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SubagentModelChoice
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.model.isUserSelectable
import io.github.mangi.eta.data.model.runtimeProviderType
import io.github.mangi.eta.data.model.selectedOrFirstModel
import io.github.mangi.eta.data.provider.GeminiModelCapabilities
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import io.github.mangi.eta.data.provider.ReasoningCapabilityResolver
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal object RuntimeConfigRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun selectedProviderIdFlow() = SettingsDataStore.selectedProviderIdFlow()

    fun selectedModelIdFlow() = SettingsDataStore.selectedModelIdFlow()

    fun cachedSelectedProviderId(): String? = SettingsDataStore.cachedSettingsOrNull()?.selectedProviderId

    fun cachedSelectedModelId(): String? = SettingsDataStore.cachedSettingsOrNull()?.selectedModelId

    fun subagentSettingsFlow() = SettingsDataStore.subagentSettingsFlow()

    suspend fun setSubagentSettings(settings: SubagentSettings) {
        SettingsDataStore.setSubagentSettings(settings)
    }

    fun conversationTitleSettingsFlow() = SettingsDataStore.conversationTitleSettingsFlow()

    suspend fun setConversationTitleSettings(settings: ConversationTitleSettings) {
        SettingsDataStore.setConversationTitleSettings(settings)
    }

    fun assistantOverlaySettingsFlow() = SettingsDataStore.assistantOverlaySettingsFlow()

    suspend fun setAssistantOverlaySettings(settings: AssistantOverlaySettings) {
        SettingsDataStore.setAssistantOverlaySettings(settings)
    }

    /**
     * 解析全局对话浮窗助手（电源键 / 系统助手入口）实际运行所用的模型与思考配置。
     *
     * 指定了独立浮窗模型且仍启用时优先使用，否则平滑回退到全局主模型；
     * 思考等级未显式指定时跟随全局默认思考开关与模型默认档位。
     */
    suspend fun assistantOverlayRuntimeConfig(): AgentModelClient.ModelConfig? {
        val settings = SettingsDataStore.assistantOverlaySettings()
        val providers = ProviderRepository.ensureBuiltInsMerged()
        val customModelId = settings.modelId?.takeIf { it.isNotBlank() }
        val base = if (customModelId != null) {
            providers.enabledModel(customModelId)?.takeUnless { ImageGenModelCatalog.isImageCapable(it.model) }?.let { (provider, model) ->
                buildRuntimeConfig(provider, model)
            }
        } else {
            null
        } ?: currentRuntimeConfig(providers) ?: return null
        if (base.isImageGeneration) return null
        return applyAssistantOverlaySettings(base, settings)
    }

    internal fun applyAssistantOverlaySettings(
        base: AgentModelClient.ModelConfig,
        settings: AssistantOverlaySettings,
        defaultThinkingEnabled: Boolean = Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED),
    ): AgentModelClient.ModelConfig {
        val explicitEffort = settings.resolvedReasoningEffort
        val capabilities = base.reasoningCapabilities
        val effort = when {
            explicitEffort != null -> when {
                capabilities != null -> capabilities.normalize(explicitEffort)
                explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                else -> base.effectiveReasoningEffort
            }
            !defaultThinkingEnabled -> capabilities?.normalize(ReasoningEffort.OFF) ?: ReasoningEffort.OFF
            else -> base.effectiveReasoningEffort
        }
        return base.copy(
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
        )
    }

    /**
     * 解析对话标题生成所用的模型与思考配置。
     *
     * 关闭自动标题时返回 `null`；若指定了独立标题模型且仍启用则优先使用，否则平滑回退到
     * 会话当前模型（或全局默认模型）。思考等级未显式指定时默认取最低可用档位以节省 Token。
     */
    suspend fun titleGeneratorConfig(
        conversationModelId: String? = null,
    ): AgentModelClient.ModelConfig? {
        val settings = SettingsDataStore.conversationTitleSettings()
        if (!settings.enabled) return null
        val providers = ProviderRepository.ensureBuiltInsMerged()
        val conversationConfig = runtimeConfigFor(conversationModelId, providers)
        if (conversationConfig?.isImageGeneration == true) return null
        val customModelId = settings.modelId?.takeIf { it.isNotBlank() }
        val base = if (customModelId != null) {
            providers.enabledModel(customModelId)?.takeUnless { ImageGenModelCatalog.isImageCapable(it.model) }?.let { (provider, model) ->
                buildRuntimeConfig(provider, model)
            }
        } else {
            null
        } ?: conversationConfig ?: return null
        return applyTitleGenerationSettings(base, settings)
    }

    internal fun applyTitleGenerationSettings(
        base: AgentModelClient.ModelConfig,
        settings: ConversationTitleSettings,
    ): AgentModelClient.ModelConfig {
        val explicitEffort = settings.resolvedReasoningEffort
        val capabilities = base.reasoningCapabilities
        val effort = when {
            explicitEffort != null -> when {
                capabilities != null -> capabilities.normalize(explicitEffort)
                explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                else -> base.effectiveReasoningEffort
            }
            capabilities != null -> {
                val selectable = capabilities.selectableEfforts
                if (ReasoningEffort.OFF in selectable) {
                    ReasoningEffort.OFF
                } else {
                    selectable.filter { it != ReasoningEffort.DEFAULT }
                        .minByOrNull(ReasoningEffort::rank)
                        ?: ReasoningEffort.DEFAULT
                }
            }
            else -> base.effectiveReasoningEffort
        }
        return base.copy(
            terminalTools = false,
            browserTools = false,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            subagentTools = false,
            hostedWebSearchEnabled = false,
            autoCompactionEnabled = false,
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
        )
    }

    /** 目录和实际派发都读最新配置，不让过期的选择跨服务商回退。 */
    suspend fun subagentModels(): List<ProviderModel> = withContext(Dispatchers.IO) {
        availableSubagentModels(ProviderRepository.allProviders()) { provider ->
            ProviderCredentialRepository.account(provider.id, provider.authMode) != null
        }
    }

    internal fun availableSubagentModels(
        providers: List<ProviderSetting>,
        signedIn: (ProviderSetting) -> Boolean,
    ): List<ProviderModel> = providers.filter { provider ->
        provider.isEnabled && when {
            provider.authMode == ProviderAuthModes.API_KEY -> provider.apiKey.isNotBlank() && provider.baseUrl.isNotBlank()
            ProviderAuthModes.isOAuth(provider.authMode) -> signedIn(provider)
            else -> false
        }
    }.flatMap { provider ->
        provider.models.filter {
            it.isEnabled && it.isUserSelectable && it.modelId.isNotBlank() && !ImageGenModelCatalog.isImageCapable(it)
        }.sortedBy { it.sortOrder }.map { ProviderModel(provider, it) }
    }

    /**
     * 本次显式指定的组合必须仍然可用，否则告知主模型重新选择。
     *
     * 指定了独立子模型且该模型仍处于启用状态时优先使用子模型，否则平滑回退到主模型；
     * 工具开关继承父请求，并强制关闭 `subagentTools` 防止递归派发。
     */
    suspend fun subagentRuntimeConfig(
        primaryConfig: AgentModelClient.ModelConfig,
        choice: SubagentModelChoice? = null,
    ): AgentModelClient.ModelConfig {
        val settings = SettingsDataStore.subagentSettings()
        val candidates = if (choice != null || !settings.modelId.isNullOrBlank()) subagentModels() else emptyList()
        val resolvedSecondary = resolveSubagentModel(candidates, settings.modelId, choice)
        val base = resolvedSecondary?.let { (provider, model) ->
            buildRuntimeConfig(provider, model)
        } ?: primaryConfig
        val explicitEffort = settings.resolvedReasoningEffort
        val effort = when {
            explicitEffort != null -> {
                val capabilities = base.reasoningCapabilities
                when {
                    capabilities != null -> capabilities.normalize(explicitEffort)
                    explicitEffort == ReasoningEffort.OFF -> ReasoningEffort.OFF
                    else -> base.effectiveReasoningEffort
                }
            }
            resolvedSecondary != null -> base.effectiveReasoningEffort
            else -> primaryConfig.effectiveReasoningEffort
        }
        return base.copy(
            terminalTools = primaryConfig.terminalTools,
            browserTools = primaryConfig.browserTools,
            deviceDirectTools = primaryConfig.deviceDirectTools,
            deviceSensitiveReadTools = primaryConfig.deviceSensitiveReadTools,
            deviceSensitiveActionTools = primaryConfig.deviceSensitiveActionTools,
            subagentTools = false,
            // 子代理不再继续编排，Ultra 指引只属于父轮次。
            ultraMode = false,
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
            autoCompactionEnabled = primaryConfig.autoCompactionEnabled,
        )
    }

    internal fun resolveSubagentModel(
        candidates: List<ProviderModel>,
        defaultModelId: String?,
        choice: SubagentModelChoice?,
    ): ProviderModel? {
        if (choice == null) return candidates.firstOrNull { it.model.id == defaultModelId }
        return requireNotNull(candidates.singleOrNull {
            it.provider.id == choice.providerId && it.model.id == choice.modelId
        }) { "Selected provider/model is unavailable. Use subagent_profile(action=list_models) and choose a listed pair." }
    }

    suspend fun selectedProvider(): ProviderSetting? {
        val settings = ProviderRepository.repairSelection()
        return settings.selectedProviderId?.let { ProviderRepository.providerById(it) }
    }

    suspend fun setSelectedProviderId(id: String?) {
        val settings = SettingsDataStore.settings()
        val provider = id?.let { ProviderRepository.providerById(it) }
            ?.takeIf { it.isEnabled }
        val activeModel = provider
            ?.takeIf { it.id == settings.selectedProviderId }
            ?.models
            ?.firstOrNull { it.id == settings.selectedModelId && it.isEnabled }
        val rememberedModelId = provider?.let {
            SettingsDataStore.selectedModelIdForProvider(it.id)
        }
        val model = activeModel ?: provider?.selectedOrFirstModel(rememberedModelId)
        SettingsDataStore.setSelection(
            providerId = provider?.id,
            modelId = model?.id,
        )
        ProviderRepository.repairSelection()
    }

    suspend fun setSelectedModelId(id: String?) {
        if (PluginModelCatalog.isModelId(id)) return
        val provider = id?.let { ProviderRepository.providerByModelId(it) }
            ?.takeIf { it.isEnabled }
        val model = provider?.models?.firstOrNull { it.id == id && it.isEnabled }
        SettingsDataStore.setSelection(
            providerId = provider?.id,
            modelId = model?.id,
        )
        ProviderRepository.repairSelection()
    }

    suspend fun currentRuntimeConfig(): AgentModelClient.ModelConfig? =
        currentRuntimeConfig(ProviderRepository.ensureBuiltInsMerged())

    private suspend fun currentRuntimeConfig(providers: List<ProviderSetting>): AgentModelClient.ModelConfig? {
        val settings = SettingsDataStore.settings()
        val provider = providers.firstOrNull { it.id == settings.selectedProviderId } ?: return null
        val model = provider.selectedOrFirstModel(settings.selectedModelId) ?: return null
        return buildRuntimeConfig(provider, model)
    }

    /** 插件路由仅在聊天中显式启用，失效时保留绑定，不将会话内容发到其他服务商。 */
    suspend fun runtimeConfigFor(
        modelId: String?,
        allowPluginModels: Boolean = false,
    ): AgentModelClient.ModelConfig? {
        if (allowPluginModels && PluginModelCatalog.isModelId(modelId)) {
            val (provider, model) = PluginModelCatalog.providers(PluginStore.installed.value)
                .enabledModel(modelId) ?: return null
            return buildRuntimeConfig(provider, model)
        }
        return runtimeConfigFor(modelId, ProviderRepository.ensureBuiltInsMerged())
    }

    private suspend fun runtimeConfigFor(
        modelId: String?,
        providers: List<ProviderSetting>,
    ): AgentModelClient.ModelConfig? {
        if (PluginModelCatalog.isModelId(modelId)) return null
        providers.enabledModel(modelId)?.let { (provider, model) ->
            return buildRuntimeConfig(provider, model)
        }
        return currentRuntimeConfig(providers)
    }

    suspend fun oauthRuntimeConfigFor(
        providerId: String,
        authMode: String,
        modelName: String,
    ): AgentModelClient.ModelConfig? {
        if (!ProviderAuthModes.isOAuth(authMode)) return null
        val provider = ProviderRepository.providerById(providerId)
            ?.takeIf { it.isEnabled && it.authMode == authMode } ?: return null
        val model = provider.models.firstOrNull { it.isEnabled && it.modelId == modelName } ?: return null
        return buildRuntimeConfig(provider, model)
    }

    suspend fun syncToRemotePreferences(service: XposedService?): Boolean = withContext(Dispatchers.IO) {
        val prefs = Prefs.remotePreferencesForUi(service) ?: return@withContext false
        val config = currentRuntimeConfig() ?: return@withContext clearRuntimeConfig(prefs)
        writeRuntimeConfig(prefs, config)
    }

    suspend fun ensureDefaults(service: XposedService?) {
        withContext(Dispatchers.IO) {
            val providers = ProviderRepository.ensureBuiltInsMerged()
            val prefs = Prefs.remotePreferencesForUi(service) ?: return@withContext
            val config = currentRuntimeConfig(providers)
            if (config == null) clearRuntimeConfig(prefs) else writeRuntimeConfig(prefs, config)
        }
    }

    fun runtimeConfigJson(config: AgentModelClient.ModelConfig): String =
        json.encodeToString(if (config.authMode == ProviderAuthModes.API_KEY) config else config.copy(apiKey = ""))

    fun buildRuntimeConfig(
        provider: ProviderSetting,
        model: Model,
        globalSystemPrompt: String = Prefs.globalSystemPrompt(),
    ): AgentModelClient.ModelConfig {
        val systemPrompt = combineSystemPrompts(globalSystemPrompt, provider.systemPrompt)
        val pluginModel = provider.authMode == PluginModelCatalog.AUTH_MODE
        val sourceType = if (pluginModel) provider.sourceType else ProviderSourceRegistry.resolve(provider)
        val profile = if (pluginModel) null else ProviderConnectionProfile.forAuthMode(provider.authMode)
        val endpointMode = profile?.endpointMode ?: provider.endpointMode()
        val imageGeneration = ImageGenModelCatalog.isImageCapable(model)
        val reasoningCapabilities = if (imageGeneration) null else reasoningCapabilities(provider, model)
        return AgentModelClient.ModelConfig(
            providerId = provider.id,
            providerName = provider.name,
            providerType = profile?.providerType ?: provider.runtimeProviderType,
            providerSourceType = sourceType,
            baseUrl = profile?.baseUrl ?: provider.baseUrl.trim(),
            apiKey = provider.apiKey.trim().takeIf { provider.authMode == ProviderAuthModes.API_KEY }.orEmpty(),
            authMode = provider.authMode,
            model = model.modelId.trim(),
            modelDisplayName = model.displayName.trim(),
            isImageGeneration = imageGeneration,
            supportsImageInput = model.supportsVision,
            contextWindow = model.effectiveContextWindow,
            autoCompactionEnabled = !imageGeneration && Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED),
            subagentTools = Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
            systemPrompt = systemPrompt,
            anthropicVersion = (provider as? AnthropicProviderSetting)?.anthropicVersion
                ?: AnthropicProviderSetting.DEFAULT_ANTHROPIC_VERSION,
            openAiEndpointMode = endpointMode,
            geminiEndpointMode = (provider as? GeminiProviderSetting)?.endpointMode
                ?.let(GeminiEndpointMode::normalize)
                ?: GeminiEndpointMode.AI_STUDIO,
            vertexProject = (provider as? GeminiProviderSetting)?.vertexProject?.trim().orEmpty(),
            vertexLocation = (provider as? GeminiProviderSetting)?.vertexLocation?.trim()
                ?.ifBlank { GeminiProviderSetting.DEFAULT_VERTEX_LOCATION }
                ?: GeminiProviderSetting.DEFAULT_VERTEX_LOCATION,
            hostedWebSearchEnabled = provider.hostedWebSearchEnabled,
            thinkingEnabled = reasoningCapabilities != null,
            reasoningEffort = reasoningCapabilities?.let { ReasoningEffort.DEFAULT }
                ?: ReasoningEffort.OFF,
            reasoningCapabilities = reasoningCapabilities,
            customHeaders = provider.customHeaders + model.customHeaders,
            customBody = provider.customBody + model.customBody,
        )
    }

    /**
     * 全局提示词与服务商提示词进入运行时配置的唯一合并点：全局在前、服务商在后，
     * 空白部分跳过，两段之间空一行。下游（提示词构建、跨进程下发）只看合并结果。
     */
    internal fun combineSystemPrompts(global: String?, provider: String?): String =
        listOfNotNull(global?.trim(), provider?.trim())
            .filter(String::isNotEmpty)
            .joinToString(separator = "\n\n")

    fun reasoningCapabilities(provider: ProviderSetting, model: Model): ModelReasoningCapabilities? {
        if (provider.authMode == PluginModelCatalog.AUTH_MODE) return model.effectiveReasoningCapabilities
        if (ImageGenModelCatalog.isImageCapable(model)) return null
        if (provider is GeminiProviderSetting) {
            if (provider.isVertexAi) return GeminiModelCapabilities.resolveVertexReasoning(model)
            return GeminiModelCapabilities.resolveReasoning(model)
        }
        // Maple_AI 汇集多家模型：按模型名认出厂商后用该厂商的档位，请求时也按该厂商的写法发送。
        if (provider.id == io.github.mangi.eta.data.provider.BuiltinProviders.MAPLE_AI_ID) {
            return ReasoningCapabilityResolver.resolveByModelName(model)
        }
        val sourceType = ProviderSourceRegistry.resolve(provider)
        val inferOpenAiCatalog = sourceType == io.github.mangi.eta.data.model.ProviderSourceTypes.CUSTOM &&
            provider.endpointMode() == OpenAiEndpointMode.RESPONSES
        return ReasoningCapabilityResolver.resolve(
            sourceType = if (inferOpenAiCatalog) {
                io.github.mangi.eta.data.model.ProviderSourceTypes.OPENAI
            } else {
                sourceType
            },
            model = model,
            inferExactCatalogModel = inferOpenAiCatalog,
        )
    }

    private fun ProviderSetting.endpointMode(): String = when (this) {
        is OpenAiCompatibleProviderSetting -> endpointMode
        is CustomProviderSetting -> endpointMode
        is AnthropicProviderSetting, is GeminiProviderSetting -> ""
    }

    private fun writeRuntimeConfig(
        prefs: SharedPreferences,
        config: AgentModelClient.ModelConfig,
    ): Boolean =
        runCatching {
            prefs.edit()
                .putString(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON, runtimeConfigJson(config))
                .commit()
        }.getOrDefault(false)

    private fun clearRuntimeConfig(prefs: SharedPreferences): Boolean =
        runCatching {
            prefs.edit()
                .remove(Prefs.Keys.AGENT_RUNTIME_CONFIG_JSON)
                .commit()
        }.getOrDefault(false)
}
