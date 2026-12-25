package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.provider.ProviderConnectionProfile
import io.github.mangi.eta.agent.model.provider.gemini.GeminiInteractionsProvider
import io.github.mangi.eta.agent.model.provider.gemini.VertexGenerateContentProvider
import io.github.mangi.eta.agent.model.provider.openai.OpenAiChatCompletionsProvider
import io.github.mangi.eta.agent.model.provider.openai.OpenAiResponsesProvider

internal object ProviderClientFactory {

    fun getClient(config: AgentModelClient.ModelConfig): AgentProviderClient {
        if (config.authMode == PluginModelCatalog.AUTH_MODE) return PluginProviderClient
        // Ultra 模式下带原生 `ultra` 档的模型包一层降级重发（服务端不接受时改发最高档）；其余请求原样返回。
        ProviderConnectionProfile.forAuthMode(config.authMode)?.let { profile ->
            val connected = when (profile.endpointMode) {
                OpenAiEndpointMode.RESPONSES -> OpenAiResponsesProvider
                else -> OpenAiChatCompletionsProvider
            }
            return NativeUltraEffort.wrap(connected, config)
        }
        // 配置了备用 API Key 的服务商在请求层轮换密钥；没有备用密钥时返回原客户端。
        return NativeUltraEffort.wrap(KeyRotationPolicy.wrap(baseClient(config), config), config)
    }

    private fun baseClient(config: AgentModelClient.ModelConfig): AgentProviderClient {
        return when (config.providerType) {
            ProviderTypes.OPENAI_COMPATIBLE -> when (config.openAiEndpointMode) {
                OpenAiEndpointMode.RESPONSES -> OpenAiResponsesProvider
                else -> OpenAiChatCompletionsProvider
            }
            ProviderTypes.ANTHROPIC -> AnthropicMessagesProvider
            ProviderTypes.GEMINI -> when (GeminiEndpointMode.normalize(config.geminiEndpointMode)) {
                GeminiEndpointMode.VERTEX_AI -> VertexGenerateContentProvider
                else -> GeminiInteractionsProvider
            }
            else -> error("不支持的 Provider 协议类型：${config.providerType}")
        }
    }
}
