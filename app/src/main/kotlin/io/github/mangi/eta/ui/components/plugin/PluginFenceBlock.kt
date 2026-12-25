package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import org.json.JSONArray
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class PluginFenceMessageContext(
    val sessionId: String,
    val messageId: String,
    val streaming: Boolean,
    val budget: PluginFenceBudget,
)

private val LocalPluginFenceMessage = staticCompositionLocalOf<PluginFenceMessageContext?> { null }

/** Only assistant replies opt in; other Markdown surfaces never contact a plugin. */
@Composable
internal fun PluginFenceMessageScope(messageId: String, streaming: Boolean, content: @Composable () -> Unit) {
    val sessionId = LocalPluginSession.current
    val budget = remember(sessionId, messageId) { PluginFenceBudget() }
    CompositionLocalProvider(
        LocalPluginFenceMessage provides PluginFenceMessageContext(sessionId, messageId, streaming, budget),
        content = content,
    )
}

private enum class PluginFenceDisplay { Source, Loading, Failed, View }

/** Keeps the existing code renderer as the source view and every failure fallback. */
@Composable
internal fun PluginFenceCodeBlock(
    language: String?,
    source: String,
    offset: Int,
    closed: Boolean,
    fallback: @Composable () -> Unit,
) {
    val message = LocalPluginFenceMessage.current
    val normalized = pluginFenceLanguage(language)
    if (message == null || message.sessionId.isBlank() || message.messageId.isBlank() ||
        message.streaming || !closed || normalized == null || source.length > PluginFenceContentBytes ||
        source.toByteArray(Charsets.UTF_8).size > PluginFenceContentBytes
    ) {
        fallback()
        return
    }
    val installed by PluginStore.installed.collectAsState()
    val matched = pluginFenceTarget(installed, normalized, message.sessionId)
    if (matched == null) {
        fallback()
        return
    }
    val origin = matched.copy(messageId = message.messageId, extra = JSONObject().put("backend", "dsh"))
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    val requestKey = remember(
        origin.entry.name, origin.entry.version, origin.entry.generation, origin.item.optString("id"),
        normalized, locale, message.sessionId, message.messageId, source, offset,
    ) { pluginFenceKey(origin, normalized, locale, source, offset) }
    val target = origin.copy(extra = JSONObject(origin.extra.toString())
        .put("fenceKey", "$offset:${requestKey.contentHash}"))
    val ordinal = remember(message.budget, offset) { message.budget.claim(offset) }
    var expanded by rememberSaveable(requestKey) { mutableStateOf(ordinal < PluginFenceAutoExpanded) }
    var showSource by rememberSaveable(requestKey) { mutableStateOf(false) }
    var result by remember(requestKey) { mutableStateOf<PluginFenceResult?>(null) }
    var reload by remember(requestKey) { mutableIntStateOf(0) }
    val open = LocalPluginOpen.current
    val busy = LocalPluginActionBusy.current

    LaunchedEffect(requestKey, expanded, reload) {
        if (!expanded) return@LaunchedEffect
        result = pluginFenceRequests.load(requestKey) {
            val params = JSONObject().put("v", 1).put("pkg", target.entry.name)
                .put("id", target.item.optString("id")).put("language", normalized).put("content", source)
                .put("scope", pluginEffectScope(target)).put("locale", locale)
                .put("components", JSONArray(PluginViewComponents)).put("refresh", reload > 0)
            val response = PluginStore.request(target.entry, "fence", params)
            pluginFenceSnapshot(response) ?: throw IllegalArgumentException("invalid")
        }
    }
    LaunchedEffect(requestKey) {
        PluginPanelUpdates.events.collect { update ->
            if (!pluginFenceUpdateMatches(target, update)) return@collect
            if (update.patch == null) {
                pluginFenceRequests.invalidate(requestKey)
                reload++
            } else {
                val patched = result?.snapshot?.patch(update.patch) ?: return@collect
                val next = if (pluginJsonWithin(patched.data, 32_768) &&
                    pluginViewDocument(patched.view, patched.data, PluginViewProfile.Fence).root != null
                ) PluginFenceResult(snapshot = patched)
                else PluginFenceResult(error = "invalid")
                result = next
                pluginFenceRequests.patch(requestKey, next)
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().mapleAnimateContentSize(),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
    ) {
        if (!expanded) {
            fallback()
            MapleSecondaryButton(
                text = stringResource(R.string.maple_plugin_fence_expand, target.entry.title),
                onClick = { expanded = true },
            )
            return@Column
        }
        Text(
            text = stringResource(R.string.maple_plugin_fence_title, target.entry.title, pluginLabel(target.item)),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        if (result?.snapshot != null) {
            MapleSecondaryButton(
                text = stringResource(if (showSource) R.string.maple_plugin_fence_view else R.string.maple_plugin_fence_source),
                onClick = { showSource = !showSource },
            )
        }
        val display = when {
            showSource -> PluginFenceDisplay.Source
            result == null -> PluginFenceDisplay.Loading
            result?.snapshot == null -> PluginFenceDisplay.Failed
            else -> PluginFenceDisplay.View
        }
        MapleCrossfade(state = display) { mode ->
            when (mode) {
                PluginFenceDisplay.Source -> fallback()
                PluginFenceDisplay.Loading -> Column {
                    MapleLoadingState(stringResource(R.string.maple_plugin_fence_loading))
                    fallback()
                }
                PluginFenceDisplay.Failed -> Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
                    fallback()
                    val error = when (val reason = result?.error) {
                        "timeout" -> stringResource(R.string.maple_plugin_fence_timeout)
                        "busy" -> stringResource(R.string.maple_plugin_fence_busy)
                        "invalid" -> stringResource(R.string.maple_plugin_fence_invalid)
                        "failed", null -> stringResource(R.string.maple_plugin_fence_failed)
                        else -> reason
                    }
                    MapleInlineError(error)
                    MapleSecondaryButton(
                        text = stringResource(R.string.maple_action_retry),
                        onClick = {
                            pluginFenceRequests.invalidate(requestKey)
                            result = null
                            reload++
                        },
                    )
                }
                PluginFenceDisplay.View -> result?.snapshot?.let { snapshot ->
                    fun invoke(action: String, value: Any?, gesture: Boolean) {
                        open(target.copy(extra = JSONObject(target.extra.toString()).put("action", action)
                            .put("value", JSONObject.wrap(value)).put("userGesture", gesture)))
                    }
                    PluginView(
                        entry = target.entry, view = snapshot.view, data = snapshot.data,
                        profile = PluginViewProfile.Fence, busy = busy,
                        onChange = { action, value -> invoke(action, value, false) },
                        onAction = { action, value -> invoke(action, value, true) },
                    )
                }
            }
        }
    }
}
