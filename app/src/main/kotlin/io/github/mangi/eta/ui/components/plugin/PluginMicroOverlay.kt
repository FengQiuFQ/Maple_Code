package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalCenter
import io.github.mangi.eta.agent.plugin.PluginHooks
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalPluginOverlaySlot = staticCompositionLocalOf<MutableState<PluginEffectHostState?>?> { null }

internal class PluginMicroOverlayState(val target: PluginTarget, val effect: JSONObject, val ownerSession: String) {
    val lease = effect.getString("lease")
    val instance = effect.getString("instance")
    var closed = false
}

/** Small native text/progress channel. Poll ownership ends with the visible native surface. */
@Composable
internal fun PluginMicroContent(target: PluginTarget, id: String, fallback: String = "") {
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0].toLanguageTag()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ended = stringResource(R.string.maple_plugin_micro_ended)
    val scope = remember(target.sessionId, target.turnId, target.messageId, target.extra.toString()) { pluginEffectScope(target) }
    val owner = remember(target.entry.name, target.entry.generation, id, scope.toString()) { UUID.randomUUID().toString() }
    var model by remember(target.entry.name, target.entry.generation, id, scope.toString()) { mutableStateOf<JSONObject?>(null) }
    var error by remember(target.entry.name, target.entry.generation, id) { mutableStateOf<String?>(null) }
    var loading by remember(id) { mutableStateOf(true) }
    var retry by remember(id) { mutableIntStateOf(0) }
    LaunchedEffect(target.entry.name, target.entry.generation, id, scope.toString(), locale, lifecycle, retry) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                do {
                    val reply = PluginStore.request(target.entry, "micro", JSONObject().put("id", id).put("scope", scope).put("locale", locale).put("owner", owner))
                    model = reply.optJSONObject("data")
                    loading = false
                    error = if (reply.optString("reason").isNotBlank()) ended else null
                    if (!reply.optBoolean("live")) break
                    delay(100L)
                } while (true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { loading = false; error = failure.localizedMessage ?: failure.javaClass.simpleName }
            finally {
                withContext(NonCancellable) {
                    withTimeoutOrNull(3_000L) {
                        runCatching { PluginStore.request(target.entry, "micro.close", JSONObject().put("id", id).put("scope", scope).put("locale", locale).put("owner", owner)) }
                    }
                }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
        val text = model?.optString("text").orEmpty().ifBlank { fallback }
        if (text.isNotEmpty()) PluginCaption(text)
        val progress = (model?.opt("progress") as? Number)?.toFloat()?.takeIf { it.isFinite() && it in 0f..1f }
        val animated by animateMapleProgress(progress ?: 0f)
        val color = MiuixTheme.colorScheme.primary
        val track = MiuixTheme.colorScheme.surfaceContainerHigh
        MapleExpand(visible = progress != null) {
            Canvas(Modifier.fillMaxWidth().height(MapleDimens.IconEndPadding).semantics {
                if (progress != null) progressBarRangeInfo = ProgressBarRangeInfo(progress, 0f..1f)
            }) {
                val radius = size.height / 2f
                val start = Offset(radius, radius)
                drawLine(track, start, Offset(size.width - radius, radius), size.height, StrokeCap.Round)
                if (animated > 0f) drawLine(color, start, Offset(radius + (size.width - radius * 2f) * animated, radius), size.height, StrokeCap.Round)
            }
        }
        if (loading && text.isEmpty()) MapleLoadingState(stringResource(R.string.maple_plugin_micro_loading))
        if (!loading && error == null && text.isEmpty() && progress == null) {
            Text(stringResource(R.string.maple_plugin_micro_empty), style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        MapleInlineError(error)
        if (error != null) MapleSecondaryButton(stringResource(R.string.maple_action_retry), onClick = { error = null; loading = true; retry++ })
    }
}

@Composable
private fun PluginCaption(text: String) {
    Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun PluginMicroOverlay(modifier: Modifier = Modifier, allowed: Boolean = true) {
    val host = LocalPluginOverlaySlot.current?.value ?: return
    val overlay = host.overlay ?: return
    val approval by ApprovalCenter.state.collectAsStateWithLifecycle()
    val prompt by PluginHooks.prompt.collectAsStateWithLifecycle()
    val definitions = overlay.target.entry.native.optJSONObject("contributes")?.optJSONArray("overlays")
    val definition = definitions?.let { list ->
        (0 until list.length()).mapNotNull(list::optJSONObject).firstOrNull { it.optString("id") == overlay.effect.optString("id") }
    } ?: return
    val channel = definition.optString("channel")
    MapleExpand(visible = allowed && approval.isEmpty && prompt == null && host.panel == null &&
        host.confirmation == null && host.result == null && host.notice == null, modifier = modifier) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = MapleDimens.CardContentPadding, end = MapleDimens.PageTopSpacing),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(vertical = MapleDimens.PageTopSpacing)) {
                    if (channel.isNotEmpty()) PluginMicroContent(overlay.target, channel, definition.optString("text"))
                    else PluginCaption(definition.optString("text"))
                }
                MapleRowIconButton(Icons.Rounded.Close, stringResource(R.string.action_close), onClick = { host.closeOverlay(overlay, "user") })
            }
        }
    }
}
