package io.github.mangi.eta.data.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationShareCodecTest {
    private val document = SharedChatDocument(
        title = "Trip",
        exportedAt = 1_765_000_000L,
        messages = listOf(
            SharedChatMessage(SharedChatMessage.ROLE_USER, "Plan **two** days"),
            SharedChatMessage(SharedChatMessage.ROLE_ASSISTANT, "## Day 1\nSee [map](https://example.com)"),
        ),
    )
    private val labels = ConversationShareCodec.Labels("You", "Maple_Code")

    @Test
    fun jsonRoundTrip() {
        val parsed = ConversationShareCodec.parse(ConversationShareCodec.encode(document)).getOrThrow()
        assertEquals(document, parsed)
    }

    @Test
    fun parseRejectsWrongFormatAndEmptyDocuments() {
        assertTrue(ConversationShareCodec.parse("""{"format":"x","messages":[]}""").isFailure)
        assertTrue(
            ConversationShareCodec.parse(
                """{"format":"maple_chat_v1","messages":[{"role":"tool","content":"x"},{"role":"user","content":" "}]}""",
            ).isFailure,
        )
    }

    @Test
    fun markdownAndPlainText() {
        val markdown = ConversationShareCodec.toMarkdown(document, labels)
        assertTrue(markdown.startsWith("# Trip\n\n**You**\n\nPlan **two** days\n"))
        assertTrue(markdown.contains("---"))
        val plain = ConversationShareCodec.toPlainText(document, labels)
        assertTrue(plain.contains("You:\nPlan two days"))
        assertTrue(plain.contains("Maple_Code:\nDay 1\nSee map (https://example.com)"))
    }
}
