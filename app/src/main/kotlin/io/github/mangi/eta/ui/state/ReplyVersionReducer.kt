package io.github.mangi.eta.ui.state

import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentChatUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ReplyTail
import io.github.mangi.eta.ui.model.ReplyVersions
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.state.AgentConversationRevisionReducer.Boundary

/** 以用户消息为分叉点；展示后缀、完整记录与模型实际使用的上下文一起切换。 */
internal object ReplyVersionReducer {
    private fun capture(state: AgentChatUiState, boundary: Boundary): ReplyTail {
        val journal = state.journal.ifEmpty { state.history }
        return ReplyTail(
            messages = state.messages.drop(boundary.userMessageIndex + 1),
            journal = journal.drop(boundary.journalPrefix.size),
            compactedHistory = state.history.takeUnless { it == journal },
        )
    }

    private fun restore(
        state: AgentChatUiState,
        boundary: Boundary,
        tail: ReplyTail,
        versions: ReplyVersions<ReplyTail>,
    ): AgentChatUiState {
        val id = boundary.userMessage.id
        val journal = boundary.journalPrefix + tail.journal
        return state.copy(
            messages = state.messages.take(boundary.userMessageIndex + 1) + tail.messages,
            journal = journal,
            history = tail.compactedHistory ?: journal,
            replyVersions = if (versions.alternatives.isEmpty()) state.replyVersions - id
                else state.replyVersions + (id to versions),
        )
    }

    fun begin(state: AgentChatUiState, boundary: Boundary, runId: String): AgentChatUiState {
        val id = boundary.userMessage.id
        val old = state.replyVersions[id] ?: ReplyVersions<ReplyTail>()
        val tail = capture(state, boundary)
        // 首次请求失败后的重试没有旧答案，不创建空版本。
        if (tail.messages.takeWhile { it !is UserMessageUi }.none { it is AgentMessageUi }) return state
        val saved = old.alternatives.toMutableList().apply { add(old.selected, tail) }
        return state.copy(replyVersions = state.replyVersions + (id to old.copy(alternatives = saved, pendingRunId = runId)))
    }

    fun finish(state: AgentChatUiState, runId: String, success: Boolean): AgentChatUiState {
        val (id, versions) = state.replyVersions.entries.firstOrNull { it.value.pendingRunId == runId } ?: return state
        if (success) {
            val committed = versions.copy(selected = versions.alternatives.size, pendingRunId = null)
            return state.copy(replyVersions = state.replyVersions + (id to committed))
        }
        val boundary = AgentConversationRevisionReducer.boundary(state, id) ?: return state
        val remaining = versions.alternatives.toMutableList()
        val original = remaining.removeAt(versions.selected)
        val restored = restore(state, boundary, original, versions.copy(alternatives = remaining, pendingRunId = null))
        val notice = state.messages.lastOrNull() as? SystemNoticeMessageUi ?: return restored
        // 失败提示仍归属发起重试的那一轮，不能落到原有后续问题下面。
        val messages = restored.messages.toMutableList()
        val next = (boundary.userMessageIndex + 1 until messages.size).firstOrNull { messages[it] is UserMessageUi }
        messages.add(next ?: messages.size, notice)
        return restored.copy(messages = messages)
    }

    fun select(state: AgentChatUiState, messageId: String, index: Int): AgentChatUiState? {
        val boundary = AgentConversationRevisionReducer.boundary(state, messageId) ?: return null
        val versions = state.replyVersions[boundary.userMessage.id] ?: return null
        if (versions.pendingRunId != null || index == versions.selected || index !in 0..versions.alternatives.size) return null
        val all = versions.alternatives.toMutableList()
        all.add(versions.selected, capture(state, boundary))
        val target = all.removeAt(index)
        return restore(state, boundary, target, versions.copy(selected = index, alternatives = all))
    }

    /** 编辑原问题或删除轮次时也删除其不可再达的分支；翻页隐藏的更早轮次不受影响。 */
    fun prune(state: AgentChatUiState, from: Int): AgentChatUiState {
        if (state.replyVersions.isEmpty()) return state
        val versions = state.replyVersions.toMutableMap()
        val removed = ArrayDeque(state.messages.drop(from).filterIsInstance<UserMessageUi>())
        while (removed.isNotEmpty()) {
            versions.remove(removed.removeFirst().id)?.alternatives?.forEach { tail ->
                tail.messages.filterIsInstanceTo(removed)
            }
        }
        return state.copy(replyVersions = versions)
    }

    fun displayMessages(state: AgentChatUiState): List<AgentChatMessageUi> {
        if (state.replyVersions.isEmpty()) return state.messages
        val result = state.messages.toMutableList()
        var lastAnswer = -1
        for (i in result.indices.reversed()) {
            val message = result[i]
            if (message is AgentMessageUi && lastAnswer < 0) lastAnswer = i
            if (message !is UserMessageUi) continue
            val versions = state.replyVersions[message.id]
            if (lastAnswer >= 0 && versions != null && versions.pendingRunId == null) {
                result[lastAnswer] = (result[lastAnswer] as AgentMessageUi).copy(
                    selectedCandidate = versions.selected, candidateCount = versions.alternatives.size + 1,
                )
            }
            lastAnswer = -1
        }
        return result
    }
}
