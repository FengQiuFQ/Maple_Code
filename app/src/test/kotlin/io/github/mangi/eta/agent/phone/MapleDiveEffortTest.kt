package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.ProviderReasoning
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.provider.ReasoningCapabilityResolver
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleDiveEffortTest {
    private val capabilities = ModelReasoningCapabilities(
        supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
        canDisable = true,
    )

    @Test
    fun providerDefaultOverridesTheTaskConfigWhileLeavingNormalConfigIntact() {
        val normal = config(capabilities).copy(reasoningEffort = ReasoningEffort.OFF, thinkingEnabled = false)

        val task = MapleDiveEffort.apply(normal, MapleDiveSettings())

        assertEquals(normal.copy(reasoningEffort = ReasoningEffort.DEFAULT, thinkingEnabled = true), task)
        assertEquals(ReasoningEffort.OFF, normal.effectiveReasoningEffort)
        assertFalse(normal.thinkingEnabled)
    }

    @Test
    fun normalUltraDoesNotReplaceTheIndependentTaskEffort() {
        val nativeUltra = requireNotNull(ReasoningCapabilityResolver.catalogCapabilities(
            ProviderSourceTypes.OPENAI, "gpt-6-sol"))
        val normal = config(nativeUltra).copy(
            providerSourceType = ProviderSourceTypes.OPENAI,
            model = "gpt-6-sol",
            reasoningEffort = ReasoningEffort.MAX,
            ultraMode = true,
        )
        val task = MapleDiveEffort.apply(normal, MapleDiveSettings())
        val request = JSONObject()
        ProviderReasoning.applyOpenAiCompatibleRequest(request, task)

        assertFalse(task.ultraMode)
        assertFalse(request.has("reasoning_effort"))
        assertTrue(normal.ultraMode)
        val unsupported = config(null).copy(ultraMode = true)
        assertEquals(unsupported.copy(ultraMode = false), MapleDiveEffort.apply(unsupported, MapleDiveSettings()))
    }

    @Test
    fun taskChoiceUsesTheModelsSupportedLevels() {
        val base = config(capabilities)
        assertEquals(ReasoningEffort.MEDIUM, MapleDiveEffort.apply(base,
            MapleDiveSettings(reasoningEffort = ReasoningEffort.MEDIUM)).effectiveReasoningEffort)
        assertEquals(ReasoningEffort.HIGH, MapleDiveEffort.apply(base,
            MapleDiveSettings(reasoningEffort = ReasoningEffort.MAX)).effectiveReasoningEffort)
        assertEquals(ReasoningEffort.DEFAULT, MapleDiveEffort.apply(base,
            MapleDiveSettings(reasoningEffort = ReasoningEffort.MINIMAL)).effectiveReasoningEffort)
        val off = MapleDiveEffort.apply(base, MapleDiveSettings(reasoningEffort = ReasoningEffort.OFF))
        assertEquals(ReasoningEffort.OFF, off.effectiveReasoningEffort)
        assertFalse(off.thinkingEnabled)
    }

    @Test
    fun mandatoryThinkingAndModelsWithoutAdjustableLevelsKeepTheirRestrictions() {
        val forced = config(capabilities.copy(mandatory = true, canDisable = true))
        val task = MapleDiveEffort.apply(forced, MapleDiveSettings(reasoningEffort = ReasoningEffort.OFF))
        assertEquals(ReasoningEffort.DEFAULT, task.effectiveReasoningEffort)
        assertTrue(task.thinkingEnabled)
        val fixed = config(ModelReasoningCapabilities(mandatory = true))
        assertEquals(ReasoningEffort.DEFAULT, MapleDiveEffort.apply(fixed, MapleDiveSettings()).effectiveReasoningEffort)
        for (choice in ReasoningEffort.entries) {
            val unsupported = config(null)
            assertSame(unsupported, MapleDiveEffort.apply(unsupported, MapleDiveSettings(reasoningEffort = choice)))
        }
    }

    @Test
    fun providerCatalogLevelsProduceValidRequestParametersForExplicitHigh() {
        val cases = listOf(
            Triple(ProviderSourceTypes.OPENAI, "gpt-6-sol", ReasoningEffort.HIGH),
            Triple(ProviderSourceTypes.DEEPSEEK, "deepseek-v4-pro", ReasoningEffort.HIGH),
            Triple(ProviderSourceTypes.MOONSHOT, "kimi-k3", ReasoningEffort.HIGH),
            Triple(ProviderSourceTypes.BAILIAN, "qwen3.8-max", ReasoningEffort.MEDIUM),
            Triple(ProviderSourceTypes.MIMO, "mimo-v2.5", ReasoningEffort.DEFAULT),
            Triple(ProviderSourceTypes.MINIMAX, "MiniMax-M2.5", ReasoningEffort.DEFAULT),
        )
        for ((source, model, expected) in cases) {
            val declared = requireNotNull(ReasoningCapabilityResolver.catalogCapabilities(source, model))
            val task = MapleDiveEffort.apply(config(declared).copy(providerSourceType = source, model = model),
                MapleDiveSettings(reasoningEffort = ReasoningEffort.HIGH))
            assertEquals("$source/$model", expected, task.effectiveReasoningEffort)
            val request = JSONObject()
            ProviderReasoning.applyOpenAiCompatibleRequest(request, task)
            if (expected != ReasoningEffort.DEFAULT) {
                assertEquals(expected.wireValue, request.getString("reasoning_effort"))
            } else {
                assertFalse(request.has("reasoning_effort"))
            }
        }
    }

    private fun config(reasoning: ModelReasoningCapabilities?) = AgentModelClient.ModelConfig(
        baseUrl = "https://example.test/v1",
        apiKey = "test",
        model = "test-model",
        systemPrompt = "",
        reasoningEffort = ReasoningEffort.OFF,
        reasoningCapabilities = reasoning,
    )
}
