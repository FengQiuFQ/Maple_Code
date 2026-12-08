package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.provider.OfficialModelCatalog
import io.github.mangi.eta.data.repository.catalog.RemoteModelFetcher
import io.github.mangi.eta.data.repository.catalog.normalizedModelId
import java.util.UUID

/**
 * Maple_AI 模型目录的整理规则。
 *
 * Maple_AI 聚合多家厂商的模型，服务端目录目前只给模型名。这里按模型名前缀认出厂商，
 * 复用 [OfficialModelCatalog] 补齐上下文窗口、视觉、工具调用与思考能力；认不出的模型保持未知，
 * 由用户在模型详情里手动设置。
 */
internal object MapleModelCatalog {
    /** 账户目录接口只返回名称；能力字段留空，交给 [prepare] 按厂商目录补齐。 */
    fun fromNames(names: List<String>): List<Model> = names.map { name ->
        Model(
            id = UUID.randomUUID().toString(),
            modelId = name,
            displayName = name,
            inputModalities = emptyList(),
            outputModalities = emptyList(),
            source = ModelSource.REMOTE,
        )
    }

    /** 去重、补齐能力、去掉语音/图像/向量等非对话模型。 */
    fun prepare(models: List<Model>): List<Model> = models
        .filter { it.modelId.isNotBlank() }
        .distinctBy { it.modelId.normalizedModelId() }
        .map(::enrich)
        .filter { RemoteModelFetcher.isChatCapableModel(it) }

    fun enrich(model: Model): Model {
        val vendor = vendorOf(model.modelId) ?: return model
        return OfficialModelCatalog.enrich(catalogId = vendor, models = listOf(model)).single()
    }

    /** 按模型名前缀认出厂商目录；带路由前缀（如 vendor/model）的名称取最后一段。 */
    fun vendorOf(modelId: String): String? {
        val id = modelId.trim().lowercase().substringAfterLast('/')
        return when {
            id.startsWith("gpt-") || id.startsWith("chatgpt-") || id.startsWith("codex-") ||
                Regex("^o[1-9](-|$)").containsMatchIn(id) -> ProviderSourceTypes.OPENAI
            id.startsWith("claude-") -> ProviderSourceTypes.ANTHROPIC
            id.startsWith("gemini-") -> ProviderSourceTypes.GEMINI
            id.startsWith("deepseek-") -> ProviderSourceTypes.DEEPSEEK
            id.startsWith("kimi-") || id.startsWith("moonshot-") -> ProviderSourceTypes.MOONSHOT
            id.startsWith("qwen") -> ProviderSourceTypes.BAILIAN
            id.startsWith("grok-") -> ProviderSourceTypes.XAI
            id.startsWith("minimax-") -> ProviderSourceTypes.MINIMAX
            id.startsWith("step-") -> ProviderSourceTypes.STEPFUN
            id.startsWith("mimo-") -> ProviderSourceTypes.MIMO
            else -> null
        }
    }

    /**
     * 默认模型：Agent 依赖工具调用，优先已知支持工具调用的模型，其次上下文更长的，
     * 其余情况保持服务端给出的顺序。
     */
    fun pickDefault(models: List<Model>): Model? = models
        .filter { it.isEnabled }
        .minWithOrNull(
            compareByDescending<Model> { it.toolCall == true }
                .thenByDescending { it.effectiveContextWindow ?: it.contextWindow ?: 0 }
                .thenBy { it.sortOrder },
        )
}
