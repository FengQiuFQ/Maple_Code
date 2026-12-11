package io.github.mangi.eta.data.provider

import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ReasoningEffort

internal object ReasoningCapabilityResolver {
    private val lowToMax = listOf(
        ReasoningEffort.LOW,
        ReasoningEffort.MEDIUM,
        ReasoningEffort.HIGH,
        ReasoningEffort.XHIGH,
        ReasoningEffort.MAX,
    )
    private val lowToXHigh = listOf(
        ReasoningEffort.LOW,
        ReasoningEffort.MEDIUM,
        ReasoningEffort.HIGH,
        ReasoningEffort.XHIGH,
    )

    /**
     * 原生 `ultra` 档按型号补标：模型里存的能力可能是旧版目录的快照，或用户在模型设置里改过档位，
     * 都不带这个标记，但型号本身仍有这一档。只对 OpenAI 写法的来源生效。
     */
    fun resolve(
        sourceType: String,
        model: Model,
        inferExactCatalogModel: Boolean = false,
    ): ModelReasoningCapabilities? =
        resolveDeclared(sourceType, model, inferExactCatalogModel)?.let { capabilities ->
            if (sourceType == ProviderSourceTypes.OPENAI || sourceType == ProviderSourceTypes.CUSTOM) {
                capabilities.withNativeUltraFor(model.modelId)
            } else {
                capabilities
            }
        }

    private fun resolveDeclared(
        sourceType: String,
        model: Model,
        inferExactCatalogModel: Boolean,
    ): ModelReasoningCapabilities? {
        if (model.effectiveReasoning == false) return null
        model.effectiveReasoningCapabilities?.let { return it }
        if (model.effectiveReasoning != true) {
            return if (inferExactCatalogModel) catalogCapabilities(sourceType, model.modelId) else null
        }
        return catalogCapabilities(sourceType, model.modelId)
            ?: familyCapabilities(sourceType, model.modelId)
            ?: ModelReasoningCapabilities(
                defaultEnabled = true,
                mandatory = true,
            )
    }

    /**
     * Maple_AI 账户目录只说明是否支持思考，不带档位：按模型名认出厂商，先查该厂商目录里的同名型号，
     * 再按型号家族给出档位；认不出厂商但服务端标明支持思考时，给出 OpenAI 兼容接口通用的 low / medium / high。
     * 服务端标明不支持思考或用户在模型设置里关掉思考时返回 null。用户在模型设置里填过的档位优先。
     */
    fun resolveByModelName(model: Model): ModelReasoningCapabilities? =
        resolveDeclaredByModelName(model)?.let { capabilities ->
            val id = model.modelId.trim().lowercase().substringAfterLast('/')
            if (MapleModelCatalog.vendorOf(id) == ProviderSourceTypes.OPENAI) capabilities.withNativeUltraFor(id) else capabilities
        }

