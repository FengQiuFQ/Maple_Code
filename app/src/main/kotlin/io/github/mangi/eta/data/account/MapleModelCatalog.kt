package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.repository.catalog.RemoteModelFetcher
import io.github.mangi.eta.data.repository.catalog.normalizedModelId
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Maple_AI 模型目录的整理规则。
 *
 * 账户目录是当前分组的模型事实来源；服务端省略的能力保持未知，不按名称推断。
 */
internal object MapleModelCatalog {
    /** 名称目录没有能力事实，所有能力字段保持未知。 */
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

    /** 只读取明确提供的能力；字段缺失与 false 分别保存为 null 与 false。 */
    fun fromAppData(data: JsonElement?): List<Model> {
        val rows = data as? JsonArray
            ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidResponse(200))
        return rows.mapNotNull { element ->
            val item = element as? JsonObject ?: throw MapleApiException(MapleFailureKind.Server, MapleAccountMessages.invalidResponse(200))
            val name = item.text("id")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Model(
                id = UUID.randomUUID().toString(),
                modelId = name,
                displayName = item.text("display_name")?.trim()?.takeIf { it.isNotEmpty() } ?: name,
                ownedBy = item.text("vendor")?.takeIf { it.isNotBlank() },
                contextWindow = (item["context_window"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 },
                attachment = item.flag("vision"),
                toolCall = item.flag("tool_call"),
                reasoning = item.flag("reasoning"),
                structuredOutput = item.flag("structured_output"),
                supportsTemperature = item.flag("supports_temperature"),
                inputModalities = item.strings("input_modalities"),
                outputModalities = item.strings("output_modalities"),
                source = ModelSource.REMOTE,
            )
        }
    }

    /** 去重并去掉非对话模型，不从厂商预设补齐服务端省略的能力。 */
    fun prepare(models: List<Model>): List<Model> = models
        .filter { it.modelId.isNotBlank() }
        .distinctBy { it.modelId.normalizedModelId() }
        .filter { RemoteModelFetcher.isChatCapableModel(it) }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.strings(name: String): List<String> =
        (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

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
