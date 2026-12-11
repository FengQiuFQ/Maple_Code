package io.github.mangi.eta.agent.goal

/**
 * 单个会话的目标与任务列表存取。Runtime 的工具执行与续跑判断只依赖这个接口，
 * 持久化实现见 `ConversationTaskRepository`。
 */
internal interface ConversationTaskStore {
    fun read(): ConversationTaskState

    /** 原子地读取—变换—写回；返回写回后的状态。变换结果与原状态相同时不写盘。 */
    fun update(transform: (ConversationTaskState) -> ConversationTaskState): ConversationTaskState
}
