package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.format.CitationSource
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.data.model.CustomBody
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.json.JSONArray
import org.json.JSONObject

internal interface AgentProviderClient {
    val id: String
    val capabilities: ProviderCapabilities

    fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit = {}
    ): ProviderResponse
}

internal data class ProviderCapabilities(
    val endpoint: EndpointKind,
    val streamingText: Boolean,
    val streamingToolCalls: Boolean,
    val imageInput: Boolean,
    val toolResultImages: Boolean,
    val strictTools: Boolean,
    val parallelToolCalls: Boolean
)

internal enum class EndpointKind {
    CHAT_COMPLETIONS,
    RESPONSES,
    ANTHROPIC_MESSAGES,
    GEMINI_INTERACTIONS,
    VERTEX_GENERATE_CONTENT,
}

internal enum class ProviderRequestPurpose {
    CHAT, COMPACTION, REPLY_REWRITE, TRANSCRIPT_REFINE, TITLE_GENERATION, PLUGIN_TEXT;

    val allowsTools: Boolean get() = this == CHAT
}

internal data class ProviderRequest(
    val config: AgentModelClient.ModelConfig,
    val messages: JSONArray,
    val tools: JSONArray,
    val sessionId: String = java.util.UUID.randomUUID().toString(),
    val purpose: ProviderRequestPurpose = ProviderRequestPurpose.CHAT,
    val toolResultImages: Map<String, List<AgentModelClient.ModelImage>> = emptyMap(),
    val maxOutputTokens: Int? = null,
) {
    init {
        require(maxOutputTokens == null || purpose == ProviderRequestPurpose.PLUGIN_TEXT) {
            "plugin_text_token_limit_purpose"
        }
        if (purpose == ProviderRequestPurpose.PLUGIN_TEXT) {
            require(maxOutputTokens != null && maxOutputTokens in 1..8192) { "plugin_text_token_limit" }
        }
    }

    val effectiveConfig: AgentModelClient.ModelConfig get() {
        val connected = ProviderConnectionProfile.forAuthMode(config.authMode)?.let { profile ->
            config.copy(
                baseUrl = profile.baseUrl,
                providerType = profile.providerType,
                providerSourceType = profile.sourceType,
                openAiEndpointMode = profile.endpointMode,
                apiKey = "",
            )
        } ?: config
        return if (purpose == ProviderRequestPurpose.PLUGIN_TEXT) {
            require(connected.authMode != ProviderAuthModes.OPENAI_CHATGPT &&
                connected.reasoningCapabilities?.supportsMaxTokens != false) { "plugin_text_token_limit_unsupported" }
            val limit = requireNotNull(maxOutputTokens)
            val tokenBody = when (connected.providerType) {
                ProviderTypes.OPENAI_COMPATIBLE -> CustomBody(
                    when {
                        connected.openAiEndpointMode == OpenAiEndpointMode.RESPONSES -> "max_output_tokens"
                        connected.providerSourceType == ProviderSourceTypes.OPENAI -> "max_completion_tokens"
                        else -> "max_tokens"
                    },
                    JsonPrimitive(limit),
                )
                ProviderTypes.ANTHROPIC -> CustomBody("max_tokens", JsonPrimitive(limit))
                ProviderTypes.GEMINI -> if (GeminiEndpointMode.normalize(connected.geminiEndpointMode) == GeminiEndpointMode.VERTEX_AI) {
                    CustomBody("generationConfig", buildJsonObject { put("maxOutputTokens", limit) })
                } else {
                    CustomBody("generation_config", buildJsonObject { put("max_output_tokens", limit) })
                }
                else -> error("plugin_text_provider_unsupported")
            }
            connected.copy(
                systemPrompt = "",
                hostedWebSearchEnabled = false,
                extraBodyJson = "",
                customBody = listOf(tokenBody),
            )
        } else if (!purpose.allowsTools && purpose != ProviderRequestPurpose.COMPACTION) {
            connected.copy(hostedWebSearchEnabled = false, extraBodyJson = "", customBody = emptyList())
        } else connected
    }
    val effectiveTools: JSONArray get() =
        if (purpose.allowsTools || purpose == ProviderRequestPurpose.COMPACTION) tools else JSONArray()
}

internal data class ProviderResponse(
    val assistantMessage: JSONObject
) {
    val stopReason: AssistantStopReason
        get() = AssistantStopReason.fromWireValue(assistantMessage.optString("finish_reason"))
}

internal enum class AssistantStopReason {
    END_TURN,
    TOOL_USE,
    OUTPUT_LIMIT,
    CONTENT_FILTER,
    UNKNOWN;

    companion object {
        fun fromWireValue(value: String?): AssistantStopReason =
            when (value?.trim()?.lowercase()) {
                "stop", "end_turn" -> END_TURN
                "tool_calls", "tool_use" -> TOOL_USE
                "length", "max_tokens" -> OUTPUT_LIMIT
                "content_filter", "refusal" -> CONTENT_FILTER
                else -> UNKNOWN
            }
    }
}

internal enum class AssistantBlockKind {
    TEXT,
    THINKING,
    TOOL_CALL,
}

internal sealed interface ProviderEvent {
    data object RequestStarted : ProviderEvent

    data class ResponseHeaders(
        val httpCode: Int
    ) : ProviderEvent

    data class BlockStart(
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        /**
         * 只按请求参数推断“模型正在思考”而开的块（请求已发出、还没有任何输出）。
         * 界面照常显示，但不算作已经产生输出：不影响首字时间统计，也不阻止换密钥重发。
         */
        val speculative: Boolean = false,
    ) : ProviderEvent

    data class BlockDelta(
        val kind: AssistantBlockKind,
        val index: Int,
        val delta: String,
    ) : ProviderEvent

    data class BlockEnd(
        val kind: AssistantBlockKind,
        val index: Int,
        val blockId: String? = null,
        val name: String? = null,
        val content: String = "",
        val replaceContent: Boolean = false,
        val sources: List<CitationSource> = emptyList(),
        /**
         * 请求失败，按请求参数开出的思考块还没有任何内容：撤下这个块，不算思考时长，
         * 界面不留一条空的“已思考”。
         */
        val discarded: Boolean = false,
    ) : ProviderEvent

    data class Usage(
        val usage: AgentTokenUsage,
        val contextInputTokens: Int? = usage.inputTokens,
    ) : ProviderEvent

    data class HostedToolStarted(
        val id: String,
        val name: String,
    ) : ProviderEvent

    data class HostedToolFinished(
        val id: String,
        val name: String,
        val success: Boolean,
    ) : ProviderEvent

    data class Completed(
        val reason: String?
    ) : ProviderEvent
}
