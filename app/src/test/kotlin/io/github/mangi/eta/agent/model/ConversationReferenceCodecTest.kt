package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.junit.Assert.*
import org.junit.Test

class ConversationReferenceCodecTest {
    private val first = "conv-9e4258db-50fa-4ba5-9b5f-e750734e6412"
    private val second = "archive-0123456789abcdef01234567"
    private val titles = mapOf(first to "优化设置切换", second to "语音记录")

    @Test fun pastedIdDisplaysNameAndSentTextRetainsBothIdentityAndName() {
        val draft = "接着$first，继续做"
        assertEquals("接着「优化设置切换」，继续做", ConversationReferenceCodec.display(draft, titles, "新对话"))
        val sent = ConversationReferenceCodec.format(draft, titles, "新对话")
        assertEquals("接着[优化设置切换](maplecode://conversation/$first)，继续做", sent)
        assertEquals(setOf(first), ConversationReferenceCodec.ids(sent))
        assertEquals("接着「优化设置切换」，继续做", ConversationReferenceCodec.display(sent, titles, "新对话"))
        assertEquals(sent, ConversationReferenceCodec.format(sent, titles, "新对话"))
    }

    @Test fun duplicateAndMultipleReferencesKeepOrderAndSurroundingUnicode() {
        val draft = "😀 $second / $first\n再看$second。"
        val sent = ConversationReferenceCodec.format(draft, titles, "新对话")
        assertEquals(listOf(second, first, second), ConversationReferenceCodec.references(sent, titles, "新对话").map { it.id })
        assertEquals("😀 「语音记录」 / 「优化设置切换」\n再看「语音记录」。", ConversationReferenceCodec.display(sent, titles, "新对话"))
    }

    @Test fun titleEscapingRoundTripsAndRenamesUseStableIdentity() {
        val name = "计划 [A] \\ B\n第二行 (草稿)"
        val sent = ConversationReferenceCodec.format(first, mapOf(first to name), "新对话")
        assertEquals("「计划 [A] \\ B 第二行 (草稿)」", ConversationReferenceCodec.display(sent, emptyMap(), "新对话"))
        assertEquals("「新名称」", ConversationReferenceCodec.display(sent, mapOf(first to "新名称"), "新对话"))
        assertEquals(setOf(first), ConversationReferenceCodec.ids(sent))
    }

    @Test fun unknownIdsAndIdFragmentsStayPlain() {
        val unknown = "conv-missing"
        for (text in listOf(unknown, "prefix-$first", "${first}_suffix", "https://example.test/$first")) {
            assertEquals(text, ConversationReferenceCodec.format(text, titles, "新对话"))
            assertEquals(text, ConversationReferenceCodec.display(text, titles, "新对话"))
        }
    }

    @Test fun snapshotKeepsNameAfterDeletionAndUnnamedChatsHaveAName() {
        val sent = ConversationReferenceCodec.format(first, titles, "新对话")
        assertEquals("「优化设置切换」", ConversationReferenceCodec.display(sent, emptyMap(), "新对话"))
        assertEquals("「新对话」", ConversationReferenceCodec.display(first, mapOf(first to ""), "新对话"))
    }

    @Test fun onlyUserMessagesContributeReferencedIdentities() {
        assertEquals(setOf(first), ConversationReferenceCodec.userReferenceIds(listOf(
            ConversationMessage("user", ConversationReferenceCodec.format(first, titles, "新对话")),
            ConversationMessage("assistant", second),
            ConversationMessage("tool", "conv-tool-generated"),
            ConversationMessage("system", "conv-system-generated"),
        )))
    }

    @Test fun plainTextIsReturnedWithoutAllocation() {
        val text = "这是一条没有引用的消息。".repeat(100)
        assertSame(text, ConversationReferenceCodec.format(text, titles, "新对话"))
        assertSame(text, ConversationReferenceCodec.display(text, titles, "新对话"))
    }

    @Test fun referencesInMessagesWithImagesComeFromTextParts() {
        val prompt = ConversationReferenceCodec.format(first, titles, "新对话")
        val message = AgentModelClient.buildUserHistoryMessage(prompt, listOf(AgentModelClient.ModelImage(
            reference = "https://example.test/$second", mimeType = "image/png", bytes = 0, source = "user_attach",
        )))
        assertEquals(setOf(first), ConversationReferenceCodec.userReferenceIds(listOf(message)))
        assertEquals(setOf(first), ConversationReferenceCodec.userReferenceIds(listOf(message,
            ConversationMessage("user", contentJson = "malformed"))))
    }
}
