package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.core.AppStrings

/** 重试只包围模型请求；完整响应返回前不提交历史或执行本地工具。 */
internal class AgentModelRetry(
    private val waitBeforeRetry: (AgentRunController, Long) -> Unit = { controller, delay ->
        controller.awaitRetryDelay(delay)
    },
) {
    data class Result(val round: Int, val response: ProviderResponse)

    fun complete(
        initialRound: Int,
        request: ProviderRequest,
        provider: AgentProviderClient,
        controller: AgentRunController,
        onEvent: (AgentEvent) -> Unit,
        onProviderEvent: (Int, ProviderEvent) -> Unit,
        discardAttemptReasoning: () -> Unit,
    ): Result {
        var round = initialRound
        var retries = 0
        while (true) {
            controller.throwIfCancelled()
            onEvent(AgentEvent.RoundStarted(round, request.messages.length()))
            var hostedToolStarted = false
            var callbackFailed = false
            try {
                val response = provider.complete(request, controller) { event ->
                    if (event is ProviderEvent.HostedToolStarted) hostedToolStarted = true
                    try {
                        onProviderEvent(round, event)
                    } catch (failure: Exception) {
                        callbackFailed = true
                        throw failure
                    }
                }
                return Result(round, response)
            } catch (failure: Exception) {
                controller.throwIfCancelled()
                if (callbackFailed || Thread.currentThread().isInterrupted) throw failure
                val classified = AgentModelFailure.transport(failure)?.withoutSecrets(request.config) ?: throw failure
                if (hostedToolStarted) throw AgentModelFailure(
                    classified.code, false, classified.message.orEmpty(), classified,
                    balanceExhausted = classified.balanceExhausted,
                    keyQuotaExhausted = classified.keyQuotaExhausted,
                    details = classified.details,
                    showErrorCode = classified.showErrorCode,
                )
                if (!classified.retryable) throw classified
                if (retries == MAX_RETRIES) {
                    throw AgentModelFailure(
                        classified.code, false,
                        AppStrings.get(
                            R.string.model_err_retries_exhausted,
                            "%1\$s 已重试 %2\$d 次仍未恢复，已保留此前完成的工具结果。",
                            classified.message.orEmpty(),
                            MAX_RETRIES,
                        ),
                        classified,
                        balanceExhausted = classified.balanceExhausted,
                        keyQuotaExhausted = classified.keyQuotaExhausted,
                        details = classified.details,
                        showErrorCode = classified.showErrorCode,
                    )
                }
                retries += 1
                val delayMs = delayFor(retries, classified.retryAfterMs)
                onEvent(AgentEvent.ModelRetryScheduled(
                    round, retries, MAX_RETRIES, delayMs.toInt(), classified.code, classified.displayMessage,
                ))
                waitBeforeRetry(controller, delayMs)
                controller.throwIfCancelled()
                // 展示保留失败尝试，模型上下文与最终思考摘要只接纳成功尝试。
                discardAttemptReasoning()
                round += 1
            }
        }
    }

    companion object {
        /** 2、4、8、16 秒，共约 30 秒：覆盖移动网络切换与模型服务短时繁忙。 */
        internal const val MAX_RETRIES = 4
        private const val BASE_DELAY_MS = 2_000L

        /** 指数退避；服务端给出 Retry-After 时至少等到它指定的时间（上限见 [AgentModelFailure.MAX_RETRY_AFTER_MS]）。 */
        internal fun delayFor(retry: Int, retryAfterMs: Long?): Long {
            val backoff = BASE_DELAY_MS shl (retry - 1)
            return maxOf(backoff, retryAfterMs ?: 0L)
        }
    }
}
