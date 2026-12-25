package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginToolPresentation
import io.github.mangi.eta.agent.plugin.PluginToolRunSnapshot
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.MessageSourceUi
import io.github.mangi.eta.ui.model.ReplyTail
import io.github.mangi.eta.ui.model.ReplyVersions
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.pluginToolCard
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class PluginToolCardPersistenceTest {
    private lateinit var context: Context
    private val owner = PluginEntry("@sample/weather", "1.2.3", "Weather", enabled = true, generation = 7)
    private val toolName = PluginToolRunSnapshot.modelToolName(owner.name, "forecast")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @Test
    fun projectsOnlyThePresentationBelongingToTheStartedPluginToolAndCall() {
        val projector = AgentRunMessageProjector { 1_000L }
        val started = projector.startTool("run", AgentEvent.ToolStarted(1, "call-1", toolName, "Forecast"), emptyList())
        val finished = AgentEvent.ToolFinished(
            round = 1, toolCallId = "call-1", name = toolName, resultSummary = "Done",
            imageCount = 0, imageBytes = 0, success = true, presentationJson = presentation(),
        )

        val accepted = projector.finishTool("run", finished, started).single() as ToolActivityMessageUi
        assertEquals(finished.presentationJson, accepted.presentationJson)
        assertEquals(ToolActivityStatusUi.Success, accepted.status)
        assertEquals(owner.name, accepted.pluginToolCard()!!.entry.name)

        val wrongCall = JSONObject(presentation()).put("callId", "another-call").toString()
        val wrongPlugin = JSONObject(presentation()).also {
            it.getJSONObject("plugin").put("name", "@other/plugin")
        }.toString()
        listOf(wrongCall, wrongPlugin, "{").forEach { raw ->
            val rejected = projector.finishTool("run", finished.copy(presentationJson = raw), started).single() as ToolActivityMessageUi
            assertNull(rejected.presentationJson)
            assertEquals("Done", rejected.resultSummary)
        }
        val wrongEvent = projector.finishTool("run", finished.copy(name = "run_command"), started).single() as ToolActivityMessageUi
        assertNull(wrongEvent.presentationJson)
    }

    @Test
    fun toolSnapshotsAndReplyVersionsRoundTripAlongsideOrdinaryToolsAndMessageSources() = runBlocking {
        val plugin = message(presentation())
        val ordinary = ToolActivityMessageUi("ordinary", "run_command", ToolActivityStatusUi.Success, "Run", command = "pwd", resultSummary = "/workspace")
        val answer = AgentMessageUi("answer", "Forecast", sources = listOf(MessageSourceUi("https://example.com/weather", "Weather")))
        val state = AgentChatHomeUiState(
            messages = listOf(plugin, ordinary, answer), input = "", isStreaming = false, thinkingEnabled = false,
            replyVersions = mapOf("user" to ReplyVersions(alternatives = listOf(ReplyTail(listOf(plugin), emptyList(), null)))),
        )

        AgentConversationStore.save(context, "weather", mapOf("weather" to state), mapOf("weather" to "Weather"), mapOf("weather" to 1L))

        val restored = AgentConversationStore.loadConversation(context, "weather")!!
        assertEquals(state.messages, restored.messages)
        assertEquals(state.replyVersions, restored.replyVersions)
        assertEquals(owner.name, (restored.messages.first() as ToolActivityMessageUi).pluginToolCard()!!.entry.name)
        assertNull((AgentConversationStore.unloadConversation(state.copy(messages = listOf(plugin))).messages.single() as ToolActivityMessageUi).presentationJson)
        val rows = EtaDatabase.get(context).conversationDao().messagesPage("weather", 128, 0)
        assertEquals("", rows.first().content)
        assertEquals(presentation(), rows.first().sourcesJson)
        assertEquals("[]", rows[1].sourcesJson)
    }

    @Test
    fun malformedOrMismatchedSavedPresentationKeepsTheExistingToolResult() = runBlocking {
        val wrongOwner = JSONObject(presentation()).also { it.getJSONObject("plugin").put("name", "@other/plugin") }.toString()
        val originals = listOf(message(wrongOwner), message("{").copy(id = "broken"))
        val state = AgentChatHomeUiState(messages = originals, input = "", isStreaming = false, thinkingEnabled = false)
        AgentConversationStore.save(context, "weather", mapOf("weather" to state), mapOf("weather" to "Weather"), mapOf("weather" to 1L))

        val restored = AgentConversationStore.loadAllMessages(context, "weather").filterIsInstance<ToolActivityMessageUi>()

        assertEquals(originals.map { it.copy(presentationJson = null) }, restored)
    }

    private fun message(raw: String?) = ToolActivityMessageUi(
        id = "run-tool-1-call-1", toolName = toolName, status = ToolActivityStatusUi.Success,
        argumentsSummary = "Forecast", resultSummary = "Done", presentationJson = raw,
    )

    private fun presentation(): String = PluginToolPresentation.create(
        entry = owner, toolName = "forecast", callId = "call-1", text = "Forecast text", isError = false,
        meta = JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("label", "Count").put("value", 12)),
    )!!
}
