package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentUltraGuidance
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ultra 模式下各模型实际发出的思考强度。
 *
 * - 模型能力标了原生 `ultra`（[io.github.mangi.eta.data.model.ModelReasoningCapabilities.nativeUltra]，
 *   即带多代理档的 GPT 型号）时，思考强度按 OpenAI 写法写成 `ultra`，不再附加编排指引；
 * - 其他模型发送自己能选的最高档，由运行时在系统上下文附上 [AgentUltraGuidance]；
 * - 服务端不接受 `ultra`（HTTP 400/422）时，同一请求改按最高档并附上编排指引重发一次。重发成功后记住
 *   这个服务商与模型，本进程内后续请求直接按最高档 + 指引发送，不再先失败一次；重发也失败说明问题不在
 *   `ultra`，不做记录，按重发的失败上报。
 */
internal object NativeUltraEffort {
    const val WIRE_VALUE = "ultra"

    private val rejectionCodes = setOf("HTTP_400", "HTTP_422")
    private val rejected: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 本轮处于 Ultra 模式，且模型声明了原生 `ultra` 档（与服务端是否接受无关）。 */
    fun declared(config: AgentModelClient.ModelConfig): Boolean =
        config.ultraMode && config.reasoningCapabilities?.nativeUltra == true

    /** 这次请求是否把思考强度写成 `ultra`。 */
    fun active(config: AgentModelClient.ModelConfig): Boolean = declared(config) && !isRejected(config)

    fun isRejected(config: AgentModelClient.ModelConfig): Boolean = key(config) in rejected

    fun isRejection(failure: AgentModelFailure): Boolean = failure.code in rejectionCodes

    fun markRejected(config: AgentModelClient.ModelConfig) {
        rejected += key(config)
    }

    /** 声明了原生 Ultra 的请求包一层降级重发；其余请求原样返回客户端。 */
    fun wrap(base: AgentProviderClient, config: AgentModelClient.ModelConfig): AgentProviderClient =
        if (declared(config)) NativeUltraFallbackClient(base) else base

    /** 降级请求：思考强度回到最高档，对话轮次附上 Ultra 编排指引（已有时不重复）。 */
    fun emulated(request: ProviderRequest): ProviderRequest {
        val guided = request.purpose == ProviderRequestPurpose.CHAT && request.config.subagentTools
        return request.copy(
            config = request.config.copy(ultraMode = false),
            messages = if (guided) withGuidance(request.messages) else request.messages,
        )
    }

    /** 编排指引作为一条系统消息插在开头的系统消息之后；各家协议都会把系统消息合并进系统指令。 */
    internal fun withGuidance(messages: JSONArray): JSONArray {
        val guidance = AgentUltraGuidance.SYSTEM_GUIDANCE
        var insertAt = -1
        for (index in 0 until messages.length()) {
            val message = messages.optJSONObject(index) ?: continue
            if (message.optString("role") != "system") {
                if (insertAt < 0) insertAt = index
                continue
            }
            if (guidance in providerMessageText(message.opt("content"))) return messages
        }
        if (insertAt < 0) insertAt = messages.length()
        val guidanceMessage = JSONObject().put("role", "system").put("content", guidance)
        return JSONArray().also { out ->
            for (index in 0 until messages.length()) {
                if (index == insertAt) out.put(guidanceMessage)
                out.put(messages.opt(index))
            }
            if (insertAt == messages.length()) out.put(guidanceMessage)
        }
    }

    internal fun resetForTest() {
        rejected.clear()
    }

    private fun key(config: AgentModelClient.ModelConfig): String = listOf(
        config.providerId,
        config.authMode,
        config.baseUrl.trim().trimEnd('/'),
        config.model.trim().lowercase(),
    ).joinToString(separator = "\u0000")
}

internal class NativeUltraFallbackClient(
    private val delegate: AgentProviderClient,
) : AgentProviderClient {
    override val id: String get() = delegate.id
    override val capabilities: ProviderCapabilities get() = delegate.capabilities

    override fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
    ): ProviderResponse {
        val config = request.effectiveConfig
        if (!NativeUltraEffort.declared(config)) return delegate.complete(request, runController, onEvent)
        if (NativeUltraEffort.isRejected(config)) {
            return delegate.complete(NativeUltraEffort.emulated(request), runController, onEvent)
        }
        var contentStarted = false
        var callbackFailed = false
        try {
            return delegate.complete(request, runController) { event ->
                if (event is ProviderEvent.BlockStart && !event.speculative ||
                    event is ProviderEvent.BlockDelta ||
                    event is ProviderEvent.HostedToolStarted
                ) {
                    contentStarted = true
                }
                try {
                    onEvent(event)
                } catch (failure: Exception) {
                    callbackFailed = true
                    throw failure
                }
            }
        } catch (failure: Exception) {
            if (callbackFailed || contentStarted || runController.isCancelled || Thread.currentThread().isInterrupted) {
                throw failure
            }
            val classified = AgentModelFailure.transport(failure) ?: throw failure
            if (!NativeUltraEffort.isRejection(classified)) throw failure
        }
        val response = delegate.complete(NativeUltraEffort.emulated(request), runController, onEvent)
        NativeUltraEffort.markRejected(config)
        return response
    }
}
