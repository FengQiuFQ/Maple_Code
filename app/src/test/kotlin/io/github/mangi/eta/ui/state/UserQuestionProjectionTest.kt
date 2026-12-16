package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.agent.question.questionFixture
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.components.chat.AgentTimelineEntry
import io.github.mangi.eta.ui.components.chat.toTimelineEntries
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentChatUiState
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserMessageUi
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserQuestionProjectionTest {
    private val question = questionFixture()
    private val snapshot = UserQuestionSnapshot(question, question.answer(listOf("web"), "保存到手机"))
    private val started = AgentEvent.ToolStarted(1, "call-choice", UserQuestion.TOOL_NAME, "",
        AgentTraceFormatter().displayCommand(AgentModelClient.ToolCall("call-choice", UserQuestion.TOOL_NAME,
            UserQuestion.json.encodeToString(question))))
    private val finished = AgentEvent.ToolFinished(1, "call-choice", UserQuestion.TOOL_NAME, "ok=true", 0, 0, true, snapshot.encode())

    @Test
    fun questionIsAStandaloneTimelineCardAndConfirmationCreatesOneRealUserBubble() {
        val projector = AgentRunMessageProjector { 1_000L }
        val pending = projector.applyEvent("run", started, emptyList())
        assertNull(UserQuestionSnapshot.decode((pending.single() as ToolActivityMessageUi).command)!!.answer)
        assertTrue(pending.toTimelineEntries().single() is AgentTimelineEntry.Message)
        val completed = projector.applyEvent("run", finished, pending)
        assertEquals(ToolActivityStatusUi.Success, (completed.first() as ToolActivityMessageUi).status)
        assertEquals(UserQuestion.answerMessageId("run", "call-choice"), (completed.last() as UserMessageUi).id)
        assertEquals(snapshot.answer!!.message, (completed.last() as UserMessageUi).content)
        assertEquals(completed, projector.applyEvent("run", finished, completed))
    }

    @Test
    fun eventReplayRestoresTheAnswerAtTheSamePositionWithoutDuplication() {
        val projector = AgentRunMessageProjector { 1_000L }
        val initial = listOf<AgentChatMessageUi>(UserMessageUi("initial", "设计工具"))
        val completed = projector.applyEvent("run", finished, projector.applyEvent("run", started, initial))
        val reset = projector.resetForReplay("run", completed, replayQuestionCallIds = setOf("call-choice"))
        val replayed = projector.applyEvent("run", finished, projector.applyEvent("run", started, reset))
        assertEquals(completed, replayed)
        assertEquals(1, replayed.filterIsInstance<UserMessageUi>().count { it.id == UserQuestion.answerMessageId("run", "call-choice") })
    }

    @Test
    fun stoppedUnansweredQuestionBecomesReadOnlyWithoutInventingAnAnswer() {
        val projector = AgentRunMessageProjector { 1_000L }
        val stopped = projector.finalizeRun("run", projector.applyEvent("run", started, emptyList()))
        val card = stopped.single() as ToolActivityMessageUi
        assertFalse(card.status == ToolActivityStatusUi.Running)
        assertNull(UserQuestionSnapshot.decode(card.command)!!.answer)
        assertTrue(stopped.none { it is UserMessageUi })
    }

    @Test
    fun confirmedQuestionDoesNotConsumeAPendingSteeringMessage() {
        val answerId = UserQuestion.answerMessageId("run", "call-choice")
        val state = AgentChatUiState(
            messages = listOf(UserMessageUi(answerId, snapshot.answer!!.message), UserMessageUi("user-run-supplement-1", "继续核对")),
            input = "", isStreaming = false, thinkingEnabled = false,
        )
        val answerMessage = AgentModelClient.buildUserHistoryMessage(snapshot.answer!!.message, emptyList()).copy(messageId = answerId)
        val outcome = AgentRuntimeHistoryReducer.apply(state, "run", listOf(answerMessage), retainPendingSupplements = true)
        assertEquals(listOf(answerId, "user-run-supplement-1"), outcome.state.history.map { it.messageId })
    }

    @Test
    fun acknowledgedAnswerSurvivesCancellationBeforeToolBatchCheckpoint() {
        val answerId = UserQuestion.answerMessageId("run", "call-choice")
        val state = AgentChatUiState(messages = listOf(UserMessageUi(answerId, snapshot.answer!!.message)),
            input = "", isStreaming = false, thinkingEnabled = false)
        val recovered = AgentRuntimeHistoryReducer.apply(state, "run", emptyList()).state
        assertEquals(answerId, recovered.history.single().messageId)
        assertEquals(snapshot.answer!!.message, recovered.journal.single().content)
    }
}
