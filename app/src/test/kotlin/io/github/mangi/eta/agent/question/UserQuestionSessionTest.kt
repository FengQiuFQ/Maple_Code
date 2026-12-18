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
        assertEquals(QuestionAnswerStatus.InvalidAnswer, session.submit(call.id, emptyList()).status)
        assertFalse(result.isDone)
        val accepted = session.submit(call.id, replies("web", "离线运行"))
        assertEquals(QuestionAnswerStatus.Accepted, accepted.status)
        assertTrue(requireNotNull(accepted.snapshot).answeredAtMillis > 0L)
        val output = result.get(3, TimeUnit.SECONDS)
        assertEquals(accepted.snapshot, UserQuestionSnapshot.decode(output.command))
        assertEquals(accepted.snapshot!!.resultJson(), output.content)
        assertEquals(accepted, session.submit(call.id, replies("web", "离线运行")))
        assertEquals(QuestionAnswerStatus.AlreadyAnswered, session.submit(call.id, replies("native")).status)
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
        assertEquals(QuestionAnswerStatus.NotPending, session.submit("question-1", replies("web")).status)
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
            assertEquals(QuestionAnswerStatus.NotPending, first.submit("other-call", replies("web")).status)
            first.submit("question-1", replies("web"))
            assertFalse(b.isDone)
            second.submit("question-1", replies("native"))
            assertEquals(listOf("web"), UserQuestionSnapshot.decode(a.get(3, TimeUnit.SECONDS).command)!!.answer!!.answers.single().selectedOptionIds)
            assertEquals(listOf("native"), UserQuestionSnapshot.decode(b.get(3, TimeUnit.SECONDS).command)!!.answer!!.answers.single().selectedOptionIds)
        } finally { otherController.cancel() }
    }

    @Test
    fun competingConfirmationsCommitExactlyOneAnswer() = withSession { session, _, workers ->
        val result = workers.submit<AgentModelClient.ToolResult> { session.execute(call()) }
        awaitPending(session)
        val a = workers.submit<QuestionAnswerReceipt> { session.submit("question-1", replies("web")) }
        val b = workers.submit<QuestionAnswerReceipt> { session.submit("question-1", replies("native")) }
        val receipts = listOf(a.get(3, TimeUnit.SECONDS), b.get(3, TimeUnit.SECONDS))
        assertEquals(setOf(QuestionAnswerStatus.Accepted, QuestionAnswerStatus.AlreadyAnswered), receipts.map { it.status }.toSet())
        assertEquals(1, receipts.map { it.snapshot }.distinct().size)
        assertEquals(receipts.first().snapshot, UserQuestionSnapshot.decode(result.get(3, TimeUnit.SECONDS).command))
    }

    @Test
    fun partialBatchNeverUnblocksAndCompleteBatchIsOneAtomicIdempotentAnswer() = withSession { session, _, workers ->
        val request = multipleQuestionsFixture()
        val call = call(request)
        val result = workers.submit<AgentModelClient.ToolResult> { session.execute(call) }
        awaitPending(session)
        val first = request.questions[0].answer(listOf("web"), "最后一个字🍁")
        val second = request.questions[1].answer(listOf("sync", "offline"), "")
        assertEquals(QuestionAnswerStatus.InvalidAnswer, session.submit(call.id, listOf(first)).status)
        assertEquals(QuestionAnswerStatus.InvalidAnswer, session.submit(call.id, listOf(first, first)).status)
        assertTrue(session.hasPending)
        assertFalse(result.isDone)
        val accepted = session.submit(call.id, listOf(second, first))
        assertEquals(QuestionAnswerStatus.Accepted, accepted.status)
        assertEquals(accepted, session.submit(call.id, listOf(first, second)))
        val output = result.get(3, TimeUnit.SECONDS)
        assertEquals(accepted.snapshot, UserQuestionSnapshot.decode(output.command))
        val changed = session.submit(call.id, listOf(first.copy(selectedOptionIds = listOf("native")), second))
        assertEquals(QuestionAnswerStatus.AlreadyAnswered, changed.status)
        assertEquals(accepted.snapshot, changed.snapshot)
        assertEquals(listOf("platform", "features"), accepted.snapshot!!.answer!!.answers.map { it.questionId })
        assertEquals(output, session.execute(call))
    }

    @Test
    fun laterQuestionGroupInSameRunStartsWithNoInheritedAnswers() = withSession { session, _, workers ->
        val first = workers.submit<AgentModelClient.ToolResult> { session.execute(call()) }
        awaitPending(session)
        session.submit("question-1", replies("web"))
        first.get(3, TimeUnit.SECONDS)
        val request = multipleQuestionsFixture()
        val second = workers.submit<AgentModelClient.ToolResult> { session.execute(call(request).copy(id = "question-2")) }
        awaitPending(session)
        assertFalse(second.isDone)
        assertEquals(QuestionAnswerStatus.InvalidAnswer, session.submit("question-2", emptyList()).status)
        val answers = listOf(request.questions[0].answer(emptyList(), "我自己的路线"), request.questions[1].answer(listOf("offline"), ""))
        val accepted = session.submit("question-2", answers)
        assertEquals(accepted.snapshot, UserQuestionSnapshot.decode(second.get(3, TimeUnit.SECONDS).command))
        assertFalse(accepted.snapshot!!.answer!!.message.contains("选择 PWA"))
    }

    private fun replies(option: String, customText: String = "") = listOf(questionFixture().answer(listOf(option), customText))

    private fun call(request: UserQuestionnaire = questionnaireFixture()) = AgentModelClient.ToolCall("question-1", UserQuestion.TOOL_NAME,
        UserQuestion.json.encodeToString(request))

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
