package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentToolPreparationTest {
    @Test
    fun thinkingEndShowsPreparationBeforeFurtherOutputArrives() {
        val projector = AgentRunMessageProjector { 8_000L }
        var messages = projector.applyEvent(
            "run", AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.THINKING, 0), emptyList(),
        )
        messages = projector.applyEvent(
            "run", AgentEvent.AssistantBlockEnd(1, AgentEvent.AssistantBlockKind.THINKING, 0, contentChars = 0, elapsedMs = 2_000), messages,
        )

        assertTrue(messages.any { it is ToolActivityMessageUi && it.status == ToolActivityStatusUi.Running })
    }

    @Test
    fun partialWriteArgumentsAreVisibleBeforeTheCallCompletes() {
        val projector = AgentRunMessageProjector { 1_000L }
        var messages = startWrite(projector)
        messages = projector.applyEvent(
            "run", AgentEvent.AssistantBlockDelta(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, 15, "{\"content\":\"<h"), messages,
        )

        val tool = messages.filterIsInstance<ToolActivityMessageUi>().single()
        assertEquals("write_file", tool.toolName)
        assertEquals(ToolActivityStatusUi.Running, tool.status)
    }

    @Test
    fun actualExecutionReplacesPreparationAndFinishesNormally() {
        val projector = AgentRunMessageProjector { 1_000L }
        var messages = startWrite(projector)
        messages = projector.applyEvent(
            "run", AgentEvent.ToolStarted(1, "call-write", "write_file", "demo.html", null), messages,
        )
        messages = projector.applyEvent(
            "run", AgentEvent.ToolFinished(1, "call-write", "write_file", "Done", 0, 0, success = true), messages,
        )

        val tool = messages.filterIsInstance<ToolActivityMessageUi>().single()
        assertEquals(ToolActivityStatusUi.Success, tool.status)
        assertEquals("demo.html", tool.argumentsSummary)
        assertNull(tool.preparation)
    }

    @Test
    fun progressAndMetadataUpdatesKeepTheOriginalClockAndNoArguments() {
        var now = 1_000L
        val projector = AgentRunMessageProjector { now }
        var messages = startWrite(projector)
        messages = projector.applyEvent("run", AgentEvent.AssistantBlockDelta(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, 30, "private-file-content",
        ), messages)
        now = 8_000L
        messages = projector.applyEvent("run", AgentEvent.AssistantBlockStart(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-write", "write_file",
        ), messages)
        messages = projector.applyEvent("run", AgentEvent.AssistantBlockDelta(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, 12, "",
        ), messages)
        val message = messages.filterIsInstance<ToolActivityMessageUi>().single()
        val preparation = requireNotNull(message.preparation)
        assertEquals(42L, preparation.receivedChars)
        assertEquals(1_000L, preparation.startedAtElapsedMs)
        assertEquals("", message.argumentsSummary)
        assertNull(message.command)
        assertFalse(message.toString().contains("private-file-content"))
    }

    @Test
    fun executionMatchesParallelCallsByIdBeforeMatchingNames() {
        val projector = AgentRunMessageProjector { 1_000L }
        var messages = startWrite(projector)
        messages = projector.applyEvent("run", AgentEvent.AssistantBlockStart(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 2, "call-second", "write_file",
        ), messages)
        messages = projector.applyEvent("run", AgentEvent.ToolStarted(
            1, "call-second", "write_file", "second.html", null,
        ), messages)
        val tools = messages.filterIsInstance<ToolActivityMessageUi>()
        assertEquals("call-write", tools.first().preparation?.callId)
        assertEquals("second.html", tools.last().argumentsSummary)
        assertNull(tools.last().preparation)
    }

    @Test
    fun genericPreparationIsReplacedByTextThinkingOrHostedTool() {
        listOf(
            AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.TEXT, 2),
            AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.THINKING, 2),
            AgentEvent.HostedToolStarted(1, "web-1", "web_search"),
        ).forEach { next ->
            val projector = AgentRunMessageProjector { 1_000L }
            val messages = projector.applyEvent("run", next, finishedThinking(projector))
            assertFalse(messages.filterIsInstance<ToolActivityMessageUi>().any { it.preparation != null })
        }
    }

    @Test
    fun endedArgumentsRemainPreparingUntilTheToolActuallyStarts() {
        val projector = AgentRunMessageProjector { 1_000L }
        val messages = projector.applyEvent("run", AgentEvent.AssistantBlockEnd(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-write", "write_file", 150,
        ), startWrite(projector))
        val tool = messages.filterIsInstance<ToolActivityMessageUi>().single()
        assertEquals(150L, tool.preparation!!.receivedChars)
        assertEquals(ToolActivityStatusUi.Running, tool.status)
        assertEquals("", tool.argumentsSummary)
    }

    @Test
    fun terminalRetryAndCancellationRemovePreparations() {
        val projector = AgentRunMessageProjector { 1_000L }
        val messages = startWrite(projector)
        listOf(
            projector.applyEvent("run", AgentEvent.RunFinished(1, 0), messages),
            projector.applyEvent("run", AgentEvent.RunFailed("connection reset"), messages),
            projector.applyEvent("run", AgentEvent.ModelRetryScheduled(1, 1, 3, 1000, "stream"), messages),
            projector.interruptRunningTools("Stopped", messages),
            projector.finalizeRun("run", messages),
        ).forEach { result ->
            assertFalse(result.filterIsInstance<ToolActivityMessageUi>().any { it.preparation != null })
        }
    }

    @Test
    fun replayRestoresElapsedClockAndCountsWithoutTheParameterBody() {
        val projector = AgentRunMessageProjector { 20_000L }
        var messages = projector.applyEvent("run", AgentEvent.AssistantBlockStart(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-write", "write_file", startedAtEpochMs = 100_000L,
        ), emptyList(), replayEpochMs = 108_000L)
        messages = projector.applyEvent("run", AgentEvent.AssistantBlockDelta(
            1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, 300, "",
        ), messages, replayEpochMs = 108_000L)
        val preparation = messages.filterIsInstance<ToolActivityMessageUi>().single().preparation!!
        assertEquals(12_000L, preparation.startedAtElapsedMs)
        assertEquals(300L, preparation.receivedChars)
    }

    private fun finishedThinking(projector: AgentRunMessageProjector): List<AgentChatMessageUi> {
        val messages = projector.applyEvent("run", AgentEvent.AssistantBlockStart(
            1, AgentEvent.AssistantBlockKind.THINKING, 0,
        ), emptyList())
        return projector.applyEvent("run", AgentEvent.AssistantBlockEnd(
            1, AgentEvent.AssistantBlockKind.THINKING, 0, contentChars = 0, elapsedMs = 2_000,
        ), messages)
    }

    private fun startWrite(projector: AgentRunMessageProjector): List<AgentChatMessageUi> = projector.applyEvent(
        "run", AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 1, "call-write", "write_file"), emptyList(),
    )
}
