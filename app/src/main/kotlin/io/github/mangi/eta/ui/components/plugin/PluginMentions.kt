package io.github.mangi.eta.ui.components.plugin

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.chat.AboveInput
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PluginMentionInput(val field: TextFieldState) {
    var onKey: ((KeyEvent) -> Boolean)? = null
    var dismissed by mutableStateOf<Pair<String, Int>?>(null)
}

private class PluginMentionState {
    var batch by mutableStateOf(PluginMentionBatch())
    var loading by mutableStateOf(true)
}

/** Non-focusable suggestions share the composer's existing popup position and keyboard channel. */
@Composable
internal fun PluginMentions(input: PluginMentionInput, active: Boolean) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sources = remember(installed) { pluginMentionSources(installed) }
    val prefixes = remember(sources) { sources.map { it.prefix }.toSet() }
    val field = input.field
    val query = pluginMentionQuery(field.text, field.selection.start, field.selection.end, prefixes)
    val sessionId = LocalPluginSession.current
    val currentSession by rememberUpdatedState(sessionId)
    val currentActive by rememberUpdatedState(active)
    val show = active && sessionId.isNotBlank() && field.composition == null && query != null &&
        input.dismissed != (sessionId to query.start)
    LaunchedEffect(sessionId, query?.start) {
        if (input.dismissed != (sessionId to query?.start)) input.dismissed = null
    }
    var reload by remember { mutableIntStateOf(0) }
    val state = remember(sessionId, query, sources, show, reload) { PluginMentionState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    fun current(): Boolean = show && currentActive && currentSession == sessionId && field.composition == null &&
        input.dismissed != (sessionId to query.start) &&
        query == pluginMentionQuery(field.text, field.selection.start, field.selection.end, prefixes) &&
        sources.all { pluginMentionSourceCurrent(it, PluginStore.installed.value) }
    LaunchedEffect(state, lifecycle, locale) {
        if (!show) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.loading = true
            state.batch = PluginMentionBatch()
            delay(120)
            state.batch = loadPluginMentions(query, sessionId, sources, locale, PluginStore::request, ::current)
            state.loading = false
        }
    }

    val opacity by animateFloatAsState(if (show) 1f else 0f, MapleMotion.fast(), label = "mention_presence")
    val scale by animateFloatAsState(if (show) 1f else 0.98f, MapleMotion.spatial(), label = "mention_scale")
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val inset = WindowInsets.statusBars.getTop(density)
    val bottom = window.height - maxOf(WindowInsets.ime.getBottom(density), WindowInsets.navigationBars.getBottom(density))
    var width by remember { mutableIntStateOf(0) }
    var top by remember { mutableIntStateOf(0) }
    var lastPanel by remember { mutableStateOf<Pair<PluginMentionQuery, PluginMentionState>?>(null) }
    if (show) SideEffect { lastPanel = query to state }
    val panel = if (show) query to state else lastPanel
    val gap = MapleDimens.PageTopSpacing
    val height = with(density) { (minOf(top, bottom) - inset).toDp() } - gap * 2
    val menuVisible = show && width > 0 && height >= MapleDimens.CommandRowHeight
    val dismiss = { if (query != null) input.dismissed = sessionId to query.start }
    var selected by remember(state) { mutableIntStateOf(if (query?.token == "@") -1 else 0) }
    fun choose(item: PluginMentionItem) {
        if (!current() || query == null || state.batch.items.none { it === item } ||
            !pluginMentionSourceCurrent(item.source, PluginStore.installed.value)
        ) return
        field.edit {
            val insertion = pluginMentionInsertion(toString(), selection.start, selection.end, query, item.insertText)
                ?: return@edit
            replace(query.start, query.end, insertion.first)
            selection = TextRange(insertion.second)
        }
    }
    DisposableEffect(input) { onDispose { input.onKey = null } }
    SideEffect {
        input.onKey = handler@{ event ->
            if (!menuVisible || !current() || event.type != KeyEventType.KeyDown || event.isAltPressed || event.isCtrlPressed || event.isShiftPressed) return@handler false
            val rows = state.batch.items
            when (event.key) {
                Key.Escape -> dismiss()
                Key.DirectionUp, Key.DirectionDown -> {
                    if (rows.isEmpty()) return@handler false
                    val step = if (event.key == Key.DirectionDown) 1 else -1
                    selected = if (selected < 0) {
                        if (step > 0) 0 else rows.lastIndex
                    } else (selected + step + rows.size) % rows.size
                }
                Key.Enter, Key.NumPadEnter, Key.Tab -> {
                    val item = rows.getOrNull(selected) ?: return@handler false
                    choose(item)
                }
                else -> return@handler false
            }
            true
        }
    }
    Box(Modifier.fillMaxWidth().onGloballyPositioned { width = it.size.width; top = it.positionInWindow().y.toInt() }) {
        if (panel == null || !show && opacity == 0f || width == 0) return@Box
        if (height < MapleDimens.CommandRowHeight) return@Box
        NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = show, onBackCompleted = dismiss)
        Popup(
            popupPositionProvider = remember(density, inset, bottom) { AboveInput(with(density) { gap.roundToPx() }, inset, bottom) },
            onDismissRequest = dismiss,
            properties = PopupProperties(focusable = false),
        ) {
            PluginMentionResults(panel.second, selected, show, { reload++ }, ::choose,
                Modifier.width(with(density) { width.toDp() }).heightIn(max = minOf(height, MapleDimens.CommandMenuHeight))
                    .graphicsLayer { alpha = opacity; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(0.5f, 1f) })
        }
    }
}

