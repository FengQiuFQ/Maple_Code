package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.isUserSelectable
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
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
                outputModalities = item.outputModalities(),
                source = ModelSource.REMOTE,
            )
        }
    }

    /** 对话和生图模型共用目录；不从厂商预设补齐服务端省略的能力。 */
    fun prepare(models: List<Model>): List<Model> = models
        .filter { it.modelId.isNotBlank() }
        .distinctBy { it.modelId.normalizedModelId() }
        .filter { RemoteModelFetcher.isChatOrImageModel(it) }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.flag(name: String): Boolean? = (this[name] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.strings(name: String): List<String> =
        (this[name] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun JsonObject.outputModalities(): List<String> = strings("output_modalities").ifEmpty {
        val endpoints = strings("supported_endpoint_types") +
            (this["pricing"] as? JsonObject)?.strings("supported_endpoint_types").orEmpty()
        if (endpoints.any { it.equals("image-generation", ignoreCase = true) }) {
            listOf(Model.IMAGE_MODALITY)
        } else {
            emptyList()
        }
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

    /** 默认选模保留工具能力及跨家族偏好；GPT 在同一能力层内优先数字版本，同版本沿用原排序。 */
    fun pickDefault(models: List<Model>): Model? {
        val available = models.filter { it.isEnabled && it.isUserSelectable }
        val candidates = available.filter(RemoteModelFetcher::isChatCapableModel)
            .ifEmpty { available.filter(ImageGenModelCatalog::isImageCapable) }
        var best = candidates.minWithOrNull(defaultOrder) ?: return null
        if (vendorOf(best.modelId) != ProviderSourceTypes.OPENAI) return best
        var bestVersion = gptVersion(best.modelId)
        for (candidate in candidates) {
            if ((candidate.toolCall == true) != (best.toolCall == true)) continue
            val version = gptVersion(candidate.modelId) ?: continue
            val versionOrder = bestVersion?.let { compareVersions(version, it) } ?: 1
            if (versionOrder > 0 || versionOrder == 0 && defaultOrder.compare(candidate, best) < 0) {
                best = candidate
                bestVersion = version
            }
        }
        return best
    }

    private val defaultOrder = compareByDescending<Model> { it.toolCall == true }
        .thenByDescending { it.effectiveContextWindow ?: it.contextWindow ?: 0 }
        .thenBy { it.sortOrder }

    private val gptVersionPattern = Regex("^gpt-([0-9]+(?:\\.[0-9]+)*)(?:-|$)", RegexOption.IGNORE_CASE)

    private fun gptVersion(modelId: String): List<Int>? {
        val version = gptVersionPattern.find(modelId.trim().substringAfterLast('/'))?.groupValues?.get(1)
            ?: return null
        return version.split('.').map { it.toIntOrNull() ?: return null }
    }

    private fun compareVersions(left: List<Int>, right: List<Int>): Int {
        for (index in 0 until maxOf(left.size, right.size)) {
            val order = left.getOrElse(index) { 0 }.compareTo(right.getOrElse(index) { 0 })
            if (order != 0) return order
        }
        return 0
    }
}
