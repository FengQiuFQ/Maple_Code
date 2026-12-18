package io.github.mangi.eta.agent.question

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import java.util.concurrent.CountDownLatch

/** 一次 Runtime run 内的问答。等待只占工作线程，取消通过原有 controller 立即唤醒。 */
internal class UserQuestionSession(private val controller: AgentRunController) {
    private class Entry(val request: UserQuestionnaire) {
        val ready = CountDownLatch(1)
        var answer: UserQuestionAnswer? = null
        var answeredAtMillis: Long = 0L
    }

    private val lock = Any()
    private val entries = mutableMapOf<String, Entry>()
    private var pendingId: String? = null

    val hasPending: Boolean get() = synchronized(lock) { pendingId != null }

    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        require(call.name == UserQuestion.TOOL_NAME && call.id.isNotBlank()) { "Invalid question invocation" }
        val request = UserQuestionnaire.fromArguments(call.argumentsJson)
        controller.throwIfCancelled()
        val entry = synchronized(lock) {
            if (controller.isCancelled) throw AgentRunCancelledException()
            entries[call.id]?.also { require(it.request == request) { "Question invocation changed" } }
                ?: Entry(request).also {
                    check(pendingId == null) { "Another question is pending" }
                    entries[call.id] = it
                    pendingId = call.id
                }
        }
        val cancellation = controller.register(entry.ready::countDown)
        try {
            entry.ready.await()
            controller.throwIfCancelled()
            val snapshot = synchronized(lock) {
                UserQuestionSnapshot(entry.request, checkNotNull(entry.answer), entry.answeredAtMillis)
            }
            return AgentModelClient.ToolResult(content = snapshot.resultJson(), command = snapshot.encode())
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw AgentRunCancelledException()
        } finally {
            cancellation.close()
            synchronized(lock) {
                if (pendingId == call.id) pendingId = null
                if (entry.answer == null) entries.remove(call.id)
            }
        }
    }

    fun submit(toolCallId: String, replies: List<UserQuestionReply>): QuestionAnswerReceipt =
        synchronized(lock) {
            if (controller.isCancelled) return QuestionAnswerReceipt(QuestionAnswerStatus.NotPending)
            val entry = entries[toolCallId] ?: return QuestionAnswerReceipt(QuestionAnswerStatus.NotPending)
            val answer = runCatching { entry.request.answer(replies) }.getOrNull()
                ?: return QuestionAnswerReceipt(QuestionAnswerStatus.InvalidAnswer)
            val previous = entry.answer
            if (previous != null) {
                return QuestionAnswerReceipt(
                    if (previous == answer) QuestionAnswerStatus.Accepted else QuestionAnswerStatus.AlreadyAnswered,
                    UserQuestionSnapshot(entry.request, previous, entry.answeredAtMillis),
                )
            }
            if (pendingId != toolCallId) return QuestionAnswerReceipt(QuestionAnswerStatus.NotPending)
            entry.answer = answer
            entry.answeredAtMillis = System.currentTimeMillis()
            pendingId = null
            entry.ready.countDown()
            QuestionAnswerReceipt(QuestionAnswerStatus.Accepted, UserQuestionSnapshot(entry.request, answer, entry.answeredAtMillis))
        }
}
