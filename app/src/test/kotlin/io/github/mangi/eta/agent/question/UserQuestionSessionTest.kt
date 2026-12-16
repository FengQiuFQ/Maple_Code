package io.github.mangi.eta.agent.question

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UserQuestionSessionTest {
    @Test
    fun questionBlocksUntilConfirmationAndRetryReturnsTheSameAnswer() = withSession { session, controller, workers ->
        val call = call()
        val result = workers.submit<AgentModelClient.ToolResult> { session.execute(call) }
        awaitPending(session)
        assertFalse(result.isDone)
        assertEquals(QuestionAnswerStatus.InvalidAnswer, session.submit(call.id, emptyList(), "").status)
        assertFalse(result.isDone)
        val accepted = session.submit(call.id, listOf("web"), "离线运行")
        assertEquals(QuestionAnswerStatus.Accepted, accepted.status)
        val output = result.get(3, TimeUnit.SECONDS)
        assertEquals(accepted.snapshot, UserQuestionSnapshot.decode(output.command))
        assertEquals(accepted.snapshot!!.resultJson(), output.content)
        assertEquals(accepted, session.submit(call.id, listOf("web"), "离线运行"))
        assertEquals(QuestionAnswerStatus.AlreadyAnswered, session.submit(call.id, listOf("native"), "").status)
        assertEquals(output, session.execute(call))
        assertFalse(session.hasPending)
        assertFalse(controller.isCancelled)
    }

    @Test
    fun cancellationUnblocksWaitingAndRejectsLateAnswers() = withSession { session, controller, workers ->
        val result = workers.submit<AgentModelClient.ToolResult> { session.execute(call()) }
        awaitPending(session)
        controller.cancel()
        val thrown = assertThrows(ExecutionException::class.java) { result.get(3, TimeUnit.SECONDS) }
        assertTrue(thrown.cause is AgentRunCancelledException)
        assertFalse(session.hasPending)
        assertEquals(QuestionAnswerStatus.NotPending, session.submit("question-1", listOf("web"), "").status)
    }

    @Test
    fun separateRunsDoNotShareAnswersEvenWithTheSameCallId() = withSession { first, _, workers ->
        val otherController = AgentRunController()
        val second = otherController.userQuestions
        try {
            val a = workers.submit<AgentModelClient.ToolResult> { first.execute(call()) }
            val b = workers.submit<AgentModelClient.ToolResult> { second.execute(call()) }
            awaitPending(first)
            awaitPending(second)
            assertEquals(QuestionAnswerStatus.NotPending, first.submit("other-call", listOf("web"), "").status)
            first.submit("question-1", listOf("web"), "")
            assertFalse(b.isDone)
            second.submit("question-1", listOf("native"), "")
            assertEquals(listOf("web"), UserQuestionSnapshot.decode(a.get(3, TimeUnit.SECONDS).command)!!.answer!!.selectedOptionIds)
            assertEquals(listOf("native"), UserQuestionSnapshot.decode(b.get(3, TimeUnit.SECONDS).command)!!.answer!!.selectedOptionIds)
        } finally { otherController.cancel() }
    }

    @Test
    fun competingConfirmationsCommitExactlyOneAnswer() = withSession { session, _, workers ->
        val result = workers.submit<AgentModelClient.ToolResult> { session.execute(call()) }
        awaitPending(session)
        val a = workers.submit<QuestionAnswerReceipt> { session.submit("question-1", listOf("web"), "") }
        val b = workers.submit<QuestionAnswerReceipt> { session.submit("question-1", listOf("native"), "") }
        val receipts = listOf(a.get(3, TimeUnit.SECONDS), b.get(3, TimeUnit.SECONDS))
        assertEquals(setOf(QuestionAnswerStatus.Accepted, QuestionAnswerStatus.AlreadyAnswered), receipts.map { it.status }.toSet())
        assertEquals(1, receipts.map { it.snapshot }.distinct().size)
        assertEquals(receipts.first().snapshot, UserQuestionSnapshot.decode(result.get(3, TimeUnit.SECONDS).command))
    }

    private fun call() = AgentModelClient.ToolCall("question-1", UserQuestion.TOOL_NAME,
        UserQuestion.json.encodeToString(questionFixture()))

    private fun awaitPending(session: UserQuestionSession) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (!session.hasPending && System.nanoTime() < deadline) Thread.sleep(1)
        assertTrue("Question must enter the pending state", session.hasPending)
    }

    private fun withSession(block: (UserQuestionSession, AgentRunController, java.util.concurrent.ExecutorService) -> Unit) {
        val controller = AgentRunController()
        val workers = Executors.newFixedThreadPool(3)
        try { block(controller.userQuestions, controller, workers) }
        finally { controller.cancel(); workers.shutdownNow() }
    }
}
