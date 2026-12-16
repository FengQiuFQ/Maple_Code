package io.github.mangi.eta.agent.question

import android.app.Application
import android.os.Parcel
import io.github.mangi.eta.agent.model.catalog.AgentQuestionToolCatalog
import io.github.mangi.eta.agent.runtime.AgentRuntimeRunExecutor
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentEventJsonCodec
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class UserQuestionWireTest {
    @Test
    fun answerTransportKeepsRunConversationCallAndSelectedIds() {
        val questionnaire = multipleQuestionsFixture()
        val answers = listOf(questionnaire.questions[0].answer(listOf("web"), "补充说明"),
            questionnaire.questions[1].answer(listOf("offline", "sync"), ""))
        val request = AgentRuntimeWire.QuestionAnswerRequest("run-a", "conversation-a", "question-1", answers)
        assertEquals(request, AgentRuntimeWire.questionAnswerFromBundle(AgentRuntimeWire.questionAnswerBundle(request)))
        val receipt = QuestionAnswerReceipt(QuestionAnswerStatus.Accepted,
            UserQuestionSnapshot(questionnaire, questionnaire.answer(answers)))
        val response = AgentRuntimeWire.questionAnswerResponseBundle(request.runId, request.toolCallId, receipt)
        assertEquals(request.runId, AgentRuntimeWire.runIdFromBundle(response))
        assertEquals(request.toolCallId, AgentRuntimeWire.toolCallIdFromBundle(response))
        assertEquals(receipt, AgentRuntimeWire.questionAnswerReceiptFromBundle(response))
    }

    @Test
    fun largeMultiSelectSnapshotsSurviveIpcAndDurableEventReplay() {
        val question = questionFixture(multiSelect = true).copy(options = (1..8).map { index ->
            UserQuestionOption("option-$index", "选项 $index", "答案$index".repeat(900), "说明$index")
        })
        question.validate()
        val request = UserQuestionnaire(listOf(question))
        val snapshot = UserQuestionSnapshot(request, request.answer(listOf(question.answer(question.options.map { it.id }, "额外的说明"))))
        assertTrue(snapshot.encode().length > 16_000)
        val event = AgentEvent.ToolFinished(3, "call", UserQuestion.TOOL_NAME, "ok=true", 0, 0, true, snapshot.encode())
        assertEquals(event, AgentRuntimeWire.eventFromBundle(AgentRuntimeWire.eventToBundle(event)))
        assertEquals(event, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(event)))
        val pending = AgentEvent.ToolStarted(3, "call", UserQuestion.TOOL_NAME, "", UserQuestionSnapshot(request).encode())
        assertEquals(pending, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(pending)))
    }

    @Test
    fun batchedEscapedCustomAnswersFitWithinOneBoundedBinderReply() {
        val first = questionFixture(multiSelect = true).copy(options = (1..8).map { index ->
            UserQuestionOption("option-$index", "Option $index", "m".repeat(4_000), "d".repeat(1_000))
        })
        val second = questionFixture().copy(id = "second")
        val request = UserQuestionnaire(listOf(first, second))
        request.validate()
        val custom = "Start" + "\u0001".repeat(3_990) + "End"
        val answer = request.answer(listOf(first.answer(first.options.map { it.id }, custom), second.answer(listOf("web"), custom)))
        val snapshot = UserQuestionSnapshot(request, answer)
        val receipt = QuestionAnswerReceipt(QuestionAnswerStatus.Accepted, snapshot)
        val response = AgentRuntimeWire.questionAnswerResponseBundle("run", "call", receipt)
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(response)
            assertTrue("A whole questionnaire reply must stay below 512 KiB", parcel.dataSize() < 512 * 1024)
        } finally { parcel.recycle() }
        assertEquals(receipt, AgentRuntimeWire.questionAnswerReceiptFromBundle(response))
        val event = AgentEvent.ToolFinished(1, "call", UserQuestion.TOOL_NAME, "ok=true", 0, 0, true, snapshot.encode())
        assertEquals(event, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(event)))
    }

    @Test
    fun questionsAreOnlyAddedToInteractiveRunCatalogsAndRespectToolSwitch() {
        fun catalog(interactive: Boolean, enabled: Boolean = true) = AgentRuntimeRunExecutor.buildRunTools(
            mcpTools = JSONArray(), subagentAllowed = false, includeHistoryTool = false,
            includeCharacterMemoryTools = false, includeQuestionTool = interactive, isToolEnabled = { enabled },
        )
        assertEquals(0, catalog(false).length())
        assertEquals(0, catalog(true, enabled = false).length())
        val function = catalog(true).getJSONObject(0).getJSONObject("function")
        assertEquals(UserQuestion.TOOL_NAME, function.getString("name"))
        assertEquals(AgentQuestionToolCatalog.schema().getJSONObject("function").toString(), function.toString())
        val parameters = function.getJSONObject("parameters")
        assertEquals("[\"questions\"]", parameters.getJSONArray("required").toString())
        val questions = parameters.getJSONObject("properties").getJSONObject("questions")
        assertEquals(1, questions.getInt("minItems"))
        assertEquals(UserQuestionnaire.MAX_QUESTIONS, questions.getInt("maxItems"))
        val properties = questions.getJSONObject("items").getJSONObject("properties")
        assertTrue(properties.has("multi_select"))
        assertFalse(questions.getJSONObject("items").getJSONArray("required").toString().contains("multi_select"))
        assertTrue(questions.getJSONObject("items").getJSONArray("required").toString().contains("id"))
        assertTrue(properties.getJSONObject("options").getJSONObject("items").getJSONArray("required").toString().contains("message"))
    }
}
