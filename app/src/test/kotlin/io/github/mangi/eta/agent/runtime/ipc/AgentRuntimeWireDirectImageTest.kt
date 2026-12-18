package io.github.mangi.eta.agent.runtime.ipc

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.model.ReasoningEffort
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 36])
class AgentRuntimeWireDirectImageTest {
    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://fixture.example/v1",
        apiKey = "fixture-key",
        model = "gpt-image-fixture",
        systemPrompt = "fixture-system",
        reasoningEffort = ReasoningEffort.OFF,
    )

    @Test
    fun selectedImageModeSurvivesBundleAndDefaultsOffForOlderRequests() {
        for (enabled in listOf(false, true)) {
            val request = AgentRuntimeWire.RunRequest(
                runId = "direct-image-wire",
                prompt = "生成一张枫叶图片",
                images = emptyList(),
                config = config.copy(isImageGeneration = enabled),
            )
            val bundle = AgentRuntimeWire.toLegacyBundle(request)

            assertEquals(enabled, bundle.getBoolean("is_image_generation"))
            assertEquals(request, AgentRuntimeWire.runRequestFromBundle(bundle))

            bundle.remove("is_image_generation")
            val legacy = AgentRuntimeWire.runRequestFromBundle(bundle)
            assertFalse(legacy.config.isImageGeneration)
            assertEquals(config.model, legacy.config.model)
            assertEquals(config.apiKey, legacy.config.apiKey)
        }
    }

    @Test
    fun persistedConfigCarriesImageModeWithoutChangingOlderJson() {
        val json = Json { ignoreUnknownKeys = true }
        val encoded = json.encodeToString(config.copy(isImageGeneration = true))

        assertTrue(encoded.contains("\"isImageGeneration\":true"))
        assertTrue(json.decodeFromString<AgentModelClient.ModelConfig>(encoded).isImageGeneration)

        val legacy = json.decodeFromString<AgentModelClient.ModelConfig>(
            """{"baseUrl":"https://fixture.example/v1","apiKey":"fixture-key","model":"fixture-chat","systemPrompt":"fixture-system"}""",
        )
        assertFalse(legacy.isImageGeneration)
        assertEquals("fixture-chat", legacy.model)
    }

    @Test
    fun screenshotFallbackCapabilitySurvivesIpcAndDefaultsOffForOlderSenders() {
        for (supportsImages in listOf(false, true)) {
            val request = AgentRuntimeWire.RunRequest(
                runId = "vision-capability-wire", prompt = "observe", images = emptyList(),
                config = config.copy(supportsImageInput = supportsImages),
            )
            val bundle = AgentRuntimeWire.toLegacyBundle(request)
            assertEquals(supportsImages, AgentRuntimeWire.runRequestFromBundle(bundle).config.supportsImageInput)
            bundle.remove("supports_image_input")
            assertFalse(AgentRuntimeWire.runRequestFromBundle(bundle).config.supportsImageInput)
        }
    }

    @Test
    fun imageResultSurvivesFullAndLegacyBundlesIncludingDerivedMarker() {
        val message = AgentModelClient.ConversationMessage(
            role = "assistant",
            content = "图片生成完成",
            directImageGeneration = true,
        )
        val result = AgentRuntimeWire.RunResult("image-result-wire", true, message.content, transcript = listOf(message))
        assertTrue(result.isImageGeneration)
        val bundle = AgentRuntimeWire.toBundle(result)
        assertEquals(result, AgentRuntimeWire.runResultFromBundle(bundle))

        bundle.remove("complete_result_json")
        assertEquals(result, AgentRuntimeWire.runResultFromBundle(bundle))
        bundle.remove("is_image_generation")
        assertTrue(AgentRuntimeWire.runResultFromBundle(bundle).isImageGeneration)
        bundle.putString("transcript_json", """[{"role":"assistant","content":"旧的文字结果"}]""")
        assertFalse(AgentRuntimeWire.runResultFromBundle(bundle).isImageGeneration)
    }

    @Test
    fun resultJsonDefaultsModeFromDurableMessageMarkerAndOldMessagesRemainText() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val message = AgentModelClient.ConversationMessage(role = "assistant", content = "完成", directImageGeneration = true)
        val result = AgentRuntimeWire.RunResult("image-result-json", true, "完成", transcript = listOf(message))
        val encoded = json.encodeToString(result)
        assertEquals(result, json.decodeFromString<AgentRuntimeWire.RunResult>(encoded))

        val oldEnvelope = JSONObject(encoded).apply { remove("isImageGeneration") }
        assertTrue(json.decodeFromString<AgentRuntimeWire.RunResult>(oldEnvelope.toString()).isImageGeneration)
        oldEnvelope.getJSONArray("transcript").getJSONObject(0).remove("directImageGeneration")
        val legacy = json.decodeFromString<AgentRuntimeWire.RunResult>(oldEnvelope.toString())
        assertFalse(legacy.isImageGeneration)
        assertFalse(legacy.transcript.single().directImageGeneration)
    }
}
