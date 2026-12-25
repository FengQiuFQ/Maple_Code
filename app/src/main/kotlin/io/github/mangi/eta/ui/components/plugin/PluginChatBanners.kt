package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginChatBanners(installed: List<PluginEntry>) {
    val sessionId = LocalPluginSession.current
    val targets = remember(installed, sessionId) {
        if (sessionId.isBlank()) emptyList() else pluginTargets(installed, "composer.banner", sessionId).take(4)
    }
    targets.forEach { target ->
        key(target.entry.name, target.entry.generation, target.item.optString("id"), sessionId) {
            PluginChatBannerCard(target)
        }
    }
}

private data class PluginBannerPresentation(val banner: PluginChatBanner?, val loading: Boolean, val error: String?) {
    val visible: Boolean get() = banner != null || loading || error != null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginChatBannerCard(target: PluginTarget) {
    val feed = rememberPluginChatFeed(target)
    val shown = PluginBannerPresentation(pluginChatBanner(target.item, feed.data), feed.loading, feed.error)
    var last by remember { mutableStateOf(shown) }
    SideEffect { if (shown.visible) last = shown }
    val busy = LocalPluginActionBusy.current
    val open = LocalPluginOpen.current
    MapleExpand(visible = shown.visible) {
        MapleCrossfade(
            state = if (shown.visible) shown else last,
            modifier = Modifier.fillMaxWidth().padding(bottom = MapleDimens.PageTopSpacing),
        ) { presentation ->
            Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(MapleDimens.CardContentPadding)) {
                Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                    if (presentation.loading) MapleLoadingState(stringResource(R.string.maple_plugin_chat_loading))
                    MapleInlineError(presentation.error)
                    if (presentation.error != null) {
                        MapleInlineButton(text = stringResource(R.string.maple_plugin_chat_retry), onClick = feed.retry)
                    }
                    presentation.banner?.let { banner ->
                        Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
                            PluginChatMark(target, banner.icon)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                                val tone = pluginChatTone(banner.tone)
                                Text(banner.text, style = MiuixTheme.textStyles.footnote1,
                                    color = if (tone == MapleTone.Neutral) MiuixTheme.colorScheme.onSurface else tone.color())
                                if (banner.note.isNotEmpty()) {
                                    Text(banner.note, style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantActions)
                                }
                            }
                        }
                        if (banner.actions.isNotEmpty()) FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing),
                            verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing),
                        ) {
                            banner.actions.forEachIndexed { index, action ->
                                MapleInlineButton(text = action.label, primary = index == 0,
                                    enabled = !busy && !presentation.loading && presentation.error == null,
                                    onClick = {
                                        open(target.copy(extra = JSONObject().put("action", action.id).put("userGesture", true)))
                                    })
                            }
                        }
                    }
                }
            }
        }
    }
}
