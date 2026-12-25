package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class PluginChatTurn(val id: String, val userMessageId: String, val ordinal: Int?, val anchorMessageId: String?)
private data class PluginNoteFeed(val data: JSONObject?, val error: String?, val retry: () -> Unit)
private val LocalPluginNoteFeeds = compositionLocalOf<List<PluginNoteFeed>> { emptyList() }
internal val LocalPluginChatTurns = compositionLocalOf<Map<String, PluginChatTurn>> { emptyMap() }

/** A note registration has one feed for the session, shared by all visible turns. */
@Composable
internal fun PluginChatSession(
    messages: List<AgentChatMessageUi>,
    hasEarlierMessages: Boolean,
    content: @Composable () -> Unit,
) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    val targets = remember(installed, sessionId) {
        if (sessionId.isBlank()) emptyList() else pluginTargets(installed, "turn.note", sessionId).take(8)
    }
    val feeds = targets.map { target ->
        key(target.entry.name, target.entry.generation, target.item.optString("id"), sessionId) {
            val state = rememberPluginChatFeed(target)
            PluginNoteFeed(state.data, state.error, state.retry)
        }
    }
    val turns = remember(messages, hasEarlierMessages) {
        pluginChatTurnMap(messages, hasEarlierMessages)
    }
    CompositionLocalProvider(LocalPluginNoteFeeds provides feeds, LocalPluginChatTurns provides turns, content = content)
}

@Composable
internal fun PluginChatTurnNotes(messageId: String, modifier: Modifier = Modifier) {
    val turn = LocalPluginChatTurns.current[messageId] ?: return
    if (messageId != turn.anchorMessageId) return
    val notes = LocalPluginNoteFeeds.current.mapNotNull { feed ->
        feed.data?.optJSONObject(turn.id)
            ?: feed.data?.optJSONObject(turn.userMessageId)
            ?: turn.ordinal?.let { feed.data?.optJSONObject(it.toString()) }
    }.filter { it.optString("text").isNotBlank() }.take(2)
    MapleExpand(visible = notes.isNotEmpty()) {
        Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
            notes.forEach { note ->
                Text(
                    text = note.optString("text"),
                    color = pluginChatTone(note.optString("tone")).color(),
                    style = MiuixTheme.textStyles.footnote1,
                )
            }
        }
    }
}

private const val PluginRunPattern = "(run-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})"
private val PluginAssistantRun = Regex("^assistant-$PluginRunPattern(?:-|$)")
private val PluginUserRun = Regex("^user-$PluginRunPattern(?:-|$)")
private val PluginSupplement = Regex("^user-.+-supplement-[0-9]+$")

internal fun pluginChatTurnMap(
    messages: List<AgentChatMessageUi>,
    hasEarlierMessages: Boolean,
): Map<String, PluginChatTurn> = buildMap {
    val group = mutableListOf<AgentChatMessageUi>()
    var userMessageId: String? = null
    var ordinal = 0
    fun flush() {
        val userId = userMessageId ?: run { group.clear(); return }
        val runId = group.asReversed().firstNotNullOfOrNull { message ->
            when (message) {
                is AgentMessageUi -> PluginAssistantRun.find(message.id)?.groupValues?.get(1)
                is ToolActivityMessageUi -> AgentRunMessageProjector.toolActivityRunAndCall(message.id)?.first
                else -> null
            }
        } ?: PluginUserRun.find(userId)?.groupValues?.get(1) ?: userId
        val anchor = group.filterIsInstance<AgentMessageUi>().lastOrNull()?.takeUnless { it.isStreaming }?.id
        val turn = PluginChatTurn(runId, userId, ordinal.takeUnless { hasEarlierMessages }, anchor)
        group.forEach { put(it.id, turn) }
        group.clear()
    }
    messages.forEach { message ->
        if (message is UserMessageUi && !UserQuestion.isAnswerMessageId(message.id) &&
            !PluginSupplement.matches(message.id)
        ) {
            flush()
            ordinal++
            userMessageId = message.id
        }
        group += message
    }
    flush()
}

@Composable
internal fun PluginChatNoteErrors() {
    LocalPluginNoteFeeds.current.filter { it.error != null }.forEach { feed ->
        MapleInlineError(feed.error)
        MapleInlineButton(text = stringResource(R.string.maple_plugin_chat_retry), onClick = feed.retry)
    }
}

internal class PluginChatFeedState {
    var snapshot by mutableStateOf<PluginPanelSnapshot?>(null)
    val data: JSONObject? get() = snapshot?.data
    val view: JSONObject? get() = snapshot?.view
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(true)
    var reload by mutableIntStateOf(0)
    val retry: () -> Unit = { reload++ }
}

