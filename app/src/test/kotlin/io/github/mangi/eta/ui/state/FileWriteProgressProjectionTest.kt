package io.github.mangi.eta.ui.state

import io.github.mangi.eta.agent.model.format.AgentFileWriteProgress
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileWriteProgressProjectionTest {
    @Test
    fun streamedLineCountsFollowTheToolFromPreparationToFinish() {
        val projector = AgentRunMessageProjector { 1_000L }
        var messages: List<AgentChatMessageUi> = emptyList()
        messages = projector.applyEvent(
            "run",
            AgentEvent.AssistantBlockStart(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 0, blockId = "call-1", name = "write_file"),
            messages,
        )
        val placeholderId = messages.single().id
        messages = projector.applyEvent("run", toolDelta(AgentFileWriteProgress("src/a.js", 3, 0)), messages)
        // 合并后的增量没有带进度时保留上一次的值。
        messages = projector.applyEvent("run", toolDelta(null), messages)
        messages = projector.applyEvent("run", toolDelta(AgentFileWriteProgress("src/a.js", 7, 0)), messages)
        val preparing = messages.single() as ToolActivityMessageUi
        assertEquals(AgentFileWriteProgress("src/a.js", 7, 0), preparing.writeProgress)

        messages = projector.applyEvent(
            "run",
            AgentEvent.AssistantBlockEnd(1, AgentEvent.AssistantBlockKind.TOOL_CALL, 0, blockId = "call-1", name = "write_file", contentChars = 120),
            messages,
        )
        messages = projector.applyEvent("run", AgentEvent.ToolStarted(1, "call-1", "write_file", "写入文件"), messages)
        val running = messages.single() as ToolActivityMessageUi
        assertNull(running.preparation)
        assertEquals(ToolActivityStatusUi.Running, running.status)
        assertEquals(AgentFileWriteProgress("src/a.js", 7, 0), running.writeProgress)
        assertEquals(placeholderId, running.slotId)

        messages = projector.applyEvent(
            "run",
            AgentEvent.ToolFinished(1, "call-1", "write_file", "已写入", 0, 0, success = true, command = "maple-file:linux:write:/root/src/a.js"),
            messages,
        )
        val finished = messages.single() as ToolActivityMessageUi
        assertEquals(ToolActivityStatusUi.Success, finished.status)
        assertEquals(placeholderId, finished.slotId)
        assertEquals(7, finished.writeProgress?.added)
    }

    private fun toolDelta(progress: AgentFileWriteProgress?) = AgentEvent.AssistantBlockDelta(
        round = 1,
        kind = AgentEvent.AssistantBlockKind.TOOL_CALL,
        index = 0,
        deltaChars = 10,
        delta = "",
        writeProgress = progress,
    )
}
