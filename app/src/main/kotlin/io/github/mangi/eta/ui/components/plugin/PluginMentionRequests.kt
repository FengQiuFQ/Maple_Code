package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal data class PluginMentionFailure(
    val title: String,
    val reason: String?,
    val timedOut: Boolean = false,
    val invalidResponse: Boolean = false,
)
internal data class PluginMentionBatch(
    val items: List<PluginMentionItem> = emptyList(),
    val failures: List<PluginMentionFailure> = emptyList(),
)

internal fun pluginMentionSourceCurrent(source: PluginMentionSource, installed: List<PluginEntry>): Boolean =
    pluginMentionSources(installed).any { current ->
        current.entry.name == source.entry.name && current.entry.version == source.entry.version &&
            current.entry.generation == source.entry.generation && current.id == source.id && current.prefix == source.prefix
    }

/** Cancellation and the caller's ownership check retire a whole query, including late successes. */
internal suspend fun loadPluginMentions(
    query: PluginMentionQuery,
    sessionId: String,
    sources: List<PluginMentionSource>,
    locale: String,
    request: suspend (PluginEntry, String, JSONObject) -> JSONObject,
    current: () -> Boolean,
): PluginMentionBatch = coroutineScope {
    if (!current()) return@coroutineScope PluginMentionBatch()
    val eligible = sources.filter { query.prefix == null || it.prefix == query.prefix }
    val batches = eligible.groupBy { it.entry.name }.values.map { group ->
        async {
            val entry = group.first().entry
            try {
                val result = request(entry, "mentions", pluginMentionParams(query, sessionId, locale))
                currentCoroutineContext().ensureActive()
                if (!current()) return@async PluginMentionBatch()
                val items = pluginMentionItems(result, group)
                val failures = buildList {
                    val timedOut = result.optJSONArray("timedOut")
                    if ((0 until (timedOut?.length() ?: 0)).any { timedOut?.optString(it) == entry.name }) {
                        add(PluginMentionFailure(entry.title, null, timedOut = true))
                    }
                    val issues = result.optJSONArray("issues")
                    for (index in 0 until minOf(issues?.length() ?: 0, 2)) {
                        val issue = issues?.optJSONObject(index) ?: continue
                        if (group.none { it.id == issue.optString("id") }) continue
                        val message = (issue.opt("message") as? String)?.takeIf { it.isNotBlank() } ?: continue
                        add(PluginMentionFailure(entry.title, message))
                    }
                }
                PluginMentionBatch(items, failures)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: PluginMentionResponseException) {
                if (!current()) PluginMentionBatch()
                else PluginMentionBatch(failures = listOf(PluginMentionFailure(entry.title, null, invalidResponse = true)))
            } catch (failure: Exception) {
                if (!current()) PluginMentionBatch()
                else PluginMentionBatch(failures = listOf(PluginMentionFailure(entry.title, failure.message ?: failure.javaClass.simpleName)))
            }
        }
    }.awaitAll()
    currentCoroutineContext().ensureActive()
    if (!current()) PluginMentionBatch()
    else PluginMentionBatch(pluginMentionBudget(batches.flatMap { it.items }), batches.flatMap { it.failures })
}
