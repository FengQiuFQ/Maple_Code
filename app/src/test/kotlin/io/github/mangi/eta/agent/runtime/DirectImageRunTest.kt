package io.github.mangi.eta.agent.runtime

import io.github.mangi.eta.agent.imagegen.GeneratedImageActivityPayload
import io.github.mangi.eta.agent.model.AgentConversationCodec
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.model.provider.AgentModelFailure
import io.github.mangi.eta.agent.model.provider.openai.OpenAiRequestMessages
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentEventJsonCodec
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.ImageGenAspectRatio
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenResolution
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ProviderTypes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DirectImageRunTest {
    private val config = AgentModelClient.ModelConfig(
        providerId = "selected-provider",
        baseUrl = "https://fixture.example/v1",
        apiKey = "selected-provider-key",
        model = "gpt-image-fixture",
        systemPrompt = "fixture-system",
        isImageGeneration = true,
    )

    private val payload = GeneratedImageActivityPayload(
        prompt = "一片枫叶",
        model = config.model,
        backend = ImageGenBackend.OPENAI_COMPATIBLE.wireValue,
        images = listOf(
            GeneratedImageActivityPayload.GeneratedImageItem(
                id = "img_fixture_1",
                filePath = "/fixture/generated_images/img_fixture_1.png",
                width = 1024,
                height = 1024,
            ),
        ),
    )

    @Test
    fun onlyChatWithSelectedImageModelUsesDirectMode() {
        assertTrue(DirectImageRun.applies(request()))
        assertFalse(DirectImageRun.applies(request().copy(config = config.copy(isImageGeneration = false))))
        assertFalse(DirectImageRun.applies(request().copy(operation = AgentRuntimeWire.OP_COMPACT)))
        assertFalse(DirectImageRun.applies(request().copy(operation = AgentRuntimeWire.OP_REWRITE_REPLY)))
    }

    @Test
    fun selectedProviderSuppliesModelAndCredentialsWithoutIndependentEnableSetting() {
        val headers = listOf(CustomHeader("X-Fixture-Route", "free-image"))
        val selectedConfig = config.copy(customHeaders = headers)
        val settings = ImageGenSettings(
            enabled = false,
            backend = ImageGenBackend.GEMINI,
            defaultAspectRatio = ImageGenAspectRatio.RATIO_16_9,
            defaultResolution = ImageGenResolution.R_2K,
        )

        val runtime = DirectImageRun.runtimeConfig(selectedConfig, settings)

        assertTrue(runtime.enabled)
        assertEquals(ImageGenBackend.OPENAI_COMPATIBLE, runtime.backend)
        assertEquals(config.model, runtime.model)
        assertEquals(config.apiKey, runtime.apiKey)
        assertEquals(config.baseUrl, runtime.baseUrl)
        assertEquals(headers, runtime.customHeaders)
        assertEquals(settings.defaultAspectRatio, runtime.defaultAspectRatio)
        assertEquals(settings.defaultResolution, runtime.defaultResolution)
    }

    @Test
    fun nativeImagenIsStoppedLocallyWhileCompatibleImagenAndGeminiImageModelsKeepTheirProtocols() {
        val nativeImagen = config.copy(providerType = ProviderTypes.GEMINI, model = "models/imagen-4.0-generate-001")
        val failure = assertThrows(AgentModelExecutionException::class.java) {
            DirectImageRun.runtimeConfig(nativeImagen, ImageGenSettings())
        }
        assertEquals("IMAGE_MODEL_OPERATION_UNSUPPORTED", (failure.cause as AgentModelFailure).code)
        assertEquals(
            ImageGenBackend.OPENAI_COMPATIBLE,
            DirectImageRun.runtimeConfig(nativeImagen.copy(providerType = ProviderTypes.OPENAI_COMPATIBLE), ImageGenSettings()).backend,
        )
        assertEquals(
            ImageGenBackend.GEMINI,
            DirectImageRun.runtimeConfig(nativeImagen.copy(model = "gemini-nano-banana-2.1"), ImageGenSettings()).backend,
        )
    }

    @Test
    fun oneDirectGenerationPublishesRealCardAndSmallDurableTranscript() {
        val calls = mutableListOf<AgentModelClient.ToolCall>()
        val events = mutableListOf<AgentEvent>()
        val transcriptUpdates = mutableListOf<List<AgentModelClient.ConversationMessage>>()
        val result = DirectImageRun.execute(
            request = request(),
            runController = AgentRunController(),
            executeTool = { call ->
                calls += call
                successfulResult()
            },
            onTranscript = transcriptUpdates::add,
            onEvent = events::add,
        )

        val call = calls.single()
        assertEquals("generate_image", call.name)
        assertEquals("一片枫叶", JSONObject(call.argumentsJson).getString("prompt"))
        assertEquals(1, JSONObject(call.argumentsJson).getInt("count"))
        assertTrue(result.content.isNotBlank())
        assertEquals(listOf("assistant", "tool", "assistant"), result.transcript.map { it.role })
        assertTrue(result.transcript[0].directImageGeneration)
        val durableCall = AgentConversationCodec.parseToolCalls(
            AgentConversationCodec.toJsonObject(result.transcript[0]),
        ).single()
        assertEquals(call.id, durableCall.id)
        assertEquals(call.name, durableCall.name)
        assertEquals(call.id, result.transcript[1].toolCallId)
        assertTrue(JSONObject(result.transcript[1].content).getBoolean("ok"))
        assertEquals(result.content, result.transcript[2].content)
        assertEquals(result.transcript, transcriptUpdates.last())

        val started = events.filterIsInstance<AgentEvent.ToolStarted>().single()
        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertEquals(call.id, started.toolCallId)
        assertEquals(call.id, finished.toolCallId)
        assertEquals(started.round, finished.round)
        assertTrue(finished.success == true)
        assertEquals(payload, GeneratedImageActivityPayload.decode(finished.command))
        assertTrue(GeneratedImageActivityPayload.decode(started.command) != null)
        assertTrue(events.first() is AgentEvent.RunStarted)
        assertTrue(events.last() is AgentEvent.RunFinished)
        assertEquals(result.content.length, (events.last() as AgentEvent.RunFinished).contentChars)
        assertFalse(events.any { it is AgentEvent.ProviderRequestStarted || it is AgentEvent.ProviderResponseStarted })
        assertFalse(events.any { it is AgentEvent.UsageReceived })
        assertEquals(finished, AgentEventJsonCodec.decode(AgentEventJsonCodec.encode(finished)))

        val stored = AgentConversationCodec.encodeTranscriptForStorage(result.transcript)
        assertFalse(stored.contains(payload.images.single().filePath))
        assertFalse(stored.contains("data:image"))
        assertFalse(stored.contains(config.apiKey))
        assertEquals(result.transcript, AgentConversationCodec.decodeTranscript(stored))

        val sourceMessages = JSONArray().also { source ->
            result.transcript.forEach { source.put(AgentConversationCodec.toJsonObject(it)) }
        }
        assertTrue(sourceMessages.getJSONObject(0).getBoolean("_eta_direct_image"))
        val upstream = OpenAiRequestMessages.forChatCompletions(sourceMessages)
        assertFalse(upstream.toString().contains("_eta_direct_image"))
        assertTrue(upstream.toString().contains("generate_image"))
        assertTrue(sourceMessages.getJSONObject(0).getBoolean("_eta_direct_image"))
    }

    @Test
    fun failedGenerationPreservesToolFailureAndBalanceClassification() {
        for ((code, balanceExhausted, keyQuotaExhausted) in listOf(
            Triple("INSUFFICIENT_BALANCE", true, false),
            Triple("HTTP_403_INSUFFICIENT_BALANCE", true, false),
            Triple("HTTP_402", true, false),
            Triple("HTTP_401_insufficient_quota", false, true),
            Triple("HTTP_403_pre_consume_token_quota_failed", false, true),
            Triple("HTTP_403", false, false),
        )) {
            val events = mutableListOf<AgentEvent>()
            val failure = assertThrows(AgentModelExecutionException::class.java) {
                DirectImageRun.execute(
                    request = request(),
                    runController = AgentRunController(),
                    executeTool = {
                        AgentModelClient.ToolResult(
                            content = JSONObject().put("ok", false).put("code", code)
                                .put("message", "fixture generation failed").toString(),
                            command = payload.copy(images = emptyList(), errorMessage = "fixture generation failed").encode(),
                        )
                    },
                    onEvent = events::add,
                )
            }

            val cause = failure.cause as AgentModelFailure
            assertEquals(code, cause.code)
            assertEquals(balanceExhausted, cause.balanceExhausted)
            assertEquals(keyQuotaExhausted, cause.keyQuotaExhausted)
            assertEquals(listOf("assistant", "tool"), failure.transcript.map { it.role })
            assertFalse(JSONObject(failure.transcript.last().content).getBoolean("ok"))
            assertTrue(events.filterIsInstance<AgentEvent.ToolFinished>().single().success == false)
            assertFalse(events.any { it is AgentEvent.RunFinished })
        }
    }

    @Test
    fun cancellingBeforeGenerationDoesNotInvokeImageTool() {
        val controller = AgentRunController().also { it.cancel() }
        var calls = 0

        assertThrows(AgentRunCancelledException::class.java) {
            DirectImageRun.execute(
                request = request(),
                runController = controller,
                executeTool = { calls += 1; successfulResult() },
                onEvent = {},
            )
        }

        assertEquals(0, calls)
    }

    @Test
    fun cancellingDuringGenerationDoesNotPublishSuccessfulCompletion() {
        val controller = AgentRunController()
        val events = mutableListOf<AgentEvent>()

        val failure = assertThrows(AgentModelExecutionException::class.java) {
            DirectImageRun.execute(
                request = request(),
                runController = controller,
                executeTool = { controller.cancel(); successfulResult() },
                onEvent = events::add,
            )
        }

        assertTrue(failure.cause is AgentRunCancelledException)
        assertTrue(failure.transcript.first().directImageGeneration)
        assertEquals("assistant", failure.transcript.first().role)
        assertFalse(events.any { it is AgentEvent.RunFinished })
    }

    @Test
    fun currentAttachmentsAreReferencedWithoutWritingImageDataIntoTranscript() {
        val inlineImage = "data:image/png;base64,aW1hZ2UtZml4dHVyZQ=="
        var arguments: JSONObject? = null
        val result = DirectImageRun.execute(
            request = request().copy(images = listOf(AgentModelClient.ModelImage(inlineImage, "image/png", 13))),
            runController = AgentRunController(),
            executeTool = { call -> arguments = JSONObject(call.argumentsJson); successfulResult() },
            onEvent = {},
        )

        assertEquals("latest_user_images", arguments!!.getJSONArray("reference_images").getString(0))
        val stored = AgentConversationCodec.encodeTranscriptForStorage(result.transcript)
        assertFalse(stored.contains(inlineImage))
        assertFalse(stored.contains("base64"))
    }

    @Test
    fun supplementUsesGeneratedImageReferenceAndKeepsDistinctToolAndMessageIds() {
        val controller = AgentRunController()
        val calls = mutableListOf<AgentModelClient.ToolCall>()
        val events = mutableListOf<AgentEvent>()
        val result = DirectImageRun.execute(
            request = request(),
            runController = controller,
            executeTool = { call ->
                calls += call
                if (calls.size == 1) assertTrue(controller.steer("把枫叶换成金色"))
                successfulResult()
            },
            onEvent = events::add,
        )

        assertEquals(2, calls.size)
        assertEquals(2, calls.map { it.id }.distinct().size)
        assertEquals("把枫叶换成金色", JSONObject(calls[1].argumentsJson).getString("prompt"))
        assertEquals("img_fixture_1", JSONObject(calls[1].argumentsJson).getJSONArray("reference_images").getString(0))
        assertEquals(6, result.transcript.size)
        assertEquals("user-direct-image-test-supplement-1", result.transcript[2].messageId)
        assertEquals(listOf("assistant", "tool", "user", "assistant", "tool", "assistant"), result.transcript.map { it.role })
        assertEquals(1, events.filterIsInstance<AgentEvent.UserSupplementReceived>().size)
        assertEquals(1, events.filterIsInstance<AgentEvent.RunFinished>().size)
        assertFalse(controller.steer("运行已经结束"))
    }

    @Test
    fun imageSupplementBecomesTheReferenceForTheNextGeneration() {
        val controller = AgentRunController()
        val image = AgentModelClient.ModelImage("data:image/png;base64,aW1hZ2U=", "image/png", 5)
        val calls = mutableListOf<AgentModelClient.ToolCall>()
        val result = DirectImageRun.execute(
            request = request(), runController = controller,
            executeTool = { call ->
                calls += call
                if (calls.size == 1) {
                    assertTrue(controller.steer(AgentRunController.SteeringMessage("", listOf(image))))
                } else {
                    assertEquals(listOf(image), controller.currentTurnUserImages)
                }
                successfulResult()
            }, onEvent = {},
        )
        assertEquals(2, calls.size)
        assertEquals("latest_user_images", JSONObject(calls[1].argumentsJson).getJSONArray("reference_images").getString(0))
        assertEquals("user-direct-image-test-supplement-1", result.transcript.single { it.role == "user" }.messageId)
        assertFalse(AgentConversationCodec.encodeTranscriptForStorage(result.transcript).contains(image.reference))
    }

    @Test
    fun textOnlyImageModelDoesNotInheritPreviousGeneratedImageAsAnEdit() {
        val previous = DirectImageRun.execute(
            request = request(),
            runController = AgentRunController(),
            executeTool = { successfulResult() },
            onEvent = {},
        ).transcript
        var arguments: JSONObject? = null

        DirectImageRun.execute(
            request = request().copy(
                config = config.copy(providerSourceType = ProviderSourceTypes.SILICONFLOW, model = "FLUX.1-schnell"),
                history = previous,
            ),
            runController = AgentRunController(),
            executeTool = { call -> arguments = JSONObject(call.argumentsJson); successfulResult() },
            onEvent = {},
        )

        assertFalse(arguments!!.has("reference_images"))
    }

    @Test
    fun editCapableModelReusesOnlyManagedImageFromMatchingHistoricalToolCall() {
        val previous = DirectImageRun.execute(
            request = request(),
            runController = AgentRunController(),
            executeTool = { successfulResult() },
            onEvent = {},
        ).transcript
        val unrelatedTool = AgentModelClient.ConversationMessage(
            role = "tool", toolCallId = "unrelated-call", content = """{"ok":true,"images":[{"id":"img_unrelated"}]}""",
        )
        var arguments: JSONObject? = null

        DirectImageRun.execute(
            request = request().copy(history = previous + unrelatedTool),
            runController = AgentRunController(),
            executeTool = { call -> arguments = JSONObject(call.argumentsJson); successfulResult() },
            onEvent = {},
        )

        assertEquals("img_fixture_1", arguments!!.getJSONArray("reference_images").getString(0))
    }

    private fun request() = AgentRuntimeWire.RunRequest(
        runId = "direct-image-test",
        prompt = "一片枫叶",
        config = config,
        images = emptyList(),
        history = listOf(AgentModelClient.ConversationMessage("user", "旧的对话内容")),
    )

    private fun successfulResult() = AgentModelClient.ToolResult(
        content = """{"ok":true,"count":1,"images":[{"id":"img_fixture_1","width":1024,"height":1024,"mime_type":"image/png"}]}""",
        command = payload.encode(),
    )
}
