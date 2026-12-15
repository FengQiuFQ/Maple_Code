package io.github.mangi.eta.agent.runtime

import android.graphics.Bitmap
import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.agent.imagegen.GeneratedImageActivityPayload
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.archive.AgentRunCheckpointStore
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.repository.ImageGenSettingsRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentRuntimeDirectImageHttpTest {
    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        SettingsDataStore.init(context)
        runBlocking { ImageGenSettingsRepository.save(ImageGenSettings(enabled = false)) }
        context.getSharedPreferences("eta_image_gen_secrets", 0).edit()
            .putString("credentials", "invalid-standalone-fixture-secret").commit()
    }

    @After
    fun tearDown() {
        context.getSharedPreferences("eta_image_gen_secrets", 0).edit().clear().commit()
        EtaDatabase.closeForTests()
    }

    @Test
    fun selectedImageModelUsesOneImageRequestAndPersistsRealCardWithNoTextModelRequest() {
        val png = samplePng()
        withServer(200, successfulResponse(png)) { baseUrl, requests ->
            val execution = execute(baseUrl, "image-http-success")

            assertTrue(execution.outcome.result.error.orEmpty(), execution.outcome.result.ok)
            assertTrue(execution.outcome.shouldUpdateHost)
            assertTrue(execution.outcome.result.content.isNotBlank())
            assertTrue(execution.outcome.result.isImageGeneration)
            assertEquals(execution.outcome.result, execution.delivered.single())
            assertEquals(execution.outcome.result, execution.persisted.single().result)
            assertEquals(1, requests.size)
            val request = requests.single()
            assertEquals("/images/generations", request.path)
            assertEquals("Bearer selected-image-provider-key", request.authorization)
            assertEquals("free-images", request.groupHeader)
            assertEquals("gpt-image-fixture", JSONObject(request.body).getString("model"))
            assertEquals("一片透明枫叶", JSONObject(request.body).getString("prompt"))
            assertFalse(JSONObject(request.body).has("messages"))
            assertFalse(JSONObject(request.body).has("tools"))

            val finished = execution.persisted.single().events.filterIsInstance<AgentEvent.ToolFinished>().single()
            assertTrue(finished.success == true)
            val payload = GeneratedImageActivityPayload.decode(finished.command)!!
            assertEquals("gpt-image-fixture", payload.model)
            val image = payload.images.single()
            assertTrue(image.id.startsWith("img_"))
            assertArrayEquals(png, File(image.filePath).readBytes())
            assertEquals(listOf("assistant", "tool", "assistant"), execution.outcome.result.transcript.map { it.role })
            assertEquals(execution.outcome.result.content, execution.outcome.result.transcript.last().content)
            val stored = AgentConversationCodec.encodeTranscriptForStorage(execution.outcome.result.transcript)
            assertFalse(stored.contains("data:image"))
            assertFalse(stored.contains(image.filePath))
            assertFalse(stored.contains("selected-image-provider-key"))
        }
    }

    @Test
    fun firstPartyChatCheckpointRestoresFinishedImageCardAndTranscript() {
        withServer(200, successfulResponse(samplePng())) { baseUrl, requests ->
            val execution = execute(baseUrl, "image-http-checkpoint", firstPartyChat = true)

            assertTrue(execution.outcome.result.error.orEmpty(), execution.outcome.result.ok)
            assertEquals(1, requests.size)
            val checkpoint = AgentRunCheckpointStore.list(context).single { it.runId == "image-http-checkpoint" }
            assertEquals(execution.outcome.result.transcript, checkpoint.transcript)
            val liveFinished = execution.events.filterIsInstance<AgentEvent.ToolFinished>().single()
            val restoredFinished = checkpoint.events.filterIsInstance<AgentEvent.ToolFinished>().single()
            assertEquals(liveFinished, restoredFinished)
            assertEquals(1, GeneratedImageActivityPayload.decode(restoredFinished.command)!!.images.size)
            assertTrue(checkpoint.events.any { it is AgentEvent.RunFinished })
        }
    }

    @Test
    fun imageBalanceFailureCompletesAsFailedAndRetainsFailedCardAndSmallTranscript() {
        val body = """{"error":{"code":"INSUFFICIENT_BALANCE","message":"fixture account balance exhausted"}}"""
        withServer(403, body) { baseUrl, requests ->
            val execution = execute(baseUrl, "image-http-failure")

            assertFalse(execution.outcome.result.ok)
            assertEquals(AgentRuntimeWire.ERROR_BALANCE_EXHAUSTED, execution.outcome.result.errorCode)
            assertEquals(1, requests.size)
            assertEquals("/images/generations", requests.single().path)
            assertEquals(execution.outcome.result, execution.delivered.single())
            assertEquals(execution.outcome.result, execution.persisted.single().result)
            assertEquals(listOf("assistant", "tool"), execution.outcome.result.transcript.map { it.role })
            assertTrue(execution.outcome.result.isImageGeneration)
            val events = execution.persisted.single().events
            assertTrue(events.filterIsInstance<AgentEvent.ToolFinished>().single().success == false)
            val payload = GeneratedImageActivityPayload.decode(events.filterIsInstance<AgentEvent.ToolFinished>().single().command)!!
            assertTrue(payload.images.isEmpty())
            assertTrue(payload.errorMessage!!.isNotBlank())
            assertTrue(events.any { it is AgentEvent.RunFailed })
            assertFalse(events.any { it is AgentEvent.RunFinished })
        }
    }

    @Test
    fun mapleAccountCatalogSurvivesRoomReopenAndSendsOnlyTheSelectedImageRequest() {
        val png = samplePng()
        withServer(200, successfulResponse(png)) { baseUrl, requests ->
            val config = runBlocking {
                ProviderRepository.init(context)
                val models = MapleModelCatalog.prepare(
                    MapleModelCatalog.fromAppData(
                        Json.parseToJsonElement(
                            """[{"id":"gpt-image-2.6-flare","vendor":"openai","pricing":{"supported_endpoint_types":["image-generation","openai"]}}]""",
                        ),
                    ),
                )
                val provider = OpenAiCompatibleProviderSetting(
                    id = "account-catalog-image-http-fixture",
                    name = "Account catalog image fixture",
                    baseUrl = baseUrl,
                    apiKey = "selected-image-provider-key",
                    customHeaders = listOf(CustomHeader("X-Fixture-Group", "free-images")),
                    models = models,
                )
                ProviderRepository.addProvider(provider)
                EtaDatabase.closeForTests()
                ProviderRepository.init(context)
                val reloaded = requireNotNull(ProviderRepository.providerById(provider.id))
                val selected = reloaded.models.single()
                assertEquals(models.single().outputModalities, selected.outputModalities)
                RuntimeConfigRepository.setSelectedModelId(selected.id)
                requireNotNull(RuntimeConfigRepository.runtimeConfigFor(selected.id)).also { runtime ->
                    assertTrue("A saved account image model must stay on the direct image route", runtime.isImageGeneration)
                    assertEquals(provider.id, runtime.providerId)
                    assertEquals(provider.apiKey, runtime.apiKey)
                    assertEquals(provider.baseUrl, runtime.baseUrl)
                    assertEquals(provider.customHeaders, runtime.customHeaders)
                }
            }
            val execution = execute(baseUrl, "image-http-account-room", firstPartyChat = true, configOverride = config)

            assertTrue(execution.outcome.result.error.orEmpty(), execution.outcome.result.ok)
            assertTrue(execution.outcome.result.isImageGeneration)
            assertEquals(1, requests.size)
            val sent = requests.single()
            assertEquals("/images/generations", sent.path)
            assertEquals("Bearer selected-image-provider-key", sent.authorization)
            assertEquals("free-images", sent.groupHeader)
            assertEquals("gpt-image-2.6-flare", JSONObject(sent.body).getString("model"))
            assertEquals("一片透明枫叶", JSONObject(sent.body).getString("prompt"))
            assertFalse(JSONObject(sent.body).has("messages"))
            assertFalse(JSONObject(sent.body).has("tools"))
            assertFalse(requests.any { it.path == "/chat/completions" || it.path == "/responses" })
            val finished = execution.events.filterIsInstance<AgentEvent.ToolFinished>().single()
            assertTrue(finished.success == true)
            val payload = requireNotNull(GeneratedImageActivityPayload.decode(finished.command))
            assertEquals("gpt-image-2.6-flare", payload.model)
            assertArrayEquals(png, File(payload.images.single().filePath).readBytes())
            val checkpoint = AgentRunCheckpointStore.list(context).single { it.runId == "image-http-account-room" }
            assertEquals(execution.outcome.result.transcript, checkpoint.transcript)
            assertEquals(finished, checkpoint.events.filterIsInstance<AgentEvent.ToolFinished>().single())
        }
    }

    private fun execute(
        baseUrl: String,
        runId: String,
        firstPartyChat: Boolean = false,
        configOverride: AgentModelClient.ModelConfig? = null,
    ): Execution {
        val events = mutableListOf<AgentEvent>()
        val delivered = mutableListOf<AgentRuntimeWire.RunResult>()
        val persisted = mutableListOf<Persisted>()
        val handoff = AgentRuntimeWire.EntryHandoff(
            id = "handoff-$runId",
            source = if (firstPartyChat) AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE else "direct-image-fixture",
            payload = if (firstPartyChat) AgentUiHandoffPayload("conversation-$runId").toJson() else
                AgentExternalArchivePayload("一片透明枫叶", "conversation-$runId", "Image fixture").toJson(),
        )
        val request = AgentRuntimeWire.RunRequest(
            runId = runId,
            prompt = "一片透明枫叶",
            config = configOverride ?: AgentModelClient.ModelConfig(
                baseUrl = baseUrl,
                apiKey = "selected-image-provider-key",
                model = "gpt-image-fixture",
                systemPrompt = "fixture-system-prompt-must-not-be-sent-to-images-endpoint",
                isImageGeneration = true,
                customHeaders = listOf(CustomHeader("X-Fixture-Group", "free-images")),
            ),
            images = emptyList(),
            handoff = handoff,
        )
        val executor = AgentRuntimeRunExecutor(
            context = context,
            currentPermissions = { error("Direct image run must bypass text-model capability initialization") },
            snapshotRequest = { it },
            guiControl = GuiControlCoordinator(),
            onAcceptedEvent = { _, _ -> },
            persistArtifacts = { _, result, archivedEvents -> persisted += Persisted(result, archivedEvents) },
        )
        val session = AgentRuntimeSession(runId, eventSink = events::add, resultSink = delivered::add)
        val outcome = executor.execute(session, request)
        assertTrue(session.isTerminal)
        return Execution(outcome, events, delivered, persisted)
    }

    private fun successfulResponse(png: ByteArray): String = JSONObject()
        .put("data", JSONArray().put(JSONObject().put("b64_json", Base64.getEncoder().encodeToString(png))))
        .toString()

    private fun samplePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { output ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
                output.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun withServer(status: Int, body: String, block: (String, List<CapturedRequest>) -> Unit) {
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val serverExecutor = Executors.newSingleThreadExecutor()
        server.executor = serverExecutor
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            requests += CapturedRequest(
                path,
                exchange.requestBody.use { it.readBytes().toString(Charsets.UTF_8) },
                exchange.requestHeaders.getFirst("Authorization"),
                exchange.requestHeaders.getFirst("X-Fixture-Group"),
            )
            val bytes = body.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (path == "/images/generations") status else 500, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            block("http://127.0.0.1:${server.address.port}", requests)
        } finally {
            server.stop(0)
            serverExecutor.shutdownNow()
        }
    }

    private data class CapturedRequest(val path: String, val body: String, val authorization: String?, val groupHeader: String?)
    private data class Persisted(val result: AgentRuntimeWire.RunResult, val events: List<AgentEvent>)
    private data class Execution(
        val outcome: AgentRuntimeRunExecutor.Outcome,
        val events: List<AgentEvent>,
        val delivered: List<AgentRuntimeWire.RunResult>,
        val persisted: List<Persisted>,
    )
}
