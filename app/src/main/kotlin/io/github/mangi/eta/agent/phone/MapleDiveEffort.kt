package io.github.mangi.eta.agent.phone

import io.github.mangi.eta.agent.model.provider.AgentModelClient

/** 只覆盖本次屏上任务；模型能力仍决定实际可发出的档位与强制思考限制。 */
internal object MapleDiveEffort {
    fun apply(
        base: AgentModelClient.ModelConfig,
        settings: MapleDiveSettings,
    ): AgentModelClient.ModelConfig {
        val capabilities = base.reasoningCapabilities
            ?: return if (base.ultraMode) base.copy(ultraMode = false) else base
        val effort = capabilities.normalize(settings.reasoningEffort)
        return base.copy(
            thinkingEnabled = effort.enablesReasoning,
            reasoningEffort = effort,
            ultraMode = false,
        )
    }
}
