package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentChatTimelineEntriesTest {

    @Test
    fun anUnchangedTimelineReusesTheEntireList() {
        val messages = listOf(
            UserMessageUi("user", "问题"),
            ThinkingMessageUi("thinking", "分析", isStreaming = false),
            AgentMessageUi("answer", "结果"),
        )
        val previous = messages.toTimelineEntries()

        assertSame(previous, messages.toList().toTimelineEntries(previous))
    }

    @Test
    fun streamingTailUpdatesReuseEveryUnchangedEntry() {
        val history = (0 until 20).flatMap { turn ->
            listOf(UserMessageUi("u$turn", "问题"), AgentMessageUi("a$turn", "已完成"))
        }
        val previous = (history + AgentMessageUi("live", "答", isStreaming = true)).toTimelineEntries()

        val next = (history + AgentMessageUi("live", "答案", isStreaming = true)).toTimelineEntries(previous)

        history.indices.forEach { index -> assertSame(previous[index], next[index]) }
        val tail = (next.last() as AgentTimelineEntry.Message).message as AgentMessageUi
        assertEquals("答案", tail.content)
    }

    @Test
    fun appendingAnotherWorkMessageExtendsTheExistingGroup() {
        val question = UserMessageUi("user", "问题")
        val first = ThinkingMessageUi("first", "起始分析", isStreaming = false)
        val previous = listOf(question, first).toTimelineEntries()
        val second = ThinkingMessageUi("second", "继续分析", isStreaming = true)

        val next = listOf(question, first, second).toTimelineEntries(previous)

        assertSame(previous.first(), next.first())
        assertEquals(2, next.size)
        val group = next.last() as AgentTimelineEntry.WorkProcess
        assertEquals(previous.last().key, group.key)
        assertEquals(listOf(first, second), group.messages)
    }

    @Test
    fun truncatingATimelineDropsTheRemovedSuffix() {
        val question = UserMessageUi("user", "问题")
        val thinking = ThinkingMessageUi("thinking", "分析", isStreaming = false)
        val previous = listOf(question, thinking, AgentMessageUi("answer", "旧回答")).toTimelineEntries()

        val next = listOf(question).toTimelineEntries(previous)

        assertEquals(1, next.size)
        assertSame(previous.first(), next.first())
    }

    @Test
    fun unchangedWorkProcessReusesPreviousEntry() {
        val thinking = ThinkingMessageUi(id = "think-1", content = "分析", isStreaming = false)
        val first = listOf(
            UserMessageUi(id = "user-1", content = "问题"),
            thinking,
            AgentMessageUi(id = "agent-1", content = "答", isStreaming = true),
        )
        val previous = first.toTimelineEntries()
        val next = listOf(
            first[0],
            thinking,
            AgentMessageUi(id = "agent-1", content = "答案", isStreaming = true),
        ).toTimelineEntries(previous)

        assertSame(previous[1], next[1])
    }

    @Test
    fun changedWorkProcessMemberCreatesNewEntry() {
        val first = listOf(ThinkingMessageUi(id = "think-1", content = "分析", isStreaming = true))
        val previous = first.toTimelineEntries()
        val next = listOf(
            ThinkingMessageUi(id = "think-1", content = "分析中", isStreaming = true),
        ).toTimelineEntries(previous)

        assertNotSame(previous[0], next[0])
    }

    @Test
    fun prependingTheStartOfAWorkProcessPreservesItsVisibleKey() {
        val partialThinking = ThinkingMessageUi("think-tail", "后续思考", isStreaming = false)
        val answer = AgentMessageUi("answer", "结果")
        val previous = listOf(partialThinking, answer).toTimelineEntries()
        val next = listOf(
            UserMessageUi("user", "问题"),
            ThinkingMessageUi("think-start", "起始思考", isStreaming = false),
            partialThinking,
            answer,
        ).toTimelineEntries(previous)

        assertEquals(previous[0].key, next[1].key)
        assertEquals(previous[1].key, next[2].key)
        assertEquals(2, (next[1] as AgentTimelineEntry.WorkProcess).messages.size)
    }

    @Test
    fun splittingAPreviouslyPrependedGroupDoesNotReuseItsKeyTwice() {
        val first = ThinkingMessageUi("think-first", "起始思考", isStreaming = false)
        val last = ThinkingMessageUi("think-last", "后续思考", isStreaming = false)
        val previous = listOf(first, last).toTimelineEntries(listOf(last).toTimelineEntries())

        val next = listOf(first, AgentMessageUi("answer", "中间结果"), last).toTimelineEntries(previous)

        assertEquals(next.size, next.map { it.key }.distinct().size)
    }
}
