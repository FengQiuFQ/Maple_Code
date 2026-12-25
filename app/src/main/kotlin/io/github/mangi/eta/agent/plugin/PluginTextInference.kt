package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.AssistantBlockKind
import io.github.mangi.eta.agent.model.provider.AssistantStopReason
import io.github.mangi.eta.agent.model.provider.ProviderClientFactory
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderRequestPurpose
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import org.json.JSONArray
import org.json.JSONObject

internal suspend fun runPluginTextInference(route: PluginModelRoute, request: JSONObject): JSONObject =
    PluginTextInference().run(route, request)

/** One isolated completion. Authentication and invocation ownership are checked by the caller. */
internal class PluginTextInference(
    private val loadProvider: suspend (String) -> ProviderSetting? = ProviderRepository::providerById,
    private val buildConfig: (ProviderSetting, Model) -> AgentModelClient.ModelConfig = { provider, model ->
        RuntimeConfigRepository.buildRuntimeConfig(provider, model, globalSystemPrompt = "")
    },
    private val providerFor: (AgentModelClient.ModelConfig) -> AgentProviderClient = ProviderClientFactory::getClient,
) {
    suspend fun run(route: PluginModelRoute, request: JSONObject): JSONObject {
        require(request.keys().asSequence().all { it in ALLOWED_FIELDS }) { "plugin_text_request_field" }
        require(integer(request, "attempt") in 1..2) { "plugin_text_attempt" }
        require(request.opt("provider") == route.provider && request.opt("model") == route.model) {
            "plugin_text_route_mismatch"
        }
        if (request.has("reasoningEffort")) {
            require(request.opt("reasoningEffort") is String && request.opt("reasoningEffort") == route.reasoningEffort) {
                "plugin_text_effort_mismatch"
            }
        }
        val input = request.opt("input") as? String ?: error("plugin_text_input")
        require(input.isNotEmpty()) { "plugin_text_input" }
        val system = if (request.has("system")) {
            request.opt("system") as? String ?: error("plugin_text_system")
        } else null
        require(utf8Size(input) + (system?.let(::utf8Size) ?: 0L) <= MAX_TEXT_BYTES) { "plugin_text_input_limit" }
        val maxTokens = integer(request, "maxTokens")
        require(maxTokens in 1..8192) { "plugin_text_token_limit" }

        val provider = loadProvider(route.provider) ?: error("plugin_text_provider_missing")
        require(provider.id == route.provider && provider.isEnabled) { "plugin_text_provider_unavailable" }
        val model = provider.models.filter { it.isEnabled && it.modelId == route.model }.singleOrNull()
            ?: error("plugin_text_model_unavailable")
        val loaded = buildConfig(provider, model)
        require(loaded.providerId == route.provider && loaded.model == route.model) { "plugin_text_config_mismatch" }
        require(!loaded.isImageGeneration) { "plugin_text_model_not_text" }
        val effort = reasoningEffort(route, loaded)
        val config = loaded.copy(
            systemPrompt = "",
            extraBodyJson = "",
            customBody = emptyList(),
            hostedWebSearchEnabled = false,
            terminalTools = false,
            browserTools = false,
            deviceDirectTools = false,
            deviceSensitiveReadTools = false,
            deviceSensitiveActionTools = false,
            subagentTools = false,
            autoCompactionEnabled = false,
            ultraMode = false,
            reasoningEffort = effort,
            thinkingEnabled = effort.enablesReasoning,
        )
        val messages = JSONArray()
        if (system != null) messages.put(JSONObject().put("role", "system").put("content", system))
        messages.put(JSONObject().put("role", "user").put("content", input))
        val providerRequest = ProviderRequest(
            config = config,
            messages = messages,
            tools = JSONArray(),
            purpose = ProviderRequestPurpose.PLUGIN_TEXT,
            maxOutputTokens = maxTokens,
        )
        // Validate endpoint support before obtaining a client or starting any provider work.
        providerRequest.effectiveConfig
        return complete(providerFor(config), providerRequest)
    }

    private suspend fun complete(client: AgentProviderClient, request: ProviderRequest): JSONObject = supervisorScope {
        val controller = AgentRunController()
        // Only await owns provider failures. A cancelled socket may throw a regular
        // exception as it unwinds; it must not replace the parent's cancellation.
        val work = async(Dispatchers.IO) {
            val response = client.complete(request, controller) { event ->
                require(!event.isToolEvent()) { "plugin_text_tool_response" }
            }
            result(response)
        }
        try {
            work.await()
        } finally {
            // await is cancellable even while the provider blocks in a socket read.
            controller.cancel()
        }
    }

    private fun reasoningEffort(route: PluginModelRoute, config: AgentModelClient.ModelConfig): ReasoningEffort {
        val capabilities = config.reasoningCapabilities
        val effort = route.reasoningEffort?.let { wire ->
            ReasoningEffort.entries.singleOrNull { it.wireValue == wire }
                ?: error("plugin_text_effort_unsupported")
        } ?: if (capabilities == null) ReasoningEffort.OFF else ReasoningEffort.DEFAULT
        require(if (capabilities == null) effort == ReasoningEffort.OFF else effort in capabilities.selectableEfforts) {
            "plugin_text_effort_unsupported"
        }
        return effort
    }

    private fun result(response: ProviderResponse): JSONObject {
        val message = response.assistantMessage
        require(message.opt("role") == "assistant") { "plugin_text_response_role" }
        val calls = message.opt("tool_calls")
        require(calls == null || calls == JSONObject.NULL || calls is JSONArray && calls.length() == 0) {
            "plugin_text_tool_response"
        }
        require(!message.has("function_call") || message.isNull("function_call")) { "plugin_text_tool_response" }
        val text = message.opt("content") as? String ?: error("plugin_text_response_not_text")
        require(utf8Size(text) <= MAX_TEXT_BYTES) { "plugin_text_output_limit" }
        val reason = when (response.stopReason) {
            AssistantStopReason.END_TURN -> "stop"
            AssistantStopReason.OUTPUT_LIMIT -> "max-tokens"
            else -> error("plugin_text_response_incomplete")
        }
        return JSONObject().put("text", text).put("reason", reason)
    }

    private fun ProviderEvent.isToolEvent(): Boolean = when (this) {
        is ProviderEvent.HostedToolStarted, is ProviderEvent.HostedToolFinished -> true
        is ProviderEvent.BlockStart -> kind == AssistantBlockKind.TOOL_CALL
        is ProviderEvent.BlockDelta -> kind == AssistantBlockKind.TOOL_CALL
        is ProviderEvent.BlockEnd -> kind == AssistantBlockKind.TOOL_CALL
        else -> false
    }

    private fun integer(request: JSONObject, key: String): Int {
        val value = request.opt(key)
        require(value is Int || value is Long || value is Short || value is Byte) { "plugin_text_request_integer" }
        return (value as Number).toLong().also {
            require(it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "plugin_text_request_integer" }
        }.toInt()
    }

    private fun utf8Size(text: String): Long = text.toByteArray(Charsets.UTF_8).size.toLong()

    private companion object {
        const val MAX_TEXT_BYTES = 256L * 1024
        val ALLOWED_FIELDS = setOf("attempt", "provider", "model", "system", "input", "maxTokens", "reasoningEffort")
    }
}
