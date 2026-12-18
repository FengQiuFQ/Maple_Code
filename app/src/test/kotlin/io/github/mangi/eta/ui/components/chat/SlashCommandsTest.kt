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
    fun mcpPickerReferencesExactEnabledServerAndToolsRatherThanSettings() {
        val tool = io.github.mangi.eta.data.model.McpToolDefinition("lookup", inputSchemaJson = """{"type":"object"}""")
        val server = io.github.mangi.eta.data.model.McpServerSetting("server-id", "My MCP", "https://example.invalid/mcp",
            tools = listOf(tool), enabledToolNames = setOf("lookup"))
        val items = slashMcp(listOf(server, server.copy(id = "disabled", enabled = false),
            server.copy(id = "no-tools", enabledToolNames = emptySet())))
        val servers = matchSlashItems(items, requireNotNull(parse("/mcp:")))
        assertEquals(listOf("mcp:server-id"), servers.map { it.key })
        assertEquals(SlashAction.Insert("[mcp:server-id]"), servers.single().action)
        val toolRow = matchSlashItems(items, requireNotNull(parse("/tool:lookup"))).single()
        assertTrue((toolRow.action as SlashAction.Insert).text.startsWith("[tool:mcp_"))
        val field = TextFieldState("请使用 /mcp:My")
        assertTrue(field.replaceSlash(requireNotNull(parse(field.text.toString())), "[mcp:server-id]", true))
        assertEquals("请使用 [mcp:server-id] ", field.text.toString())
    }

    @Test
    fun menuAlwaysStaysAboveComposerAndKeyboardAndInsideScreenEdges() {
        val position = AboveInput(8, safeTop = 48, safeBottom = 1000)
        fun place(top: Int) = position.calculatePosition(androidx.compose.ui.unit.IntRect(16, top, 384, top),
            androidx.compose.ui.unit.IntSize(400, 1700), androidx.compose.ui.unit.LayoutDirection.Ltr,
            androidx.compose.ui.unit.IntSize(368, 240))
        assertEquals(androidx.compose.ui.unit.IntOffset(16, 652), place(900))
        // 即便输入器坐标晚一帧，弹窗底边也以当前键盘边界为限。
        assertEquals(androidx.compose.ui.unit.IntOffset(16, 760), place(1500))
        assertEquals(androidx.compose.ui.unit.IntOffset(16, 48), place(296))
    }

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
