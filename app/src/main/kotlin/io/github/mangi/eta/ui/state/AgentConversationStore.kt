package io.github.mangi.eta.ui.state

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import androidx.room.withTransaction
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.format.AgentFileChange
import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.data.db.ConversationContextCheckpointEntity
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMetadata
import io.github.mangi.eta.data.db.ConversationDao
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.ConversationStateEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.openTextStream
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.ConversationSearchRepository
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.core.safeStackTrace
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.MessageSourceUi
import io.github.mangi.eta.ui.model.ReplyTail
import io.github.mangi.eta.ui.model.ReplyVersions
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.TokenUsageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.ToolSummaryMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.pluginToolPresentation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

internal object AgentConversationStore {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    data class Snapshot(
        val selectedConversationId: String?,
        val conversationsById: Map<String, AgentChatHomeUiState>,
        val titles: Map<String, String>,
        val updatedAt: Map<String, Long>,
        val pinnedIds: Set<String> = emptySet(),
        /**
         * 加载后列表下标与库中 sort_index 不一致的会话。流式占位等未入库消息会在排序中留下空洞，
         * 重启后列表被压紧；增量保存按下标截断后缀，这些会话必须先整段重写一次。
         */
        val unalignedConversationIds: Set<String> = emptySet(),
    )

    private val saveMutex = Mutex()

    fun load(context: Context): Snapshot =
        runBlocking(Dispatchers.IO) {
            loadSnapshot(context.applicationContext)
        }

    suspend fun loadAsync(context: Context): Snapshot = withContext(Dispatchers.IO) {
        loadSnapshot(context.applicationContext)
    }

    suspend fun importConversation(
        context: Context,
        id: String,
        title: String,
        state: AgentChatHomeUiState,
        now: Long,
        ensureAllowed: () -> Unit,
    ) = saveMutex.withLock {
        withContext(Dispatchers.IO) {
            val database = EtaDatabase.get(context)
            val dao = database.conversationDao()
            database.withTransaction {
                ensureAllowed()
                check(dao.conversationMetadataRow(id) == null) { "conversation_import_id_exists" }
                dao.insertConversations(listOf(ConversationEntity(
                    id = id,
                    title = title,
                    thinkingEnabled = state.reasoningEffort.enablesReasoning,
                    reasoningEffort = AgentUltraMode.encodeStored(state.reasoningEffort, state.ultraMode),
                    createdAt = now,
                    updatedAt = now,
                    modelId = state.modelId,
                )))
                dao.insertMessages(state.messages.mapIndexed { index, message ->
                    checkNotNull(message.toEntityOrNull(id, index))
                })
                dao.updateContextCheckpoint(
                    id,
                    AgentConversationCodec.encodeConversationCheckpoint(state.history),
                    AgentConversationCodec.encodeTranscriptForStorage(state.journal),
                )
                ensureAllowed()
            }
        }
    }

    suspend fun save(
        context: Context,
        selectedConversationId: String?,
        conversationsById: Map<String, AgentChatHomeUiState>,
        titles: Map<String, String>,
        updatedAt: Map<String, Long>,
        pinnedIds: Set<String> = emptySet(),
    ) = AgentConversationPersistence().save(
        context, Snapshot(selectedConversationId, conversationsById, titles, updatedAt, pinnedIds),
    )

