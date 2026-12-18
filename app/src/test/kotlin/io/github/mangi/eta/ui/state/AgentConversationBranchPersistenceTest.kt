package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.roleplay.RoleplayMessageLink
import io.github.mangi.eta.agent.roleplay.RoleplayMessageState
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.data.db.ChunkedTextDao
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.ConversationBranchBoundary
import io.github.mangi.eta.data.repository.ConversationBranchUnavailable
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.UserMessageUi
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "zh-rCN")
class AgentConversationBranchPersistenceTest {
    private lateinit var context: Context
    private val dao get() = EtaDatabase.get(context).conversationDao()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After
    fun tearDown() = EtaDatabase.closeForTests()

    @Test
    fun branchCopiesUnloadedPrefixAndRebuildsHistoryWithoutFutureSummary() = runBlocking {
        val original = conversation(180).let { it.copy(history = listOf(ConversationMessage(
            "assistant", "含后续秘密的摘要", contextSummary = true, compactedUserTurns = 180, summaryThroughUserTurn = 180,
        ))) }
        val persistence = AgentConversationPersistence()
        persistence.save(context, snapshot(original))
        val source = AgentConversationStore.loadConversation(context, "source")!!
        assertTrue(source.hasEarlierMessages)
        assertFalse(source.messages.any { it.id == "assistant-30-0" })

        val child = persistence.branch(context, "source", "assistant-30-0", "child", "原对话 · 分支", 2L)
        val copied = AgentConversationStore.loadAllMessages(context, "child")
        assertEquals(62, copied.size)
        assertEquals("回答 30", (copied.last() as AgentMessageUi).content)
        assertEquals(original.journal.take(62).map { it.content }, child.history.map { it.content })
        assertEquals(child.history, child.journal)
        assertFalse(child.history.any { it.contextSummary || "秘密" in it.content })
        assertEquals(360, dao.messageCount("source"))
        assertEquals(original.history, AgentConversationStore.loadConversation(context, "source")!!.history)
        assertTrue(original.messages.map { it.id }.toSet().intersect(copied.map { it.id }.toSet()).isEmpty())
        assertTrue(child.appliedRuntimeRunIds.isEmpty())
        assertEquals("", child.input)
        assertTrue(child.pendingImages.isEmpty())
        assertTrue(child.queuedMessages.isEmpty())
        assertEquals("model-local", child.modelId)
        assertEquals(ReasoningEffort.HIGH, child.reasoningEffort)
        assertFalse(dao.conversation("child")!!.isPinned)
    }

    @Test
    fun branchAfterCompactionKeepsActiveSummaryHistoryAndRetainsFullJournalPrefix() = runBlocking {
        val base = conversation(5)
        val summary = ConversationMessage(
            role = "assistant",
            content = "前三轮摘要",
            contextSummary = true,
            compactedUserTurns = 3,
            summaryThroughUserTurn = 3,
            compactionArchiveId = "fold-1",
        )
        val compacted = base.copy(
            history = listOf(summary) + base.journal.drop(6),
        )
        val persistence = AgentConversationPersistence()
        persistence.save(context, snapshot(compacted))

        val child = persistence.branch(context, "source", "assistant-4-0", "child", "压缩后分支", 2L)
        assertEquals(10, child.journal.size)
        assertEquals(5, child.history.size)
        assertTrue(child.history.first().contextSummary)
        assertEquals("前三轮摘要", child.history.first().content)
        assertEquals(listOf("问题 3", "回答 3", "问题 4", "回答 4"), child.history.drop(1).map { it.content })

        val loaded = AgentConversationStore.loadConversation(context, "child")!!
        assertEquals(child.history, loaded.history)
        assertEquals(child.journal, loaded.journal)

        val earlier = persistence.branch(
            context,
            "child",
            ConversationBranchBoundary.remapId("child", "assistant-1-0"),
            "grandchild",
            "回退早期分支",
            3L,
        )
        assertFalse(earlier.history.any { it.contextSummary })
        assertEquals(base.journal.take(4).map { it.content }, earlier.history.map { it.content })
    }

    @Test
    fun queuedOldSnapshotsPreserveCommittedBranchUntilPublicationThenAllowDeletion() = runBlocking {
        val initial = snapshot(conversation(100))
        val persistence = AgentConversationPersistence()
        persistence.save(context, initial)
        val child = persistence.branch(context, "source", "assistant-99-0", "child", "分支", 2L)
        assertTrue(child.hasEarlierMessages)
        repeat(2) { persistence.save(context, initial) }
        assertEquals(200, dao.messageCount("child"))

        val published = initial.copy(conversationsById = initial.conversationsById + ("child" to child),
            titles = initial.titles + ("child" to "分支"), updatedAt = initial.updatedAt + ("child" to 2L))
        persistence.save(context, published)
        persistence.save(context, initial)
        assertNull(dao.conversation("child"))
        assertEquals(200, dao.messageCount("source"))
    }

