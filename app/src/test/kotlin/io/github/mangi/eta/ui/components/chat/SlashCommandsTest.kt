package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.ui.text.TextRange
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillGroup
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import org.junit.Assert.*
import org.junit.Test

class SlashCommandsTest {
    private fun parse(text: String) = SlashToken.at(text, TextRange(text.length))

    @Test
    fun onlyWholeSlashWordsAfterWhitespaceOrAtStartAreCandidates() {
        for (prefix in listOf("", "xyz ", "\n", "\t", "\u3000")) {
            assertEquals(SlashToken(prefix.length, prefix.length + 1, null, ""), parse(prefix + "/"))
            assertEquals("引用", parse(prefix + "/引用")?.query)
        }
        for (text in listOf("hi/", "中文/abc", "//", "a/b", "/etc/x", "https://example.com/a",
            "C:/temp", "1/2", " /foo ", " /x.y", " /x:123", "\\/hello", "/a\\b", " / ")) {
            assertNull(text, parse(text))
        }
        assertNull(SlashToken.at("/hello", TextRange(3)))
        assertNull(SlashToken.at("/hello", TextRange(0, 6)))
        assertNull(SlashToken.at("", TextRange.Zero))
    }

    @Test
    fun tokenReplacementDoesNotLoseSuffixOrApplyStaleClicks() {
        val field = TextFieldState("画图 /sk 继续", TextRange(6))
        val token = requireNotNull(SlashToken.at(field.text, field.selection))
        assertTrue(field.replaceSlash(token, "[skill:art]", true))
        assertEquals("画图 [skill:art] 继续", field.text.toString())
        assertFalse(field.replaceSlash(token, "stale"))
        field.setTextAndPlaceCursorAtEnd("draft /compact")
        assertTrue(field.replaceSlash(requireNotNull(parse(field.text.toString())), ""))
        assertEquals("draft ", field.text.toString())
        field.setTextAndPlaceCursorAtEnd("/tool:read")
        assertTrue(field.replaceSlash(requireNotNull(parse(field.text.toString())), "[tool:read_file]", true))
        assertEquals("[tool:read_file] ", field.text.toString())
        assertEquals(field.text.length, field.selection.start)
    }

    @Test
    fun referenceUsesExistingConversationCodecAndTitleSnapshot() {
        val field = TextFieldState("参阅 /ref:chat")
        val token = requireNotNull(parse(field.text.toString()))
        assertEquals(SlashSection.Reference, token.section)
        assertTrue(field.replaceSlash(token, ""))
        field.insertConversationReference("conv-123")
        val formatted = ConversationReferenceCodec.format(field.text.toString(), mapOf("conv-123" to "Chat"), "")
        assertTrue("Chat" in formatted)
        assertEquals(setOf("conv-123"), ConversationReferenceCodec.ids(formatted))
    }

    @Test
    fun exactSkillIdentityAndGroupsAreSearchableWithoutIndexLimit() {
        val entries = (1..200).map {
            SkillIndexEntry("s-$it", "Design", "detail-$it", rootPath = "", skillFilePath = "",
                hasScripts = false, hasReferences = false, hasAssets = false, hasEvals = false)
        }
        val context = SkillContext(entries + entries[0].copy(id = "off", enabled = false) +
            entries[0].copy(id = "removed", installed = false), listOf(SkillGroup("art", "设计", listOf("s-200"))))
        val skills = slashSkills(context)
        assertEquals(200, skills.size)
        val items = skills + SlashItem("model", "选择模型", Icons.Rounded.Hub, SlashAction.Chat.Model, keywords = "group")
        fun matching(text: String) = matchSlashItems(items, requireNotNull(parse(text)))
        assertEquals(SlashAction.Insert("[skill:s-200]"), matching("/skill:设计").single().action)
        assertEquals("skill:s-20", matching("/S-20").first().key)
        assertEquals("model", matching("/GROUP").single().key)
        assertEquals(200, matching("/skill:").size)
        assertTrue(matching("/tool:Design").isEmpty())
    }
}