    private fun resolveDeclaredByModelName(model: Model): ModelReasoningCapabilities? {
        if (model.effectiveReasoning == false) return null
        if (model.reasoningOverride == true) model.reasoningCapabilitiesOverride?.let { return it }
        model.reasoningCapabilities?.takeIf { it.supportedEfforts.isNotEmpty() || it.canDisable }?.let { return it }
        val id = model.modelId.trim().lowercase().substringAfterLast('/')
        val vendor = MapleModelCatalog.vendorOf(id)
        if (vendor != null) {
            val known = catalogCapabilities(vendor, id)
                ?: familyCapabilities(vendor, id)
                ?: vendorFamilyCapabilities(vendor, id)
            if (known != null) return known
        }
        return if (model.effectiveReasoning == true) {
            capabilities(listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH))
        } else {
            null
        }
    }

    /** 厂商目录里没有的型号按家族归类；明确不带思考的旧型号返回 null。 */
    private fun vendorFamilyCapabilities(vendor: String, id: String): ModelReasoningCapabilities? = when (vendor) {
        ProviderSourceTypes.ANTHROPIC -> when {
            id.startsWith("claude-3-") && !id.startsWith("claude-3-7") -> null
            id.startsWith("claude-2") || id.startsWith("claude-instant") -> null
            "opus" in id || "sonnet" in id || "fable" in id -> capabilities(lowToMax, canDisable = true)
            else -> capabilities(
                listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                canDisable = true,
            )
        }
        ProviderSourceTypes.OPENAI -> when {
            id.startsWith("gpt-4") || id.startsWith("gpt-3") || id.startsWith("chatgpt-") -> null
            "-chat" in id && !id.startsWith("o") -> null
            id.startsWith("gpt-6") -> capabilities(lowToMax, canDisable = true).withNativeUltraFor(id)
            "codex" in id -> capabilities(lowToXHigh, mandatory = true)
            id == "gpt-5" || id.startsWith("gpt-5-") -> capabilities(
                listOf(ReasoningEffort.MINIMAL, ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                mandatory = true,
            )
            id.startsWith("gpt-5") -> capabilities(lowToXHigh, canDisable = true)
            id.startsWith("o") -> capabilities(
                listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                mandatory = true,
            )
            else -> null
        }
        ProviderSourceTypes.GEMINI -> when {
            id.startsWith("gemini-1") || id.startsWith("gemini-2.0") -> null
            "pro" in id -> capabilities(
                listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                mandatory = true,
            )
            else -> capabilities(
                listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                canDisable = true,
            )
        }
        ProviderSourceTypes.DEEPSEEK -> when {
            "reasoner" in id || "-r1" in id || id.startsWith("r1") -> mandatoryDefault()
            else -> capabilities(
                listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                canDisable = true,
                defaultEffort = ReasoningEffort.HIGH,
            )
        }
        ProviderSourceTypes.MOONSHOT -> if ("thinking" in id) mandatoryDefault() else null
        ProviderSourceTypes.BAILIAN -> when {
            id.startsWith("qwq") || id.startsWith("qvq") || "thinking" in id -> mandatoryDefault()
            id.startsWith("qwen3") -> capabilities(emptyList(), canDisable = true)
            else -> null
        }
        ProviderSourceTypes.XAI -> when {
            id.startsWith("grok-3-mini") -> capabilities(listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH), mandatory = true)
            id.startsWith("grok-4") || id.startsWith("grok-5") -> mandatoryDefault()
            else -> null
        }
        else -> null
    }

    fun catalogCapabilities(
        sourceType: String,
        modelId: String,
    ): ModelReasoningCapabilities? {
        val model = modelId.trim().lowercase()
        return when (sourceType) {
            ProviderSourceTypes.OPENAI -> when {
                model == "gpt-6-astra" -> capabilities(lowToMax, mandatory = true)
                model == "gpt-6.1-sol" -> capabilities(
                    lowToMax, mandatory = true, defaultEffort = ReasoningEffort.MEDIUM,
                )
                model == "gpt-6-sol" || model == "gpt-6-luna" -> capabilities(
                    lowToMax,
                    canDisable = true,
                    defaultEffort = ReasoningEffort.MEDIUM,
                )
                model == "gpt-5.6" || model in setOf(
                    "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
                ) -> capabilities(
                    lowToMax,
                    canDisable = true,
                    defaultEffort = ReasoningEffort.MEDIUM,
                )
                model == "gpt-5.5" ->
                    capabilities(
                        lowToXHigh,
                        canDisable = true,
                        defaultEffort = ReasoningEffort.MEDIUM,
                    )
                else -> null
            }?.withNativeUltraFor(model)

            ProviderSourceTypes.GEMINI -> GeminiModelCapabilities.reasoningCapabilities(model)

            ProviderSourceTypes.ANTHROPIC -> when (model) {
                "claude-fable-5", "claude-fable-5-1" ->
                    capabilities(
                        lowToMax,
                        mandatory = true,
                        defaultEffort = ReasoningEffort.HIGH,
                    )
                "claude-opus-5-5" ->
                    capabilities(
                        lowToMax,
                        mandatory = true,
                        defaultEffort = ReasoningEffort.MEDIUM,
                    )
                "claude-opus-4-8", "claude-sonnet-5" ->
                    capabilities(
                        lowToMax,
                        canDisable = true,
                        defaultEffort = ReasoningEffort.HIGH,
                    )
                else -> null
            }

            ProviderSourceTypes.BAILIAN -> when {
                model.startsWith("qwen3.8-") -> capabilities(
                    supported = listOf(
                        ReasoningEffort.LOW,
                        ReasoningEffort.MEDIUM,
                        ReasoningEffort.XHIGH,
                    ),
                    canDisable = true,
                    defaultEffort = ReasoningEffort.XHIGH,
                )
                model.startsWith("qwen3.7-") -> capabilities(
                    supported = lowToMax,
                    canDisable = true,
                    supportsBudget = true,
                    maxBudgetTokens = 262_144,
                    defaultEffort = ReasoningEffort.MAX,
                )
                model == "deepseek-v4.1-flash" -> capabilities(
                    supported = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                    canDisable = true,
                    defaultEffort = ReasoningEffort.HIGH,
                )
                model == "kimi-k3" -> capabilities(
                    supported = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                    mandatory = true,
                    defaultEffort = ReasoningEffort.MAX,
                )
                model.startsWith("kimi-k2.7-code") -> mandatoryDefault()
                model.startsWith("kimi-k2.6") -> capabilities(emptyList(), canDisable = true)
                else -> null
            }

            ProviderSourceTypes.DEEPSEEK -> when {
                model == "deepseek-flash" ->
                    capabilities(
                        listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                        canDisable = true,
                        defaultEffort = ReasoningEffort.HIGH,
                    )
                model.startsWith("deepseek-v4-flash") ->
                    capabilities(
                        listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                        canDisable = true,
                        defaultEffort = ReasoningEffort.HIGH,
                    )
                model.startsWith("deepseek-v4-pro") ->
                    capabilities(
                        listOf(ReasoningEffort.HIGH, ReasoningEffort.MAX),
                        canDisable = true,
                        defaultEffort = ReasoningEffort.HIGH,
                    )
                else -> null
            }

            ProviderSourceTypes.MOONSHOT -> when {
                model.startsWith("kimi-k3") -> capabilities(
                    supported = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH, ReasoningEffort.MAX),
                    mandatory = true,
                    defaultEffort = ReasoningEffort.MAX,
                )
                model.startsWith("kimi-k2.7-code") -> mandatoryDefault()
                model.startsWith("kimi-k2.6") || model.startsWith("kimi-k2.5") ->
                    capabilities(emptyList(), canDisable = true)
                else -> null
            }

            ProviderSourceTypes.MIMO -> when {
                model.startsWith("mimo-v2.5") || model.startsWith("mimo-v2.6") ->
                    capabilities(emptyList(), canDisable = true)
                else -> null
            }

            ProviderSourceTypes.MINIMAX -> mandatoryDefault()
            ProviderSourceTypes.STEPFUN -> when {
                model == "step-5-preview" || model == "step-3.7-flash" -> capabilities(
                    listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
                    mandatory = true,
                    defaultEffort = ReasoningEffort.MEDIUM,
                )
                model.startsWith("step-3.5-flash-2603") -> capabilities(
                    listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH),
                    mandatory = true,
                )
                else -> mandatoryDefault()
            }

            else -> null
        }
    }

    private fun familyCapabilities(
        sourceType: String,
        modelId: String,
    ): ModelReasoningCapabilities? {
        val model = modelId.trim().lowercase()
        return when (sourceType) {
            ProviderSourceTypes.BAILIAN -> when {
                model.startsWith("qwen3.7-") -> catalogCapabilities(sourceType, model)
                model.startsWith("qwen3.8-") -> catalogCapabilities(sourceType, model)
                model == "deepseek-v4.1-flash" -> catalogCapabilities(sourceType, model)
                model == "kimi-k3" -> catalogCapabilities(sourceType, model)
                "deepseek" in model -> capabilities(
                    listOf(ReasoningEffort.HIGH, ReasoningEffort.MAX),
                    canDisable = true,
                    defaultEffort = ReasoningEffort.HIGH,
                )
                model.startsWith("kimi-k3") -> capabilities(
                    listOf(ReasoningEffort.MAX),
                    mandatory = true,
                    defaultEffort = ReasoningEffort.MAX,
                )
                model.startsWith("kimi-k2.7-code") -> mandatoryDefault()
                model.startsWith("kimi-k2.6") -> capabilities(emptyList(), canDisable = true)
                else -> null
            }

            ProviderSourceTypes.DEEPSEEK,
            ProviderSourceTypes.MOONSHOT,
            ProviderSourceTypes.MIMO,
            ProviderSourceTypes.MINIMAX,
            ProviderSourceTypes.STEPFUN -> catalogCapabilities(sourceType, model)

            else -> null
        }
    }

    /**
     * 带原生 `ultra` 档的 GPT 型号：Sol 与 Astra 的 GPT-6 系列（含 6.x 小版本与日期快照）和 GPT-5.6 Sol。
     * Luna、Terra 等型号没有这一档。服务端不接受时请求层会降到最高档重发，见 NativeUltraEffort。
     */
    fun supportsNativeUltra(modelId: String): Boolean =
        NATIVE_ULTRA_MODEL.matches(modelId.trim().lowercase().substringAfterLast('/'))

    private fun ModelReasoningCapabilities.withNativeUltraFor(modelId: String): ModelReasoningCapabilities =
        if (supportsNativeUltra(modelId)) copy(nativeUltra = true) else this

    private val NATIVE_ULTRA_MODEL =
        Regex("""^gpt-(?:6(?:\.\d+)?-(?:sol|astra)|5\.6-sol)(?:-\d{4}-\d{2}-\d{2})?$""")

    private fun mandatoryDefault() = ModelReasoningCapabilities(
        defaultEnabled = true,
        mandatory = true,
    )

    private fun capabilities(
        supported: List<ReasoningEffort>,
        canDisable: Boolean = false,
        mandatory: Boolean = false,
        supportsBudget: Boolean = false,
        maxBudgetTokens: Int? = null,
        defaultEffort: ReasoningEffort? = null,
    ) = ModelReasoningCapabilities(
        supportedEfforts = supported,
        defaultEffort = defaultEffort,
        defaultEnabled = true,
        mandatory = mandatory,
        canDisable = canDisable,
        supportsBudget = supportsBudget,
        maxBudgetTokens = maxBudgetTokens,
    )
}
