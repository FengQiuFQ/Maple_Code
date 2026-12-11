package io.github.mangi.eta.agent.mcp

/** 每个服务器的退出与重启代次；调用方持有该服务器的锁。 */
internal class McpStdioLifecycle {
    class Generation internal constructor()
    class Retry internal constructor(val generation: Generation, val attempt: Int)

    private var generation = Generation()
    private var retryCount = 0

    fun beginGeneration(): Generation {
        generation = Generation()
        retryCount = 0
        return generation
    }

    fun isCurrent(expected: Generation): Boolean = generation === expected

    fun nextRetry(expected: Generation, stableRun: Boolean = false): Retry? {
        if (!isCurrent(expected)) return null
        if (stableRun) retryCount = 0
        return Retry(generation, ++retryCount)
    }

    fun isCurrent(retry: Retry): Boolean = isCurrent(retry.generation) && retryCount == retry.attempt
}

/** 连接的实际启动环境与使用状态；调用方持有该服务器的锁。 */
internal class McpStdioSessionState(
    private val configuration: String,
    private val rootfsPath: String,
    val startedAt: Long,
) {
    private var activeUses = 0
    private var lastUsedAt = startedAt

    fun canReuse(configuration: String, rootfsPath: String): Boolean =
        this.configuration == configuration && this.rootfsPath == rootfsPath

    fun beginUse(now: Long) {
        activeUses++
        lastUsedAt = now
    }

    fun endUse(now: Long) {
        activeUses--
        lastUsedAt = now
    }

    fun isIdle(now: Long, timeoutMs: Long, inFlight: Int): Boolean =
        activeUses == 0 && inFlight == 0 && now - lastUsedAt >= timeoutMs
}
