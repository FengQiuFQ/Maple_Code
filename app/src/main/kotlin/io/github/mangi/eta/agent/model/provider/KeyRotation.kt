package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderKeyHealth
import io.github.mangi.eta.data.model.ProviderKeyStatus
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderKeyRingRepository

/**
 * 同一服务商配置了多把 API Key 时的请求级轮换规则。
 *
 * 只在密钥本身的问题（认证失败、额度用尽、限流）上换下一把重发同一个请求；
 * Cyber 拦截、上下文超限、参数错误等与密钥无关的失败原样抛出，交给 [AgentModelRetry] 按既有契约处理。
 */
internal object KeyRotationPolicy {
    /** 认证失败或限流的密钥在这段时间内排到最后。 */
    const val FAILING_COOLDOWN_MS = 5 * 60_000L

    /** 额度用尽的密钥在这段时间内排到最后。 */
    const val EXHAUSTED_COOLDOWN_MS = 30 * 60_000L

    sealed interface Decision {
        data class Rotate(val status: ProviderKeyStatus, val reason: String) : Decision
        data object Stop : Decision
    }

    fun classify(failure: AgentModelFailure): Decision {
        val reason = failure.message.orEmpty()
        return when (failure.code) {
            AgentModelFailure.CYBER_BLOCKED -> Decision.Stop
            "PROVIDER_AUTH_FAILED", "HTTP_401", "HTTP_403" -> Decision.Rotate(
                // 余额或 Key 额度用完的密钥按额度用尽冷却，其他认证失败按临时失败。
                if (failure.balanceExhausted || failure.keyQuotaExhausted) ProviderKeyStatus.EXHAUSTED else ProviderKeyStatus.FAILING,
                reason,
            )
            "HTTP_402" -> Decision.Rotate(ProviderKeyStatus.EXHAUSTED, reason)
            "HTTP_429" -> if (failure.retryable) {
                Decision.Rotate(ProviderKeyStatus.FAILING, reason)
            } else {
                // 429 且不可重试：服务端把它标成了额度或计费受限。
                Decision.Rotate(ProviderKeyStatus.EXHAUSTED, reason)
            }
            else -> Decision.Stop
        }
    }

    /**
     * 尝试顺序：按配置顺序（主密钥在前），仍在冷却期内的失败密钥排到最后作为兜底。
     * 空白与重复的密钥被去掉。
     */
    fun order(
        primary: String,
        extras: List<String>,
        health: (String) -> ProviderKeyHealth?,
        now: Long,
    ): List<String> {
        val all = (listOf(primary) + extras).map(String::trim).filter(String::isNotEmpty).distinct()
        val (cooling, ready) = all.partition { key -> inCooldown(health(key), now) }
        return ready + cooling
    }

    private fun inCooldown(health: ProviderKeyHealth?, now: Long): Boolean {
        health ?: return false
        val window = when (health.status) {
            ProviderKeyStatus.OK -> return false
            ProviderKeyStatus.FAILING -> FAILING_COOLDOWN_MS
            ProviderKeyStatus.EXHAUSTED -> EXHAUSTED_COOLDOWN_MS
        }
        return now - health.updatedAt < window
    }

    /** 服务商有备用密钥时包一层轮换；否则原样返回，单密钥行为与之前完全一致。 */
    fun wrap(base: AgentProviderClient, config: AgentModelClient.ModelConfig): AgentProviderClient {
        if (config.authMode != ProviderAuthModes.API_KEY) return base
        val providerId = config.providerId
        if (providerId.isBlank() || providerId == BuiltinProviders.MAPLE_AI_ID) return base
        val extras = ProviderKeyRingRepository.extraKeys(providerId).map { it.key }
        if (extras.isEmpty()) return base
        val keys = order(config.apiKey, extras, ProviderKeyRingRepository::health, System.currentTimeMillis())
        if (keys.size < 2) return base
        return KeyRotatingProviderClient(
            delegate = base,
            keys = keys,
            onSuccess = ProviderKeyRingRepository::recordSuccess,
            onFailure = ProviderKeyRingRepository::recordFailure,
        )
    }
}

internal class KeyRotatingProviderClient(
    private val delegate: AgentProviderClient,
    private val keys: List<String>,
    private val onSuccess: (String) -> Unit,
    private val onFailure: (String, ProviderKeyStatus, String) -> Unit,
) : AgentProviderClient {
    override val id: String get() = delegate.id
    override val capabilities: ProviderCapabilities get() = delegate.capabilities

    override fun complete(
        request: ProviderRequest,
        runController: AgentRunController,
        onEvent: (ProviderEvent) -> Unit,
    ): ProviderResponse {
        require(keys.isNotEmpty())
        keys.forEachIndexed { index, key ->
            var contentStarted = false
            var callbackFailed = false
            try {
                val response = delegate.complete(
                    request.copy(config = request.config.copy(apiKey = key)),
                    runController,
                ) { event ->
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
                onSuccess(key)
                return response
            } catch (failure: Exception) {
                if (callbackFailed || runController.isCancelled || Thread.currentThread().isInterrupted) throw failure
                val classified = AgentModelFailure.transport(failure)?.withoutSecrets(keys) ?: throw failure
                val propagated = if (failure is AgentModelFailure) classified else failure
                when (val decision = KeyRotationPolicy.classify(classified)) {
                    KeyRotationPolicy.Decision.Stop -> throw propagated
                    is KeyRotationPolicy.Decision.Rotate -> {
                        onFailure(key, decision.status, decision.reason)
                        // 已经输出了内容或已是最后一把密钥：不再换密钥重发，交给上层按原失败处理。
                        if (contentStarted || index == keys.lastIndex) throw propagated
                    }
                }
            }
        }
        error("unreachable")
    }
}
