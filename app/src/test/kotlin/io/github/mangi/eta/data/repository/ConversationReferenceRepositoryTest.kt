package io.github.mangi.eta.data.repository

import android.content.Context
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.roleplay.RoleplayMessageLink
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.agent.roleplay.RoleplayReplyRevision
import io.github.mangi.eta.agent.tool.chat.ConversationHistoryTool
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.EtaDatabase
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationReferenceRepositoryTest {
    private lateinit var context: Context
    private val dao get() = EtaDatabase.get(context).conversationDao()

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After fun close() = EtaDatabase.closeForTests()

    @Test fun pastedReferenceCanReadPersistedFullHistoryAfterCompactionThroughTheTool() = runBlocking {
        val id = "conv-reference"
        val full = listOf(ConversationMessage("user", "最早的问题", messageId = "u1"),
            ConversationMessage("assistant", "完整答案😀".repeat(10000), messageId = "a1"))
        dao.insertConversations(listOf(entity(id)))
        dao.updateContextCheckpoint(id, AgentConversationCodec.encodeConversationCheckpoint(listOf(
            ConversationMessage("assistant", "已压缩摘要", contextSummary = true),
        )), AgentConversationCodec.encodeTranscriptForStorage(full))
        val prompt = ConversationReferenceCodec.format("请读取$id", mapOf(id to "原始对话"), "新对话")
        val tool = ConversationHistoryTool(
            referencedIds = { ConversationReferenceCodec.ids(prompt) },
            referenceLoader = { target -> runBlocking { ConversationReferenceRepository.load(context, target) } },
        ) { emptyList() }
        val result = JSONObject(tool.execute(AgentModelClient.ToolCall("read", "conversation_history",
            JSONObject().put("conversation_id", id).put("query", "最早的问题").toString())).content)
        assertTrue(result.getBoolean("ok"))
        assertEquals(2, result.getInt("total_messages"))
        assertTrue(result.getJSONArray("entries").getJSONObject(0).getString("text").contains("最早的问题"))
        assertEquals(full.map { it.content }, ConversationReferenceRepository.load(context, id)!!.map { it.content })
        assertEquals("已压缩摘要", AgentConversationCodec.decodeTranscript(dao.contextCheckpoint(id)!!.historyJson).single().content)
    }

    @Test fun missingAndEmptyConversationsAreDifferent() = runBlocking {
        assertNull(ConversationReferenceRepository.load(context, "conv-missing"))
        dao.insertConversations(listOf(entity("conv-empty")))
        assertEquals(emptyList<ConversationMessage>(), ConversationReferenceRepository.load(context, "conv-empty"))
    }

    @Test fun legacyMessagesWithoutCheckpointRemainReadable() = runBlocking {
        dao.insertConversations(listOf(entity("conv-legacy")))
        dao.insertMessages(listOf(
            ConversationMessageEntity("u1", "conv-legacy", 0, "user", "旧格式问题"),
            ConversationMessageEntity("a1", "conv-legacy", 1, "assistant", "旧格式答案"),
        ))
        assertEquals(listOf("旧格式问题", "旧格式答案"), ConversationReferenceRepository.load(context, "conv-legacy")!!.map { it.content })
    }

    @Test fun characterReferenceUsesEditedBodyWhileKeepingOriginalJournal() = runBlocking {
        val id = "conv-character"
        val revisions = RoleplayMessageState(
            links = mapOf("block-1" to RoleplayMessageLink("reply", 0), "block-2" to RoleplayMessageLink("reply", 1)),
            revisions = mapOf("block-1" to RoleplayReplyRevision("原段一", listOf("新段一"), 0)),
        )
        dao.insertConversations(listOf(entity(id).copy(roleplayJson = "{}", revisionsJson = Json.encodeToString(revisions))))
        dao.insertMessages(listOf(
            ConversationMessageEntity("block-1", id, 0, "assistant", "新段一"),
            ConversationMessageEntity("block-2", id, 1, "assistant", "原段二"),
        ))
        val original = AgentConversationCodec.encodeTranscriptForStorage(listOf(ConversationMessage("assistant", "原段一\n\n原段二", messageId = "reply")))
        dao.updateContextCheckpoint(id, original, original)
        assertEquals("新段一\n\n原段二", ConversationReferenceRepository.load(context, id)!!.single().content)
        assertEquals("原段一\n\n原段二", AgentConversationCodec.decodeTranscript(dao.contextCheckpoint(id)!!.journalJson).single().content)
    }

    private fun entity(id: String) = ConversationEntity(id, "引用测试", false, createdAt = 1, updatedAt = 1)
}
