package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionSnapshot
import io.github.mangi.eta.agent.question.multipleQuestionsFixture
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.components.chat.AgentTimelineEntry
import io.github.mangi.eta.ui.components.chat.toTimelineEntries
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentChatUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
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
    private val question = multipleQuestionsFixture()
    private val snapshot = UserQuestionSnapshot(question, question.answer(listOf(
        question.questions[0].answer(listOf("web"), "保存到手机"), question.questions[1].answer(listOf("offline"), ""),
    )), answeredAtMillis = 1_798_000_123_456L)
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
        assertEquals(snapshot.answeredAtMillis, (completed.last() as UserMessageUi).sentAtMillis)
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

    @Test
    fun questionGroupsStayBetweenSurroundingTextAndRemainSeparateFromWorkProcess() {
        val projector = AgentRunMessageProjector { 1_000L }
        val before = AgentMessageUi("assistant-before", "我先确认技术路线。")
        val between = AgentMessageUi("assistant-between", "路线已确定，现在确认功能。")
        val after = AgentMessageUi("assistant-after", "按这些答案开始实现。")
        var messages = projector.applyEvent("run", started, listOf(before))
        messages = projector.applyEvent("run", finished, messages) + between
        val secondStarted = started.copy(round = 2, toolCallId = "call-next")
        val secondFinished = finished.copy(round = 2, toolCallId = "call-next")
        messages = projector.applyEvent("run", secondFinished, projector.applyEvent("run", secondStarted, messages)) + after
        val entries = messages.toTimelineEntries()
        assertTrue(entries.all { it is AgentTimelineEntry.Message })
        assertEquals(listOf(
            before.id, "run-tool-1-call-choice", UserQuestion.answerMessageId("run", "call-choice"),
            between.id, "run-tool-2-call-next", UserQuestion.answerMessageId("run", "call-next"), after.id,
        ), entries.map { (it as AgentTimelineEntry.Message).message.id })
        assertEquals(messages, projector.applyEvent("run", finished, messages))
        assertEquals(messages, projector.applyEvent("run", secondFinished, messages))
    }

    @Test
    fun streamedQuestionBlockIsReplacedInPlaceEvenWhenMoreTextHasAlreadyArrived() {
        val projector = AgentRunMessageProjector { 1_000L }
        var messages = emptyList<AgentChatMessageUi>()
        fun event(event: AgentEvent) { messages = projector.applyEvent("run", event, messages) }
        fun textBlock(index: Int, text: String) {
            event(AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.TEXT, index))
            event(AgentEvent.AssistantBlockDelta(1, AgentEvent.AssistantBlockKind.TEXT, index, text.length, text))
            event(AgentEvent.AssistantBlockEnd(1, AgentEvent.AssistantBlockKind.TEXT, index, contentChars = text.length))
        }
        textBlock(0, "提问前的正文")
        event(AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-choice", UserQuestion.TOOL_NAME))
        event(AgentEvent.AssistantBlockEnd(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-choice", UserQuestion.TOOL_NAME,
            contentChars = UserQuestion.json.encodeToString(question).length))
        textBlock(2, "提问后的说明")
        event(started)
        assertEquals("提问前的正文", (messages[0] as AgentMessageUi).content)
        assertEquals(UserQuestion.TOOL_NAME, (messages[1] as ToolActivityMessageUi).toolName)
        assertEquals("提问后的说明", (messages[2] as AgentMessageUi).content)
        assertTrue(messages.toTimelineEntries().all { it is AgentTimelineEntry.Message })
        event(finished)
        assertEquals(UserQuestion.answerMessageId("run", "call-choice"), (messages[2] as UserMessageUi).id)
        assertEquals("提问后的说明", (messages[3] as AgentMessageUi).content)
        assertEquals(1, messages.filterIsInstance<UserMessageUi>().size)
    }
}
