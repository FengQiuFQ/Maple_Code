package io.github.mangi.eta.ui.components.plugin

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout

internal data class PluginFenceResult(val snapshot: PluginPanelSnapshot? = null, val error: String? = null)

/** Completed failures are cached too; leaving a lazy chat item does not restart its request. */
internal class PluginFenceRequests(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val capacity: Int = 64,
) {
    private val entries = LinkedHashMap<PluginFenceKey, Deferred<PluginFenceResult>>(capacity, 0.75f, true)
    private val slots = Semaphore(2)

    suspend fun load(key: PluginFenceKey, render: suspend () -> PluginPanelSnapshot): PluginFenceResult {
        val request = synchronized(entries) {
            entries[key] ?: run {
                if (entries.values.count { !it.isCompleted } >= 8) return PluginFenceResult(error = "busy")
                scope.async(start = CoroutineStart.LAZY) {
                    try {
                        PluginFenceResult(snapshot = withTimeout(3_000L) { slots.withPermit { render() } })
                    } catch (failure: TimeoutCancellationException) {
                        PluginFenceResult(error = "timeout")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        PluginFenceResult(error = failure.localizedMessage?.takeIf(String::isNotBlank) ?: "failed")
                    }
                }.also { task ->
                    entries[key] = task
                    while (entries.size > capacity) {
                        val oldest = entries.entries.firstOrNull { it.value.isCompleted } ?: break
                        entries.remove(oldest.key)
                    }
                    task.start()
                }
            }
        }
        return request.await()
    }

    fun invalidate(key: PluginFenceKey) {
        synchronized(entries) { entries.remove(key)?.cancel() }
    }

    fun patch(key: PluginFenceKey, result: PluginFenceResult) {
        synchronized(entries) {
            if (entries[key]?.isCompleted == true) entries[key] = kotlinx.coroutines.CompletableDeferred(result)
        }
    }
}

internal val pluginFenceRequests = PluginFenceRequests()
