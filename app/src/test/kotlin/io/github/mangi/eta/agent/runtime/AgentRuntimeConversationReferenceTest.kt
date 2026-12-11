package io.github.mangi.eta.agent.runtime

import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelClient.ConversationMessage
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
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
class AgentRuntimeConversationReferenceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val runId = "run-reference-roundtrip"
    private val targetId = "conv-referenced-history"
    private val sourceId = "conv-current"
    private val link get() = ConversationReferenceCodec.format(targetId, mapOf(targetId to "项目讨论"), "新对话")

    @Before fun setup() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        SettingsDataStore.init(context)
        AgentMemoryRepository.init(context)
        McpServerRepository.init(context)
        ProviderRepository.init(context)
        TerminalRuntime.initialize(context)
        runBlocking {
            val dao = EtaDatabase.get(context).conversationDao()
            dao.insertConversations(listOf(entity(targetId), entity(sourceId)))
            val journal = AgentConversationCodec.encodeTranscriptForStorage(listOf(
                ConversationMessage("user", "引用对话的独有内容：选用蓝色图标", messageId = "u1"),
                ConversationMessage("assistant", "已经记下蓝色图标", messageId = "a1"),
            ))
            dao.updateContextCheckpoint(targetId, journal, journal)
        }
    }

    @After fun close() {
        AgentRunCheckpointStore.remove(context, runId)
        EtaDatabase.closeForTests()
    }

    @Test fun modelReadsAPastedReferenceThroughTheActualRuntimeAndProvider() = roundTrip("请参考$link", emptyList())

    @Test fun referenceWithImageRemainsReadableInTheNextTurn() = roundTrip("接着读取刚才的对话", listOf(
        AgentModelClient.buildUserHistoryMessage(link, listOf(AgentModelClient.ModelImage(
            reference = "https://example.test/image.png", mimeType = "image/png", bytes = 0, source = "user_attach",
        ))),
        ConversationMessage("assistant", "收到"),
    ))

    @Test fun compactedConversationRecoversReferencesFromItsPersistedUserHistory() {
        runBlocking {
            val journal = AgentConversationCodec.encodeTranscriptForStorage(listOf(ConversationMessage("user", link)))
            EtaDatabase.get(context).conversationDao().updateContextCheckpoint(sourceId, "[]", journal)
        }
        roundTrip("继续参考之前提到的对话", listOf(ConversationMessage("assistant", "先前内容已压缩", contextSummary = true)))
    }

    private fun roundTrip(prompt: String, history: List<ConversationMessage>) {
        val captured = CopyOnWriteArrayList<JSONObject>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newSingleThreadExecutor()
        server.executor = serverExecutor
        server.createContext("/chat/completions") { exchange ->
            val request = JSONObject(exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) })
            captured += request
            val delta = if (captured.size == 1) JSONObject().put("tool_calls", JSONArray().put(JSONObject()
                .put("index", 0).put("id", "read-reference").put("type", "function")
                .put("function", JSONObject().put("name", "conversation_history")
                    .put("arguments", JSONObject().put("conversation_id", targetId).toString()))))
            else JSONObject().put("content", "引用内容已读到")
            val chunk = JSONObject().put("choices", JSONArray().put(JSONObject().put("index", 0)
                .put("delta", delta).put("finish_reason", if (captured.size == 1) "tool_calls" else "stop")))
            val bytes = "data: $chunk\n\ndata: [DONE]\n\n".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val request = AgentRuntimeWire.RunRequest(
                runId = runId, prompt = prompt, history = history, images = emptyList(),
                config = AgentModelClient.ModelConfig(baseUrl = "http://127.0.0.1:${server.address.port}",
                    apiKey = "fixture", model = "fixture", systemPrompt = "按工具返回的真实内容回答",
                    terminalTools = false, browserTools = false, deviceDirectTools = false, subagentTools = false,
                    contextWindow = 128000),
                handoff = AgentRuntimeWire.EntryHandoff(runId, AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE,
                    AgentUiHandoffPayload(conversationId = sourceId).toJson()),
            )
            val executor = AgentRuntimeRunExecutor(context, currentPermissions = { AgentRuntimePolicy.Permissions(
                terminalTools = false, browserTools = false, subagentTools = false,
            ) }, snapshotRequest = { it }, guiControl = GuiControlCoordinator(),
                onAcceptedEvent = { _, _ -> }, persistArtifacts = { _, _, _ -> })
            val outcome = executor.execute(AgentRuntimeSession(runId, operation = request.operation), request)
            assertTrue(outcome.result.error.orEmpty(), outcome.result.ok)
            assertEquals(2, captured.size)
            val messages = captured[1].getJSONArray("messages")
            val tool = (0 until messages.length()).map { messages.getJSONObject(it) }.last { it.optString("role") == "tool" }
            val result = JSONObject(tool.getString("content"))
            assertTrue(result.toString(), result.getBoolean("ok"))
            assertEquals(targetId, result.getString("conversation_id"))
            assertTrue(result.getJSONArray("entries").toString().contains("引用对话的独有内容：选用蓝色图标"))
            assertEquals("引用内容已读到", outcome.result.content)
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    private fun entity(id: String) = ConversationEntity(id, id, false, createdAt = 1, updatedAt = 1)
}
