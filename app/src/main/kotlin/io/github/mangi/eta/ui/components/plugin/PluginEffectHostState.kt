package io.github.mangi.eta.ui.components.plugin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import io.github.mangi.eta.ui.components.maple.MapleMotion
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginHooks
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.plugin.persistPluginTranscript
import io.github.mangi.eta.agent.plugin.transcriptImportUnavailable
import io.github.mangi.eta.core.MapleBrand
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject

internal class PluginPanelState(val target: PluginTarget, val locale: String, val ownerSession: String) {
    var snapshot by mutableStateOf<PluginPanelSnapshot?>(null)
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var retry by mutableStateOf<(() -> Unit)?>(null)
    var loadError by mutableStateOf<String?>(null)
    var loadRetry by mutableStateOf<(() -> Unit)?>(null)
    var refresh by mutableIntStateOf(0)
    var edits = 0
}

internal data class PluginEffectNotice(val text: String, val retry: (() -> Unit)? = null)
internal data class PluginEffectText(val target: PluginTarget, val text: String)
internal data class PluginEffectConfirmation(
    val title: String,
    val text: String,
    val action: String,
    val answer: CompletableDeferred<Boolean> = CompletableDeferred(),
)

internal class PluginEffectHostState(private val context: Context, private val scope: CoroutineScope) {
    var installed: () -> List<PluginEntry> = { emptyList() }
    var session: () -> String = { "" }
    var navigate: (String, JSONObject) -> Boolean = { _, _ -> false }
    var terminalInsert: ((String) -> Unit)? = null
    var composerAvailable = false
    var activeComposerSession: () -> String? = { null }
    var attach: (suspend (File, String, () -> Boolean) -> Unit)? = null
    var command: (String, String) -> Boolean = { _, _ -> false }
    var pick: suspend (PluginTarget, JSONObject) -> JSONObject? = { _, effect ->
        throw PluginEffectFailure("unsupported-effect", effect.optString("type"))
    }
    var locale = "en"
    var panel by mutableStateOf<PluginPanelState?>(null)
    var overlay by mutableStateOf<PluginMicroOverlayState?>(null)
    var notice by mutableStateOf<PluginEffectNotice?>(null)
    var feedback by mutableStateOf<PluginEffectText?>(null)
    private val history = ArrayDeque<PluginPanelState>()
    var result by mutableStateOf<PluginEffectText?>(null)
    var confirmation by mutableStateOf<PluginEffectConfirmation?>(null)
    var busy by mutableStateOf(false)
    var showProgress by mutableStateOf(false)
        private set
    private var invocation: Job? = null
    private var origin: PluginTarget? = null
    private var originSession = ""
    private var serial = 0L
    private var lastChangeAt = 0L
    private val acknowledged = mutableSetOf<String>()
    private val changes = linkedMapOf<String, () -> Unit>()

    fun open(target: PluginTarget) {
        if (!current(target)) {
            notice = PluginEffectNotice(text("stale"))
            return
        }
        if (target.surface == "panels") {
            cancelInvocation()
            openPanel(target)
            return
        }
        submit(
            target,
            target.extra.opt("action") as? String,
            target.extra.opt("value"),
            target.extra.optBoolean("userGesture", true),
        )
    }

