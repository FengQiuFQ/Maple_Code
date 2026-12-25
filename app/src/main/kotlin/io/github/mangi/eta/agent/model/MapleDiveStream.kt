package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient.ToolCall
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.phone.MapleDivePlan
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent

/** 每次请求独立。流式阶段只准备数据，不读屏、不占操作权、不触发确认或执行。 */
internal class MapleDiveStream {
    private var prepared: MapleDivePlan.Prepared? = null
    private var thinking: AgentEvent.AssistantBlockDelta? = null
    private val buffered = StringBuilder()
    private var lastSentMs = 0L
    var skippedDeltas = 0
        private set

    fun reset() {
        prepared = null
        thinking = null
        buffered.setLength(0)
        skippedDeltas = 0
    }

    /** 首片和正文立即交付；同块推理合并后再进入归档、Binder 和主线程。模型上下文不变。 */
    fun publish(event: AgentEvent, nowMs: Long, emit: (AgentEvent) -> Unit) {
        val current = thinking
        val delta = (event as? AgentEvent.AssistantBlockDelta)?.takeIf {
            it.kind == AgentEvent.AssistantBlockKind.THINKING
        }
        if (delta == null || current == null || current.index != delta.index || current.round != delta.round) {
            flush(emit)
            thinking = delta
            lastSentMs = nowMs
            emit(event)
            return
        }
        buffered.append(delta.delta)
        if (nowMs - lastSentMs >= 48 || buffered.length >= 256) {
            flush(emit)
            lastSentMs = nowMs
        }
    }

    fun flush(emit: (AgentEvent) -> Unit) {
        if (buffered.isEmpty()) return
        val event = checkNotNull(thinking).copy(deltaChars = buffered.length, delta = buffered.toString())
        buffered.setLength(0)
        emit(event)
    }

    fun skipDelta() {
        skippedDeltas++
    }

    fun endTool(round: Int, event: ProviderEvent.BlockEnd) {
        if (event.name == MapleDivePlan.NAME) {
            prepared = if (event.discarded || event.blockId.isNullOrBlank()) null
                else MapleDivePlan.prepare(round, event.blockId, event.content)
        }
    }

    fun bind(round: Int, calls: List<ToolCall>): List<ToolCall> {
        val call = calls.singleOrNull() ?: return calls
        val cached = prepared ?: return calls
        if (!cached.matches(round, call)) return calls
        return listOf(call.copy(preparedPlan = cached))
    }
}