    internal suspend fun saveChanges(
        context: Context,
        selectedConversationId: String?,
        current: Map<String, AgentConversationPersistence.Content>,
        previous: Map<String, AgentConversationPersistence.Content>,
    ) {
        val appContext = context.applicationContext
        saveMutex.withLock {
            withContext(Dispatchers.IO) {
                var phase = "read_metadata"
                try {
                    val database = EtaDatabase.get(appContext)
                    val dao = database.conversationDao()
                    database.withTransaction {
                        val stored = dao.conversationIdentities().associateBy { it.id }
                        phase = "delete_conversations"
                        (stored.keys - current.keys).forEach { dao.deleteConversation(it) }
                        for ((id, state) in current) {
                            if (!state.isConversationLoaded) {
                                val row = stored[id] ?: continue
                                if (row.title != state.title || row.updatedAt != state.updatedAt || row.isPinned != state.isPinned) {
                                    dao.updateConversationTitle(id, state.title, state.updatedAt, state.isPinned)
                                }
                                continue
                            }
                            val old = previous[id].takeIf { id in stored && it?.isConversationLoaded == true }
                            if (old == null || !state.sameMetadata(old)) {
                                phase = "encode_metadata"
                                val row = ConversationEntity(
                                    id = id, title = state.title,
                                    thinkingEnabled = state.reasoningEffort.enablesReasoning,
                                    reasoningEffort = AgentUltraMode.encodeStored(state.reasoningEffort, state.ultraMode),
                                    appliedRuntimeRunIdsJson = json.encodeToString(state.appliedRuntimeRunIds),
                                    roleplayJson = state.roleplay?.let { json.encodeToString(it) }.orEmpty(),
                                    revisionsJson = when {
                                        state.roleplay != null -> json.encodeToString(state.roleplayMessages)
                                        state.replyVersions.isEmpty() -> ""
                                        else -> encodeReplies(id, state.replyVersions)
                                    },
                                    createdAt = stored[id]?.createdAt ?: state.updatedAt.takeIf { it != 0L } ?: System.currentTimeMillis(),
                                    updatedAt = state.updatedAt.takeIf { it != 0L } ?: System.currentTimeMillis(),
                                    modelId = state.modelId,
                                    isPinned = state.isPinned,
                                )
                                phase = "write_metadata"
                                dao.insertConversations(listOf(row))
                            }
                            if (old == null || state.history != old.history || state.journal != old.journal) {
                                val missing = dao.contextCheckpointRow(id) == null
                                phase = "encode_history"
                                val history = if (missing || old == null || state.history != old.history) {
                                    AgentConversationCodec.encodeConversationCheckpoint(state.history)
                                } else null
                                phase = "encode_journal"
                                val journal = if (missing || old == null || state.journal != old.journal) {
                                    AgentConversationCodec.encodeTranscriptForStorage(state.journal)
                                } else null
                                phase = "write_checkpoint"
                                dao.updateContextCheckpoint(id, history, journal)
                            }
                            val oldMessages = old?.messages.orEmpty()
                            var prefix = 0
                            val aligned = old != null && old.messageStartIndex == state.messageStartIndex &&
                                dao.nextMessageIndex(id) == old.messageStartIndex + oldMessages.size
                            while (aligned && prefix < minOf(oldMessages.size, state.messages.size)) {
                                val before = oldMessages[prefix]
                                val after = state.messages[prefix]
                                val sortIndex = state.messageStartIndex + prefix
                                if (before != after && before.toEntityOrNull(id, sortIndex) != after.toEntityOrNull(id, sortIndex)) break
                                prefix++
                            }
                            if (old == null || old.messages != state.messages || old.messageStartIndex != state.messageStartIndex) {
                                phase = "delete_message_suffix"
                                dao.deleteMessagesFrom(id, state.messageStartIndex + prefix)
                                for (index in prefix until state.messages.size) {
                                    phase = "encode_message"
                                    val row = state.messages[index].toEntityOrNull(id, state.messageStartIndex + index) ?: continue
                                    phase = "write_message"
                                    dao.insertMessages(listOf(row))
                                }
                            }
                            if (state.roleplay != null && state.roleplayMessages.revisions != old?.roleplayMessages?.revisions) {
                                val visibleIds = state.messages.mapTo(mutableSetOf()) { it.id }
                                for ((messageId, revision) in state.roleplayMessages.revisions) {
                                    if (messageId !in visibleIds && revision != old?.roleplayMessages?.revisions?.get(messageId)) {
                                        phase = "write_offscreen_revision"
                                        val updated = dao.updateMessageContent(id, messageId, revision.content)
                                        check(updated || old == null) { "Roleplay revision message missing" }
                                    }
                                }
                            }
                        }
                        phase = "write_selection"
                        val selected = selectedConversationId?.takeIf { it in current }
                            ?: current.maxByOrNull { it.value.updatedAt }?.key
                        if (selected == null) dao.deleteState()
                        else dao.insertState(ConversationStateEntity(selectedConversationId = selected))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    AndroidAgentLogger.error(
                        "Agent conversation persistence failed: phase=$phase type=${failure.safeLogType()}\n${failure.safeStackTrace()}",
                    )
                    throw failure
                }
            }
        }
    }

    private suspend fun loadSnapshot(context: Context): Snapshot {
        val dao = EtaDatabase.get(context).conversationDao()
        val conversations = dao.conversationIndex()
        if (conversations.isEmpty()) {
            return Snapshot(
                selectedConversationId = null,
                conversationsById = emptyMap(),
                titles = emptyMap(),
                updatedAt = emptyMap(),
            )
        }

        val states = linkedMapOf<String, AgentChatHomeUiState>()
        val titles = mutableMapOf<String, String>()
        val updatedAt = mutableMapOf<String, Long>()
        val pinnedIds = mutableSetOf<String>()
        conversations.forEach { conversation ->
            val reasoning = AgentUltraMode.decodeStored(conversation.reasoningEffort)
            val effort = reasoning.effort
            val character = if (conversation.hasRoleplay) loadCharacterSummary(dao, conversation.id) else null
            states[conversation.id] = AgentChatHomeUiState(
                messages = listOfNotNull(conversation.messageId?.let { messageId ->
                    ConversationMessageEntity(
                        id = messageId, conversationId = conversation.id, sortIndex = 0,
                        type = conversation.messageType.orEmpty(), content = conversation.messagePreview.orEmpty(),
                        toolName = conversation.toolName,
                    ).toMessageOrNull()
                }),
                input = "", isStreaming = false, thinkingEnabled = effort.enablesReasoning,
                reasoningEffort = effort, ultraMode = reasoning.ultraMode,
                modelId = conversation.modelId, isConversationLoaded = false,
                conversationCharacterId = character?.id,
                conversationCharacterName = character?.name, conversationCharacterAvatarPath = character?.avatarPath,
            )
            titles[conversation.id] = conversation.title.takeUnless { it == LEGACY_UNNAMED_TITLE }.orEmpty()
            updatedAt[conversation.id] = conversation.updatedAt
            if (conversation.isPinned) pinnedIds += conversation.id
        }

        val selected = dao.state()?.selectedConversationId
            ?.takeIf { it in states }
            ?: states.keys.first()
        val loaded = loadConversation(context, selected)
        if (loaded != null) states[selected] = loaded
        val unaligned = if (loaded != null &&
            dao.nextMessageIndex(selected) != loaded.messageStartIndex + loaded.messages.size
        ) setOf(selected) else emptySet()

        return Snapshot(
            selectedConversationId = selected,
            conversationsById = states,
            titles = titles,
            updatedAt = updatedAt,
            pinnedIds = pinnedIds,
            unalignedConversationIds = unaligned,
        )
    }

    data class MessagePage(
        val messages: List<AgentChatMessageUi>,
        val startIndex: Int,
        val hasEarlierMessages: Boolean,
    )

    suspend fun loadConversation(context: Context, conversationId: String): AgentChatHomeUiState? = withContext(Dispatchers.IO) {
        val database = EtaDatabase.get(context.applicationContext)
        database.withTransaction {
            val dao = database.conversationDao()
            val conversation = dao.conversation(conversationId) ?: return@withTransaction null
            val page = loadMessagePage(dao, conversationId, Int.MAX_VALUE)
            val checkpoint = dao.contextCheckpointRow(conversationId)
            val journal = decodeCheckpoint(dao, conversationId, "journal", checkpoint?.journalJson)
            val history = if (checkpoint != null && checkpoint.historyJson == checkpoint.journalJson &&
                !checkpoint.historyJson.startsWith(io.github.mangi.eta.data.db.ChunkedTextDao.REFERENCE_PREFIX)
            ) journal else decodeCheckpoint(dao, conversationId, "history", checkpoint?.historyJson)
            val state = AgentChatHomeUiState(
                roleplay = conversation.roleplayJson.takeIf(String::isNotBlank)?.let { json.decodeFromString<RoleplayBinding>(it) },
                roleplayMessages = conversation.revisionsJson.takeIf { conversation.roleplayJson.isNotBlank() && it.isNotBlank() }?.let {
                    json.decodeFromString<RoleplayMessageState>(it)
                } ?: RoleplayMessageState(),
                replyVersions = conversation.revisionsJson.takeIf { conversation.roleplayJson.isBlank() && it.isNotBlank() }
                    ?.let(::decodeReplies).orEmpty(),
                journal = journal,
                messages = page.messages,
                history = history.ifEmpty { loadLegacyHistory(dao, conversationId) },
                appliedRuntimeRunIds = conversation.appliedRuntimeRunIdsJson.toStringList(),
                input = "", isStreaming = false,
                thinkingEnabled = conversation.reasoningEffortValue.enablesReasoning,
                reasoningEffort = conversation.reasoningEffortValue,
                ultraMode = AgentUltraMode.decodeStored(conversation.reasoningEffort).ultraMode,
                modelId = conversation.modelId,
                messageStartIndex = page.startIndex,
                hasEarlierMessages = page.hasEarlierMessages,
            )
            RoleplayConversationReducer.decorate(state.copy(roleplayOriginalContents =
                loadRoleplayMessageContents(dao, conversationId, RoleplayConversationReducer.requiredOriginalContentIds(state))))
        }
    }

    suspend fun loadEarlierMessages(context: Context, conversationId: String, before: Int): MessagePage =
        withContext(Dispatchers.IO) {
            val database = EtaDatabase.get(context.applicationContext)
            database.withTransaction { loadMessagePage(database.conversationDao(), conversationId, before) }
        }

    suspend fun loadRecentMessages(context: Context, conversationId: String): MessagePage =
        loadEarlierMessages(context, conversationId, Int.MAX_VALUE)

    fun shouldReleaseEarlierMessages(messageCount: Int): Boolean = messageCount > MESSAGE_LOAD_PAGE_SIZE * 3

    suspend fun loadRoleplayMessageContents(context: Context, conversationId: String, ids: Set<String>): Map<String, String> =
        withContext(Dispatchers.IO) {
            val database = EtaDatabase.get(context.applicationContext)
            database.withTransaction { loadRoleplayMessageContents(database.conversationDao(), conversationId, ids) }
        }

    private suspend fun loadRoleplayMessageContents(dao: ConversationDao, conversationId: String, ids: Set<String>): Map<String, String> =
        buildMap {
            for (page in ids.chunked(MESSAGE_LOAD_PAGE_SIZE)) {
                dao.messageContents(conversationId, page).forEach { row ->
                    put(row.id, dao.restoreText("conversation_messages", row.id, "content", row.content))
                }
            }
        }

    private suspend fun loadMessagePage(dao: ConversationDao, conversationId: String, before: Int): MessagePage {
        val rows = backfillFileChanges(dao, conversationId, dao.messagesBefore(conversationId, before, MESSAGE_LOAD_PAGE_SIZE))
        val startIndex = rows.firstOrNull()?.sortIndex ?: 0
        return MessagePage(rows.mapNotNull { it.toMessageOrNull() }, startIndex, dao.hasMessagesBefore(conversationId, startIndex))
    }

    /** 本进程里已经补过、或在历史里找不到原调用的写文件记录，不再为它们重复解码会话历史。 */
    private val fileChangeBackfillTried: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * 早于改动摘要的写文件记录只有文件这一行，工具行因此没有增删行数与预览。按工具调用 id 从会话的
     * 上下文日志与模型历史里取回当时的参数和结果，补出摘要并写回；之后各条加载路径读到的都是完整记录。
     * 历史里已经没有这次调用（例如被压缩掉）的保持原样；补记出错只记日志，不影响加载。
     */
    private suspend fun backfillFileChanges(
        dao: ConversationDao,
        conversationId: String,
        rows: List<ConversationMessageEntity>,
    ): List<ConversationMessageEntity> {
        val pending = rows.mapNotNull { row ->
            val callId = row.legacyFileWriteCallId() ?: return@mapNotNull null
            if (fileChangeBackfillTried.add(row.id)) row.id to callId else null
        }.toMap()
        if (pending.isEmpty()) return rows
        return try {
            val calls = fileWriteCalls(dao, conversationId, pending.values.toSet())
            if (calls.isEmpty()) {
                rows
            } else {
                rows.map { row ->
                    val call = pending[row.id]?.let(calls::get) ?: return@map row
                    val content = AgentFileChange.backfill(row.content, row.toolName.orEmpty(), call.first, call.second)
                        ?: return@map row
                    if (dao.updateMessageContent(conversationId, row.id, content)) row.copy(content = content) else row
                }
            }
        } catch (cancelled: CancellationException) {
            fileChangeBackfillTried.removeAll(pending.keys)
            throw cancelled
        } catch (failure: Throwable) {
            AndroidAgentLogger.warn("Agent file change backfill skipped: type=${failure.safeLogType()}")
            rows
        }
    }

    /** 写文件工具行的 id 是 “运行-tool-轮次-调用 id”；已带改动摘要或不是写文件记录时返回 null。 */
    private fun ConversationMessageEntity.legacyFileWriteCallId(): String? {
        if (type != TYPE_TOOL || toolName?.let { it in AgentFileReference.WRITING_TOOLS } != true) return null
        if (!content.startsWith(AgentFileReference.PREFIX) || '\n' in content) return null
        return TOOL_MESSAGE_CALL_ID.find(id)?.groupValues?.get(1)?.takeIf { it != "unknown" }
    }

    /** 按调用 id 取回写文件调用的参数 JSON 与结果正文（编辑时结果给出替换处数）；先查上下文日志，缺的再查模型历史。 */
    private suspend fun fileWriteCalls(
        dao: ConversationDao,
        conversationId: String,
        callIds: Set<String>,
    ): Map<String, Pair<String, String?>> {
        val checkpoint = dao.contextCheckpointRow(conversationId) ?: return emptyMap()
        val arguments = HashMap<String, String>()
        val results = HashMap<String, String>()
        fun collect(messages: List<AgentModelClient.ConversationMessage>) {
            for (message in messages) {
                if (message.role == "tool") {
                    if (message.toolCallId in callIds) results.putIfAbsent(message.toolCallId, message.content)
                    continue
                }
                if (message.role != "assistant" || message.toolCallsJson.isBlank()) continue
                val calls = runCatching { JSONArray(message.toolCallsJson) }.getOrNull() ?: continue
                for (index in 0 until calls.length()) {
                    val call = calls.optJSONObject(index) ?: continue
                    val id = call.optString("id")
                    if (id !in callIds) continue
                    when (val raw = call.optJSONObject("function")?.opt("arguments")) {
                        is String -> arguments.putIfAbsent(id, raw)
                        is JSONObject -> arguments.putIfAbsent(id, raw.toString())
                    }
                }
            }
        }
        collect(decodeCheckpoint(dao, conversationId, "journal", checkpoint.journalJson))
        val historyIsJournal = checkpoint.historyJson == checkpoint.journalJson &&
            !checkpoint.historyJson.startsWith(io.github.mangi.eta.data.db.ChunkedTextDao.REFERENCE_PREFIX)
        if (!arguments.keys.containsAll(callIds) && !historyIsJournal) {
            collect(decodeCheckpoint(dao, conversationId, "history", checkpoint.historyJson))
        }
        return arguments.mapValues { (id, json) -> json to results[id] }
    }

    suspend fun loadAllMessages(context: Context, conversationId: String): List<AgentChatMessageUi> =
        withContext(Dispatchers.IO) {
            val database = EtaDatabase.get(context.applicationContext)
            database.withTransaction {
                val dao = database.conversationDao()
                buildList {
                    var offset = 0
                    while (true) {
                        val page = dao.messagesPage(conversationId, MESSAGE_LOAD_PAGE_SIZE, offset)
                        page.mapNotNullTo(this) { it.toMessageOrNull() }
                        if (page.size < MESSAGE_LOAD_PAGE_SIZE) break
                        offset += page.size
                    }
                }
            }
        }

    suspend fun searchConversationIds(
        context: Context,
        query: String,
        matchingNoticeCodes: List<SystemNoticeCode> = emptyList(),
    ): Set<String> = ConversationSearchRepository.search(context, query, matchingNoticeCodes.map { it.wireValue })

    fun unloadConversation(state: AgentChatHomeUiState): AgentChatHomeUiState = state.copy(
        messages = listOfNotNull(state.messages.lastOrNull()?.let { message -> when (message) {
            is UserMessageUi -> message.copy(content = message.content.take(256), images = emptyList())
            is AgentMessageUi -> message.copy(content = message.content.take(256), sources = emptyList())
            is ThinkingMessageUi -> message.copy(content = message.content.take(256))
            is ToolActivityMessageUi -> message.copy(
                argumentsSummary = message.argumentsSummary.take(256), command = message.command?.take(256),
                resultSummary = message.resultSummary?.take(256),
                presentationJson = null,
            )
            else -> message
        } }),
        history = emptyList(), journal = emptyList(), roleplay = null, roleplayMessages = RoleplayMessageState(),
        replyVersions = emptyMap(),
        appliedRuntimeRunIds = emptyList(), isConversationLoaded = false, messageStartIndex = 0, hasEarlierMessages = false,
        conversationCharacterId = state.roleplay?.characterId ?: state.conversationCharacterId,
        conversationCharacterName = state.roleplay?.characterName ?: state.conversationCharacterName,
        conversationCharacterAvatarPath = state.roleplay?.avatarPath ?: state.conversationCharacterAvatarPath,
        roleplayOriginalContents = emptyMap(),
    )

    suspend fun syncCharacterBindings(
        context: Context,
        conversationIds: Set<String>,
        characterId: String,
        cardSnapshotJson: String,
        characterName: String,
        avatarPath: String?,
    ) {
        if (conversationIds.isEmpty()) return
        val appContext = context.applicationContext
        saveMutex.withLock {
            withContext(Dispatchers.IO) {
                val database = EtaDatabase.get(appContext)
                val dao = database.conversationDao()
                database.withTransaction {
                    for (conversationId in conversationIds) {
                        val raw = dao.roleplayJson(conversationId)?.takeIf(String::isNotBlank) ?: continue
                        val binding = json.decodeFromString<RoleplayBinding>(raw)
                        if (binding.characterId != characterId) continue
                        val updated = binding.copy(
                            cardSnapshotJson = cardSnapshotJson,
                            characterName = characterName,
                            avatarPath = avatarPath,
                        )
                        if (updated != binding) {
                            dao.updateRoleplayJson(conversationId, json.encodeToString(updated))
                        }
                    }
                }
            }
        }
    }

    private data class CharacterSummary(
        val id: String?,
        val name: String?,
        val avatarPath: String?,
    )

    private suspend fun loadCharacterSummary(dao: ConversationDao, conversationId: String): CharacterSummary? {
        val stored = dao.roleplayJsonRow(conversationId)?.takeIf { it.isNotBlank() } ?: return null
        return dao.openTextStream("conversations", conversationId, "roleplay", stored).use { stream ->
            JsonReader(stream.reader(Charsets.UTF_8)).use { reader ->
                var id: String? = null
                var name: String? = null
                var avatarPath: String? = null
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "characterId" -> id = reader.nextString()
                        "characterName" -> name = reader.nextString()
                        "avatarPath" -> if (reader.peek() == JsonToken.NULL) reader.nextNull() else avatarPath = reader.nextString()
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                check(reader.peek() == JsonToken.END_DOCUMENT) { "Invalid roleplay payload trailing data" }
                CharacterSummary(id = id, name = name, avatarPath = avatarPath)
            }
        }
    }

    private fun decodeCheckpoint(dao: ConversationDao, conversationId: String, field: String, stored: String?): List<AgentModelClient.ConversationMessage> {
        if (stored.isNullOrBlank()) return emptyList()
        return dao.openTextStream("conversation_context_checkpoints", conversationId, field, stored).use { stream ->
            AgentConversationCodec.decodeTranscript(stream)
        }
    }

    private suspend fun loadLegacyHistory(dao: ConversationDao, conversationId: String): List<AgentModelClient.ConversationMessage> =
        buildList {
            var offset = 0
            while (true) {
                val page = dao.legacyMessageRowsPage(conversationId, MESSAGE_LOAD_PAGE_SIZE, offset)
                    .map { dao.restoreMessage(it) }
                addAll(page.toLegacyHistory())
                if (page.size < MESSAGE_LOAD_PAGE_SIZE) break
                offset += page.size
            }
        }

    private val ConversationMetadata.reasoningEffortValue: ReasoningEffort
        get() = AgentUltraMode.decodeStored(reasoningEffort).effort

    // 复用 revisions_json 的分块存储和备份路径。未选版本与普通消息使用同一套脱敏和序列化。
    @Serializable
    private data class StoredReplies(val replyVersions: Map<String, ReplyVersions<StoredTail>> = emptyMap())

    @Serializable
    private data class StoredTail(
        val messages: List<ConversationMessageEntity>,
        val journal: String,
        val history: String? = null,
    )

    private val replyJson = Json { ignoreUnknownKeys = true }

    private fun encodeReplies(id: String, replies: Map<String, ReplyVersions<ReplyTail>>) =
        replyJson.encodeToString(StoredReplies(replies.mapValues { (_, versions) ->
            versions.map { tail ->
                StoredTail(
                    tail.messages.mapIndexedNotNull { i, message -> message.toEntityOrNull(id, i) },
                    AgentConversationCodec.encodeTranscriptForStorage(tail.journal),
                    tail.compactedHistory?.let(AgentConversationCodec::encodeConversationCheckpoint),
                )
            }
        }))

    private fun decodeReplies(raw: String) =
        replyJson.decodeFromString<StoredReplies>(raw).replyVersions.mapValues { (_, versions) ->
            versions.map { tail ->
                ReplyTail(
                    tail.messages.mapNotNull { it.toMessageOrNull() },
                    AgentConversationCodec.decodeTranscript(tail.journal),
                    tail.history?.let { AgentConversationCodec.decodeTranscript(it) },
                )
            }
        }

    private fun AgentChatMessageUi.toEntityOrNull(
        conversationId: String,
        sortIndex: Int,
    ): ConversationMessageEntity? =
        when (this) {
            is UserMessageUi -> ConversationMessageEntity(
                id = id,
                conversationId = conversationId,
                sortIndex = sortIndex,
                type = TYPE_USER,
                content = content,
                imagesJson = images.toJsonArrayString(),
                isEdited = isEdited,
                sentAtMillis = sentAtMillis,
            )

            is AgentMessageUi -> {
                if (content.isBlank() && isStreaming) {
                    null
                } else {
                    ConversationMessageEntity(
                        id = id,
                        conversationId = conversationId,
                        sortIndex = sortIndex,
                        type = TYPE_ASSISTANT,
                        content = content,
                        renderMarkdown = renderMarkdown,
                        contextTokens = usage?.contextTokens,
                        inputTokens = usage?.inputTokens,
                        outputTokens = usage?.outputTokens,
                        reasoningTokens = usage?.reasoningTokens,
                        cachedTokens = usage?.cachedTokens,
                        cacheWriteTokens = usage?.cacheWriteTokens,
                        stepCount = usage?.stepCount,
                        llmMs = usage?.llmMs,
                        toolMs = usage?.toolMs,
                        ttftMs = usage?.ttftMs,
                        ttftSteps = usage?.ttftSteps,
                        decodeMs = usage?.decodeMs,
                        decodeTokens = usage?.decodeTokens,
                        sourcesJson = sources.toSourcesJsonString(),
                    )
                }
            }

            is SystemNoticeMessageUi -> ConversationMessageEntity(
                id = id,
                conversationId = conversationId,
                sortIndex = sortIndex,
                type = TYPE_SYSTEM_NOTICE,
                content = code.wireValue,
                resultSummary = detail,
                // 系统提示不用工具状态列，借它记下失败类别，重新打开会话后错误框仍有充值入口。
                toolStatus = NOTICE_BALANCE_EXHAUSTED.takeIf { balanceExhausted },
                contextTokens = contextTokens ?: tokensBefore,
                inputTokens = usage?.inputTokens,
                outputTokens = usage?.outputTokens,
                reasoningTokens = usage?.reasoningTokens,
                cachedTokens = usage?.cachedTokens,
                cacheWriteTokens = usage?.cacheWriteTokens,
                compactionArchiveId = archiveId.takeIf { it.isNotBlank() },
                stepCount = usage?.stepCount,
                llmMs = usage?.llmMs,
                toolMs = usage?.toolMs,
                ttftMs = usage?.ttftMs,
                ttftSteps = usage?.ttftSteps,
                decodeMs = usage?.decodeMs,
                decodeTokens = usage?.decodeTokens,
                renderMarkdown = false,
            )

            is ThinkingMessageUi -> ConversationMessageEntity(
                id = id,
                conversationId = conversationId,
                sortIndex = sortIndex,
                type = TYPE_THINKING,
                content = content,
                elapsedSeconds = elapsedSeconds,
            )

            is ToolActivityMessageUi -> if (preparation != null) null else ConversationMessageEntity(
                id = id,
                conversationId = conversationId,
                sortIndex = sortIndex,
                type = TYPE_TOOL,
                content = command.orEmpty(),
                toolName = toolName,
                toolStatus = status.name,
                argumentsSummary = argumentsSummary,
                resultSummary = resultSummary,
                imageCount = imageCount,
                // 工具行没有来源列表，借其 JSON 列保存带 kind/version 标记的展示快照。
                sourcesJson = presentationJson?.takeIf {
                    pluginToolPresentation(it, toolName) != null
                } ?: "[]",
            )

            is ToolSummaryMessageUi -> ConversationMessageEntity(
                id = id,
                conversationId = conversationId,
                sortIndex = sortIndex,
                type = TYPE_TOOL_SUMMARY,
                content = "",
                toolsJson = tools.toJsonArrayString(),
            )

            else -> null
        }

    private fun ConversationMessageEntity.toMessageOrNull(): AgentChatMessageUi? =
        when (type) {
            TYPE_USER -> UserMessageUi(
                id = id,
                content = content,
                images = imagesJson.toStringList(),
                isEdited = isEdited,
                sentAtMillis = sentAtMillis,
            )

            TYPE_ASSISTANT -> AgentMessageUi(
                id = id,
                content = content,
                isStreaming = false,
                renderMarkdown = renderMarkdown ?: true,
                usage = TokenUsageUi(
                    contextTokens = contextTokens,
                    inputTokens = inputTokens,
                    outputTokens = outputTokens,
                    reasoningTokens = reasoningTokens,
                    cachedTokens = cachedTokens,
                    cacheWriteTokens = cacheWriteTokens,
                    stepCount = stepCount,
                    llmMs = llmMs,
                    toolMs = toolMs,
                    ttftMs = ttftMs,
                    ttftSteps = ttftSteps,
                    decodeMs = decodeMs,
                    decodeTokens = decodeTokens,
                ).takeUnless { it.isEmpty },
                sources = sourcesJson.toSourceList(),
            )

            TYPE_SYSTEM_NOTICE -> SystemNoticeCode.fromWireValue(content)?.let { code ->
                val noticeUsage = TokenUsageUi(
                    inputTokens = inputTokens,
                    outputTokens = outputTokens,
                    reasoningTokens = reasoningTokens,
                    cachedTokens = cachedTokens,
                    cacheWriteTokens = cacheWriteTokens,
                    requestKind = if (code == SystemNoticeCode.ContextCompaction) {
                        io.github.mangi.eta.agent.runtime.AgentTokenUsage.REQUEST_KIND_COMPACTION
                    } else null,
                    stepCount = stepCount,
                    llmMs = llmMs,
                    toolMs = toolMs,
                    ttftMs = ttftMs,
                    ttftSteps = ttftSteps,
                    decodeMs = decodeMs,
                    decodeTokens = decodeTokens,
                ).takeUnless { it.isEmpty }
                val storedBefore = if (code == SystemNoticeCode.ContextCompaction && noticeUsage != null) {
                    contextTokens
                } else null
                SystemNoticeMessageUi(
                    id = id,
                    code = code,
                    detail = resultSummary,
                    contextTokens = if (storedBefore != null) null else contextTokens,
                    usage = noticeUsage,
                    archiveId = compactionArchiveId.orEmpty(),
                    tokensBefore = storedBefore,
                    balanceExhausted = code == SystemNoticeCode.RuntimeFailed && toolStatus == NOTICE_BALANCE_EXHAUSTED,
                )
            }

            TYPE_THINKING -> ThinkingMessageUi(
                id = id,
                content = content,
                isStreaming = false,
                elapsedSeconds = elapsedSeconds,
                collapsed = true,
            )

            TYPE_TOOL -> ToolActivityMessageUi(
                id = id,
                toolName = toolName.orEmpty(),
                status = toolStatus.orEmpty().toToolStatus(),
                argumentsSummary = argumentsSummary.orEmpty(),
                command = content.takeIf(String::isNotBlank),
                resultSummary = resultSummary,
                imageCount = imageCount,
                presentationJson = sourcesJson.takeIf {
                    pluginToolPresentation(it, toolName.orEmpty()) != null
                },
            )

            TYPE_TOOL_SUMMARY -> ToolSummaryMessageUi(
                id = id,
                tools = toolsJson.toStringList(),
            )

            else -> null
        }

    private fun String.toToolStatus(): ToolActivityStatusUi =
        runCatching { ToolActivityStatusUi.valueOf(this) }.getOrNull()
            ?.let { status ->
                if (status == ToolActivityStatusUi.Running) ToolActivityStatusUi.Unknown else status
            }
            ?: ToolActivityStatusUi.Unknown

    private fun List<String>.toJsonArrayString(): String =
        JSONArray().also { array ->
            forEach { array.put(it) }
        }.toString()

    private fun String.toStringList(): List<String> =
        runCatching {
            val array = JSONArray(this)
            buildList {
                for (index in 0 until array.length()) {
                    array.optString(index).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }.getOrDefault(emptyList())

    private fun List<MessageSourceUi>.toSourcesJsonString(): String =
        if (isEmpty()) {
            "[]"
        } else {
            JSONArray().also { array ->
                forEach { source ->
                    array.put(
                        org.json.JSONObject()
                            .put("url", source.url)
                            .put("title", source.title),
                    )
                }
            }.toString()
        }

    private fun String.toSourceList(): List<MessageSourceUi> =
        if (isBlank() || this == "[]") {
            emptyList()
        } else {
            runCatching {
                val array = JSONArray(this)
                buildList {
                    for (index in 0 until array.length()) {
                        val item = array.optJSONObject(index) ?: continue
                        val url = item.optString("url").trim()
                        if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                            add(MessageSourceUi(url = url, title = item.optString("title").trim()))
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    private fun List<ConversationMessageEntity>.toLegacyHistory(): List<AgentModelClient.ConversationMessage> =
        mapNotNull { message ->
            when (message.type) {
                TYPE_USER -> AgentModelClient.ConversationMessage(
                    role = "user",
                    content = message.content,
                )
                TYPE_ASSISTANT -> message.content
                    .takeIf { it.isNotBlank() }
                    ?.let { content ->
                        AgentModelClient.ConversationMessage(
                            role = "assistant",
                            content = content,
                        )
                    }
                else -> null
            }
        }

    private const val TYPE_USER = "user"
    private const val TYPE_ASSISTANT = "assistant"
    private const val TYPE_SYSTEM_NOTICE = "system_notice"
    private const val TYPE_THINKING = "thinking"
    private const val TYPE_TOOL = "tool"
    private const val TYPE_TOOL_SUMMARY = "tool_summary"
    private const val NOTICE_BALANCE_EXHAUSTED = "balance_exhausted"
    private const val MESSAGE_LOAD_PAGE_SIZE = 128
    private const val LEGACY_UNNAMED_TITLE = "新对话"
    private val TOOL_MESSAGE_CALL_ID = Regex("-tool-\\d+-(.+)$")
}
