package io.github.mangi.eta.agent.subagent

import java.util.concurrent.ConcurrentHashMap

/**
 * 运行中各 run 的子代理执行器索引，供界面经 Runtime 服务把某个前台子代理转到后台。
 * run 开始执行时登记、结束时注销；不在表里的 run 或已结束的子代理直接忽略请求。
 */
internal object SubagentBackgroundRegistry {
    private val executors = ConcurrentHashMap<String, SubagentExecutor>()

    fun register(runId: String, executor: SubagentExecutor) {
        if (runId.isNotBlank()) executors[runId] = executor
    }

    fun unregister(runId: String, executor: SubagentExecutor) {
        executors.remove(runId, executor)
    }

    /** 返回是否真的转到了后台；子代理已结束、已在后台或 run 不存在时为 false。 */
    fun moveToBackground(runId: String, toolCallId: String): Boolean {
        if (runId.isBlank() || toolCallId.isBlank()) return false
        return executors[runId]?.moveToBackground(toolCallId) == true
    }
}
