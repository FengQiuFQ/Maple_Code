package io.github.mangi.eta.agent.plugin

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import io.github.mangi.eta.agent.runtime.AgentTokenUsage
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.data.share.SharedChatDocument
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal data class PluginSendPrompt(
    val id: String,
    val sessionId: String,
    val pluginName: String,
    val generation: Long,
    val pluginTitle: String,
    val message: String,
)

internal data class PluginSendResult(val text: String, val allowed: Boolean = true, val blockedBy: String? = null)

/** Only explicit user submissions enter this chain; retries and history projection do not. */
internal class PluginBeforeSendRunner(
    private val entries: () -> List<PluginEntry>,
    private val request: suspend (PluginEntry, JSONObject) -> JSONObject,
) {
    suspend fun run(
        sessionId: String,
        text: String,
        onWarning: (String) -> Unit,
        onConfirm: suspend (PluginEntry, String) -> Boolean,
    ): PluginSendResult {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) return PluginSendResult(text)
        var currentText = text
        val startsWithSlash = text.trimStart().startsWith('/')
        for (entry in entries().filter { PluginHooks.declares(it, "before-send") }.take(MAX_PLUGINS)) {
            val previousText = currentText
            val result = try {
                withTimeoutOrNull(PLUGIN_TIMEOUT_MS) {
                    request(entry, JSONObject().put("sessionId", sessionId).put("text", currentText))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: continue
            // An unload, restart or disable invalidates every result from the old instance.
            if (entries().none { it.name == entry.name && it.generation == entry.generation &&
                    PluginHooks.declares(it, "before-send") }) continue
            val allowed = result.opt("allow")
            if (allowed != null && allowed !is Boolean) continue
            val modified = result.opt("modifiedText")
            if (modified != null && (modified !is String || modified.isBlank() ||
                    modified.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES ||
                    (!startsWithSlash && modified.trimStart().startsWith('/')))) continue
            val warningValue = result.opt("warning")
            val confirmationValue = result.opt("confirmPrompt")
            if (warningValue != null && warningValue !is String ||
                confirmationValue != null && confirmationValue !is String) continue
            val warning = warningValue.orEmpty().trim().take(MAX_WARNING_CHARS)
            if (allowed == false) {
                if (warning.isNotEmpty()) onWarning(warning)
                return PluginSendResult(currentText, allowed = false, blockedBy = entry.title.takeIf { warning.isEmpty() })
            }
            if (modified is String) currentText = modified
            if (warning.isNotEmpty()) onWarning(warning)
            val confirmation = confirmationValue.orEmpty().trim().take(MAX_CONFIRM_CHARS)
            if (confirmation.isNotEmpty()) {
                val confirmed = onConfirm(entry, confirmation)
                if (entries().none { it.name == entry.name && it.generation == entry.generation &&
                        PluginHooks.declares(it, "before-send") }) {
                    currentText = previousText
                    continue
                }
                if (!confirmed) return PluginSendResult(currentText, allowed = false)
            }
            if (entries().none { it.name == entry.name && it.generation == entry.generation &&
                    PluginHooks.declares(it, "before-send") }) currentText = previousText
        }
        return PluginSendResult(currentText)
    }

    private companion object {
        const val PLUGIN_TIMEOUT_MS = 300L
        const val MAX_PLUGINS = 4
        const val MAX_TEXT_BYTES = 32_768
        const val MAX_WARNING_CHARS = 120
        const val MAX_CONFIRM_CHARS = 160
    }
}

/** Converts live runtime facts into the native lifecycle protocol, without message bodies. */
internal class PluginRuntimeHooks(private val emit: (String, JSONObject) -> Unit) {
    private class Turn {
        var started = false
        var completed = false
        val startedCalls = linkedSetOf<String>()
        val calls = linkedSetOf<String>()
        val llmCalls = linkedSetOf<Int>()
        val usage = mutableMapOf<Int, AgentTokenUsage>()
        var earlierInput: Long? = null
        var earlierOutput: Long? = null
    }

    private val turns = linkedMapOf<Pair<String, String>, Turn>()

    fun event(sessionId: String, turnId: String, event: AgentEvent) {
        if (event !is AgentEvent.RunStarted && event !is AgentEvent.RoundStarted &&
            event !is AgentEvent.ToolStarted && event !is AgentEvent.HostedToolStarted &&
            event !is AgentEvent.UsageReceived && event !is AgentEvent.ToolFinished &&
            event !is AgentEvent.HostedToolFinished) return
        val turn = turns.getOrPut(sessionId to turnId) {
            if (turns.size >= MAX_TURNS) turns.remove(turns.keys.first())
            Turn()
        }
        if (turn.completed) return
        val scope = JSONObject().put("sessionId", sessionId).put("turnId", turnId)
        fun toolStarted(callId: String, name: String, step: Int) {
            if (callId in turn.calls || !turn.startedCalls.add(callId)) return
            if (turn.startedCalls.size > MAX_CALLS) turn.startedCalls.remove(turn.startedCalls.first())
            emit("agent.toolStarted", scope.put("callId", callId).put("toolName", name).put("step", step))
        }
        when (event) {
            is AgentEvent.RunStarted, is AgentEvent.RoundStarted -> if (!turn.started) {
                turn.started = true
                emit("turn.started", scope)
            }
            is AgentEvent.ToolStarted -> toolStarted(event.toolCallId, event.name, event.round)
            is AgentEvent.HostedToolStarted -> toolStarted(event.toolCallId, event.name, event.round)
            is AgentEvent.UsageReceived -> if (event.usage.requestKind != AgentTokenUsage.REQUEST_KIND_COMPACTION) {
                val requestUsage = event.requestUsage
                val model = event.requestModel?.takeIf { it.isNotBlank() }
                if (requestUsage != null && model != null && event.round !in turn.llmCalls) {
                    val cacheRead = requestUsage.cachedTokens?.takeIf { it >= 0 }
                    val cacheWrite = requestUsage.cacheWriteTokens?.takeIf { it >= 0 }
                    val input = requestUsage.inputTokens?.takeIf { it >= 0 }?.let {
                        when (event.requestInputIncludesCache) {
                            true -> (it.toLong() - (cacheRead ?: 0) - (cacheWrite ?: 0)).takeIf { count -> count >= 0 }
                            false -> it.toLong()
                            null -> it.toLong().takeIf { cacheRead == null && cacheWrite == null }
                        }
                    }
                    val usage = JSONObject().apply {
                        input?.let { put("inputTokens", it) }
                        requestUsage.outputTokens?.takeIf { it >= 0 }?.let { put("outputTokens", it) }
                        cacheRead?.let { put("cacheReadTokens", it) }
                        cacheWrite?.let { put("cacheWriteTokens", it) }
                    }
                    if (usage.length() > 0) {
                        turn.llmCalls += event.round
                        if (turn.llmCalls.size > MAX_USAGE_ROUNDS) turn.llmCalls.remove(turn.llmCalls.first())
                        emit("llm.usage", JSONObject().put("sessionId", sessionId).put("llm", JSONObject()
                            .put("id", "$turnId:${event.round}").put("model", model).put("usage", usage)
                            .apply { event.requestProvider?.takeIf { it.isNotBlank() }?.let { put("provider", it) } }))
                    }
                }
                if (turn.usage.size >= MAX_USAGE_ROUNDS && event.round !in turn.usage) {
                    turn.usage.remove(turn.usage.keys.first())?.let { previous ->
                        previous.inputTokens?.let { turn.earlierInput = (turn.earlierInput ?: 0) + it }
                        previous.outputTokens?.let { turn.earlierOutput = (turn.earlierOutput ?: 0) + it }
                    }
                }
                turn.usage[event.round] = requestUsage ?: event.usage
            }
            is AgentEvent.ToolFinished -> if (turn.calls.add(event.toolCallId)) {
                if (turn.calls.size > MAX_CALLS) turn.calls.remove(turn.calls.first())
                emit("agent.toolDone", JSONObject().put("scope", scope.put("callId", event.toolCallId))
                    .put("sessionId", sessionId).put("turnId", turnId).put("callId", event.toolCallId)
                    .put("toolName", event.name).put("step", event.round).apply { event.success?.let { put("isError", !it) } })
            }
            is AgentEvent.HostedToolFinished -> if (turn.calls.add(event.toolCallId)) {
                if (turn.calls.size > MAX_CALLS) turn.calls.remove(turn.calls.first())
                emit("agent.toolDone", JSONObject().put("scope", scope.put("callId", event.toolCallId))
                    .put("sessionId", sessionId).put("turnId", turnId).put("callId", event.toolCallId)
                    .put("toolName", event.name).put("step", event.round).put("isError", !event.success))
            }
        }
    }

    fun completed(sessionId: String, turnId: String, reason: String) {
        val turn = turns.getOrPut(sessionId to turnId) {
            if (turns.size >= MAX_TURNS) turns.remove(turns.keys.first())
            Turn()
        }
        if (turn.completed) return
        turn.completed = true
        val usage = JSONObject()
        val inputs = turn.usage.values.mapNotNull { it.inputTokens }
        val outputs = turn.usage.values.mapNotNull { it.outputTokens }
        if (inputs.isNotEmpty() || turn.earlierInput != null) {
            usage.put("inputTokens", inputs.sumOf { it.toLong() } + (turn.earlierInput ?: 0))
        }
        if (outputs.isNotEmpty() || turn.earlierOutput != null) {
            usage.put("outputTokens", outputs.sumOf { it.toLong() } + (turn.earlierOutput ?: 0))
        }
        emit("turn.completed", JSONObject()
            .put("scope", JSONObject().put("sessionId", sessionId).put("turnId", turnId))
            .put("sessionId", sessionId).put("turnId", turnId).put("reason", reason)
            .apply { if (usage.length() > 0) put("usage", usage) })
    }

    private companion object {
        const val MAX_TURNS = 128
        const val MAX_CALLS = 256
        const val MAX_USAGE_ROUNDS = 256
    }
}

internal object PluginHooks {
    private val runtime = PluginRuntimeHooks(PluginStore::event)
    private val promptMutex = Mutex()
    private val mutablePrompt = MutableStateFlow<PluginSendPrompt?>(null)
    val prompt = mutablePrompt.asStateFlow()
    private var promptReply: CompletableDeferred<Boolean>? = null
    private var initialized = false
    private val contextProvider = AtomicReference<((String) -> PluginHostContext?)?>()
    private val importer = AtomicReference<(suspend (SharedChatDocument, () -> Unit) -> String)?>()

    fun bindTranscriptImporter(writer: suspend (SharedChatDocument, () -> Unit) -> String): () -> Unit {
        importer.set(writer)
        return { importer.compareAndSet(writer, null) }
    }

    fun transcriptImporter() = importer.get()

    /** Registered and read on the main thread; the completion callback only clears its own binding. */
    fun bindHostContext(provider: (String) -> PluginHostContext?): () -> Unit {
        contextProvider.set(provider)
        return { contextProvider.compareAndSet(provider, null) }
    }

    fun hostContext(sessionId: String): PluginHostContext? = contextProvider.get()?.invoke(sessionId)

    fun acceptsEvent(entry: PluginEntry, name: String, observesUsage: Boolean = false): Boolean {
        if (!entry.enabled || entry.generation <= 0 || entry.error != null ||
            entry.native.optString("state", "ok") != "ok") return false
        if (name == "llm.usage") return entry.registeredLlmStream || entry.registeredSessionEvents || observesUsage
        if (name == "agent.toolStarted") return entry.registeredSessionEvents
        if (name == "turn.started" || name == "turn.completed") {
            if (entry.registeredSessionEvents || (entry.registeredLlmStream && entry.contributions("turn.note").isNotEmpty())) return true
            if (name == "turn.started") return false
        }
        if (entry.registeredSessionEvents && name == "agent.toolDone") return true
        return declares(entry, "hooks") && name in entry.registeredHooks
    }

    fun declares(entry: PluginEntry, capability: String): Boolean {
        if (!entry.enabled || entry.generation <= 0 || entry.error != null ||
            entry.native.optString("state", "ok") != "ok") return false
        if (capability == "before-send" && !entry.registeredBeforeSend) return false
        if (capability == "hooks" && entry.registeredHooks.isEmpty()) return false
        val capabilities = entry.native.optJSONArray("capabilities") ?: return false
        return (0 until capabilities.length()).any { capabilities.optString(it) == capability }
    }

    fun hasBeforeSend(): Boolean = PluginStore.installed.value.any { declares(it, "before-send") }

    suspend fun beforeSend(sessionId: String, text: String, onWarning: (String) -> Unit): PluginSendResult =
        PluginBeforeSendRunner(
            entries = { PluginStore.installed.value },
            request = { entry, params -> PluginStore.request(entry, "beforeSend", params) },
        ).run(sessionId, text, onWarning) { entry, message ->
            promptMutex.withLock {
                val pending = PluginSendPrompt(UUID.randomUUID().toString(), sessionId, entry.name,
                    entry.generation, entry.title, message)
                val reply = CompletableDeferred<Boolean>()
                promptReply = reply
                mutablePrompt.value = pending
                try {
                    reply.await()
                } finally {
                    if (mutablePrompt.value?.id == pending.id) {
                        mutablePrompt.value = null
                        promptReply = null
                    }
                }
            }
        }

    fun answerPrompt(id: String, allow: Boolean) {
        if (mutablePrompt.value?.id == id) promptReply?.complete(allow)
    }

    fun cancelPrompt(sessionId: String) {
        mutablePrompt.value?.takeIf { it.sessionId == sessionId }?.let { answerPrompt(it.id, false) }
    }

    fun sessionOpened(sessionId: String) {
        PluginStore.event("session.opened", JSONObject().put("sessionId", sessionId)
            .put("scope", JSONObject().put("sessionId", sessionId)))
    }

    fun runtimeEvent(sessionId: String, turnId: String, event: AgentEvent) = runtime.event(sessionId, turnId, event)

    fun turnCompleted(sessionId: String, turnId: String, reason: String) = runtime.completed(sessionId, turnId, reason)

    fun initialize(context: Context) {
        if (initialized) return
        val application = context.applicationContext as? Application ?: return
        initialized = true
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            private var started = 0
            private var changingConfiguration = false

            override fun onActivityStarted(activity: Activity) {
                if (started++ == 0 && !changingConfiguration) {
                    PluginStore.event("app.foreground", JSONObject())
                }
                changingConfiguration = false
            }

            override fun onActivityStopped(activity: Activity) {
                changingConfiguration = activity.isChangingConfigurations
                started = (started - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
