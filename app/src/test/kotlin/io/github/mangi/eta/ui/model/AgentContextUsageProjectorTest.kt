package io.github.mangi.eta.ui.model

import io.github.mangi.eta.agent.subagent.SubagentActivitySnapshot
import io.github.mangi.eta.agent.subagent.SubagentUsageSnapshot
import io.github.mangi.eta.data.model.ProviderSourceTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AgentContextUsageProjectorTest {
    @Test
    fun textAndThinkingDeltasReuseStatsAndDoNotDecodeSubagentHistory() {
        var decodes = 0
        val projector = AgentContextUsageProjector { raw ->
            decodes += 1
            SubagentActivitySnapshot.decode(raw)?.usage
        }
        val measured = response("measured", 10_000)
        val tool = subagent(snapshot(500, 400, 50))
        val active = AgentMessageUi("active", "a", isStreaming = true)
        val first = projector.project(listOf(measured, tool, active), model())

        repeat(20) { index ->
            val messages = listOf(
                measured.copy(content = "Edited visible text"),
                tool.copy(status = ToolActivityStatusUi.Success, resultSummary = "Done"),
                active.copy(content = "a".repeat(index + 2)),
                ThinkingMessageUi("thinking", "reason".repeat(index + 1), isStreaming = true),
                ToolActivityMessageUi("shell", "run_command", ToolActivityStatusUi.Running, "", command = "log-$index"),
            )
            assertSame(first, projector.project(messages, model()))
            assertEquals(1, decodes)
        }
        assertEquals(500, first.sessionStats.subagentPromptTokens)
        assertEquals(400, first.sessionStats.subagentCachedTokens)
    }

    @Test
    fun arrivingAndCorrectedUsageUpdatesEveryMetricWithoutRedecodingUnchangedTools() {
        var decodes = 0
        val projector = AgentContextUsageProjector { raw ->
            decodes += 1
            SubagentActivitySnapshot.decode(raw)?.usage
        }
        val tool = subagent(snapshot(500, 400, 50))
        val active = AgentMessageUi("active", "Answer", isStreaming = true)
        val before = projector.project(listOf(tool, active), model())
        assertNull(before.contextTokens)

        val measured = active.copy(isStreaming = false, usage = TokenUsageUi(
            contextTokens = 10_500,
            inputTokens = 10_000,
            outputTokens = 500,
            reasoningTokens = 100,
            cachedTokens = 7_000,
            cacheWriteTokens = 1_000,
            llmMs = 5_000L,
            ttftMs = 2_000L,
            decodeMs = 3_000L,
            decodeTokens = 500,
        ))
        val arrived = projector.project(listOf(tool, measured), model())
        assertEquals(latestContextUsage(listOf(tool, measured), model()), arrived)
        assertNotSame(before.sessionStats, arrived.sessionStats)
        assertEquals(10_500, arrived.contextTokens)
        assertEquals(1, decodes)

        val corrected = measured.copy(usage = measured.usage!!.copy(
            contextTokens = 10_700, outputTokens = 700, reasoningTokens = 200, cachedTokens = 6_000,
            llmMs = 6_000L, decodeTokens = 700, decodeMs = 4_000L,
        ))
        val updated = projector.project(listOf(tool, corrected), model())
        assertEquals(latestContextUsage(listOf(tool, corrected), model()), updated)
        assertEquals(6_000, updated.sessionStats.cachedTokens)
        assertEquals(400, updated.sessionStats.subagentCachedTokens)
        assertEquals(700, updated.sessionStats.decodeTokens)
        assertEquals(1, decodes)
        assertSame(updated, projector.project(listOf(tool, corrected.copy(usage = corrected.usage!!.copy())), model()))
    }

    @Test
    fun subagentProgressAndFinalResultsRefreshUsageAndIgnoreRemovedSnapshots() {
        val projector = AgentContextUsageProjector()
        val running = subagent(snapshot(500, 400, 50))
        val before = projector.project(listOf(running), model())
        val finished = running.copy(status = ToolActivityStatusUi.Success, command = snapshot(900, 600, 100))
        val after = projector.project(listOf(finished), model())

        assertEquals(900, after.sessionStats.subagentPromptTokens)
        assertEquals(600, after.sessionStats.subagentCachedTokens)
        assertEquals(100, after.sessionStats.subagentOutputTokens)
        assertNotSame(before.sessionStats, after.sessionStats)
        assertEquals(latestContextUsage(listOf(finished), model()), after)

        val renamedTool = finished.copy(toolName = "run_command")
        assertEquals(0, projector.project(listOf(renamedTool), model()).sessionStats.subagentCount)
    }

    @Test
    fun compactionLifecycleAndFailureDetailsMatchUncachedDiagnostics() {
        val projector = AgentContextUsageProjector()
        val before = response("before", 80_000)
        val compacting = SystemNoticeMessageUi(
            id = "compaction", code = SystemNoticeCode.ContextCompaction, running = true,
            detail = "Working", archiveId = "archive", tokensBefore = 80_000,
        )
        val completed = compacting.copy(running = false, detail = "Done", usage = TokenUsageUi(
            inputTokens = 80_000, outputTokens = 1_000, cachedTokens = 78_000,
            cacheWriteTokens = 1_000, llmMs = 400L,
        ))
        val following = response("after", 12_000)
        val stages = listOf(
            listOf(before),
            listOf(before, compacting),
            listOf(before, completed),
            listOf(before, completed, following),
            listOf(before, completed.copy(detail = "failed"), following),
            listOf(before, completed.copy(archiveId = "other", tokensBefore = 90_000), following),
            listOf(before, following),
        )

        stages.forEach { messages ->
            assertEquals(latestContextUsage(messages, model()), projector.project(messages, model()))
        }
        assertNull(projector.project(listOf(before, compacting), model()).contextTokens)
        assertEquals(12_000, projector.project(listOf(before, completed, following), model()).contextTokens)
    }

    @Test
    fun modelWindowChangesPreserveSessionStatsAndImmediatelyUpdateProgress() {
        val projector = AgentContextUsageProjector()
        val messages = listOf(response("measured", 10_000))
        val first = projector.project(messages, model(100_000))
        val switched = projector.project(messages, model(20_000))

        assertSame(first.sessionStats, switched.sessionStats)
        assertEquals(0.1f, first.progress!!, 0.0001f)
        assertEquals(0.5f, switched.progress!!, 0.0001f)
        assertSame(switched, projector.project(messages, model(20_000).copy(id = "same-window")))
        val removed = projector.project(messages, null)
        assertSame(first.sessionStats, removed.sessionStats)
        assertNull(removed.contextWindow)
        assertNull(removed.progress)
    }

    @Test
    fun editsDeletionReorderingAndImportedHistoriesMatchFreshProjection() {
        val projector = AgentContextUsageProjector()
        val first = response("first", 10_000)
        val second = response("second", 12_000)
        val stages = listOf(
            listOf(first, second),
            listOf(first.copy(usage = first.usage!!.copy(inputTokens = 7_000)), second),
            listOf(second),
            listOf(second, first),
            listOf(UserMessageUi("imported-question", "Imported"), response("imported-answer", 3_000)),
            emptyList(),
        )

        stages.forEach { messages ->
            assertEquals(latestContextUsage(messages, model()), projector.project(messages, model()))
        }
        val empty = projector.project(emptyList(), model())
        assertEquals(0, empty.sessionStats.totalTokens)
        assertEquals(0, empty.sessionStats.turns)
        assertNull(empty.contextTokens)
    }

    @Test
    fun invalidSnapshotsAreDecodedOnceAndEvictedWhenTheConversationChanges() {
        var decodes = 0
        val projector = AgentContextUsageProjector { raw ->
            decodes += 1
            SubagentActivitySnapshot.decode(raw)?.usage
        }
        val invalid = subagent("invalid-json")
        projector.project(listOf(invalid), model())
        projector.project(listOf(invalid, response("first", 5_000)), model())
        projector.project(listOf(invalid, response("second", 6_000)), model())
        assertEquals(1, decodes)

        projector.project(emptyList(), model())
        projector.project(listOf(invalid), model())
        assertEquals(2, decodes)
    }

    private fun response(id: String, contextTokens: Int) = AgentMessageUi(
        id = id, content = "Answer", usage = TokenUsageUi(
            contextTokens = contextTokens, inputTokens = contextTokens - 100, outputTokens = 100,
            cachedTokens = contextTokens / 2, llmMs = 500L, stepCount = 1,
        ),
    )

    private fun subagent(command: String) = ToolActivityMessageUi(
        id = "subagent", toolName = "subagent", status = ToolActivityStatusUi.Running,
        argumentsSummary = "", command = command,
    )

    private fun snapshot(inputTokens: Int, cachedTokens: Int, outputTokens: Int): String = SubagentActivitySnapshot(
        subagentId = "worker", usage = SubagentUsageSnapshot(
            inputTokens = inputTokens, cachedTokens = cachedTokens, outputTokens = outputTokens,
        ),
    ).encode()

    private fun model(contextWindow: Int = 100_000) = AgentModelOptionUi(
        id = "model", providerId = "provider", providerName = "Provider", providerSourceType = ProviderSourceTypes.CUSTOM,
        modelId = "model", displayName = "Model", contextWindow = contextWindow,
    )
}
