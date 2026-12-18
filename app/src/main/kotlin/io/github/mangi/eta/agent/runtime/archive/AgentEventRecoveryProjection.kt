package io.github.mangi.eta.agent.runtime.archive

import io.github.mangi.eta.agent.runtime.ipc.AgentEvent

/** 参数正文不进入归档；只保留接收量，让重连后的界面继续显示真实进度。 */
internal fun AgentEvent.replayProjection(): AgentEvent? = when (this) {
    is AgentEvent.AssistantBlockDelta ->
        if (kind == AgentEvent.AssistantBlockKind.TOOL_CALL) copy(delta = "") else this
    else -> this
}

/** GUI 所有权与 Subagent 中间进度只在当前进程有效；保留活动 run 的重连回放。 */
internal fun AgentEvent.recoveryProjection(): AgentEvent? = when (this) {
    is AgentEvent.GuiControlChanged,
    is AgentEvent.SubagentProgress,
    -> null
    else -> replayProjection()
}
