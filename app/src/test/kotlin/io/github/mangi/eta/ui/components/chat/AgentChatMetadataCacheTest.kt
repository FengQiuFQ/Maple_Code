package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.data.repository.ConversationBranchBoundary
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.TokenUsageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.branchMessageOutline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class AgentChatMetadataCacheTest {
    @Test
    fun textElapsedTimeAndUsageUpdatesReuseTheMetadata() {
        val cache = AgentChatMetadataCache()
        val question = UserMessageUi("user", "问题")
        val thinking = ThinkingMessageUi("thinking", "分析", isStreaming = true, elapsedSeconds = 1)
        val answer = AgentMessageUi("answer", "答", isStreaming = true)
        val before = cache.resolve(listOf(question, thinking, answer), isStreaming = true)

        val after = cache.resolve(
            listOf(
                question,
                thinking.copy(content = "继续分析", elapsedSeconds = 2),
                answer.copy(content = "答案内容", usage = TokenUsageUi(outputTokens = 50)),
            ),
            isStreaming = true,
        )

        assertSame(before, after)
        assertEquals(setOf("thinking", "answer"), after.streamingMessageIds)
    }

    @Test
    fun completingTheTurnRestoresItsActionsAndFiles() {
        val cache = AgentChatMetadataCache()
        val file = AgentFileReference("linux", AgentFileReference.ACTION_WRITE, "/workspace/main.kt")
        val question = UserMessageUi("user", "写文件")
        val tool = tool(file)
        val answer = AgentMessageUi("answer", "写好了", isStreaming = true)
        val before = cache.resolve(listOf(question, tool, answer), isStreaming = true)

        val after = cache.resolve(listOf(question, tool, answer.copy(isStreaming = false)), isStreaming = false)

        assertNotSame(before, after)
        assertEquals(setOf("answer"), after.finalResultMessageIds)
        assertEquals(setOf("answer"), after.branchMessageIds)
        assertEquals(mapOf("answer" to listOf(file)), after.turnFileReferences)
        assertEquals(emptySet<String>(), after.streamingMessageIds)
    }

    @Test
    fun changedFileTargetsAndFailedToolsInvalidateTheFileSummary() {
        val cache = AgentChatMetadataCache()
        val first = AgentFileReference("linux", AgentFileReference.ACTION_EDIT, "/workspace/first.kt")
        val second = first.copy(path = "/workspace/second.kt")
        val question = UserMessageUi("user", "修改文件")
        val answer = AgentMessageUi("answer", "完成")
        cache.resolve(listOf(question, tool(first), answer), isStreaming = false)

        val changed = cache.resolve(listOf(question, tool(second), answer), isStreaming = false)
        assertEquals(mapOf("answer" to listOf(second)), changed.turnFileReferences)

        val failed = cache.resolve(
            listOf(question, tool(second).copy(status = ToolActivityStatusUi.Failed), answer),
            isStreaming = false,
        )
        assertEquals(emptyMap<String, List<AgentFileReference>>(), failed.turnFileReferences)
    }

    @Test
    fun emptyAnswersAndNoticeCodesUpdateBranchEligibility() {
        val cache = AgentChatMetadataCache()
        val question = UserMessageUi("user", "问题")
        val answer = AgentMessageUi("answer", "")
        val notice = SystemNoticeMessageUi("notice", SystemNoticeCode.ContextCompaction)
        assertEquals(emptySet<String>(), cache.resolve(listOf(question, answer, notice), false).branchMessageIds)

        val answered = listOf(question, answer.copy(content = "结果"), notice)
        assertEquals(setOf("answer"), cache.resolve(answered, false).branchMessageIds)
        assertEquals(
            emptySet<String>(),
            cache.resolve(answered.dropLast(1) + notice.copy(code = SystemNoticeCode.RuntimeFailed), false).branchMessageIds,
        )
    }

    @Test
    fun prependingEditingAndChangingMessageTypesMatchFreshProjection() {
        val cache = AgentChatMetadataCache()
        val question = UserMessageUi("user", "问题")
        val answer = AgentMessageUi("answer", "结果")
        val histories = listOf(
            listOf(answer),
            listOf(question, answer),
            listOf(question, UserMessageUi("answer", "编辑后的输入")),
            listOf(question, ThinkingMessageUi("thinking", "分析", false), answer),
            listOf(UserMessageUi("new-user", "替换的问题"), answer),
            emptyList(),
        )
        histories.forEach { messages ->
            val projected = cache.resolve(messages, isStreaming = false)
            assertEquals(resolveFinalResultMessageIds(messages), projected.finalResultMessageIds)
            assertEquals(resolveTurnFileReferences(messages), projected.turnFileReferences)
            assertEquals(
                ConversationBranchBoundary.eligibleMessageIds(messages.branchMessageOutline()),
                projected.branchMessageIds,
            )
        }
    }

    private fun tool(file: AgentFileReference) = ToolActivityMessageUi(
        id = "tool",
        toolName = "write_file",
        status = ToolActivityStatusUi.Success,
        argumentsSummary = "",
        command = file.encode(),
    )
}
