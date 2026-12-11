package io.github.mangi.eta.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.provider.ProviderSourceRegistry

/**
 * 内置 Maple_AI 服务商按固定 ID 识别：它走 OpenAI 兼容协议，按来源类型会被当成 OpenAI，
 * 因此品牌判断必须先于 [providerBrandLogoRes]。
 */
internal fun isMapleProvider(provider: ProviderSetting): Boolean = isMapleProvider(provider.id)

internal fun isMapleProvider(providerId: String?): Boolean = providerId == MapleBrand.PROVIDER_ID

/** 服务商的展示名：Maple_AI 固定取品牌资源，其他服务商沿用调用方已解析好的名称。 */
@Composable
internal fun providerBrandDisplayName(providerId: String?, fallback: String): String =
    if (isMapleProvider(providerId)) stringResource(R.string.maple_brand_service_name) else fallback

@DrawableRes
internal fun providerBrandLogoRes(provider: ProviderSetting): Int? =
    providerBrandLogoRes(ProviderSourceRegistry.resolve(provider))

@DrawableRes
internal fun providerBrandLogoRes(sourceType: String): Int? =
    when (ProviderSourceRegistry.normalize(sourceType)) {
        ProviderSourceTypes.OPENAI -> R.drawable.provider_logo_openai
        ProviderSourceTypes.XAI -> R.drawable.model_logo_grok
        ProviderSourceTypes.GEMINI -> R.drawable.model_logo_gemini
        ProviderSourceTypes.ANTHROPIC -> R.drawable.provider_logo_anthropic
        ProviderSourceTypes.BAILIAN -> R.drawable.provider_logo_bailian
        ProviderSourceTypes.DEEPSEEK -> R.drawable.provider_logo_deepseek
        ProviderSourceTypes.MOONSHOT -> R.drawable.provider_logo_kimi
        ProviderSourceTypes.MIMO -> R.drawable.provider_logo_mimo
        ProviderSourceTypes.MINIMAX -> R.drawable.provider_logo_minimax
        ProviderSourceTypes.STEPFUN -> R.drawable.provider_logo_stepfun
        ProviderSourceTypes.SILICONFLOW -> R.drawable.provider_logo_siliconflow
        ProviderSourceTypes.OPENROUTER -> R.drawable.provider_logo_openrouter
        else -> null
    }

@DrawableRes
internal fun modelBrandLogoRes(modelId: String): Int? {
    val normalized = modelId.trim().lowercase()
    if (normalized.isEmpty()) return null
    // 模型列表滚动时每行都会取图标；同一个模型 ID 只跑一遍规则，0 表示没有对应品牌（资源 ID 不会是 0）。
    val cached = brandLogoCache[normalized] ?: run {
        val logo = MODEL_BRAND_RULES.firstOrNull { it.pattern.containsMatchIn(normalized) }?.logo ?: NO_BRAND_LOGO
        if (brandLogoCache.size >= MAX_BRAND_CACHE) brandLogoCache.clear()
        brandLogoCache[normalized] = logo
        logo
    }
    return cached.takeIf { it != NO_BRAND_LOGO }
}

private const val NO_BRAND_LOGO = 0
private const val MAX_BRAND_CACHE = 2_048
private val brandLogoCache = java.util.concurrent.ConcurrentHashMap<String, Int>()

@DrawableRes
internal fun modelOrProviderBrandLogoRes(modelId: String?, sourceType: String?): Int? =
    modelId?.let(::modelBrandLogoRes)
        ?: sourceType?.let(::providerBrandLogoRes)

private data class ModelBrandRule(
    @param:DrawableRes val logo: Int,
    val pattern: Regex,
)

private val MODEL_BRAND_RULES = listOf(
    ModelBrandRule(
        logo = R.drawable.provider_logo_openai,
        pattern = modelFamilyPattern("gpt", "o1", "o3", "o4", "codex"),
    ),
    ModelBrandRule(R.drawable.model_logo_claude, modelFamilyPattern("claude")),
    ModelBrandRule(R.drawable.provider_logo_kimi, modelFamilyPattern("kimi", "moonshot")),
    ModelBrandRule(R.drawable.model_logo_qwen, modelFamilyPattern("qwen", "qwq", "qvq")),
    ModelBrandRule(R.drawable.provider_logo_deepseek, modelFamilyPattern("deepseek")),
    ModelBrandRule(R.drawable.provider_logo_mimo, modelFamilyPattern("mimo")),
    ModelBrandRule(R.drawable.provider_logo_minimax, modelFamilyPattern("minimax", "abab")),
    ModelBrandRule(
        logo = R.drawable.provider_logo_stepfun,
        pattern = Regex("(?:^|[/_:.-])(?:stepfun(?:$|[/_:.-]|\\d)|step[-_]?\\d)"),
    ),
    ModelBrandRule(
        logo = R.drawable.model_logo_zai,
        pattern = Regex("(?:^|[/_:.-])glm[-_]?[45](?:$|[/_:.-]|\\d)"),
    ),
    ModelBrandRule(R.drawable.model_logo_chatglm, modelFamilyPattern("glm", "chatglm")),
    ModelBrandRule(R.drawable.model_logo_gemini, modelFamilyPattern("gemini")),
    ModelBrandRule(R.drawable.model_logo_gemma, modelFamilyPattern("gemma")),
    ModelBrandRule(R.drawable.model_logo_grok, modelFamilyPattern("grok")),
    ModelBrandRule(R.drawable.model_logo_meta, modelFamilyPattern("llama")),
    ModelBrandRule(
        logo = R.drawable.model_logo_mistral,
        pattern = modelFamilyPattern("mistral", "mixtral", "codestral"),
    ),
    ModelBrandRule(R.drawable.model_logo_doubao, modelFamilyPattern("doubao")),
    ModelBrandRule(R.drawable.model_logo_hunyuan, modelFamilyPattern("hunyuan")),
    ModelBrandRule(R.drawable.model_logo_yi, modelFamilyPattern("yi")),
)

private fun modelFamilyPattern(vararg names: String): Regex {
    val alternatives = names.joinToString("|") { Regex.escape(it) }
    return Regex("(?:^|[/_:.-])(?:$alternatives)(?:$|[/_:.-]|\\d)")
}
