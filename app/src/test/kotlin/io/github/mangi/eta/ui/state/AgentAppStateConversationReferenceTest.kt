package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import io.github.mangi.eta.agent.voice.MapleDiveEntry

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "zh-rCN")
class AgentAppStateConversationReferenceTest {
    private val accessibility = lazy { connectMapleDiveAccessibility() }
    private lateinit var context: Context
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After fun close() {
        if (accessibility.isInitialized()) accessibility.value.destroy()
        MapleDiveEntry.mirror.value?.let { MapleDiveEntry.clearMirror(it.runId) }
        ShadowSettings.setCanDrawOverlays(false)
        scope.cancel()
        try {
            configureUnboundRuntimeForStateTest(context)
            await { job.isCompleted }
        } finally { EtaDatabase.closeForTests() }
    }

    @Test fun sendingAnIdPersistsNameAndIdentityInBothUiAndModelHistory() {
        seed()
        val state = AgentAppState(context, scope)
        state.sendCurrentMessage("参考conv-second继续开发")
        val ui = state.homeState.messages.filterIsInstance<UserMessageUi>().last().content
        assertEquals("参考[第二个对话](maplecode://conversation/conv-second)继续开发", ui)
        assertEquals(ui, state.homeState.history.last().content)
        state.renameConversation("conv-second", "修改后的名称")
        assertEquals("参考「修改后的名称」继续开发", ConversationReferenceCodec.display(ui, state.conversationReferenceTitles, "新对话"))
    }

    @Test fun queuedReferenceSurvivesRecallAndResubmission() {
        seed()
        val initial = AgentConversationStore.load(context)
        val state = AgentAppState(context, scope, initial.copy(conversationsById = initial.conversationsById +
            ("conv-first" to initial.conversationsById.getValue("conv-first").copy(isStreaming = true))))
        state.sendCurrentMessage("参考 conv-second")
        val queued = state.homeState.queuedMessages.single()
        assertTrue(queued.content.contains("[第二个对话](maplecode://conversation/conv-second)"))
        state.recallQueuedMessage(queued.id, "")
        assertTrue(state.homeState.queuedMessages.isEmpty())
        assertEquals(queued.content, state.homeState.input)
        assertEquals("参考 「第二个对话」", ConversationReferenceCodec.display(state.homeState.input, state.conversationReferenceTitles, "新对话"))
    }

    @Test fun listBranchUsesLastCompletedReplyOfAnUnopenedConversation() {
        seed()
        val initial = AgentConversationStore.load(context)
        assertFalse(initial.conversationsById.getValue("conv-second").isConversationLoaded)
        val state = AgentAppState(context, scope, initial)
        state.branchConversation("conv-second")
        await { state.conversationPaneState.conversations.size == 3 &&
            state.conversationPaneState.selectedConversationId !in setOf("conv-first", "conv-second") && !state.isLoadingConversation }
        val branchId = state.conversationPaneState.selectedConversationId!!
        assertTrue(state.currentConversationTitle!!.contains("第二个对话"))
        assertEquals(listOf("问题一", "答案一", "问题二", "答案二"), state.homeState.messages.map {
            when (it) { is UserMessageUi -> it.content; is AgentMessageUi -> it.content; else -> "" }
        })
        val dao = EtaDatabase.get(context).conversationDao()
        assertEquals(5, runBlocking { dao.messageCount("conv-second") })
        assertEquals(4, runBlocking { dao.messageCount(branchId) })
    }

    @Test fun mapleDiveSubmissionQueuesItsModeWithoutChangingPromptAndRecallRestoresIt() {
        ShadowSettings.setCanDrawOverlays(true)
        accessibility.value
        seed()
        val initial = AgentConversationStore.load(context)
        val state = AgentAppState(context, scope, initial.copy(conversationsById = initial.conversationsById +
            ("conv-first" to initial.conversationsById.getValue("conv-first").copy(isStreaming = true))))
        state.updateMapleDiveArmed(true)
        assertTrue(state.homeState.mapleDiveArmed)
        state.interruptAndSendCurrentMessage("plain task")
        val queued = state.homeState.queuedMessages.single()
        assertEquals("plain task", queued.content)
        assertTrue(queued.mapleDive)
        assertFalse(queued.immediateInterrupt)
        assertFalse(state.homeState.mapleDiveArmed)
        state.recallQueuedMessage(queued.id, "")
        assertEquals("plain task", state.homeState.input)
        assertTrue(state.homeState.mapleDiveArmed)
        state.updateMapleDiveArmed(false)
        assertFalse(state.homeState.mapleDiveArmed)
    }

    @Test fun mapleDiveDirectSubmissionKeepsAttachmentsAndHistoryAndConsumesOnlyAnAcceptedDraft() {
        ShadowSettings.setCanDrawOverlays(true)
        seed()
        val initial = AgentConversationStore.load(context)
        val earlier = ConversationMessage("user", "earlier", messageId = "earlier-user")
        val image = PendingImageUi("image", "content://fixture/image", "data:image/png;base64,AA==", "image/png")
        val state = AgentAppState(context, scope, initial.copy(conversationsById = initial.conversationsById +
            ("conv-first" to initial.conversationsById.getValue("conv-first").copy(
                history = listOf(earlier), journal = listOf(earlier), pendingImages = listOf(image),
            ))))
        state.updateMapleDiveArmed(true)
        state.sendCurrentMessage("plain task")
        assertTrue(state.homeState.mapleDiveArmed)
        assertTrue(state.homeState.messages.none { it is UserMessageUi })
        assertEquals(listOf(image), state.homeState.pendingImages)
        accessibility.value
        state.sendCurrentMessage("plain task")
        val user = state.homeState.messages.filterIsInstance<UserMessageUi>().last()
        assertEquals("plain task", user.content)
        assertEquals(listOf(image.dataUrl), user.images)
        assertEquals(earlier, state.homeState.history.first())
        assertFalse(state.homeState.mapleDiveArmed)

        val blank = AgentAppState(context, scope, initial)
        blank.updateMapleDiveArmed(true)
        blank.sendCurrentMessage("")
        assertTrue(blank.homeState.mapleDiveArmed)
    }

    private fun seed() = runBlocking {
        val messages = listOf(UserMessageUi("u1", "问题一"), AgentMessageUi("a1", "答案一"),
            UserMessageUi("u2", "问题二"), AgentMessageUi("a2", "答案二"), UserMessageUi("u3", "尚未回答"))
        val transcript = messages.map { message ->
            when (message) {
                is UserMessageUi -> ConversationMessage("user", message.content, messageId = message.id)
                is AgentMessageUi -> ConversationMessage("assistant", message.content, messageId = message.id)
                else -> error("unexpected message")
            }
        }
        AgentConversationStore.save(context, "conv-first", mapOf(
            "conv-first" to AgentChatHomeUiState(messages = emptyList(), input = "", isStreaming = false, thinkingEnabled = false),
            "conv-second" to AgentChatHomeUiState(messages = messages, history = transcript, journal = transcript,
                input = "", isStreaming = false, thinkingEnabled = false),
        ), mapOf("conv-first" to "第一个对话", "conv-second" to "第二个对话"), mapOf("conv-first" to 2L, "conv-second" to 1L))
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
            Thread.sleep(1)
        }
        assertTrue("异步会话操作未完成", condition())
    }
}
