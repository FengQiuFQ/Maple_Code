package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AnthropicMessagesProvider
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.model.provider.gemini.GeminiInteractionsRequest
import io.github.mangi.eta.agent.model.provider.gemini.VertexGenerateContentRequest
import io.github.mangi.eta.agent.model.provider.openai.OpenAiChatCompletionsProvider
import io.github.mangi.eta.agent.model.provider.openai.ResponsesRequestBuilder
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginTextInferenceTest {
    private val route = PluginModelRoute("fixture-provider", "fixture-model")
    private val model = Model("local-model-id", route.model, "Fixture")
    private val source = OpenAiCompatibleProviderSetting(
        id = route.provider,
        name = "Fixture",
        baseUrl = "https://fixture.invalid/v1",
        models = listOf(model),
    )

    private fun config() = AgentModelClient.ModelConfig(
        providerId = route.provider,
        baseUrl = "https://fixture.invalid/v1",
        apiKey = "fixture-key",
        model = route.model,
        systemPrompt = "private-host-prompt",
        extraBodyJson = """{"messages":[{"content":"private-history"}],"tools":[{}]}""",
        customBody = listOf(CustomBody("private_body", JsonPrimitive("private-body"))),
        hostedWebSearchEnabled = true,
        terminalTools = true,
        browserTools = true,
        deviceDirectTools = true,
        deviceSensitiveReadTools = true,
        deviceSensitiveActionTools = true,
        subagentTools = true,
        autoCompactionEnabled = true,
        ultraMode = true,
    )

    private fun input() = JSONObject().put("attempt", 1).put("provider", route.provider).put("model", route.model)
        .put("input", "input text").put("maxTokens", 128)

    private fun reply(text: Any = "final text", reason: String = "stop") = ProviderResponse(
        JSONObject().put("role", "assistant").put("content", text).put("finish_reason", reason),
    )

    private inner class Fixture {
        var provider: ProviderSetting? = source
        var loadedConfig = config()
        var lookupCount = 0
        var clientCount = 0
        var completeCount = 0
        var configuredModel: Model? = null
        var clientConfig: AgentModelClient.ModelConfig? = null
        val requests = mutableListOf<ProviderRequest>()
        var complete: (ProviderRequest, AgentRunController, (ProviderEvent) -> Unit) -> ProviderResponse =
            { _, _, _ -> reply() }
        private val inference = PluginTextInference(
            loadProvider = { id ->
                assertEquals(route.provider, id)
                lookupCount++
                provider
            },
            buildConfig = { _, selected -> configuredModel = selected; loadedConfig },
            providerFor = { config ->
                clientCount++
                clientConfig = config
                object : AgentProviderClient {
                    override val id = "fixture"
                    override val capabilities = ProviderCapabilities(
                        EndpointKind.CHAT_COMPLETIONS, true, false, false, false, false, false,
                    )

                    override fun complete(
                        request: ProviderRequest,
                        runController: AgentRunController,
                        onEvent: (ProviderEvent) -> Unit,
                    ): ProviderResponse {
                        completeCount++
                        requests += request
                        return this@Fixture.complete(request, runController, onEvent)
                    }
                }
            },
        )

        suspend fun run(request: JSONObject = input(), selected: PluginModelRoute = route): JSONObject =
            inference.run(selected, request)
    }

    private suspend fun rejected(block: suspend () -> Unit): Throwable {
        val failure = runCatching { block() }.exceptionOrNull()
        assertNotNull("Expected request rejection", failure)
        return requireNotNull(failure)
    }

    @Test
    fun isolatesConfigurationAndReturnsOnlyTheFinalResponse() = runBlocking<Unit> {
        val fixture = Fixture()
        fixture.complete = { _, _, event ->
            event(ProviderEvent.ResponseHeaders(200))
            event(ProviderEvent.BlockDelta(AssistantBlockKind.THINKING, 0, "private-thought"))
            event(ProviderEvent.BlockDelta(AssistantBlockKind.TEXT, 1, "stale-streamed-text"))
            event(ProviderEvent.Completed("length"))
            reply("final text").also { it.assistantMessage.put("reasoning_content", "private-thought").put("headers", "private") }
        }
        val result = fixture.run(input().put("system", "plugin system"))
        assertEquals(setOf("text", "reason"), result.keys().asSequence().toSet())
        assertEquals("final text", result.getString("text"))
        assertEquals("stop", result.getString("reason"))
        assertEquals(1, fixture.completeCount)
        assertEquals(model, fixture.configuredModel)
        val request = fixture.requests.single()
        assertEquals(ProviderRequestPurpose.PLUGIN_TEXT, request.purpose)
        assertEquals(128, request.maxOutputTokens)
        assertEquals(0, request.tools.length())
        assertEquals(0, request.effectiveTools.length())
        assertTrue(request.toolResultImages.isEmpty())
        assertEquals(2, request.messages.length())
        assertEquals("plugin system", request.messages.getJSONObject(0).getString("content"))
        assertEquals("input text", request.messages.getJSONObject(1).getString("content"))
        val sent = requireNotNull(fixture.clientConfig)
        assertEquals("", sent.systemPrompt)
        assertEquals("", sent.extraBodyJson)
        assertTrue(sent.customBody.isEmpty())
        assertFalse(sent.hostedWebSearchEnabled || sent.terminalTools || sent.browserTools || sent.deviceDirectTools)
        assertFalse(sent.deviceSensitiveReadTools || sent.deviceSensitiveActionTools || sent.subagentTools)
        assertFalse(sent.autoCompactionEnabled || sent.ultraMode)
        assertEquals("private-host-prompt", fixture.loadedConfig.systemPrompt)
    }

    @Test
    fun omitsAbsentSystemAndKeepsInputExactly() = runBlocking<Unit> {
        val fixture = Fixture()
        fixture.run(input().put("input", "  exact\ntext  "))
        assertEquals(1, fixture.requests.single().messages.length())
        assertEquals("  exact\ntext  ", fixture.requests.single().messages.getJSONObject(0).getString("content"))
    }

    @Test
    fun attemptsAreValidatedWithoutInternalRetries() = runBlocking<Unit> {
        for (attempt in 1..2) {
            val fixture = Fixture()
            fixture.run(input().put("attempt", attempt))
            assertEquals(1, fixture.completeCount)
        }
    }

    @Test
    fun rejectsEveryUnrecognizedRequestFieldBeforeProviderLookup() = runBlocking<Unit> {
        for (key in listOf("task", "messages", "tools", "headers", "apiKey", "extraBodyJson", "sessionId", "stream")) {
            val fixture = Fixture()
            rejected { fixture.run(input().put(key, "injected")) }
            assertEquals(0, fixture.lookupCount)
        }
    }

    @Test
    fun requiresAllMandatoryFields() = runBlocking<Unit> {
        for (key in listOf("attempt", "provider", "model", "input", "maxTokens")) {
            val fixture = Fixture()
            rejected { fixture.run(input().apply { remove(key) }) }
            assertEquals(0, fixture.lookupCount)
        }
    }

    @Test
    fun rejectsWrongOrCoercedScalarTypes() = runBlocking<Unit> {
        for ((key, value) in listOf(
            "attempt" to "1", "attempt" to 1.0, "attempt" to true,
            "maxTokens" to "128", "maxTokens" to 128.0, "maxTokens" to Long.MAX_VALUE,
            "input" to 7, "input" to JSONObject.NULL, "input" to JSONArray(),
            "system" to false, "system" to JSONObject.NULL, "provider" to 1, "model" to JSONObject.NULL,
        )) {
            val fixture = Fixture()
            rejected { fixture.run(input().put(key, value)) }
            assertEquals(0, fixture.lookupCount)
        }
    }

    @Test
    fun enforcesAttemptAndTokenBoundsAndNonemptyInput() = runBlocking<Unit> {
        for ((key, value) in listOf("attempt" to 0, "attempt" to 3, "maxTokens" to 0, "maxTokens" to 8193, "input" to "")) {
            val fixture = Fixture()
            rejected { fixture.run(input().put(key, value)) }
            assertEquals(0, fixture.lookupCount)
        }
        for (limit in listOf(1, 8192)) Fixture().run(input().put("maxTokens", limit))
    }

    @Test
    fun enforcesCombinedUtf8InputLimit() = runBlocking<Unit> {
        val boundary = "界".repeat(87_381) + "a"
        assertEquals(262_144, boundary.toByteArray(Charsets.UTF_8).size)
        Fixture().run(input().put("input", boundary))
        for (request in listOf(input().put("input", boundary + "a"), input().put("input", boundary).put("system", "a"))) {
            val fixture = Fixture()
            rejected { fixture.run(request) }
            assertEquals(0, fixture.lookupCount)
        }
    }

    @Test
    fun rejectsProviderOrModelMismatchWithoutLookup() = runBlocking<Unit> {
        for ((key, value) in listOf("provider" to "other-provider", "model" to "other-model", "model" to "fixture-model ")) {
            val fixture = Fixture()
            rejected { fixture.run(input().put(key, value)) }
            assertEquals(0, fixture.lookupCount)
        }
    }

    @Test
    fun rejectsMissingDisabledAndMismatchedProviders() = runBlocking<Unit> {
        for (provider in listOf(null, source.copy(isEnabled = false), source.copy(id = "other-provider"))) {
            val fixture = Fixture().apply { this.provider = provider }
            rejected { fixture.run() }
            assertEquals(0, fixture.clientCount)
        }
    }

    @Test
    fun requiresExactlyOneEnabledWireModelWithoutLocalIdFallback() = runBlocking<Unit> {
        for (models in listOf(
            emptyList(), listOf(model.copy(isEnabled = false)),
            listOf(model.copy(modelId = "other-model", id = route.model)),
            listOf(model, model.copy(id = "duplicate-local-id")),
        )) {
            val fixture = Fixture().apply { provider = source.copy(models = models) }
            rejected { fixture.run() }
            assertEquals(0, fixture.clientCount)
        }
        val fixture = Fixture().apply { provider = source.copy(models = listOf(model, model.copy(id = "disabled", isEnabled = false))) }
        fixture.run()
        assertEquals(model, fixture.configuredModel)
    }

    @Test
    fun rechecksBuiltRuntimeConfigAndRejectsImageGeneration() = runBlocking<Unit> {
        for (loaded in listOf(config().copy(providerId = "fallback"), config().copy(model = "fallback"), config().copy(isImageGeneration = true))) {
            val fixture = Fixture().apply { loadedConfig = loaded }
            rejected { fixture.run() }
            assertEquals(0, fixture.clientCount)
        }
    }

    @Test
    fun appliesOnlyCanonicalExplicitlySupportedReasoningEffort() = runBlocking<Unit> {
        val fixture = Fixture().apply {
            loadedConfig = config().copy(reasoningCapabilities = ModelReasoningCapabilities(supportedEfforts = listOf(ReasoningEffort.HIGH)))
        }
        fixture.run(input().put("reasoningEffort", "high"), route.copy(reasoningEffort = "high"))
        assertEquals(ReasoningEffort.HIGH, fixture.requests.single().config.reasoningEffort)
        assertTrue(fixture.requests.single().config.thinkingEnabled)
        for (effort in listOf("HIGH", "unknown", "low", "off")) {
            rejected { fixture.run(input().put("reasoningEffort", effort), route.copy(reasoningEffort = effort)) }
        }
    }

    @Test
    fun rejectsEffortMismatchAndUnsupportedCapabilities() = runBlocking<Unit> {
        val fixture = Fixture()
        rejected { fixture.run(input().put("reasoningEffort", "high")) }
        rejected { fixture.run(input().put("reasoningEffort", JSONObject.NULL)) }
        rejected { fixture.run(selected = route.copy(reasoningEffort = "high")) }
        assertEquals(0, fixture.clientCount)
    }

    @Test
    fun usesDefaultReasoningWithoutRetainingUnrelatedLoadedEffort() = runBlocking<Unit> {
        val fixture = Fixture().apply {
            loadedConfig = config().copy(
                reasoningEffort = ReasoningEffort.HIGH,
                thinkingEnabled = true,
                reasoningCapabilities = ModelReasoningCapabilities(supportedEfforts = listOf(ReasoningEffort.HIGH)),
            )
        }
        fixture.run()
        assertEquals(ReasoningEffort.DEFAULT, fixture.requests.single().config.reasoningEffort)
    }

    @Test
    fun mapsOnlySupportedTerminalReasons() = runBlocking<Unit> {
        for ((wire, expected) in listOf("stop" to "stop", "end_turn" to "stop", "length" to "max-tokens", "max_tokens" to "max-tokens")) {
            val fixture = Fixture().apply { complete = { _, _, _ -> reply(reason = wire) } }
            assertEquals(expected, fixture.run().getString("reason"))
        }
        for (reason in listOf("tool_calls", "tool_use", "content_filter", "unknown", "")) {
            val fixture = Fixture().apply { complete = { _, _, _ -> reply(reason = reason) } }
            rejected { fixture.run() }
        }
    }

    @Test
    fun rejectsNontextContentAndMalformedAssistantRole() = runBlocking<Unit> {
        for (content in listOf(JSONArray(), JSONObject().put("text", "text"), JSONObject.NULL, 5, true)) {
            val fixture = Fixture().apply { complete = { _, _, _ -> reply(content) } }
            rejected { fixture.run() }
        }
        val fixture = Fixture().apply { complete = { _, _, _ -> reply().also { it.assistantMessage.put("role", "tool") } } }
        rejected { fixture.run() }
    }

    @Test
    fun rejectsToolCallsInTheFinalResponseEvenWithStopReason() = runBlocking<Unit> {
        for ((key, value) in listOf(
            "tool_calls" to JSONArray().put(JSONObject().put("id", "call")),
            "tool_calls" to "malformed-call", "function_call" to JSONObject().put("name", "fixture"),
        )) {
            val fixture = Fixture().apply { complete = { _, _, _ -> reply().also { it.assistantMessage.put(key, value) } } }
            rejected { fixture.run() }
        }
    }

    @Test
    fun rejectsEveryToolEventBeforeReturningText() = runBlocking<Unit> {
        for (toolEvent in listOf(
            ProviderEvent.HostedToolStarted("hosted", "web_search"),
            ProviderEvent.HostedToolFinished("hosted", "web_search", true),
            ProviderEvent.BlockStart(AssistantBlockKind.TOOL_CALL, 0),
            ProviderEvent.BlockDelta(AssistantBlockKind.TOOL_CALL, 0, "{}"),
            ProviderEvent.BlockEnd(AssistantBlockKind.TOOL_CALL, 0),
        )) {
            val fixture = Fixture().apply { complete = { _, _, event -> event(toolEvent); reply() } }
            rejected { fixture.run() }
        }
    }

    @Test
    fun boundsFinalOutputInUtf8Bytes() = runBlocking<Unit> {
        val boundary = "界".repeat(87_381) + "a"
        val fixture = Fixture().apply { complete = { _, _, _ -> reply(boundary) } }
        assertEquals(boundary, fixture.run().getString("text"))
        fixture.complete = { _, _, _ -> reply(boundary + "a") }
        rejected { fixture.run() }
    }

    @Test
    fun propagatesProviderFailuresWithoutRetryOrFormattingTheirContents() = runBlocking<Unit> {
        val failure = IllegalStateException("private-server-detail")
        val fixture = Fixture().apply { complete = { _, _, _ -> throw failure } }
        val thrown = rejected { fixture.run() }
        assertEquals(failure.javaClass, thrown.javaClass)
        assertEquals(failure.message, thrown.message)
        assertEquals(1, fixture.completeCount)
    }

    @Test
    fun cancellationAbortsAnInFlightProviderResource() = runBlocking<Unit> {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val fixture = Fixture().apply {
            complete = { _, controller, _ ->
                val binding = controller.register { cancelled.countDown() }
                try {
                    started.countDown()
                    assertTrue(cancelled.await(3, TimeUnit.SECONDS))
                    controller.throwIfCancelled()
                    reply()
                } finally {
                    binding.close()
                }
            }
        }
        val work = launch { fixture.run() }
        assertTrue(withContext(Dispatchers.IO) { started.await(1, TimeUnit.SECONDS) })
        withTimeout(1_000) { work.cancelAndJoin() }
        assertEquals(0L, cancelled.count)
        assertTrue(work.isCancelled)
    }

    @Test
    fun preservesCancellationExceptions() = runBlocking<Unit> {
        val cancelled = CancellationException("fixture-cancelled")
        val fixture = Fixture().apply { complete = { _, _, _ -> throw cancelled } }
        val thrown = rejected { fixture.run() }
        assertEquals(cancelled.javaClass, thrown.javaClass)
        assertEquals(cancelled.message, thrown.message)
    }

    @Test
    fun rejectsUnsupportedOutputLimitsBeforeObtainingAClient() = runBlocking<Unit> {
        for (loaded in listOf(
            config().copy(authMode = ProviderAuthModes.OPENAI_CHATGPT),
            config().copy(reasoningCapabilities = ModelReasoningCapabilities(supportsMaxTokens = false)),
            config().copy(providerType = "unsupported"),
        )) {
            val fixture = Fixture().apply { loadedConfig = loaded }
            rejected { fixture.run() }
            assertEquals(0, fixture.clientCount)
        }
    }

    @Test
    fun tokenLimitFieldIsExclusiveToPluginTextRequests() {
        val failure = runCatching { ProviderRequest(config(), JSONArray(), JSONArray(), maxOutputTokens = 128) }.exceptionOrNull()
        assertNotNull(failure)
        for (limit in listOf(null, 0, 8193)) {
            assertNotNull(runCatching {
                ProviderRequest(config(), JSONArray(), JSONArray(), purpose = ProviderRequestPurpose.PLUGIN_TEXT, maxOutputTokens = limit)
            }.exceptionOrNull())
        }
    }

    @Test
    fun emitsOnlyDedicatedTokenParametersThroughEverySupportedProtocolBuilder() = runBlocking<Unit> {
        val configs = listOf(
            config() to "max_tokens",
            config().copy(providerSourceType = ProviderSourceTypes.OPENAI) to "max_completion_tokens",
            config().copy(openAiEndpointMode = OpenAiEndpointMode.RESPONSES) to "max_output_tokens",
            config().copy(providerType = ProviderTypes.ANTHROPIC) to "max_tokens",
            config().copy(providerType = ProviderTypes.GEMINI, reasoningCapabilities = ModelReasoningCapabilities()) to "generation_config",
            config().copy(providerType = ProviderTypes.GEMINI, geminiEndpointMode = GeminiEndpointMode.VERTEX_AI,
                reasoningCapabilities = ModelReasoningCapabilities()) to "generationConfig",
        )
        for ((loaded, tokenField) in configs) {
            val fixture = Fixture().apply { loadedConfig = loaded }
            fixture.run()
            val request = fixture.requests.single()
            val sent = request.effectiveConfig
            assertEquals("", sent.systemPrompt)
            assertEquals("", sent.extraBodyJson)
            assertEquals(listOf(tokenField), sent.customBody.map { it.key })
            assertFalse(sent.hostedWebSearchEnabled)
            val body = when (sent.providerType) {
                ProviderTypes.ANTHROPIC -> {
                    val method = AnthropicMessagesProvider.javaClass.getDeclaredMethod(
                        "buildRequestJson", AgentModelClient.ModelConfig::class.java,
                        JSONArray::class.java, JSONArray::class.java, ProviderRequestPurpose::class.java,
                    ).apply { isAccessible = true }
                    method.invoke(AnthropicMessagesProvider, sent, request.messages, request.effectiveTools, request.purpose) as JSONObject
                }
                ProviderTypes.GEMINI -> if (sent.geminiEndpointMode == GeminiEndpointMode.VERTEX_AI) {
                    VertexGenerateContentRequest.build(sent, request.messages, request.effectiveTools, request.purpose)
                } else {
                    GeminiInteractionsRequest.build(sent, request.messages, request.effectiveTools, request.purpose)
                }
                else -> if (sent.openAiEndpointMode == OpenAiEndpointMode.RESPONSES) {
                    ResponsesRequestBuilder.build(sent, request.messages, request.effectiveTools, request.purpose)
                } else {
                    OpenAiChatCompletionsProvider.buildRequestJson(sent, request.messages, request.effectiveTools, request.purpose)
                }
            }
            val actual = when (tokenField) {
                "generation_config" -> body.getJSONObject(tokenField).getInt("max_output_tokens")
                "generationConfig" -> body.getJSONObject(tokenField).getInt("maxOutputTokens")
                else -> body.getInt(tokenField)
            }
            assertEquals(128, actual)
            assertFalse(body.toString().contains("private-"))
            assertEquals(0, body.optJSONArray("tools")?.length() ?: 0)
        }
    }
}
