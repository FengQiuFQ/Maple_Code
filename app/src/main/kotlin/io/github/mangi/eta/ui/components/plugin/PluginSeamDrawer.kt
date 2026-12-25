package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject

internal data class PluginSessionBadge(val text: String, val tone: MapleTone)

@Stable
internal class PluginDrawerFeeds {
    var badges by mutableStateOf<Map<String, PluginSessionBadge>>(emptyMap())
        internal set
    var loading by mutableStateOf(false)
        internal set
    var errors by mutableStateOf<List<Pair<String, String>>>(emptyList())
        internal set
    var retry by mutableIntStateOf(0)
        private set

    fun refresh() { retry += 1 }
}

/** A badge feed belongs to the host, so visible rows share one request per contribution. */
@Composable
internal fun rememberPluginDrawerFeeds(isRevealed: () -> Boolean): PluginDrawerFeeds {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val targets = pluginTargets(installed, "drawer.sessionBadge").take(8)
    val key = targets.map { Triple(it.entry.name, it.entry.generation, it.item.optString("id")) }
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val revealed by rememberUpdatedState(isRevealed)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val feeds = remember { PluginDrawerFeeds() }
    LaunchedEffect(key, locale, feeds.retry, lifecycle) {
        feeds.badges = emptyMap()
        feeds.errors = emptyList()
        feeds.loading = false
        if (targets.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { revealed() }.collectLatest { visible ->
                if (!visible) return@collectLatest
                feeds.loading = true
                do {
                    val snapshots = coroutineScope {
                        targets.map { target ->
                            async {
                                try {
                                    val result = PluginStore.request(
                                        target.entry,
                                        "feed",
                                        JSONObject()
                                            .put("id", target.item.optString("id"))
                                            .put("scope", JSONObject())
                                            .put("locale", locale),
                                    )
                                    Triple(target, result, null as String?)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    Triple(target, null, failure.localizedMessage ?: failure.javaClass.simpleName)
                                }
                            }
                        }.awaitAll()
                    }
                    feeds.badges = buildMap {
                        snapshots.forEach { (_, snapshot, _) ->
                            val data = snapshot?.optJSONObject("data") ?: return@forEach
                            data.keys().forEach badge@{ sessionId ->
                                val badge = data.optJSONObject(sessionId) ?: return@badge
                                val text = badge.optString("text").trim()
                                if (sessionId.isNotBlank() && text.isNotBlank() && sessionId !in this) {
                                    put(sessionId, PluginSessionBadge(text, badge.optString("tone").badgeTone()))
                                }
                            }
                        }
                    }
                    feeds.errors = snapshots.mapNotNull { (target, _, error) -> error?.let { target.entry.title to it } }
                    feeds.loading = false
                    if (snapshots.none { it.second?.optBoolean("live", true) == true }) break
                    delay(1_000)
                } while (true)
            }
        }
    }
    return feeds
}

@Composable
internal fun PluginDrawerShortcuts() {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val targets = pluginDrawerActionTargets(installed)
    if (targets.isEmpty()) return
    CompositionLocalProvider(
        LocalPluginSession provides "",
        LocalPluginComposerAvailable provides false,
        LocalPluginCommand provides { _, _ -> false },
    ) {
        PluginActionHost {
            val open = LocalPluginOpen.current
            SettingsGroupCard {
                targets.forEach { target ->
                    MapleArrowPreference(
                        title = pluginLabel(target.item),
                        summary = pluginChatText(target.item.opt("subtitle")).ifBlank { target.entry.title },
                        icon = pluginTargetIcon(target) ?: Icons.Rounded.Extension,
                        onClick = { open(target) },
                    )
                }
            }
        }
    }
}

/** The row owns its action after the popup closes, including when it is not the active chat. */
@Composable
internal fun PluginSessionActionHost(
    sessionId: String,
    composerAvailable: Boolean,
    content: @Composable (List<PluginTarget>, Boolean, (PluginTarget) -> Unit) -> Unit,
) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val targets = pluginSessionActionTargets(installed, sessionId)
    if (targets.isEmpty()) {
        content(emptyList(), false, {})
        return
    }
    CompositionLocalProvider(
        LocalPluginSession provides sessionId,
        LocalPluginComposerAvailable provides composerAvailable,
        LocalPluginCommand provides { _, _ -> false },
    ) {
        key(sessionId, composerAvailable) {
            PluginActionHost {
                content(targets, LocalPluginActionBusy.current, LocalPluginOpen.current)
            }
        }
    }
}

@Composable
internal fun PluginDrawerFeedStatus(feeds: PluginDrawerFeeds) {
    if (!feeds.loading && feeds.errors.isEmpty()) return
    Column(modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal)) {
        if (feeds.loading) MapleLoadingState(text = stringResource(R.string.maple_plugin_seams_badges_loading))
        feeds.errors.forEach { (title, error) ->
            MapleInlineError(message = stringResource(R.string.maple_plugin_seams_action_label, title, error))
        }
        if (feeds.errors.isNotEmpty()) {
            MapleInlineButton(text = stringResource(R.string.maple_action_retry), onClick = feeds::refresh)
        }
    }
}

@Composable
internal fun PluginDrawerSessionBadge(sessionId: String, feeds: PluginDrawerFeeds) {
    val badge = feeds.badges[sessionId]
    MapleCrossfade(state = badge) { shown ->
        if (shown != null) {
            StatusText(
                text = shown.text,
                tone = shown.tone,
                modifier = Modifier
                    .padding(start = MapleDimens.IconEndPadding)
                    .widthIn(max = MapleDimens.ButtonHeight * 2),
            )
        }
    }
}

private fun String.badgeTone(): MapleTone = when (this) {
    "ok", "success", "good" -> MapleTone.Positive
    "warn", "warning" -> MapleTone.Warning
    "error", "danger" -> MapleTone.Danger
    "info" -> MapleTone.Info
    "accent", "busy" -> MapleTone.Accent
    else -> MapleTone.Neutral
}
