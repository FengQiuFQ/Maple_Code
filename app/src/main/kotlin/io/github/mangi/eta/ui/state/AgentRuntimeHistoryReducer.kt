package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.AgentContextSnapshot
import io.github.mangi.eta.agent.model.AgentBackgroundResults
import io.github.mangi.eta.agent.model.AgentGoalContinuationStep
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.UserMessageUi

/** live result 与 outbox recovery 共用的 history 幂等提交点。 */
internal object AgentRuntimeHistoryReducer {
    data class Outcome(
        val state: AgentChatHomeUiState,
        val alreadyApplied: Boolean,
    )

    fun apply(
        state: AgentChatHomeUiState,
        runId: String,
        additions: List<AgentModelClient.ConversationMessage>,
        snapshot: AgentContextSnapshot? = null,
        retainPendingSupplements: Boolean = snapshot != null,
    ): Outcome {
        if (runId in state.appliedRuntimeRunIds) {
            return Outcome(state, alreadyApplied = true)
        }
        val validSnapshot = snapshot?.takeIf { it.operationId == runId }
        // 目标续跑与后台子代理结果消息也是运行内的 user 消息，但不是用户补充输入，不能抵掉排队中的补充指令。
        val consumedSupplements = maxOf(
            additions.count {
                it.role == "user" &&
                    !AgentGoalContinuationStep.isMessageId(it.messageId) &&
                    !UserQuestion.isAnswerMessageId(it.messageId) &&
                    !AgentBackgroundResults.isMessageId(it.messageId)
            },
            validSnapshot?.consumedSupplementCount ?: 0,
        )
        val pendingSupplements = if (!retainPendingSupplements) emptyList() else state.messages.filterIsInstance<UserMessageUi>()
            .filter { it.id.startsWith("user-$runId-supplement-") }
            .sortedBy { it.id.substringAfterLast('-').toIntOrNull() ?: 0 }
            .drop(consumedSupplements)
            .map { it.toHistoryMessage() }
        // 回答回执可能先于工具批次落盘；取消或进程重建仍保留用户已经确认发送的消息。
        val recordedIds = (additions + validSnapshot?.messages.orEmpty()).mapTo(hashSetOf()) { it.messageId }
        val pendingAnswers = state.messages.filterIsInstance<UserMessageUi>()
            .filter { it.id.startsWith("user-$runId-question-") && it.id !in recordedIds }
            .map { it.toHistoryMessage() }
        val pendingIds = (pendingSupplements + pendingAnswers).mapTo(hashSetOf()) { it.messageId }
        val pendingInputs = state.messages.filterIsInstance<UserMessageUi>().filter { it.id in pendingIds }
            .map { it.toHistoryMessage() }
        val history = if (validSnapshot != null) {
            val currentTurns = state.history.sumOf { it.compactedUserTurns + if (it.role == "user") 1 else 0 }
            val extra = (currentTurns - validSnapshot.consumedUserTurns).coerceAtLeast(0)
            val users = state.history.indices.filter { state.history[it].role == "user" }
            val laterHistory = if (extra > 0) state.history.drop(users.takeLast(extra).first()) else emptyList()
            // 快照与 transcript 独立落盘；崩溃时仍须接上快照之后已完成的批次。
            val covered = validSnapshot.consumedTranscriptMessages ?: additions.size
            require(covered in 0..additions.size || additions.isEmpty()) { "Invalid context transcript boundary" }
            validSnapshot.messages + additions.drop(covered) + laterHistory + pendingInputs
        } else state.history + additions + pendingInputs
        return Outcome(
            state = state.copy(
                journal = state.journal.ifEmpty { state.history } + additions + pendingInputs,
                history = history,
                appliedRuntimeRunIds = state.appliedRuntimeRunIds + runId,
            ),
            alreadyApplied = false,
        )
    }

    fun wasApplied(state: AgentChatHomeUiState, runId: String): Boolean =
        runId in state.appliedRuntimeRunIds

    private fun UserMessageUi.toHistoryMessage(): AgentModelClient.ConversationMessage =
        userHistoryMessage(id, content, images)

    internal fun userHistoryMessage(id: String, text: String, images: List<String>): AgentModelClient.ConversationMessage {
        val modelImages = images.mapNotNull { reference ->
            val isRemote = reference.startsWith("https://", ignoreCase = true) ||
                reference.startsWith("http://", ignoreCase = true)
            val isDataImage = reference.startsWith("data:image/", ignoreCase = true)
            if (!isRemote && !isDataImage) return@mapNotNull null
            AgentModelClient.ModelImage(
                reference = reference,
                mimeType = if (isDataImage) reference.substringAfter("data:").substringBefore(';') else "image/jpeg",
                bytes = reference.length,
                source = reference,
            )
        }
        return AgentModelClient.buildUserHistoryMessage(text, modelImages).copy(messageId = id)
    }

}
