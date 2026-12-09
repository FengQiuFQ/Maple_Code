package io.github.mangi.eta.ui.state

import android.content.Context
import android.text.format.DateFormat
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.AgentFileReferencePolicy
import io.github.mangi.eta.agent.model.AgentFileReferencePromptCodec
import io.github.mangi.eta.agent.runtime.GuiControlStatus
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ConversationModeUi
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.model.contentMatches
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.TimeZone

/**
 * 将内存中的会话集合投影为侧栏摘要列表；仅重算变化的摘要、排序和正文检索结果。
 */
internal class ConversationSummaryProjector(
    private val appContext: Context,
    private val noticeText: (SystemNoticeCode) -> String,
    private val guiStatus: (String) -> GuiControlStatus?,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    // 内容匹配按（查询词, 会话状态引用）缓存：刷新摘要时未变化的会话不重复全文扫描。
    private val contentMatchCache = mutableMapOf<String, ContentMatchCacheEntry>()
    private val summaryCache = mutableMapOf<String, SummaryCacheEntry>()
    private var summaryEnvironment: SummaryEnvironment? = null
    private var sourceIds: List<String> = emptyList()
    private var sortedIds: List<String> = emptyList()
    private var sortedUpdatedAt: Map<String, Long>? = null
    private var sortedPinnedIds: Set<String>? = null
    private var lastSummaries: List<ConversationSummaryUi> = emptyList()

    fun clearCache() {
        contentMatchCache.clear()
        summaryCache.clear()
        summaryEnvironment = null
        sourceIds = emptyList()
        sortedIds = emptyList()
        sortedUpdatedAt = null
        sortedPinnedIds = null
        lastSummaries = emptyList()
    }

    fun evict(conversationId: String) {
        contentMatchCache.remove(conversationId)
        summaryCache.remove(conversationId)
    }

    fun project(
        conversationsById: Map<String, AgentChatHomeUiState>,
        titles: Map<String, String>,
        updatedAt: Map<String, Long>,
        pinnedIds: Set<String>,
        searchQuery: String,
        persistedSearchMatches: Set<String>,
    ): List<ConversationSummaryUi> {
        val now = nowMillis()
        val timeZone = TimeZone.getDefault()
        val environment = SummaryEnvironment(
            locale = appContext.resources.configuration.locales[0],
            timeZone = timeZone,
            date = Instant.ofEpochMilli(now).atZone(timeZone.toZoneId()).toLocalDate(),
            use24HourClock = DateFormat.is24HourFormat(appContext),
        )
        if (summaryEnvironment != environment) {
            summaryCache.clear()
            contentMatchCache.clear()
            summaryEnvironment = environment
        }
        summaryCache.keys.retainAll(conversationsById.keys)
        contentMatchCache.keys.retainAll(conversationsById.keys)
        if (sortedUpdatedAt !== updatedAt || sortedPinnedIds !== pinnedIds || !hasSameSourceIds(conversationsById)) {
            sourceIds = conversationsById.keys.toList()
            sortedIds = sourceIds.sortedWith(
                compareByDescending<String> { it in pinnedIds }.thenByDescending { updatedAt[it] ?: 0L },
            )
            sortedUpdatedAt = updatedAt
            sortedPinnedIds = pinnedIds
        }
        var changedSummaries: MutableList<ConversationSummaryUi>? =
            if (lastSummaries.size != sortedIds.size) ArrayList(sortedIds.size) else null
        for (index in sortedIds.indices) {
            val id = sortedIds[index]
            val state = conversationsById.getValue(id)
            val lastMessage = state.messages.lastOrNull()
            val title = titles[id]
            val timestamp = updatedAt[id]
            val isPinned = id in pinnedIds
            val characterName = state.roleplay?.characterName ?: state.conversationCharacterName
            val characterAvatarPath = state.roleplay?.avatarPath ?: state.conversationCharacterAvatarPath
            val runStatus = guiStatus(id)
            val cached = summaryCache[id]
            val summary = if (cached != null && cached.lastMessage === lastMessage && cached.title == title &&
                cached.timestamp == timestamp && cached.summary.isPinned == isPinned &&
                cached.summary.isActiveRun == state.isStreaming && cached.summary.characterName == characterName &&
                cached.summary.characterAvatarPath == characterAvatarPath && cached.guiStatus == runStatus
            ) cached.summary else {
                val projected = ConversationSummaryUi(
                    id = id,
                    title = title.orEmpty().ifBlank {
                        appContext.getString(R.string.conversation_unnamed)
                    },
                    preview = when (lastMessage) {
                        is UserMessageUi -> AgentFileReferencePromptCodec
                            .parse(lastMessage.content)
                            .let { parsed ->
                                AgentFileReferencePolicy.titleSource(
                                    request = parsed.request,
                                    references = parsed.references,
                                )
                            }
                        is AgentMessageUi -> lastMessage.content.ifBlank {
                            appContext.getString(R.string.conversation_preview_reasoning)
                        }
                        is SystemNoticeMessageUi -> noticeText(lastMessage.code)
                        is ThinkingMessageUi -> appContext.getString(R.string.conversation_preview_reasoning)
                        is ToolActivityMessageUi -> appContext.getString(
                            R.string.conversation_preview_tool_call,
                            lastMessage.toolName,
                        )
                        else -> appContext.getString(R.string.conversation_preview_empty)
                    }.take(MAX_PREVIEW_CHARS),
                    timeLabel = if (state.isStreaming) {
                        appContext.getString(R.string.time_now)
                    } else {
                        timestamp?.let {
                            ConversationTimeLabels.label(
                                timestampMillis = it,
                                nowMillis = now,
                                locale = environment.locale,
                                timeZone = environment.timeZone,
                                use24HourClock = environment.use24HourClock,
                                yesterdayLabel = appContext.getString(R.string.time_yesterday),
                                recentLabel = appContext.getString(R.string.time_recent),
                            )
                        } ?: appContext.getString(R.string.time_recent)
                    },
                    updatedAtMillis = timestamp ?: 0L,
                    mode = ConversationModeUi.Chat,
                    isPinned = isPinned,
                    characterName = characterName,
                    characterAvatarPath = characterAvatarPath,
                    isActiveRun = state.isStreaming,
                    runStatus = when (runStatus) {
                        GuiControlStatus.Waiting -> appContext.getString(R.string.run_waiting_for_gui)
                        GuiControlStatus.UserPaused -> appContext.getString(R.string.run_gui_user_paused)
                        else -> null
                    },
                )
                summaryCache[id] = SummaryCacheEntry(lastMessage, title, timestamp, runStatus, projected)
                projected
            }
            if (changedSummaries == null && lastSummaries[index] !== summary) {
                changedSummaries = ArrayList<ConversationSummaryUi>(sortedIds.size).apply {
                    for (previousIndex in 0 until index) add(lastSummaries[previousIndex])
                }
            }
            changedSummaries?.add(summary)
        }
        val summaries = changedSummaries ?: lastSummaries
        lastSummaries = summaries
        val query = searchQuery.trim()
        if (query.isBlank()) {
            contentMatchCache.clear()
            return summaries
        }
        return summaries.filter { summary ->
            summary.title.contains(query, ignoreCase = true) ||
                summary.characterName?.contains(query, ignoreCase = true) == true ||
                summary.preview.contains(query, ignoreCase = true) ||
                summary.id in persistedSearchMatches ||
                conversationContentMatches(conversationsById, summary.id, query)
        }
    }

    private fun hasSameSourceIds(conversationsById: Map<String, AgentChatHomeUiState>): Boolean {
        if (sourceIds.size != conversationsById.size) return false
        val ids = conversationsById.keys.iterator()
        return sourceIds.all { it == ids.next() }
    }

    private fun conversationContentMatches(
        conversationsById: Map<String, AgentChatHomeUiState>,
        conversationId: String,
        query: String,
    ): Boolean {
        val state = conversationsById[conversationId] ?: return false
        val cached = contentMatchCache[conversationId]
        if (cached != null && cached.query == query && cached.state === state) {
            return cached.matches
        }
        val matches = state.contentMatches(query, noticeText)
        contentMatchCache[conversationId] = ContentMatchCacheEntry(query, state, matches)
        return matches
    }

    private data class ContentMatchCacheEntry(
        val query: String,
        val state: AgentChatHomeUiState,
        val matches: Boolean,
    )

    private data class SummaryCacheEntry(
        val lastMessage: AgentChatMessageUi?,
        val title: String?,
        val timestamp: Long?,
        val guiStatus: GuiControlStatus?,
        val summary: ConversationSummaryUi,
    )

    private data class SummaryEnvironment(
        val locale: Locale,
        val timeZone: TimeZone,
        val date: LocalDate,
        val use24HourClock: Boolean,
    )

    private companion object {
        const val MAX_PREVIEW_CHARS = 48
    }
}