/** Stop polling when the native surface leaves the screen or the app stops. */
@Composable
internal fun rememberPluginChatFeed(target: PluginTarget, view: Boolean = false): PluginChatFeedState {
    val sessionId = target.sessionId
    val id = target.item.optString("id")
    val state = remember(target.entry.name, target.entry.generation, id, sessionId, view) { PluginChatFeedState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    LaunchedEffect(state) {
        PluginPanelUpdates.events.collect { update ->
            if (update.target.entry.name == target.entry.name &&
                update.target.entry.generation == target.entry.generation && update.id == id &&
                update.target.sessionId == sessionId
            ) {
                if (update.patch == null) state.reload++
                else state.snapshot = state.snapshot?.patch(update.patch)
            }
        }
    }
    LaunchedEffect(state, state.reload, lifecycle, locale) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.error = null
            state.loading = state.data == null && state.view == null
            while (currentCoroutineContext().isActive) {
                try {
                    val scope = JSONObject().apply { if (sessionId.isNotBlank()) put("sessionId", sessionId) }
                    val params = JSONObject().put("id", id).put("scope", scope).put("locale", locale)
                    if (view) params.put("components", JSONArray(PluginViewComponents))
                    val result = PluginStore.request(target.entry, if (view) "view" else "feed", params)
                    val updated = state.snapshot?.update(result)
                    if (result.optString("t") == "patch" && updated == null) {
                        state.snapshot = null
                        state.loading = true
                        delay(1_000)
                        continue
                    }
                    state.snapshot = updated ?: PluginPanelSnapshot(
                        view = result.optJSONObject("view") ?: JSONObject(),
                        data = result.optJSONObject("data") ?: JSONObject(),
                        rev = result.opt("rev") as? String,
                        live = result.optBoolean("live", !view),
                    )
                    state.loading = false
                    if (view && !result.optBoolean("live") && !target.item.optBoolean("live")) break
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    state.loading = false
                    state.error = failure.message ?: failure.javaClass.simpleName
                    break
                }
                delay(1_000)
            }
        }
    }
    return state
}

@Composable
internal fun PluginChatLiveView(
    target: PluginTarget,
    modifier: Modifier = Modifier,
    state: PluginChatFeedState = rememberPluginChatFeed(target, view = true),
    shownTitle: String = "",
) {
    val open = LocalPluginOpen.current
    val busy = LocalPluginActionBusy.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
        if (state.loading) MapleLoadingState(stringResource(R.string.maple_plugin_chat_loading))
        MapleInlineError(state.error)
        if (state.error != null) {
            MapleInlineButton(text = stringResource(R.string.maple_plugin_chat_retry), onClick = state.retry)
        }
        state.view?.takeIf { state.error == null || it.optInt("v") == 2 }?.let { view ->
            fun invoke(action: String, value: Any?, gesture: Boolean) {
                open(target.copy(extra = JSONObject().put("action", action)
                    .put("value", JSONObject.wrap(value)).put("userGesture", gesture)))
            }
            PluginView(
                entry = target.entry,
                view = view,
                data = state.data ?: JSONObject(),
                profile = if (target.surface == "composer.docks") PluginViewProfile.Dock else PluginViewProfile.Overview,
                editable = !state.loading && state.error == null,
                busy = busy,
                shownTitle = shownTitle,
                onChange = { action, value -> invoke(action, value, false) },
                onAction = { action, value -> invoke(action, value, true) },
            )
        }
    }
}

internal fun pluginChatText(value: Any?): String = when (value) {
    null, JSONObject.NULL -> ""
    is String -> value
    is JSONObject -> pluginLabel(JSONObject().put("label", value))
    else -> ""
}

internal data class PluginChatStripLine(val text: String, val icon: String, val tone: String)

/** Dynamic empty text hides a strip; static text is only the pre-feed fallback. */
internal fun pluginChatStripLine(item: JSONObject, data: JSONObject?): PluginChatStripLine {
    val raw = if (data == null) pluginChatText(item.opt("text")) else data.opt("text") as? String ?: ""
    val text = raw.replace(Regex("\\s+"), " ").trim()
    val count = text.codePointCount(0, text.length)
    return PluginChatStripLine(
        text = if (count <= 24) text else text.substring(0, text.offsetByCodePoints(0, 23)) + "…",
        icon = data?.opt("icon") as? String ?: item.optString("icon"),
        tone = data?.opt("tone") as? String ?: "",
    )
}

internal fun pluginChatStripTappable(target: PluginTarget): Boolean {
    val panel = target.item.optString("panel")
    return target.item.optBoolean("tappable") || (panel.isNotEmpty() &&
        target.entry.contributions("panels").any { it.optString("id") == panel })
}

internal fun pluginChatTone(value: String): MapleTone = when (value) {
    "good", "success", "positive" -> MapleTone.Positive
    "warning", "warn" -> MapleTone.Warning
    "bad", "error", "danger" -> MapleTone.Danger
    "info" -> MapleTone.Info
    "accent" -> MapleTone.Accent
    else -> MapleTone.Neutral
}
