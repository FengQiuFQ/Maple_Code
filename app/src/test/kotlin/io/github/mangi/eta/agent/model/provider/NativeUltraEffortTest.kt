package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentUltraGuidance
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class NativeUltraEffortTest {
    @Before
    fun resetBefore() = NativeUltraEffort.resetForTest()

    @After
    fun resetAfter() = NativeUltraEffort.resetForTest()

    @Test
    fun onlyUltraRunsOnModelsThatDeclareNativeUltraAreWrapped() {
        val base = provider { _, _ -> ok() }
        assertSame(base, NativeUltraEffort.wrap(base, config(ultraMode = false)))
        assertSame(base, NativeUltraEffort.wrap(base, config(ultraMode = true, nativeUltra = false)))
        assertTrue(NativeUltraEffort.wrap(base, config(ultraMode = true)) is NativeUltraFallbackClient)
    }

    @Test
    fun rejectedUltraFallsBackToPeakEffortWithGuidanceAndIsRemembered() {
        val sent = mutableListOf<ProviderRequest>()
        var failNext = true
        val client = NativeUltraEffort.wrap(
            provider { request, _ ->
                sent += request
                if (failNext) {
                    failNext = false
                    throw AgentModelFailure("HTTP_400", false, "unsupported reasoning effort")
                }
                ok()
            },
            config(ultraMode = true),
        )

        client.complete(request(), AgentRunController())

        assertEquals(2, sent.size)
        assertTrue(sent[0].config.ultraMode)
        assertFalse(sent[0].hasGuidance())
        assertFalse(sent[1].config.ultraMode)
        assertEquals(ReasoningEffort.MAX, sent[1].config.effectiveReasoningEffort)
        assertTrue(sent[1].hasGuidance())
        // 系统消息仍排在对话前面：指引插在原有系统消息之后、用户消息之前。
        assertEquals("system", sent[1].messages.getJSONObject(0).getString("role"))
        assertEquals("system", sent[1].messages.getJSONObject(1).getString("role"))
        assertEquals("user", sent[1].messages.getJSONObject(2).getString("role"))

        // 记住拒收：后续请求直接按最高档 + 指引发送，不再先失败一次。
        sent.clear()
        client.complete(request(), AgentRunController())
        assertEquals(1, sent.size)
        assertFalse(sent[0].config.ultraMode)
        assertTrue(sent[0].hasGuidance())
    }

    @Test
    fun failuresUnrelatedToTheEffortAreNotRetriedOrRemembered() {
        var calls = 0
        val client = NativeUltraEffort.wrap(
            provider { _, _ ->
                calls += 1
                throw AgentModelFailure("HTTP_500", true, "server error")
            },
            config(ultraMode = true),
        )

        assertThrows(AgentModelFailure::class.java) { client.complete(request(), AgentRunController()) }
        assertEquals(1, calls)
        assertTrue(NativeUltraEffort.active(config(ultraMode = true)))
    }

    @Test
    fun failedFallbackIsReportedAndDoesNotMarkUltraRejected() {
        var calls = 0
        val client = NativeUltraEffort.wrap(
            provider { _, _ ->
                calls += 1
                throw AgentModelFailure("HTTP_400", false, "bad request $calls")
            },
            config(ultraMode = true),
        )

        val failure = assertThrows(AgentModelFailure::class.java) { client.complete(request(), AgentRunController()) }
        assertEquals(2, calls)
        assertEquals("bad request 2", failure.message)
        assertTrue(NativeUltraEffort.active(config(ultraMode = true)))
    }

    @Test
    fun rejectionAfterOutputStartedIsNotResent() {
        var calls = 0
        val client = NativeUltraEffort.wrap(
            provider { _, onEvent ->
                calls += 1
                onEvent(ProviderEvent.BlockDelta(AssistantBlockKind.TEXT, 0, "partial"))
                throw AgentModelFailure("HTTP_400", false, "late failure")
            },
            config(ultraMode = true),
        )

        assertThrows(AgentModelFailure::class.java) { client.complete(request(), AgentRunController()) }
        assertEquals(1, calls)
    }

    @Test
    fun guidanceIsNotDuplicatedAndNonChatRequestsStayUnguided() {
        val guided = NativeUltraEffort.withGuidance(messages())
        assertSame(guided, NativeUltraEffort.withGuidance(guided))
        val withoutSystem = JSONArray().put(JSONObject().put("role", "user").put("content", "hi"))
        assertEquals("system", NativeUltraEffort.withGuidance(withoutSystem).getJSONObject(0).getString("role"))

        val compaction = NativeUltraEffort.emulated(request(purpose = ProviderRequestPurpose.COMPACTION))
        assertFalse(compaction.config.ultraMode)
        assertFalse(compaction.hasGuidance())
    }

    private fun ProviderRequest.hasGuidance(): Boolean = (0 until messages.length()).any { index ->
        val message = messages.getJSONObject(index)
        message.optString("role") == "system" &&
            AgentUltraGuidance.SYSTEM_GUIDANCE in message.optString("content")
    }

    private fun ok() = ProviderResponse(JSONObject().put("role", "assistant").put("content", "done"))

    private fun messages() = JSONArray()
        .put(JSONObject().put("role", "system").put("content", "system prompt"))
        .put(JSONObject().put("role", "user").put("content", "hello"))

    private fun request(purpose: ProviderRequestPurpose = ProviderRequestPurpose.CHAT) =
        ProviderRequest(config(ultraMode = true), messages(), JSONArray(), purpose = purpose)

    private fun config(ultraMode: Boolean, nativeUltra: Boolean = true) = AgentModelClient.ModelConfig(
        providerId = "openai-test",
        baseUrl = "https://example.invalid/v1",
        apiKey = "test-key",
        model = "gpt-6-sol",
        systemPrompt = "",
        thinkingEnabled = true,
        reasoningEffort = ReasoningEffort.MAX,
        reasoningCapabilities = ModelReasoningCapabilities(
            supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH, ReasoningEffort.MAX),
            mandatory = true,
            nativeUltra = nativeUltra,
        ),
        subagentTools = true,
        ultraMode = ultraMode,
    )

    private fun provider(
        action: (ProviderRequest, (ProviderEvent) -> Unit) -> ProviderResponse,
    ): AgentProviderClient = object : AgentProviderClient {
        override val id = "test"
        override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
        override fun complete(
            request: ProviderRequest,
            runController: AgentRunController,
            onEvent: (ProviderEvent) -> Unit,
        ) = action(request, onEvent)
    }
}
