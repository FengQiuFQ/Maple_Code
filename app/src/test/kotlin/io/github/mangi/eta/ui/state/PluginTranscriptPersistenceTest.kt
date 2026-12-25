package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.share.SharedChatDocument
import io.github.mangi.eta.data.share.SharedChatMessage
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.UserMessageUi
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class PluginTranscriptPersistenceTest {
    private lateinit var context: Context
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        val history = listOf(AgentModelClient.ConversationMessage("user", "old body", messageId = "old-u"))
        runBlocking {
            AgentConversationStore.save(context, "old", mapOf("old" to AgentChatHomeUiState(
                messages = listOf(UserMessageUi("old-u", "old body")),
                history = history, journal = history, input = "", isStreaming = false, thinkingEnabled = false,
            )), mapOf("old" to "old title"), mapOf("old" to 1L))
        }
        ComposerDraftStore.update(context, "keep this draft")
    }

    @After
    fun tearDown() {
        scope.cancel()
        try {
            configureUnboundRuntimeForStateTest(context)
            waitFor { job.isCompleted }
        } finally {
            ComposerDraftStore.update(context, "")
            ComposerDraftStore.flush()
            EtaDatabase.closeForTests()
        }
    }

    @Test
    fun save() {
        val state = AgentAppState(context, scope)
        state.beginMessageEdit("old-u")
        val previous = state.homeState
        val answer = "answer\n第二行🌲".repeat(10_000)
        val document = SharedChatDocument(title = "  imported title  ", messages = listOf(
            SharedChatMessage("user", "first\nquestion", createdAt = 12),
            SharedChatMessage("assistant", answer, createdAt = 13),
            SharedChatMessage("user", "last", createdAt = 14),
        ))
        val id = await(scope.async { state.importPluginConversation(document) {} })
        assertTrue(id.startsWith("conv-"))
        assertEquals(setOf("old", id), state.conversationPaneState.conversations.map { it.id }.toSet())
        assertEquals("old", state.conversationPaneState.selectedConversationId)
        assertEquals(previous.input, state.homeState.input)
        assertEquals(previous.messageEdit, state.homeState.messageEdit)
        assertEquals("keep this draft", ComposerDraftStore.text(context))
        state.renameConversation("old", "renamed")
        await(scope.async { state.flushConversations() })
        EtaDatabase.closeForTests()
        val reopened = AgentAppState(context, scope)
        assertEquals(setOf("old", id), reopened.conversationPaneState.conversations.map { it.id }.toSet())
        assertEquals("old", reopened.conversationPaneState.selectedConversationId)
        runBlocking {
            val dao = EtaDatabase.get(context).conversationDao()
            assertEquals("renamed", dao.conversation("old")?.title)
            val metadata = requireNotNull(dao.conversation(id))
            assertEquals("imported title", metadata.title)
            assertTrue(metadata.createdAt > 14)
            assertEquals(metadata.createdAt, metadata.updatedAt)
            assertNull(metadata.modelId)
            val loaded = requireNotNull(AgentConversationStore.loadConversation(context, id))
            assertEquals(document.messages.map { it.content }, loaded.history.map { it.content })
            assertEquals(document.messages.map { it.role }, loaded.history.map { it.role })
            assertEquals(loaded.history, loaded.journal)
            assertEquals(loaded.history.map { it.messageId }, loaded.messages.map { it.id })
            assertTrue(loaded.messages.filterIsInstance<UserMessageUi>().all { it.images.isEmpty() })
            assertTrue(loaded.appliedRuntimeRunIds.isEmpty())
            assertFalse(loaded.isStreaming)
            val checkpoint = requireNotNull(dao.contextCheckpoint(id))
            assertEquals(loaded.history, AgentConversationCodec.decodeTranscript(checkpoint.historyJson))
            assertEquals(loaded.journal, AgentConversationCodec.decodeTranscript(checkpoint.journalJson))
            assertEquals(listOf(0, 1, 2), dao.messageRows().filter { it.conversationId == id }.map { it.sortIndex })
        }
    }

    @Test
    fun revoke() {
        val state = AgentAppState(context, scope)
        var checks = 0
        val result = await(scope.async {
            runCatching {
                state.importPluginConversation(doc()) {
                    checks++
                    if (checks == 3) error("revoked before commit")
                }
            }
        })
        assertEquals(3, checks)
        assertEquals("revoked before commit", result.exceptionOrNull()?.message)
        onlyOld(state)
        await(scope.async { state.flushConversations() })
        onlyOld(state)
    }

    @Test
    fun fail() {
        val state = AgentAppState(context, scope)
        EtaDatabase.get(context).openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_import BEFORE INSERT ON conversation_messages " +
                "WHEN NEW.conversation_id != 'old' BEGIN SELECT RAISE(ABORT, 'import_test_failure'); END",
        )
        val result = await(scope.async { runCatching { state.importPluginConversation(doc()) {} } })
        assertTrue(result.isFailure)
        onlyOld(state)
    }

    @Test
    fun invalid() {
        val state = AgentAppState(context, scope)
        val invalid = listOf(emptyList(), listOf(SharedChatMessage("system", "body")),
            listOf(SharedChatMessage("user", " \n")))
        invalid.forEach { messages ->
            val result = await(scope.async {
                runCatching { state.importPluginConversation(SharedChatDocument(messages = messages)) {} }
            })
            assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        }
        onlyOld(state)
    }

    private fun doc() = SharedChatDocument(title = "import", messages = listOf(
        SharedChatMessage("user", "question"), SharedChatMessage("assistant", "answer"),
    ))

    private fun onlyOld(state: AgentAppState) {
        assertEquals(listOf("old"), state.conversationPaneState.conversations.map { it.id })
        assertEquals("old", state.conversationPaneState.selectedConversationId)
        assertEquals("keep this draft", ComposerDraftStore.text(context))
        runBlocking {
            val dao = EtaDatabase.get(context).conversationDao()
            assertEquals(listOf("old"), dao.conversationIdentities().map { it.id })
            assertEquals(listOf("old-u"), dao.messageRows().map { it.id })
            assertEquals("old body", AgentConversationStore.loadConversation(context, "old")?.history?.single()?.content)
        }
    }

    private fun <T> await(task: Deferred<T>): T {
        waitFor { task.isCompleted }
        return runBlocking { task.await() }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
            Thread.sleep(1)
        }
        assertTrue("Timed out waiting for conversation persistence", condition())
    }
}
