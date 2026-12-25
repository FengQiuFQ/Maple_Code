package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentAppStateMapleDiveCaptionTest {
    private val accessibility by lazy { connectMapleDiveAccessibility() }
    private lateinit var context: Context
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)

    @Before
    fun setUp() {
        accessibility.get()
        context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @After
    fun tearDown() {
        accessibility.destroy()
        MapleDiveEntry.mirror.value?.let { MapleDiveEntry.clearMirror(it.runId) }
        ShadowSettings.setCanDrawOverlays(false)
        scope.cancel()
        try {
            configureUnboundRuntimeForStateTest(context)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
            while (!job.isCompleted && System.nanoTime() < deadline) {
                ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
                Thread.sleep(1)
            }
            assertTrue("State scope did not finish", job.isCompleted)
        } finally {
            EtaDatabase.closeForTests()
        }
    }

    @Test
    fun mirrorPublishesFirstTextImmediatelyThenCoalescesFurtherDeltas() {
        val state = state()
        ShadowSettings.setCanDrawOverlays(true)
        MapleDiveEntry.startMirror(context, RUN_ID)
        enqueue(state, delta("首字"))
        assertEquals("首字", MapleDiveEntry.mirror.value?.text)
        repeat(64) { enqueue(state, delta("后续")) }
        ShadowLooper.idleMainLooper(15, TimeUnit.MILLISECONDS)
        assertEquals("首字", MapleDiveEntry.mirror.value?.text)
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        val expected = "首字" + "后续".repeat(64)
        assertEquals(expected, MapleDiveEntry.mirror.value?.text)
        assertEquals(expected, state.homeState.messages.filterIsInstance<AgentMessageUi>().single().content)
    }

    @Test
    fun mirrorUsesBlockEndReplacementAndClearsAnEmptyReplacement() {
        val state = state()
        ShadowSettings.setCanDrawOverlays(true)
        MapleDiveEntry.startMirror(context, RUN_ID)
        enqueue(state, delta("临时正文"))
        enqueue(state, delta("仍在缓冲"))
        val replacement = "最终正文👩🏽‍💻"
        enqueue(state, AgentEvent.AssistantBlockEnd(
            round = 1, kind = AgentEvent.AssistantBlockKind.TEXT, index = 0,
            contentChars = replacement.length, replacementContent = replacement,
        ))
        assertEquals(replacement, MapleDiveEntry.mirror.value?.text)
        assertEquals(replacement, state.homeState.messages.filterIsInstance<AgentMessageUi>().single().content)
        enqueue(state, AgentEvent.AssistantBlockEnd(
            round = 1, kind = AgentEvent.AssistantBlockKind.TEXT, index = 0,
            contentChars = 0, replacementContent = "",
        ))
        assertEquals("", MapleDiveEntry.mirror.value?.text)
    }

    @Test
    fun mirrorClearsFailedTextButKeepsToolPreambleUntilNextFirstToken() {
        val state = state()
        ShadowSettings.setCanDrawOverlays(true)
        MapleDiveEntry.startMirror(context, RUN_ID)
        enqueue(state, delta("临时"))
        enqueue(state, delta("仍在缓冲"))
        enqueue(state, AgentEvent.ModelRetryScheduled(1, 1, 4, 2000, "STREAM_INCOMPLETE"))
        assertEquals("", MapleDiveEntry.mirror.value?.text)
        enqueue(state, delta("新").copy(round = 2))
        assertEquals("新", MapleDiveEntry.mirror.value?.text)
        enqueue(state, AgentEvent.ToolStarted(2, "next", "phone_plan", ""))
        assertEquals("新", MapleDiveEntry.mirror.value?.text)
        enqueue(state, delta("已核对").copy(round = 3))
        assertEquals("已核对", MapleDiveEntry.mirror.value?.text)
    }

    @Test
    fun ordinaryChatKeepsItsExistingCoalescingWindow() {
        val state = state()
        enqueue(state, delta("普通回答"))
        assertTrue(state.homeState.messages.none { it is AgentMessageUi })
        ShadowLooper.idleMainLooper(79, TimeUnit.MILLISECONDS)
        assertTrue(state.homeState.messages.none { it is AgentMessageUi })
        ShadowLooper.idleMainLooper(1, TimeUnit.MILLISECONDS)
        assertEquals("普通回答", state.homeState.messages.filterIsInstance<AgentMessageUi>().single().content)
    }

    private fun state(): AgentAppState {
        val state = AgentAppState(context, scope, initialConversations = AgentConversationStore.Snapshot(
            selectedConversationId = "caption-conversation",
            conversationsById = mapOf("caption-conversation" to AgentChatHomeUiState(
                messages = emptyList(), input = "", isStreaming = true, thinkingEnabled = false,
                isConversationLoaded = true,
            )),
            titles = mapOf("caption-conversation" to "Caption"),
            updatedAt = mapOf("caption-conversation" to 1L),
        ))
        val runs = AgentAppState::class.java.getDeclaredField("runStore").apply { isAccessible = true }
            .get(state) as AgentRunStore
        check(runs.register(RUN_ID, "caption-conversation"))
        return state
    }

    private fun enqueue(state: AgentAppState, event: AgentEvent) {
        AgentAppState::class.java.getDeclaredMethod("enqueueRunEvent", String::class.java, AgentEvent::class.java)
            .apply { isAccessible = true }.invoke(state, RUN_ID, event)
    }

    private fun delta(text: String) = AgentEvent.AssistantBlockDelta(
        round = 1, kind = AgentEvent.AssistantBlockKind.TEXT, index = 0,
        deltaChars = text.length, delta = text,
    )

    private companion object {
        const val RUN_ID = "caption-run"
    }
}
