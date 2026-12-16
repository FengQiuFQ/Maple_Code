package io.github.mangi.eta.agent.question

import android.app.Application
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
        val request = AgentRuntimeWire.QuestionAnswerRequest("run-a", "conversation-a", "question-1", listOf("web"), "补充说明")
        assertEquals(request, AgentRuntimeWire.questionAnswerFromBundle(AgentRuntimeWire.questionAnswerBundle(request)))
        val question = questionFixture()
        val receipt = QuestionAnswerReceipt(QuestionAnswerStatus.Accepted,
            UserQuestionSnapshot(question, question.answer(listOf("web"), "补充说明")))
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
        val snapshot = UserQuestionSnapshot(question, question.answer(question.options.map { it.id }, "额外的说明"))
        assertTrue(snapshot.encode().length > 16_000)
        val event = AgentEvent.ToolFinished(3, "call", UserQuestion.TOOL_NAME, "ok=true", 0, 0, true, snapshot.encode())
        assertEquals(event, AgentRuntimeWire.eventFromBundle(AgentRuntimeWire.eventToBundle(event)))
        assertEquals(event, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(event)))
        val pending = AgentEvent.ToolStarted(3, "call", UserQuestion.TOOL_NAME, "", UserQuestionSnapshot(question).encode())
        assertEquals(pending, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(pending)))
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
        val properties = function.getJSONObject("parameters").getJSONObject("properties")
        assertTrue(properties.has("multi_select"))
        assertFalse(function.getJSONObject("parameters").getJSONArray("required").toString().contains("multi_select"))
        assertTrue(properties.getJSONObject("options").getJSONObject("items").getJSONArray("required").toString().contains("message"))
    }
}
