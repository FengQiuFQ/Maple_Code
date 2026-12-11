package io.github.mangi.eta.ui.state

import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.model.AgentChatUiState

/** 会话当前的思考选择：一个真实档位，加上是否处于 Ultra。 */
internal data class ReasoningSelection(
    val effort: ReasoningEffort,
    val ultraMode: Boolean,
)

/** 思考拉条上的一档；Ultra 档的 [effort] 是当前模型的最高档。 */
internal data class ThinkingStop(
    val effort: ReasoningEffort,
    val ultra: Boolean,
)

/**
 * Ultra 模式与思考档位的全部判定集中在这里：界面、状态层与 run 构建读同一套规则，
 * 不存在“只改了胶囊外观”的状态。
 *
 * - 思考强度在任何模型上都可以选：模型没有能力信息时至少提供“默认”一档，胶囊不会消失；
 * - 拉条的最后一档永远是 Ultra：强度取模型高于 Default 的最高档，没有更高档位时取 Default；
 * - 选择其他任何一档即关闭 Ultra；
 * - 切换模型后 Ultra 保持，强度移到新模型对应的档位；普通档位按原有 normalize 回落。
 */
internal object AgentUltraMode {
    /**
     * Ultra 与思考档位共用 reasoning_effort 一列保存，避免为一个布尔值迁移会话表：
     * 关闭时写入原样的 wireValue，旧版本归档与新版本读出完全一致；开启时追加此后缀。
     */
    const val STORED_SUFFIX = "+ultra"

    /** 界面可选的档位：模型没有能力信息时只有“默认”（不额外发送思考参数），保证选择入口一直在。 */
    fun selectableEfforts(capabilities: ModelReasoningCapabilities?): List<ReasoningEffort> =
        capabilities?.selectableEfforts ?: listOf(ReasoningEffort.DEFAULT)

    fun isOffered(efforts: List<ReasoningEffort>): Boolean = ultraEffort(efforts) != null

    /** 高于 Default 的最高档；没有真实档位时为 null。 */
    fun peakEffort(efforts: List<ReasoningEffort>): ReasoningEffort? =
        efforts.filter { it.rank > ReasoningEffort.DEFAULT.rank }.maxByOrNull { it.rank }

    /** Ultra 档对应的真实强度：有更高档位取最高档，否则取 Default；完全没有可选档时为 null。 */
    fun ultraEffort(efforts: List<ReasoningEffort>): ReasoningEffort? =
        peakEffort(efforts) ?: ReasoningEffort.DEFAULT.takeIf { it in efforts }

    /** 按模型能力收敛选择：Ultra 下强度取 [ultraEffort]；普通档位走模型自己的 normalize，没有能力信息时为 Default。 */
    fun normalize(
        effort: ReasoningEffort,
        ultraMode: Boolean,
        capabilities: ModelReasoningCapabilities?,
    ): ReasoningSelection {
        if (ultraMode) {
            ultraEffort(selectableEfforts(capabilities))?.let { ultra ->
                return ReasoningSelection(ultra, ultraMode = true)
            }
        }
        return ReasoningSelection(
            effort = capabilities?.normalize(effort) ?: ReasoningEffort.DEFAULT,
            ultraMode = false,
        )
    }

    /** 拉条档位：原有可选档按原顺序排列，Ultra 追加在最后，调到最大档即进入 Ultra。 */
    fun thinkingStops(options: List<ReasoningEffort>): List<ThinkingStop> = buildList {
        options.forEach { add(ThinkingStop(it, ultra = false)) }
        ultraEffort(options)?.let { add(ThinkingStop(it, ultra = true)) }
    }

    /** 当前选择落在哪一档；找不到时停在第一档，与原胶囊“未知档位显示首项”一致。 */
    fun stopIndex(stops: List<ThinkingStop>, effort: ReasoningEffort, ultraMode: Boolean): Int {
        val index = if (ultraMode) {
            stops.indexOfLast { it.ultra }
        } else {
            stops.indexOfFirst { !it.ultra && it.effort == effort }
        }
        return index.coerceAtLeast(0)
    }

    fun encodeStored(effort: ReasoningEffort, ultraMode: Boolean): String =
        if (ultraMode) effort.wireValue + STORED_SUFFIX else effort.wireValue

    fun decodeStored(raw: String?): ReasoningSelection {
        val value = raw?.trim().orEmpty()
        val ultra = value.endsWith(STORED_SUFFIX, ignoreCase = true)
        val effortValue = if (ultra) value.dropLast(STORED_SUFFIX.length) else value
        return ReasoningSelection(
            effort = ReasoningEffort.fromWireValue(effortValue) ?: ReasoningEffort.DEFAULT,
            ultraMode = ultra,
        )
    }

    /** 单次 run 的子代理工具：全局开关或本会话 Ultra 任一开启即开放。 */
    fun subagentToolsForRun(globalEnabled: Boolean, ultraRun: Boolean): Boolean = globalEnabled || ultraRun
}

/** 选择普通档位：Ultra 随之关闭，档位按模型能力收敛。 */
internal fun AgentChatUiState.withReasoningEffortSelected(
    effort: ReasoningEffort,
    capabilities: ModelReasoningCapabilities?,
): AgentChatUiState {
    val selection = AgentUltraMode.normalize(effort, ultraMode = false, capabilities = capabilities)
    return copy(
        thinkingEnabled = selection.effort.enablesReasoning,
        reasoningEffort = selection.effort,
        ultraMode = false,
    )
}

/**
 * 开关 Ultra。开启时强度跳到 Ultra 档对应的强度；只有在完全没有可选档位时返回 null（不会发生在界面可选档位上）。
 * 关闭时保留当前强度，用户随后可在拉条上另选。
 */
internal fun AgentChatUiState.withUltraModeSelected(
    enabled: Boolean,
    capabilities: ModelReasoningCapabilities?,
): AgentChatUiState? {
    if (!enabled) return copy(ultraMode = false)
    val selection = AgentUltraMode.normalize(reasoningEffort, ultraMode = true, capabilities = capabilities)
    if (!selection.ultraMode) return null
    return copy(
        thinkingEnabled = selection.effort.enablesReasoning,
        reasoningEffort = selection.effort,
        ultraMode = true,
    )
}

/** 有效模型变化后重新投影思考选择与可选档位；Ultra 保持并移到新模型的 Ultra 档。 */
internal fun AgentChatUiState.withReasoningCapabilities(
    capabilities: ModelReasoningCapabilities?,
): AgentChatUiState {
    val selection = AgentUltraMode.normalize(reasoningEffort, ultraMode, capabilities)
    return copy(
        thinkingEnabled = selection.effort.enablesReasoning,
        reasoningEffort = selection.effort,
        availableReasoningEfforts = AgentUltraMode.selectableEfforts(capabilities),
        ultraMode = selection.ultraMode,
    )
}