    @Test
    fun longBodiesImagesAndCheckpointChunksSurviveDeletingSourceAndRestarting() = runBlocking {
        val longText = "长正文😀".repeat(30_000)
        val image = "data:image/png;base64," + "A".repeat(180_000)
        val original = conversation(1).copy(
            messages = listOf(UserMessageUi("user-0", "图片", images = listOf(image)), AgentMessageUi("assistant-0-0", longText)),
            history = listOf(ConversationMessage("user", "图片", messageId = "user-0"),
                ConversationMessage("assistant", longText, messageId = "assistant-0")),
            journal = emptyList(),
        )
        val persistence = AgentConversationPersistence()
        persistence.save(context, snapshot(original))
        persistence.branch(context, "source", "assistant-0-0", "child", "分支", 2L)
        dao.deleteConversation("source")
        EtaDatabase.closeForTests()

        val copied = AgentConversationStore.loadAllMessages(context, "child")
        assertEquals(image, (copied.first() as UserMessageUi).images.single())
        assertEquals(longText, (copied.last() as AgentMessageUi).content)
        assertEquals(longText, AgentConversationStore.loadConversation(context, "child")!!.journal.last().content)
        val rows = dao.messageRowsPage("child", 10, 0)
        assertTrue(rows.last().content.startsWith(ChunkedTextDao.REFERENCE_PREFIX))
        assertTrue(dao.textChunks("conversation_messages", copied.last().id, "content", 100, 0).isNotEmpty())
    }

    @Test
    fun roleplayCandidatesBlockLinksAndGreetingRemainIndependentAcrossRepeatedBranches() = runBlocking {
        val binding = RoleplayBinding(characterId = "character", characterName = "旅人", userName = "朋友", userDescription = "同行者",
            cardSnapshotJson = CharacterCardCodec.encodeJson(CharacterCardCodec.create("旅人")))
        val journal = listOf(ConversationMessage("assistant", "开场白", messageId = "greeting-source"),
            ConversationMessage("user", "出发", messageId = "user-0"),
            ConversationMessage("assistant", "第一块\n\n第二块", messageId = "assistant-0"),
            ConversationMessage("user", "后续问题", messageId = "user-1"),
            ConversationMessage("assistant", "后续回答", messageId = "assistant-1"))
        var source = conversation(0).copy(roleplay = binding, history = journal, journal = journal,
            messages = listOf(AgentMessageUi("greeting-source", "开场白"), UserMessageUi("user-0", "出发"),
                AgentMessageUi("assistant-0-0", "第一块"), AgentMessageUi("assistant-0-1", "第二块"),
                UserMessageUi("user-1", "后续问题"), AgentMessageUi("assistant-1-0", "后续回答")),
            roleplayMessages = RoleplayMessageState(links = mapOf(
                "greeting-source" to RoleplayMessageLink("greeting-source"), "user-0" to RoleplayMessageLink("user-0"),
                "assistant-0-0" to RoleplayMessageLink("assistant-0", 0), "assistant-0-1" to RoleplayMessageLink("assistant-0", 1),
                "user-1" to RoleplayMessageLink("user-1"), "assistant-1-0" to RoleplayMessageLink("assistant-1"))))
        source = RoleplayConversationReducer.edit(source, "assistant-0-1", "改写第二块")!!
        source = RoleplayConversationReducer.edit(source, "assistant-1-0", "后续改写")!!
        val initial = snapshot(source)
        val persistence = AgentConversationPersistence()
        persistence.save(context, initial)
        val child = persistence.branch(context, "source", "assistant-0-1", "child", "分支", 2L)
        val target = ConversationBranchBoundary.remapId("child", "assistant-0-1")
        assertEquals(binding, child.roleplay)
        assertEquals("第一块\n\n改写第二块", child.history.last().content)
        assertEquals("第一块\n\n第二块", child.journal.last().content)
        assertEquals(listOf("第二块", "改写第二块"), child.roleplayMessages.revisions.getValue(target).candidates)
        assertEquals(setOf(target), child.roleplayMessages.revisions.keys)
        assertTrue(child.messages.first().id.startsWith("greeting-"))
        assertEquals(1, (child.messages.last() as AgentMessageUi).selectedCandidate)

        val grandchild = persistence.branch(context, "child", target, "grandchild", "再次分支", 3L)
        assertEquals(child.history.map { it.content }, grandchild.history.map { it.content })
        val changedChild = RoleplayConversationReducer.select(child, target, 0)!!
        persistence.save(context, initial.copy(conversationsById = initial.conversationsById + ("child" to changedChild),
            titles = initial.titles + ("child" to "分支"), updatedAt = initial.updatedAt + ("child" to 2L)))
        assertEquals("第一块\n\n第二块", AgentConversationStore.loadConversation(context, "child")!!.history.last().content)
        assertEquals("第一块\n\n改写第二块", AgentConversationStore.loadConversation(context, "grandchild")!!.history.last().content)
        assertEquals(source.history, AgentConversationStore.loadConversation(context, "source")!!.history)

        val greeting = persistence.branch(context, "child", child.messages.first().id, "greeting-child", "开场分支", 4L)
        assertEquals(1, greeting.messages.size)
        assertEquals("开场白", greeting.history.single().content)
    }

