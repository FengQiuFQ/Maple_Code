package io.github.mangi.eta.agent.model

/**
 * 目标模式的续跑决策。模型自然结束一轮（没有工具调用）后，Agent loop 在关闭补充指令入口之前询问它：
 * 返回续跑消息时追加为一条运行内用户消息并继续下一轮；返回 null 时本次运行照常结束。
 */
internal interface AgentGoalContinuation {
    /** [turnToolNames] 是这一目标回合（上一条用户或续跑消息之后）实际调用过的工具名。 */
    fun next(turnToolNames: List<String>): AgentGoalContinuationStep?
}

internal data class AgentGoalContinuationStep(
    /** 本次运行内的续跑序号，从 1 开始。 */
    val turn: Int,
    val prompt: String,
) {
    companion object {
        private val messageIdPattern = Regex("^user-.+-goal-\\d+$")

        fun messageId(operationId: String, turn: Int): String = "user-$operationId-goal-$turn"

        /** 续跑消息是运行内的系统消息，不是用户补充输入，统计已消费的补充指令时要排除。 */
        fun isMessageId(messageId: String): Boolean = messageIdPattern.matches(messageId)
    }
}
