package io.github.mangi.eta.data.repository

import android.content.Context
import androidx.room.withTransaction
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.roleplay.RoleplayHistoryProjection
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.openTextStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/** 仅在模型读取引用时访问持久历史，不加载界面消息窗口、图片或其他会话。 */
internal object ConversationReferenceRepository {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(context: Context, id: String): List<ConversationMessage>? = withContext(Dispatchers.IO) {
        val database = EtaDatabase.get(context.applicationContext)
        database.withTransaction {
            val dao = database.conversationDao()
            val metadata = dao.conversation(id) ?: return@withTransaction null
            val checkpoint = dao.contextCheckpointRow(id)
            val journal = decode(dao, id, "journal", checkpoint?.journalJson)
                .ifEmpty { decode(dao, id, "history", checkpoint?.historyJson) }
                .ifEmpty {
                    buildList {
                        var offset = 0
                        while (true) {
                            val rows = dao.legacyMessageRowsPage(id, 128, offset)
                            if (rows.isEmpty()) break
                            rows.forEach { row ->
                                add(ConversationMessage(
                                    role = row.type,
                                    content = dao.restoreText("conversation_messages", row.id, "content", row.content),
                                    messageId = row.id,
                                ))
                            }
                            offset += rows.size
                        }
                    }
                }
            if (metadata.roleplayJson.isBlank() || metadata.revisionsJson.isBlank()) return@withTransaction journal
            val revisions = json.decodeFromString<RoleplayMessageState>(metadata.revisionsJson)
            if (revisions.revisions.isEmpty()) return@withTransaction journal
            val changed = revisions.revisions.keys.mapNotNullTo(mutableSetOf()) { revisions.links[it]?.transcriptMessageId }
            val ids = revisions.links.filterValues { it.transcriptMessageId in changed }.keys
            val contents = buildMap {
                ids.toList().chunked(128).forEach { page ->
                    dao.messageContents(id, page).forEach { row ->
                        put(row.id, dao.restoreText("conversation_messages", row.id, "content", row.content))
                    }
                }
            }
            RoleplayHistoryProjection.project(journal, revisions) { key -> revisions.revisions[key]?.content ?: contents[key] }
        }
    }

    /** 一条预览消息：正文是原文（可能含附件尾部块），由界面解析后截断显示。 */
    data class PreviewEntry(val id: String, val fromUser: Boolean, val text: String)

    /**
     * 引用预览：只读最近 [limit] 条文字消息，不解码历史日志、不加载图片或其他会话。
     * 会话已不存在时返回 null。
     */
    suspend fun preview(context: Context, id: String, limit: Int): List<PreviewEntry>? = withContext(Dispatchers.IO) {
        val dao = EtaDatabase.get(context.applicationContext).conversationDao()
        if (!dao.conversationExists(id)) return@withContext null
        dao.recentTextMessageRows(id, limit).asReversed().map { row ->
            PreviewEntry(
                id = row.id,
                fromUser = row.type == "user",
                text = dao.restoreText("conversation_messages", row.id, "content", row.content),
            )
        }
    }

    private fun decode(dao: ConversationDao, id: String, field: String, stored: String?): List<ConversationMessage> {
        if (stored.isNullOrBlank()) return emptyList()
        return dao.openTextStream("conversation_context_checkpoints", id, field, stored).use {
            AgentConversationCodec.decodeTranscript(it)
        }
    }
}