    fun submit(target: PluginTarget, action: String?, value: Any?, userGesture: Boolean) {
        if (busy) {
            if (!userGesture && current(target)) {
                val binding = (value as? JSONObject)?.optString("bind").orEmpty()
                val key = "${target.entry.name}|${target.entry.generation}|${target.sessionId}|${target.surface}|${target.item.optString("id")}|$action|$binding"
                val queued = when (value) {
                    is JSONObject -> JSONObject(value.toString())
                    is JSONArray -> JSONArray(value.toString())
                    else -> value
                }
                val owner = session()
                if (changes.size >= 120 && key !in changes) {
                    fail(target, context.getString(R.string.maple_plugin_effects_change_queue_full))
                    return
                }
                changes[key] = { if (session() == owner) submit(target, action, queued, false) }
            }
            return
        }
        if (!current(target)) {
            notice = PluginEffectNotice(text("stale"))
            return
        }
        if (userGesture) {
            val submitted = (value as? JSONObject)?.optJSONObject("values")
            if (submitted != null) {
                val prefix = "${target.entry.name}|${target.entry.generation}|${target.sessionId}|${target.surface}|${target.item.optString("id")}|"
                val binds = submitted.keys().asSequence().toSet()
                changes.keys.removeAll { it.startsWith(prefix) && it.substringAfterLast('|') in binds }
            }
        }
        val token = ++serial
        val capturedSession = session()
        val capturedTerminalInsert = terminalInsert
        val capturedComposer = composerAvailable
        val capturedCommand = command
        val capturedPanel = panel
        origin = target
        originSession = capturedSession
        busy = true
        showProgress = false
        notice = null
        capturedPanel?.let { it.error = null; it.retry = null; it.edits++ }
        invocation = scope.launch {
            val indicator = if (userGesture) launch {
                delay(MapleMotion.STANDARD_MILLIS.toLong())
                if (serial == token) showProgress = true
            } else null
            val guard = {
                serial == token && session() == capturedSession && current(target) &&
                    (capturedPanel == null || current(capturedPanel.target))
            }
            try {
                var gestureAt = SystemClock.elapsedRealtime()
                val declaredStatic = target.item.opt("effect")
                // Even a bundled asset must pass through the host's attachment binding.
                val static = declaredStatic?.takeUnless { value ->
                    pluginEffectList(value).any { it.optString("type") == "attach" }
                }
                val declaredPanel = target.item.optString("panel").takeIf(String::isNotEmpty)
                val reply = when {
                    target.surface == "commands" -> {
                        val request = JSONObject().put("name", target.item.optString("name"))
                            .put("sessionId", target.sessionId)
                        val args = target.extra.opt("args") ?: value
                        if (args != null && args != JSONObject.NULL) request.put("args", args)
                        val response = callPlugin(target, "command", request, guard)
                        ensureCurrent(guard)
                        response.optString("text").takeIf(String::isNotBlank)?.let {
                            result = PluginEffectText(target, it)
                        }
                        response
                    }
                    static != null && static != JSONObject.NULL -> JSONObject().put("effects", static)
                    declaredPanel != null -> JSONObject().put("effects", JSONArray().put(
                        JSONObject().put("type", "open").put("page", "panel:$declaredPanel"),
                    ))
                    else -> {
                        val wants = if (declaredStatic != null && declaredStatic != JSONObject.NULL) emptyList()
                            else pluginEffectWants(target)
                        val contextFields = JSONObject()
                        if (wants.isNotEmpty()) {
                            val key = "${target.entry.name}|${target.entry.version}|${target.entry.generation}|${target.sessionId}|${wants.joinToString()}"
                            if (key !in acknowledged) {
                                if (!userGesture) throw PluginEffectFailure("needs-gesture")
                                val names = wants.joinToString(", ") { field -> contextName(field) }
                                if (!confirm(
                                        context.getString(R.string.maple_plugin_effects_context_title),
                                        context.getString(R.string.maple_plugin_effects_context_body, target.entry.title, names),
                                        context.getString(R.string.maple_plugin_effects_allow),
                                    )) return@launch
                                ensureCurrent(guard)
                                acknowledged += key
                                gestureAt = SystemClock.elapsedRealtime()
                            }
                            wants.forEach { field ->
                                val content = when (field) {
                                    "draft" -> target.draft
                                    "message" -> target.message
                                    "diff" -> target.extra.optJSONObject("context")?.optString("diff").orEmpty()
                                    "clipboard" -> clipboard().primaryClip?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)?.text?.toString().orEmpty()
                                    else -> ""
                                }
                                contextFields.put(field, pluginEffectContextText(content))
                            }
                        }
                        ensureCurrent(guard)
                        val request = JSONObject()
                            .put("v", 1).put("pkg", target.entry.name)
                            .put("id", target.item.optString("id"))
                            .put("surface", if (target.surface == "panels") "panel" else target.surface)
                            .put("scope", pluginEffectScope(target))
                            .put("locale", locale)
                            .put("userGesture", userGesture)
                        if (action != null && target.surface in actionSurfaces) request.put("action", action)
                        if (value != null && target.surface in valueSurfaces) request.put("value", JSONObject.wrap(value))
                        if (contextFields.length() > 0) request.put("context", contextFields)
                        callPlugin(target, "invoke", request, guard, change = !userGesture)
                    }
                }
                ensureCurrent(guard)
                execute(target, reply, userGesture, gestureAt, guard, capturedTerminalInsert, capturedComposer, capturedCommand)
            } catch (cancelled: CancellationException) {
                if (cancelled is TimeoutCancellationException && guard()) fail(target, text("timeout")) {
                    submit(target, action, value, userGesture)
                } else throw cancelled
            } catch (failure: Exception) {
                if (guard()) fail(target, failureText(failure)) { submit(target, action, value, userGesture) }
            } finally {
                indicator?.cancel()
                if (serial == token) {
                    showProgress = false
                    busy = false
                    origin = null
                    val next = changes.entries.firstOrNull()
                    if (next != null) {
                        changes.remove(next.key)
                        scope.launch { yield(); next.value() }
                    }
                }
            }
        }
    }

    private suspend fun execute(
        target: PluginTarget,
        reply: JSONObject,
        userGesture: Boolean,
        gestureAt: Long,
        guard: () -> Boolean,
        terminal: ((String) -> Unit)?,
        composer: Boolean,
        runCommand: (String, String) -> Boolean,
        depth: Int = 0,
    ) {
        if (depth > 3) throw PluginEffectFailure("command-depth")
        if (reply.has("pending")) throw PluginEffectFailure("pending")
        val deferred = reply.optBoolean("deferred")
        pluginEffectList(reply.opt("effects")).forEach { effect ->
            ensureCurrent(guard)
            val type = effect.getString("type")
            val elapsed = SystemClock.elapsedRealtime() - gestureAt
            if (deferred && type !in deferredEffects) throw PluginEffectFailure("unsupported-effect", type)
            if (type != "patch" && type != "refresh") {
                if (!userGesture) throw PluginEffectFailure("needs-gesture")
                if (elapsed > if (deferred) 60_000L else 3_000L) throw PluginEffectFailure("expired")
            }
            when (type) {
                "overlay" -> {
                    val shown = overlay
                    if (effect.optString("op") == "hide") {
                        shown?.takeIf { it.lease == effect.optString("lease") && it.instance == effect.optString("instance") }
                            ?.let { closeOverlay(it, "hidden") }
                    } else {
                        if (shown?.lease == effect.optString("lease") && shown.instance == effect.optString("instance")) return@forEach
                        val items = target.entry.native.optJSONObject("contributes")?.optJSONArray("overlays")
                        if (items == null || (0 until items.length()).none { items.optJSONObject(it)?.optString("id") == effect.optString("id") }) {
                            throw PluginEffectFailure("invalid-effect", "overlay")
                        }
                        shown?.let { closeOverlay(it, "replaced") }
                        overlay = PluginMicroOverlayState(target, JSONObject(effect.toString()), session())
                    }
                }
                "insert" -> if (terminal != null || target.surface == "terminal.toolbar") {
                    (terminal ?: throw PluginEffectFailure("terminal-missing"))(pluginEffectTerminalText(effect.getString("text")))
                } else {
                    if (!composer || !composerAvailable) throw PluginEffectFailure("no-session")
                    PluginStore.insert(target.sessionId, effect.getString("text"))
                }
                "copy" -> clipboard().setPrimaryClip(ClipData.newPlainText(MapleBrand.APP_NAME, effect.getString("text")))
                "attach" -> {
                    if (!composer || !composerAvailable) throw PluginEffectFailure("attachment-composer")
                    val consumer = attach ?: throw PluginEffectFailure("attachment-composer")
                    val declared = target.entry.native.optJSONArray("capabilities")
                    if (declared == null || (0 until declared.length()).none { declared.optString(it) == "attach" }) {
                        throw PluginEffectFailure("invalid-effect", "attach")
                    }
                    pluginTransferAttachment(context, target, effect, guard, consumer)
                }
                "toast" -> feedback = PluginEffectText(target, when (val message = effect.getString("text")) {
                    "maple:history_import" -> context.getString(R.string.maple_plugin_effects_history_import)
                    "maple:session_continue" -> context.getString(R.string.maple_plugin_effects_session_continue)
                    "maple:session_migrate" -> context.getString(R.string.maple_plugin_effects_session_migrate)
                    else -> if (target.entry.supportsHistoryImport && target.surface == "panels" &&
                        target.item.optString("id") == "history" && message.startsWith("maple:history_import:")
                    ) importHistory(target, message, guard) ?: return@forEach else message
                })
                "open" -> {
                    val page = effect.getString("page")
                    val params = effect.optJSONObject("params") ?: JSONObject()
                    if (page.startsWith("panel:")) {
                        // Native panels open in the originating scope. Validated params are not callback data.
                        val id = page.removePrefix("panel:")
                        val entry = installed().firstOrNull { it.name == target.entry.name && it.generation == target.entry.generation }
                        val item = entry?.contributions("panels")?.firstOrNull { it.optString("id") == id }
                            ?: throw PluginEffectFailure("unknown-panel", id)
                        openPanel(target.copy(entry = entry, surface = "panels", item = item))
                    } else if (!navigate(page, params)) throw PluginEffectFailure("unsupported-page", page)
                }
                "link" -> {
                    val uri = Uri.parse(effect.getString("url"))
                    if (confirm(
                            context.getString(R.string.maple_plugin_effects_open_link),
                            context.getString(R.string.maple_plugin_effects_link_body, uri.host.orEmpty(), uri.toString()),
                            context.getString(R.string.maple_plugin_effects_open),
                        )) {
                        ensureCurrent(guard)
                        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                "command" -> {
                    val name = effect.getString("name")
                    val registered = target.entry.commands.any { it.optString("name") == name }
                    if (!registered && name == "compact" && target.entry.name == "dsh-compact-manager") {
                        if (target.sessionId.isEmpty() || activeComposerSession() != target.sessionId) {
                            throw PluginEffectFailure("no-session")
                        }
                        if (!runCommand(name, effect.optString("args"))) {
                            error(context.getString(R.string.maple_plugin_compact_not_ready))
                        }
                        if (panel != null) dismissPanel()
                        return
                    }
                    if (!registered && runCommand(name, effect.optString("args"))) return@forEach
                    val request = JSONObject().put("name", name)
                        .put("sessionId", target.sessionId)
                    if (effect.has("args")) request.put("args", effect.get("args"))
                    val response = callPlugin(target, "command", request, guard)
                    ensureCurrent(guard)
                    val output = response.optString("text")
                    if (output.isNotBlank()) result = PluginEffectText(target, output)
                    execute(target, response, userGesture, gestureAt, guard, terminal, composer, runCommand, depth + 1)
                }
                "patch", "refresh" -> {
                    val id = effect.optString("id").ifEmpty { target.item.optString("id") }
                    val patch = if (type == "patch") effect.getJSONObject("data") else null
                    panel?.takeIf {
                        it.target.entry.name == target.entry.name && it.target.entry.generation == target.entry.generation &&
                            it.target.item.optString("id") == id &&
                            pluginEffectScope(it.target).toString() == pluginEffectScope(target).toString()
                    }?.let { shown ->
                        shown.edits++
                        if (patch != null) shown.snapshot = shown.snapshot?.patch(patch) else shown.refresh++
                    }
                    PluginPanelUpdates.publish(target, id, patch)
                }
                "pickFile", "pickImage", "prompt" -> {
                    val response = pick(target, effect)
                    ensureCurrent(guard)
                    if (response != null) execute(
                        target, response, true, SystemClock.elapsedRealtime(), guard, terminal, composer, runCommand, depth + 1,
                    )
                }
            }
        }
        val issues = reply.optJSONArray("issues")
        if (issues != null && issues.length() > 0) {
            val reasons = (0 until issues.length()).mapNotNull { index ->
                when (val issue = issues.opt(index)) {
                    is JSONObject -> issue.optString("message").takeIf(String::isNotBlank)
                    is String -> issue.takeIf(String::isNotBlank)
                    else -> null
                }
            }.distinct().joinToString("\n")
            if (reasons.isNotEmpty()) fail(target, reasons)
        }
    }

    suspend fun loadPanel(shown: PluginPanelState): Boolean {
        if (panel !== shown || !current(shown.target) || shown.locale != locale) return false
        val edits = shown.edits
        try {
            val request = JSONObject().put("id", shown.target.item.optString("id"))
                .put("scope", pluginEffectScope(shown.target)).put("locale", shown.locale)
                .put("components", JSONArray(PluginViewComponents))
            val response = withTimeout(5_000L) { PluginStore.request(shown.target.entry, "view", request) }
            if (panel !== shown || !current(shown.target) || edits != shown.edits) return true
            val previous = shown.snapshot
            val next = if (previous != null) previous.update(response) else {
                val view = response.optJSONObject("view") ?: throw PluginEffectFailure("invalid-view")
                PluginPanelSnapshot(view, response.optJSONObject("data") ?: JSONObject(), response.opt("rev") as? String, response.optBoolean("live"))
            }
            if (next == null) {
                shown.snapshot = null
                shown.refresh++
                return false
            }
            shown.snapshot = next
            shown.loading = false
            shown.loadError = null
            shown.loadRetry = null
            return next.live
        } catch (cancelled: CancellationException) {
            if (cancelled !is TimeoutCancellationException) throw cancelled
            if (panel === shown) shown.loadError = text("timeout")
        } catch (failure: Exception) {
            if (panel === shown && current(shown.target)) shown.loadError = failureText(failure)
        }
        shown.loading = false
        shown.loadRetry = { shown.loadError = null; shown.loading = shown.snapshot == null; shown.refresh++ }
        return false
    }

    fun backPanel() {
        cancelInvocation()
        panel = history.removeLastOrNull()?.takeIf { current(it.target) && it.ownerSession == session() }
    }

    fun dismissPanel() {
        history.clear()
        panel = null
        cancelInvocation()
    }

    fun invalidateIfStale() {
        overlay?.takeIf { !current(it.target) || it.ownerSession != session() }?.let { closeOverlay(it, "stale") }
        val stalePanel = panel?.let { !current(it.target) || it.locale != locale || it.ownerSession != session() } == true
        val staleInvocation = origin?.let { !current(it) || originSession != session() } == true
        if (stalePanel || staleInvocation) {
            dismissPanel()
            notice = PluginEffectNotice(text("stale"))
        }
        if (result?.let { !current(it.target) } == true) result = null
    }

    fun copyResult(output: PluginEffectText) {
        if (!current(output.target)) { notice = PluginEffectNotice(text("stale")); return }
        try {
            clipboard().setPrimaryClip(ClipData.newPlainText(MapleBrand.APP_NAME, output.text))
        } catch (failure: Exception) { notice = PluginEffectNotice(failureText(failure)) }
    }

    fun insertResult(output: PluginEffectText) {
        if (!current(output.target)) { notice = PluginEffectNotice(text("stale")); return }
        if (!composerAvailable) { notice = PluginEffectNotice(text("no-session")); return }
        PluginStore.insert(output.target.sessionId, output.text)
        result = null
    }

    fun close() {
        overlay?.let { closeOverlay(it, "disposed") }
        cancelInvocation()
    }

    fun closeOverlay(shown: PluginMicroOverlayState, reason: String) {
        if (shown.closed) return
        shown.closed = true
        if (overlay === shown) overlay = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(NonCancellable) {
                    withTimeout(3_000L) {
                        PluginStore.request(shown.target.entry, "capability.event", JSONObject()
                            .put("lease", shown.lease).put("event", "overlay.closed").put("seq", 1).put("reason", reason))
                    }
                }
            } catch (failure: Exception) {
                if (current(shown.target) && reason == "user") notice = PluginEffectNotice(failureText(failure))
            }
        }
    }

    private suspend fun importHistory(target: PluginTarget, message: String, guard: () -> Boolean): String? {
        val match = historyTicket.matchEntire(message) ?: throw PluginEffectFailure("invalid-effect", "history")
        val (ticket, size) = match.destructured
        val count = size.toInt()
        if (count > 65_534) throw PluginEffectFailure("invalid-effect", "history")
        if (!confirm(
                context.getString(R.string.maple_plugin_history_title),
                context.getString(R.string.maple_plugin_history_confirm, count),
                context.getString(R.string.maple_plugin_history_action),
            )) return null
        ensureCurrent(guard)
        val writer = PluginHooks.transcriptImporter() ?: transcriptImportUnavailable()
        var committed = 0
        try {
            repeat(count) { index ->
                val request = JSONObject().put("ticket", ticket).put("index", index)
                val reply = callPlugin(target, "history.read", request, guard)
                persistPluginTranscript(reply, writer) { ensureCurrent(guard) }
                committed++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // Completed writes are independent. Never replay the whole selection on retry.
            if (guard()) fail(target, context.getString(R.string.maple_plugin_history_partial, committed, count, failureText(failure)))
            return null
        }
        return context.getString(R.string.maple_plugin_history_done, committed)
    }

    private suspend fun callPlugin(
        target: PluginTarget,
        operation: String,
        params: JSONObject,
        guard: () -> Boolean,
        change: Boolean = false,
    ): JSONObject {
        val remaining = lastChangeAt + 250L - SystemClock.elapsedRealtime()
        if (change && remaining > 0) delay(remaining)
        ensureCurrent(guard)
        if (change) lastChangeAt = SystemClock.elapsedRealtime()
        return withTimeout(65_000L) { PluginStore.request(target.entry, operation, params) }
    }

    private fun openPanel(target: PluginTarget) {
        val previous = panel
        if (previous != null && previous.target.entry.name == target.entry.name && previous.ownerSession == session()) {
            val id = target.item.optString("id")
            if (history.lastOrNull()?.target?.item?.optString("id") == id) {
                panel = history.removeLast()
                result = null
                feedback = null
                return
            }
            if (previous.target.item.optString("id") != id) {
                if (history.size >= 8) history.removeFirst()
                history.addLast(previous)
            }
        } else history.clear()
        feedback = null
        panel = PluginPanelState(target, locale, session())
        result = null
    }

    private fun current(target: PluginTarget) = pluginEffectCurrent(target, installed(), session())
    private fun ensureCurrent(guard: () -> Boolean) { if (!guard()) throw CancellationException("Plugin action changed") }
    private fun clipboard(): ClipboardManager = context.getSystemService(ClipboardManager::class.java)
        ?: throw PluginEffectFailure("clipboard")

    private fun cancelInvocation() {
        serial++
        showProgress = false
        feedback = null
        invocation?.cancel()
        invocation = null
        changes.clear()
        origin = null
        busy = false
        confirmation?.answer?.complete(false)
        confirmation = null
    }

    private suspend fun confirm(title: String, message: String, action: String): Boolean {
        val request = PluginEffectConfirmation(title, message, action)
        confirmation = request
        return try { request.answer.await() } finally {
            if (confirmation === request) confirmation = null
        }
    }

    private fun fail(target: PluginTarget, message: String, retry: (() -> Unit)? = null) {
        val shown = panel
        if (shown != null && shown.target.entry.name == target.entry.name) {
            shown.error = message
            shown.retry = retry
        } else notice = PluginEffectNotice(message, retry)
    }

    private fun contextName(field: String): String = context.getString(when (field) {
        "draft" -> R.string.maple_plugin_effects_context_draft
        "clipboard" -> R.string.maple_plugin_effects_context_clipboard
        "message" -> R.string.maple_plugin_effects_context_message
        else -> R.string.maple_plugin_effects_context_diff
    })

    private fun failureText(failure: Exception): String =
        if (failure is PluginEffectFailure) text(failure.code, failure.detail)
        else failure.localizedMessage?.takeIf(String::isNotBlank) ?: context.getString(R.string.maple_plugin_effects_failed)

    private fun text(code: String, detail: String = ""): String = when (code) {
        "stale" -> context.getString(R.string.maple_plugin_effects_stale)
        "no-session" -> context.getString(R.string.maple_plugin_effects_no_session)
        "attachment-composer" -> context.getString(R.string.maple_plugin_attachment_no_composer)
        "attachment-data" -> context.getString(R.string.maple_plugin_attachment_invalid)
        "needs-gesture" -> context.getString(R.string.maple_plugin_effects_needs_gesture)
        "expired" -> context.getString(R.string.maple_plugin_effects_expired)
        "timeout" -> context.getString(R.string.maple_plugin_effects_timeout)
        "unknown-panel" -> context.getString(R.string.maple_plugin_effects_unknown_panel, detail)
        "unsupported-page" -> context.getString(R.string.maple_plugin_effects_unsupported_page, detail)
        "unsupported-effect" -> context.getString(R.string.maple_plugin_effects_unsupported, detail)
        "invalid-view" -> context.getString(R.string.maple_plugin_effects_invalid_view)
        "terminal-input" -> context.getString(R.string.maple_plugin_effects_terminal_input)
        "terminal-missing" -> context.getString(R.string.maple_plugin_effects_terminal_missing)
        "clipboard" -> context.getString(R.string.maple_plugin_effects_clipboard_failed)
        "pending" -> context.getString(R.string.maple_plugin_effects_pending)
        "command-depth" -> context.getString(R.string.maple_plugin_effects_command_depth)
        "too-many-effects" -> context.getString(R.string.maple_plugin_effects_too_many)
        else -> context.getString(R.string.maple_plugin_effects_invalid, detail)
    }

    private companion object {
        val historyTicket = Regex("maple:history_import:([A-Za-z0-9_-]{12}):([1-9][0-9]{0,4})")
        val actionSurfaces = setOf("composer.banner", "panels", "panel", "overview.cards", "composer.docks", "message.fences", "canvas")
        val valueSurfaces = actionSurfaces + setOf("settings.items", "composer.commands")
        val deferredEffects = setOf("insert", "copy", "toast", "patch")
    }
}
