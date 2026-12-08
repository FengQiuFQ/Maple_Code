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
 * Ultra 模式的全部判定集中在这里：界面、状态层与 run 构建读同一套规则，
 * 不存在“只改了胶囊外观”的状态。
 *
 * - 只有模型存在高于 Default 的真实档位时才提供 Ultra；
 * - 开启时思考强度取模型可选档中的最高档；
 * - 选择其他任何一档即关闭 Ultra；
 * - 切到没有更高档位的模型时 Ultra 自动关闭，强度按原有 normalize 回落。
 */
internal object AgentUltraMode {
    /**
     * Ultra 与思考档位共用 reasoning_effort 一列保存，避免为一个布尔值迁移会话表：
     * 关闭时写入原样的 wireValue，旧版本归档与新版本读出完全一致；开启时追加此后缀。
     */
    const val STORED_SUFFIX = "+ultra"

    fun isOffered(efforts: List<ReasoningEffort>): Boolean = peakEffort(efforts) != null

    /** 高于 Default 的最高档；没有真实档位时为 null。 */
    fun peakEffort(efforts: List<ReasoningEffort>): ReasoningEffort? =
        efforts.filter { it.rank > ReasoningEffort.DEFAULT.rank }.maxByOrNull { it.rank }

    /** 按模型能力收敛选择：Ultra 仍可用时强度取最高档；不可用时关闭 Ultra，强度走模型自己的 normalize。 */
    fun normalize(
        effort: ReasoningEffort,
        ultraMode: Boolean,
        capabilities: ModelReasoningCapabilities?,
    ): ReasoningSelection {
        if (ultraMode) {
            peakEffort(capabilities?.selectableEfforts.orEmpty())?.let { peak ->
                return ReasoningSelection(peak, ultraMode = true)
            }
        }
        return ReasoningSelection(
            effort = capabilities?.normalize(effort) ?: ReasoningEffort.OFF,
            ultraMode = false,
        )
    }

    /** 拉条档位：原有可选档按原顺序排列，Ultra 可用时追加在最后。 */
    fun thinkingStops(options: List<ReasoningEffort>): List<ThinkingStop> = buildList {
        options.forEach { add(ThinkingStop(it, ultra = false)) }
        peakEffort(options)?.let { add(ThinkingStop(it, ultra = true)) }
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
 * 开关 Ultra。开启时强度跳到模型最高档；模型不提供 Ultra 时返回 null，调用方保持原状态。
 * 关闭时保留当前强度（即最高档），用户随后可在拉条上另选。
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

/** 有效模型变化后重新投影思考选择与可选档位；新模型没有更高档位时 Ultra 关闭。 */
internal fun AgentChatUiState.withReasoningCapabilities(
    capabilities: ModelReasoningCapabilities?,
): AgentChatUiState {
    val selection = AgentUltraMode.normalize(reasoningEffort, ultraMode, capabilities)
    return copy(
        thinkingEnabled = selection.effort.enablesReasoning,
        reasoningEffort = selection.effort,
        availableReasoningEfforts = capabilities?.selectableEfforts.orEmpty(),
        ultraMode = selection.ultraMode,
    )
}