@Composable
private fun PluginMentionResults(
    state: PluginMentionState,
    selected: Int,
    enabled: Boolean,
    retry: () -> Unit,
    choose: (PluginMentionItem) -> Unit,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    LaunchedEffect(state, selected) {
        if (state.batch.items.isNotEmpty()) list.scrollToItem(selected.coerceIn(0, state.batch.items.lastIndex))
    }
    Column(modifier.squircleSurface(MiuixTheme.colorScheme.surfaceContainer, MapleDimens.ButtonCorner)
        .padding(MapleDimens.PageTopSpacing)) {
        Text(stringResource(R.string.maple_plugin_mentions_title), color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal))
        MapleCrossfade(state = state.loading, modifier = Modifier.weight(1f, fill = false)) { loading ->
            if (loading) MapleLoadingState(stringResource(R.string.maple_plugin_mentions_loading))
            else LazyColumn(state = list, modifier = Modifier.fillMaxWidth()) {
                itemsIndexed(state.batch.items) { index, item ->
                    val highlight by animateColorAsState(
                        if (selected == index) pluginViewTint(MiuixTheme.colorScheme.primary) else MiuixTheme.colorScheme.surfaceContainer,
                        MapleMotion.fast(), label = "mention_highlight")
                    val source = stringResource(R.string.maple_plugin_mentions_source, item.source.label, item.source.entry.title)
                    BasicComponent(title = item.label, summary = listOf(item.detail, source).filter { it.isNotBlank() }.joinToString(" · "),
                        onClick = rememberHapticClick { choose(item) }, enabled = enabled,
                        modifier = Modifier.fillMaxWidth().semantics { this.selected = selected == index }
                            .squircleSurface(highlight, MapleDimens.ButtonCorner))
                }
                if (state.batch.items.isEmpty() && state.batch.failures.isEmpty()) {
                    item { ListEmptyState(title = stringResource(R.string.maple_plugin_mentions_empty)) }
                }
                state.batch.failures.forEach { failure ->
                    item {
                        MapleInlineError(stringResource(R.string.maple_plugin_mentions_failure, failure.title,
                            when {
                                failure.timedOut -> stringResource(R.string.maple_plugin_mentions_timeout)
                                failure.invalidResponse -> stringResource(R.string.maple_plugin_mentions_invalid_response)
                                else -> failure.reason.orEmpty()
                            }))
                    }
                }
                if (state.batch.failures.isNotEmpty()) {
                    item { MapleSecondaryButton(stringResource(R.string.maple_plugin_mentions_retry), retry, enabled = enabled) }
                }
            }
        }
    }
}
