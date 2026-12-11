package io.github.mangi.eta.agent.tool.chat

import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationHistoryToolTest {
    @Test fun referencedAndCurrentPagesHaveIndependentSnapshots() {
        var referenceLoads = 0
        val first = AgentModelClient.ConversationMessage("assistant", "A😀".repeat(8000))
        val tool = ConversationHistoryTool(
            referencedIds = { setOf("conv-first", "conv-second") },
            referenceLoader = { id ->
                referenceLoads++
                if (id == "conv-first") listOf(first) else listOf(AgentModelClient.ConversationMessage("user", "B会话"))
            },
        ) { listOf(AgentModelClient.ConversationMessage("user", "当前会话")) }
        val page = read(tool, JSONObject().put("conversation_id", "conv-first").put("max_chars", 256))
        assertEquals("conv-first", page.getString("conversation_id"))
        assertTrue(read(tool, JSONObject()).getJSONArray("entries").toString().contains("当前会话"))
        assertTrue(read(tool, JSONObject().put("conversation_id", "conv-second")).getJSONArray("entries").toString().contains("B会话"))
        val next = read(tool, JSONObject().put("conversation_id", "conv-first")
            .put("message_index", page.getInt("next_message_index")).put("offset", page.getInt("next_offset")))
        val entry = next.getJSONArray("entries").getJSONObject(0)
        val serialized = AgentConversationCodec.toJsonObject(first).toString()
        assertEquals(serialized.substring(entry.getInt("offset"), entry.getInt("offset") + entry.getString("text").length), entry.getString("text"))
        assertEquals(2, referenceLoads)
    }

    @Test fun unmentionedConversationNeverInvokesLoaderAndDeletedReferenceReturnsAnError() {
        var loads = 0
        val tool = ConversationHistoryTool(referencedIds = { setOf("conv-deleted") }, referenceLoader = { loads++; null }) { emptyList() }
        assertEquals("CONVERSATION_NOT_REFERENCED", read(tool, JSONObject().put("conversation_id", "conv-other")).getString("code"))
        assertEquals(0, loads)
        assertEquals("CONVERSATION_NOT_FOUND", read(tool, JSONObject().put("conversation_id", "conv-deleted")).getString("code"))
        assertEquals(1, loads)
    }

    @Test fun midRunSupplementCanAddAReference() {
        var ids = emptySet<String>()
        val tool = ConversationHistoryTool(referencedIds = { ids }, referenceLoader = { listOf(AgentModelClient.ConversationMessage("user", "新引用")) }) { emptyList() }
        val args = JSONObject().put("conversation_id", "conv-new")
        assertFalse(read(tool, args).getBoolean("ok"))
        ids = setOf("conv-new")
        assertTrue(read(tool, args).getBoolean("ok"))
    }

    private fun read(tool: ConversationHistoryTool, args: JSONObject): JSONObject = JSONObject(
        tool.execute(AgentModelClient.ToolCall("reference", "conversation_history", args.toString())).content,
    )

    @Test fun pagesReconstructEveryCharacterOfLargeMessage() {
        val message = AgentModelClient.ConversationMessage("assistant", "事实😀".repeat(15_000))
        var loads = 0
        val tool = ConversationHistoryTool { loads++; listOf(message) }
        val rebuilt = StringBuilder()
        var index = 0
        var offset = 0
        do {
            val result = JSONObject(tool.execute(AgentModelClient.ToolCall("call", "conversation_history",
                JSONObject().put("message_index", index).put("offset", offset).put("max_chars", 8000).toString())).content)
            val entries = result.getJSONArray("entries")
            for (i in 0 until entries.length()) rebuilt.append(entries.getJSONObject(i).getString("text"))
            index = result.getInt("next_message_index")
            offset = result.getInt("next_offset")
        } while (result.getBoolean("has_more"))
        assertEquals(AgentConversationCodec.toJsonObject(message).toString(), rebuilt.toString())
        assertEquals(1, loads)
    }

    @Test fun searchReturnsOnlyMatchingCurrentSessionMessages() {
        val tool = ConversationHistoryTool { listOf(
            AgentModelClient.ConversationMessage("user", "旧请求"),
            AgentModelClient.ConversationMessage("tool", "关键标识 FileABC"),
        ) }
        val result = JSONObject(tool.execute(AgentModelClient.ToolCall("c", "conversation_history", """{"query":"fileabc"}""")).content)
        assertEquals(1, result.getJSONArray("entries").length())
        assertEquals(1, result.getJSONArray("entries").getJSONObject(0).getInt("message_index"))
    }

    @Test fun searchInLargeMessageReturnsFocusedSnippetAndCanBeExpandedByIndex() {
        val largeContent = "无关日志。".repeat(3_600) + "目标标识 PACKAGE_XYZ_123 与错误码 E42" + "后续日志。".repeat(2_000)
        val message = AgentModelClient.ConversationMessage("tool", largeContent, toolCallId = "call_large")
        val tool = ConversationHistoryTool { listOf(message) }

        val searchResult = JSONObject(
            tool.execute(
                AgentModelClient.ToolCall("search", "conversation_history", """{"query":"PACKAGE_XYZ_123"}"""),
            ).content,
        )
        val entries = searchResult.getJSONArray("entries")
        assertEquals(1, entries.length())
        val entry = entries.getJSONObject(0)
        assertEquals(0, entry.getInt("message_index"))
        assertTrue(entry.getBoolean("snippet"))
        assertFalse(entry.getBoolean("complete"))
        assertTrue(entry.getInt("offset") > 0)
        assertTrue(entry.getString("text").contains("PACKAGE_XYZ_123"))
        assertTrue(entry.getString("text").length <= 1_200)
        assertEquals(AgentConversationCodec.toJsonObject(message).toString().length, entry.getInt("total_chars"))

        val expanded = JSONObject(
            tool.execute(
                AgentModelClient.ToolCall(
                    "expand",
                    "conversation_history",
                    JSONObject().put("message_index", 0).put("offset", entry.getInt("offset")).put("max_chars", 2_000).toString(),
                ),
            ).content,
        )
        assertTrue(expanded.getJSONArray("entries").getJSONObject(0).getString("text").contains("PACKAGE_XYZ_123"))
    }

    @Test fun searchAcrossMultipleLargeMessagesReturnsMultipleMatchingSnippets() {
        val messages = (0 until 3).map { index ->
            AgentModelClient.ConversationMessage(
                role = "tool",
                content = "前缀数据".repeat(2_500) + "HIT_MARKER_$index" + "后缀数据".repeat(500),
                toolCallId = "call_$index",
            )
        }
        val tool = ConversationHistoryTool { messages }
        val result = JSONObject(
            tool.execute(AgentModelClient.ToolCall("s", "conversation_history", """{"query":"HIT_MARKER_"}""")).content,
        )
        val entries = result.getJSONArray("entries")
        assertEquals(3, entries.length())
        assertEquals(listOf(0, 1, 2), (0 until entries.length()).map { entries.getJSONObject(it).getInt("message_index") })
        (0 until entries.length()).forEach { idx ->
            assertTrue(entries.getJSONObject(idx).getString("text").contains("HIT_MARKER_$idx"))
        }
    }
}
