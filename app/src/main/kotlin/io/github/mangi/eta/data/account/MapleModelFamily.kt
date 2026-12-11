package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.ProviderSourceTypes

/**
 * 登录后“想用的模型”按家族划分：Anthropic、OpenAI、国产模型与其他。
 * 分组优先按服务端声明的分类展示，未声明时按实际模型归类；确认后优先选中所选家族里的模型。
 */
enum class MapleModelFamily {
    ANTHROPIC,
    OPENAI,
    DOMESTIC,
    OTHER,
    ;

    companion object {
        /** 服务端分组目录的显式分类；未知值留给原有模型家族推断。 */
        fun ofPlatform(platform: String): MapleModelFamily? = when (platform.trim().lowercase()) {
            "anthropic" -> ANTHROPIC
            "openai" -> OPENAI
            "domestic", "deepseek", "zhipu", "kimi", "qwen", "minimax" -> DOMESTIC
            "gemini", "grok", "other" -> OTHER
            else -> null
        }

        /** 按模型名认出家族；带路由前缀（如 vendor/model）的名称取最后一段。 */
        fun of(modelId: String): MapleModelFamily {
            when (MapleModelCatalog.vendorOf(modelId)) {
                ProviderSourceTypes.ANTHROPIC -> return ANTHROPIC
                ProviderSourceTypes.OPENAI -> return OPENAI
                ProviderSourceTypes.DEEPSEEK,
                ProviderSourceTypes.MOONSHOT,
                ProviderSourceTypes.BAILIAN,
                ProviderSourceTypes.MINIMAX,
                ProviderSourceTypes.STEPFUN,
                ProviderSourceTypes.MIMO,
                -> return DOMESTIC
            }
            val id = modelId.trim().lowercase().substringAfterLast('/')
            return if (DOMESTIC_PREFIXES.any(id::startsWith)) DOMESTIC else OTHER
        }

        /** 各家族的模型数；没有模型的家族不出现。 */
        fun countsOf(modelIds: List<String>): Map<MapleModelFamily, Int> =
            modelIds.groupingBy(::of).eachCount()

        /** 厂商目录里没有单独归类、但属于国产模型的前缀。 */
        private val DOMESTIC_PREFIXES = listOf(
            "glm", "chatglm", "codegeex", "cogview", "doubao", "seed", "hunyuan", "ernie", "baichuan",
            "yi-", "spark", "abab", "qwq", "qvq", "internlm", "longcat", "ling-", "ring-", "pangu",
        )
    }
}