    @Test
    fun failedWriteRollsBackWholeBranchAndCanBeRetried() = runBlocking {
        val initial = snapshot(conversation(3))
        val persistence = AgentConversationPersistence()
        persistence.save(context, initial)
        val database = EtaDatabase.get(context)
        database.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject_branch BEFORE INSERT ON conversation_messages " +
            "WHEN NEW.conversation_id = 'child' AND NEW.sort_index = 1 BEGIN SELECT RAISE(ABORT, 'branch_test_failure'); END")
        var failed = false
        try { persistence.branch(context, "source", "assistant-2-0", "child", "分支", 2L) } catch (_: android.database.SQLException) { failed = true }
        assertTrue(failed)
        assertNull(dao.conversation("child"))
        assertNull(dao.contextCheckpointRow("child"))
        assertEquals(0, dao.messageCount("child"))
        assertEquals(6, dao.messageCount("source"))
        persistence.save(context, initial)
        assertNull(dao.conversation("child"))
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_branch")
        persistence.branch(context, "source", "assistant-2-0", "child", "分支", 2L)
        assertEquals(6, dao.messageCount("child"))
    }

    @Test
    fun missingLegacyHistoryRefusesBranchWithoutChangingSource() = runBlocking {
        val source = conversation(3).copy(journal = listOf(ConversationMessage("assistant", "已丢失旧历史",
            contextSummary = true, compactedUserTurns = 3, summaryThroughUserTurn = 3)))
        val persistence = AgentConversationPersistence()
        persistence.save(context, snapshot(source))
        var refused = false
        try { persistence.branch(context, "source", "assistant-0-0", "child", "分支", 2L) }
        catch (_: ConversationBranchUnavailable) { refused = true }
        assertTrue(refused)
        assertEquals(1, dao.conversationIdentities().size)
        assertEquals(6, dao.messageCount("source"))
        assertEquals(source.journal, AgentConversationCodec.decodeTranscript(dao.contextCheckpoint("source")!!.journalJson))
    }

    @Test
    fun regenerateKeepsWholeBranchesAcrossRestartAndSwitchesTheActualContext() = runBlocking {
        val base = conversation(3)
        val tool = ToolActivityMessageUi("tool-a", "read_file", ToolActivityStatusUi.Success, "a.txt")
        val long = "原回复😀".repeat(24_000)
        val first = base.copy(
            messages = base.messages.toMutableList().apply {
                set(3, AgentMessageUi("assistant-1-0", long))
                add(3, tool)
            },
            history = listOf(ConversationMessage("assistant", "摘要", contextSummary = true,
                compactedUserTurns = 1, summaryThroughUserTurn = 1)) + base.journal.drop(2),
        )
        val store = AgentConversationPersistence()
        store.save(context, snapshot(first))
        val pending = regenerate(first, "user-1", "new")
        store.save(context, snapshot(pending))
        EtaDatabase.closeForTests()
        val reloaded = AgentConversationStore.loadConversation(context, "source")!!
        val second = complete(reloaded, "new", "新回答")
        assertEquals(listOf("摘要", "问题 1", "新回答"), second.history.map { it.content })
        assertEquals(2, (ReplyVersionReducer.displayMessages(second).last() as AgentMessageUi).candidateCount)
        assertEquals(1, (ReplyVersionReducer.displayMessages(second).last() as AgentMessageUi).selectedCandidate)
        val original = ReplyVersionReducer.select(second, second.messages.last().id, 0)!!
        assertEquals(first.messages, original.messages)
        assertEquals(first.history, original.history)
        assertEquals(first.journal, original.journal)
        assertTrue("new" in original.appliedRuntimeRunIds)
        store.save(context, snapshot(original))
        EtaDatabase.closeForTests()
        val again = AgentConversationStore.loadConversation(context, "source")!!
        val switched = ReplyVersionReducer.select(again, "assistant-1-0", 1)!!
        assertEquals(second.history, switched.history)
        assertEquals(second.journal, switched.journal)
        assertEquals(second.messages, switched.messages)
        assertNull(ReplyVersionReducer.select(switched, switched.messages.last().id, 2))
        assertNull(ReplyVersionReducer.select(switched, "assistant-1-0", 0))
    }

    @Test
    fun branchingFromOlderVersionKeepsOtherVersionsAndPrunesOnlyRemovedTurns() {
        val initial = conversation(3)
        val nested = complete(regenerate(initial, "user-2", "nested"), "nested", "子版本")
        val second = complete(regenerate(nested, "user-1", "second"), "second", "第二版")
        val old = ReplyVersionReducer.select(second, second.messages.last().id, 0)!!
        val third = complete(regenerate(old, "user-1", "third"), "third", "第三版")
        assertEquals(3, (ReplyVersionReducer.displayMessages(third).last() as AgentMessageUi).candidateCount)
        val middle = ReplyVersionReducer.select(third, third.messages.last().id, 1)!!
        assertEquals("第二版", middle.history.last().content)
        val restored = ReplyVersionReducer.select(middle, middle.messages.last().id, 0)!!
        assertEquals("子版本", restored.history.last().content)
        assertEquals(initial.input, restored.input)
        assertEquals(initial.queuedMessages, restored.queuedMessages)
        assertEquals(initial.pendingImages, restored.pendingImages)
        val child = ReplyVersionReducer.select(restored, restored.messages.last().id, 0)!!
        assertEquals(initial.journal, child.journal)
        assertTrue(AgentConversationRevisionReducer.deleteFromTurn(middle, "user-1")!!.replyVersions.isEmpty())
        assertEquals(setOf("user-1"), AgentConversationRevisionReducer.deleteFromTurn(restored, "user-2")!!.replyVersions.keys)
    }

    @Test
    fun failedOrInterruptedRegenerationRestoresOldAnswerWithoutAnEmptyVersion() {
        val original = conversation(3)
        val pending = regenerate(original, "user-1", "retry")
        val interrupted = ReplyVersionReducer.finish(pending, "retry", false)
        assertEquals(original.messages, interrupted.messages)
        assertEquals(original.history, interrupted.history)
        val failed = AgentPendingResultRecovery.apply(pending, "retry",
            AgentRuntimeWire.RunResult("retry", false, "", "network failure"), supplements = emptyList()).state
        assertTrue(failed.replyVersions.isEmpty())
        assertEquals(original.messages, failed.messages.filterNot { it is SystemNoticeMessageUi })
        assertEquals("network failure", (failed.messages[4] as SystemNoticeMessageUi).detail)
        assertEquals(original.journal, failed.journal)
    }

    private fun regenerate(state: AgentChatHomeUiState, id: String, runId: String): AgentChatHomeUiState {
        val boundary = AgentConversationRevisionReducer.boundary(state, id)!!
        val user = ConversationMessage("user", boundary.userMessage.content, messageId = id)
        return ReplyVersionReducer.begin(state, boundary, runId).copy(
            messages = state.messages.take(boundary.userMessageIndex + 1),
            journal = boundary.journalPrefix + user, history = boundary.historyPrefix + user, isStreaming = true,
        )
    }

    private fun complete(state: AgentChatHomeUiState, runId: String, answer: String): AgentChatHomeUiState =
        AgentPendingResultRecovery.apply(state, runId, AgentRuntimeWire.RunResult(runId, true, answer,
            transcript = listOf(ConversationMessage("assistant", answer, messageId = "assistant-$runId"))),
            supplements = emptyList()).state

    private fun conversation(turns: Int): AgentChatHomeUiState {
        val history = (0 until turns).flatMap { listOf(ConversationMessage("user", "问题 $it", messageId = "user-$it"),
            ConversationMessage("assistant", "回答 $it", messageId = "assistant-$it")) }
        return AgentChatHomeUiState(
            messages = (0 until turns).flatMap { listOf(UserMessageUi("user-$it", "问题 $it"), AgentMessageUi("assistant-$it-0", "回答 $it")) },
            history = history, journal = history, input = "源草稿", isStreaming = false, thinkingEnabled = true,
            reasoningEffort = ReasoningEffort.HIGH, modelId = "model-local", appliedRuntimeRunIds = listOf("old-run"),
            pendingImages = listOf(PendingImageUi("pending", "uri", "data", "image/png")),
            queuedMessages = listOf(QueuedMessageUi(id = "queued", content = "待发送")),
        )
    }

    private fun snapshot(source: AgentChatHomeUiState) = AgentConversationStore.Snapshot(
        "source", mapOf("source" to source), mapOf("source" to "原对话"), mapOf("source" to 1L), pinnedIds = setOf("source"),
    )
}
