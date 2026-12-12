package io.github.mangi.eta.data.sync

import androidx.room.withTransaction
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.ConversationGroupRepository
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 由持有侧栏和保存队列的状态层协调；联网期间不占用会话写锁。 */
internal interface ConversationSyncAccess {
    suspend fun flushConversations()
    suspend fun applyConversations(changed: Set<String>, write: suspend () -> Unit)
}

@Serializable
private data class SyncedConversation(
    val conversation: ConversationEntity,
    val messages: List<ConversationMessageEntity>,
    val version: Int = 1,
)

internal class ConversationSyncSource(
    private val database: EtaDatabase,
    private val access: ConversationSyncAccess,
) : SyncSource {
    override val kind = SyncKinds.CONVERSATION
    private val dao = database.conversationDao()
    private val before = mutableMapOf<String, String?>()
    private val pending = linkedMapOf<String, () -> SyncRecord>()

    override suspend fun index(): SyncIndex {
        access.flushConversations()
        val times = dao.conversationIdentities().associate { it.id to it.updatedAt }
        return SyncIndex(times.keys, times) { id ->
            val payload = database.withTransaction { read(id) }
            before[id] = payload?.let(SyncHash::of)
            payload
        }
    }

    override suspend fun adopt(record: SyncRecord, reload: () -> SyncRecord): SyncRecord {
        pending[record.id] = reload
        return record
    }

    override suspend fun commit() {
        if (pending.isEmpty()) return
        access.applyConversations(pending.keys) {
            val deleted = mutableListOf<String>()
            database.withTransaction {
                for ((id, decode) in pending) {
                    currentCoroutineContext().ensureActive()
                    // 下载期间若本机又有编辑，整批回滚，不推进游标。
                    check(read(id)?.let(SyncHash::of) == before.getValue(id)) {
                        AppStrings.get(R.string.data_sync_conversation_changed, "对话已变化，请重新同步")
                    }
                    val record = decode()
                    if (record.deleted) {
                        dao.deleteConversation(id)
                        deleted += id
                    } else {
                        write(id, json.decodeFromString<SyncedConversation>(record.payload))
                    }
                }
            }
            deleted.forEach(ConversationGroupRepository::forgetConversation)
        }
        pending.clear()
    }

    private suspend fun read(id: String): String? {
        val meta = dao.conversationMetadataRow(id) ?: return null
        // 只取可移植字段，运行标记、角色头像、本地历史与工具原始参数不进入云端。
        val conversation = ConversationEntity(
            id, meta.title, meta.thinkingEnabled, meta.reasoningEffort,
            createdAt = meta.createdAt, updatedAt = meta.updatedAt, modelId = meta.modelId, isPinned = meta.isPinned,
        )
        val messages = mutableListOf<ConversationMessageEntity>()
        dao.forEachMessage(id) { row ->
            val content = dao.restoreText("conversation_messages", row.id, "content", row.content)
            messages += row.copy(content = content).portable(messages.size)
        }
        return json.encodeToString(SyncedConversation(conversation, messages))
    }

    private suspend fun write(id: String, incoming: SyncedConversation) {
        val meta = incoming.conversation
        require(incoming.version == 1 && meta.id == id && id.isNotBlank()) { invalidPayload() }
        val ids = mutableSetOf<String>()
        val messages = incoming.messages.mapIndexed { i, row ->
            require(row.conversationId == id && row.sortIndex == i && row.id.isNotBlank() && ids.add(row.id)) { invalidPayload() }
            row.portable(i)
        }
        ids.chunked(PAGE_SIZE).forEach { require(!dao.hasForeignMessages(id, it)) { invalidPayload() } }
        val local = dao.conversation(id)
        val localMedia = mutableMapOf<String, ConversationMessageEntity>()
        var sameMessages = local != null
        var count = 0
        if (local != null) dao.forEachMessage(id) { raw ->
            val row = dao.restoreMessage(raw)
            val portable = row.portable(count)
            if (row.imagesJson != "[]" || row.content != portable.content || row.imageCount != 0) localMedia[row.id] = row
            if (portable != messages.getOrNull(count)) sameMessages = false
            count++
        }
        dao.insertConversations(listOf(meta.copy(
            historyJson = "[]", appliedRuntimeRunIdsJson = local?.appliedRuntimeRunIdsJson ?: "[]",
            roleplayJson = local?.roleplayJson.orEmpty(), revisionsJson = local?.revisionsJson.orEmpty(),
        )))
        if (sameMessages && count == messages.size) return

        val restored = messages.map { row ->
            val original = localMedia[row.id]?.takeIf { it.type == row.type } ?: return@map row
            row.copy(
                imagesJson = original.imagesJson, imageCount = original.imageCount,
                content = if (original.portable(row.sortIndex).content == row.content) original.content else row.content,
            )
        }
        dao.deleteMessagesFrom(id, 0)
        dao.insertMessages(restored)
        // 不带走设备上的模型请求和工具上下文。用可见文字重建可续聊、可分支的上下文。
        val transcript = restored.filter { it.type in dialogue && it.content.isNotBlank() }.map {
            ConversationMessage(role = it.type, content = it.content, messageId = it.id)
        }
        dao.updateContextCheckpoint(id, AgentConversationCodec.encodeConversationCheckpoint(transcript),
            AgentConversationCodec.encodeTranscriptForStorage(transcript))
    }

    private suspend inline fun ConversationDao.forEachMessage(id: String, consume: (ConversationMessageEntity) -> Unit) {
        var offset = 0
        while (true) {
            val page = messageRowsPage(id, PAGE_SIZE, offset)
            page.forEach(consume)
            if (page.size < PAGE_SIZE) return
            offset += page.size
        }
    }

    private fun ConversationMessageEntity.portable(position: Int): ConversationMessageEntity {
        val text = if (type == "user") AgentFileReferencePromptCodec.parse(content).request else content
        return copy(
            sortIndex = position, content = text.withoutMedia(), imagesJson = "[]", imageCount = 0,
            compactionArchiveId = null, argumentsSummary = argumentsSummary?.withoutMedia(),
            resultSummary = resultSummary?.withoutMedia(), sourcesJson = sourcesJson.withoutMedia(),
            toolsJson = toolsJson.withoutMedia(),
        )
    }

    private fun String.withoutMedia() = if (contains("data:", ignoreCase = true)) dataUri.replace(this, "") else this

    private fun invalidPayload() = AppStrings.get(R.string.data_sync_payload_invalid, "同步数据不完整，请重新同步")

    private companion object {
        const val PAGE_SIZE = 128
        val json = Json { ignoreUnknownKeys = true }
        val dialogue = setOf("user", "assistant")
        val dataUri = Regex("""data:[^\s,;]+(?:;[^\s,;]+)*;base64,[A-Za-z0-9+/_=\-]+""", RegexOption.IGNORE_CASE)
    }
}
