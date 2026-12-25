package io.github.mangi.eta.ui.components.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.chat.SlashAction
import io.github.mangi.eta.ui.components.chat.SlashItem
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.theme.ChatHeaderButton
import kotlinx.coroutines.delay
import org.json.JSONObject
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
internal fun PluginChatComposer(
    draft: () -> String,
    isStreaming: Boolean,
    modifier: Modifier = Modifier,
    installed: List<PluginEntry> = PluginStore.installed.collectAsStateWithLifecycle().value,
) {
    val sessionId = LocalPluginSession.current
    val actions = remember(installed, sessionId) { pluginTargets(installed, "composer.actions", sessionId).take(8) }
    val panels = remember(installed, sessionId) { pluginPanels(installed, "chat.panel", sessionId) }
    val showActions = actions.isNotEmpty() || panels.isNotEmpty()
    var showPanels by remember(sessionId, isStreaming) { mutableStateOf(false) }
    val strips = remember(installed, sessionId) { pluginTargets(installed, "composer.strip", sessionId).take(4) }
    val open = LocalPluginOpen.current
    Column(modifier) {
        PluginChatBanners(installed)
        PluginChatStripSlot(strips, draft, visible = !isStreaming)
        MapleExpand(visible = !isStreaming && showActions) {
            LazyRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = MapleDimens.PageTopSpacing),
                horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing),
            ) {
                items(actions, key = { "${it.entry.name}:${it.item.optString("id")}" }) { target ->
                    PluginChatCapsule(
                        label = pluginLabel(target.item),
                        icon = target.item.optString("icon"),
                        source = target.entry.title,
                        target = target,
                        modifier = mapleAnimateItem(),
                        onClick = { open(target.copy(draft = draft())) },
                    )
                }
                if (panels.isNotEmpty()) item(key = ":panels") {
                    PluginChatCapsule(
                        label = stringResource(R.string.maple_plugin_chat_entry),
                        icon = "plugin",
                        modifier = mapleAnimateItem(),
                        onClick = { showPanels = true },
                    )
                }
            }
        }
    }
    if (panels.isNotEmpty()) PluginChatTargetSheet(panels, showPanels, R.string.maple_plugin_chat_entry) { showPanels = false }
    PluginChatNoteErrors()
}

@Composable
private fun PluginChatCapsule(label: String, icon: String, source: String = "", modifier: Modifier = Modifier,
    target: PluginTarget? = null, onClick: () -> Unit) {
    val description = if (source.isBlank()) label else stringResource(R.string.maple_plugin_chat_action_label, label, source)
    Card(
        modifier = modifier.semantics { contentDescription = description },
        insideMargin = PaddingValues(horizontal = MapleDimens.PluginStripEndPadding),
        cornerRadius = MapleDimens.PluginCapsuleHeight / 2,
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = rememberHapticClick(onClick),
    ) {
        Row(Modifier.height(MapleDimens.PluginCapsuleHeight),
            horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing / 2),
            verticalAlignment = Alignment.CenterVertically) {
            if (target != null) PluginChatMark(target, icon)
            else pluginNativeIcon(icon)?.let { glyph ->
                Icon(glyph, null, Modifier.size(MapleDimens.PluginCapsuleIconSize),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
            }
            Text(label, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium,
                maxLines = 1, softWrap = false)
        }
    }
}

private data class PluginStripPresentation(val target: PluginTarget, val line: PluginChatStripLine, val feed: PluginChatFeedState?)

@Composable
private fun PluginChatStripSlot(targets: List<PluginTarget>, draft: () -> String, visible: Boolean) {
    val ready = targets.mapNotNull { target ->
        key(target.entry.name, target.entry.generation, target.item.optString("id"), target.sessionId) {
            val feed = if (target.item.optBoolean("live")) rememberPluginChatFeed(target) else null
            val line = pluginChatStripLine(target.item, feed?.data)
            if (line.text.isNotEmpty() || feed?.loading == true || feed?.error != null) {
                PluginStripPresentation(target, line, feed)
            } else null
        }
    }
    var index by remember(targets.map { "${it.entry.name}:${it.item.optString("id")}" }) { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ready.size, visible, lifecycle) {
        if (visible && ready.size > 1) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(6_000)
                index = (index + 1) % ready.size
            }
        }
    }
    val current = ready.getOrNull(index % ready.size.coerceAtLeast(1))
    var last by remember { mutableStateOf<PluginStripPresentation?>(null) }
    SideEffect { if (current != null) last = current }
    MapleExpand(visible = visible && current != null) {
        val shown = current ?: last
        if (shown != null) MapleCrossfade(
            state = shown,
            modifier = Modifier.padding(bottom = MapleDimens.GroupSpacing / 2),
            contentKey = { "${it.target.entry.name}:${it.target.item.optString("id")}" },
        ) { PluginChatStrip(it, draft) }
    }
}

@Composable
private fun PluginChatStrip(shown: PluginStripPresentation, draft: () -> String) {
    val (target, line, feed) = shown
    val open = LocalPluginOpen.current
    val failure = feed?.error
    val loading = feed?.loading == true && line.text.isEmpty()
    val text = failure ?: if (loading) stringResource(R.string.maple_plugin_chat_loading) else line.text
    val tone = pluginChatTone(line.tone)
    val textColor by animateColorAsState(
        when {
            failure != null -> MiuixTheme.colorScheme.error
            tone == MapleTone.Neutral -> MiuixTheme.colorScheme.onSurface
            else -> tone.color()
        },
        animationSpec = MapleMotion.fast(), label = "pluginStripTone",
    )
    val label = stringResource(R.string.maple_plugin_chat_action_label, text, target.entry.title)
    val tappable = failure != null || pluginChatStripTappable(target)
    val click = rememberHapticClick { if (failure != null) feed?.retry?.invoke() else open(target.copy(draft = draft())) }
    Card(
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        insideMargin = PaddingValues(start = MapleDimens.IconEndPadding, end = MapleDimens.PluginStripEndPadding),
        cornerRadius = MapleDimens.PluginStripHeight / 2,
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = tappable,
        onClick = if (tappable) click else null,
    ) {
        Row(Modifier.fillMaxWidth().height(MapleDimens.PluginStripHeight),
            horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            verticalAlignment = Alignment.CenterVertically) {
            if (loading) InfiniteProgressIndicator(size = MapleDimens.ButtonIconSize)
            else MapleCrossfade(state = line.icon) { PluginChatMark(target, it) }
            MapleCrossfade(state = text, modifier = Modifier.weight(1f)) { value ->
                Text(value, color = textColor,
                    style = MiuixTheme.textStyles.footnote1.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            if (failure != null) Text(stringResource(R.string.maple_plugin_chat_retry),
                style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun PluginChatMark(target: PluginTarget, icon: String = target.item.optString("icon")) {
    val glyph = pluginTargetIcon(target, icon)
    val title = target.entry.title.ifBlank { target.entry.name }
    Box(Modifier.size(MapleDimens.ButtonIconSize), contentAlignment = Alignment.Center) {
        if (glyph != null) Icon(glyph, null, Modifier.size(MapleDimens.PluginCapsuleIconSize),
            tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
        else PluginBadge(target.entry.name, title, target.entry.packageIcon,
            size = MapleDimens.ButtonIconSize)
    }
}

/** Dock cards stay ahead of the chat's own activity and task strips. */
@Composable
internal fun PluginChatDocks(modifier: Modifier = Modifier) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    val targets = remember(installed, sessionId) { pluginTargets(installed, "composer.docks", sessionId).take(2) }
    MapleExpand(visible = targets.isNotEmpty(), modifier = modifier) {
        Column(Modifier.padding(bottom = MapleDimens.PageTopSpacing),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
            targets.forEach { target ->
                key(target.entry.name, target.entry.generation, target.item.optString("id"), sessionId) { PluginChatDock(target) }
            }
        }
    }
}

@Composable
private fun PluginChatDock(target: PluginTarget) {
    val collapsible = target.item.optBoolean("collapsible", true)
    var expanded by remember { mutableStateOf(!collapsible || !target.item.optBoolean("defaultCollapsed", false)) }
    val state = rememberPluginChatFeed(target, view = true)
    val label = pluginLabel(target.item)
    val source = target.entry.title.takeUnless { it.trim() == label.trim() }
    val rotation by animateFloatAsState(if (expanded) 180f else 0f, MapleMotion.spatial(), label = "pluginDockChevron")
    val expandedLabel = stringResource(if (expanded) R.string.maple_plugin_chat_expanded else R.string.maple_plugin_chat_collapsed)
    Card(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            modifier = Modifier.height(MapleDimens.CommandRowHeight)
                .semantics { if (collapsible) stateDescription = expandedLabel },
            startAction = { PluginChatMark(target) },
            endActions = if (collapsible) ({
                Icon(Icons.Rounded.ExpandMore, null,
                    Modifier.size(MapleDimens.ButtonIconSize).rotate(rotation),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
            }) else null,
            onClick = if (collapsible) rememberHapticClick { expanded = !expanded } else null,
            insideMargin = PaddingValues(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.PageTopSpacing),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing / 2),
                verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f, fill = false), style = MiuixTheme.textStyles.footnote1,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (source != null) Text(source, Modifier.weight(1f, fill = false),
                    style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        MapleExpand(visible = expanded) {
            PluginChatLiveView(target,
                modifier = Modifier.heightIn(max = MapleDimens.PluginDockBodyMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(start = MapleDimens.PageHorizontal, end = MapleDimens.PageHorizontal,
                        bottom = MapleDimens.GroupSpacing),
                state = state,
                shownTitle = label,
            )
        }
    }
}

/** Reuse the attachment popup instead of adding a second tools menu. */
@Composable
internal fun pluginChatAttachmentTargets(): List<PluginTarget> {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    return remember(installed, sessionId) { pluginChatAttachmentTargets(installed, sessionId) }
}

internal fun pluginChatAttachmentTargets(installed: List<PluginEntry>, sessionId: String): List<PluginTarget> =
    pluginTargets(installed, "composer.tools", sessionId).take(8) + pluginPanels(installed, "chat.panel", sessionId)

@Composable
internal fun PluginChatMessageAction(
    messageId: String,
    message: String,
    role: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val openMenu = rememberPluginChatMessageMenu(messageId, message, role, enabled) ?: return
    IconButton(
        onClick = rememberHapticClick(openMenu),
        enabled = enabled,
        minWidth = MapleDimens.InlineButtonHeight,
        minHeight = MapleDimens.InlineButtonHeight,
        modifier = modifier,
    ) {
        Icon(Icons.Rounded.Extension, stringResource(R.string.maple_plugin_chat_message_actions),
            Modifier.size(MapleDimens.ButtonIconSize), tint = MiuixTheme.colorScheme.onSurfaceVariantActions)
    }
}

/** Keep the sheet outside a tooltip's temporary composition. */
@Composable
internal fun rememberPluginChatMessageMenu(
    messageId: String,
    message: String,
    role: String,
    enabled: Boolean,
): (() -> Unit)? {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    if (sessionId.isBlank()) return null
    val targets = remember(installed, sessionId) { pluginTargets(installed, "message.actions", sessionId).take(8) }
    if (targets.isEmpty()) return null
    val open = LocalPluginOpen.current
    val turn = LocalPluginChatTurns.current[messageId]
    var show by remember(sessionId, messageId) { mutableStateOf(false) }
    LaunchedEffect(enabled, message, role) { show = false }
    GlassBottomSheet(
        show = show,
        title = stringResource(R.string.maple_plugin_chat_message_actions),
        backdrop = currentGlassOverlayBackdrop(),
        onDismissRequest = { show = false },
    ) { padding ->
        Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(bottom = MapleDimens.CardContentPadding)) {
            targets.forEach { target ->
                MapleSecondaryButton(
                    text = stringResource(R.string.maple_plugin_chat_action_label, pluginLabel(target.item), target.entry.title),
                    leadingIcon = pluginTargetIcon(target) ?: Icons.Rounded.Extension,
                    onClick = {
                        show = false
                        open(target.copy(messageId = messageId, message = message, turnId = turn?.id.orEmpty(),
                            extra = JSONObject().put("role", role)))
                    },
                    modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal,
                        vertical = MapleDimens.PageTopSpacing),
                )
            }
        }
    }
    return { if (enabled) show = true }
}

internal fun pluginChatOverviewTargets(installed: List<PluginEntry>, sessionId: String): List<PluginTarget> =
    if (sessionId.isBlank()) emptyList() else pluginTargets(installed, "overview.cards", sessionId).take(3)

/** Called by the existing top bar within its action host. No plugins means no button. */
@Composable
internal fun PluginChatHeaderActions(backdrop: Backdrop?, sessionId: String = LocalPluginSession.current) {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val targets = remember(installed, sessionId) { pluginTargets(installed, "chat.header.actions", sessionId) }
    val tabs = remember(installed, sessionId) { pluginPanels(installed, "session.tab", sessionId) }
    val overview = remember(installed, sessionId) { pluginChatOverviewTargets(installed, sessionId) }
    if (targets.isEmpty() && tabs.isEmpty() && overview.isEmpty()) return
    val directCount = if (LocalConfiguration.current.screenWidthDp < 600) 1 else 2
    val direct = targets.take(directCount)
    val overflow = targets.drop(directCount) + tabs
    val open = LocalPluginOpen.current
    var show by remember(sessionId) { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
        direct.forEach { target ->
            key(target.entry.name, target.item.optString("id")) {
                val description = stringResource(R.string.maple_plugin_chat_action_label, pluginLabel(target.item), target.entry.title)
                ChatHeaderButton(onClick = rememberHapticClick { open(target) }, backdrop = backdrop) {
                    Box(Modifier.semantics {
                        contentDescription = description
                    }) { PluginChatMark(target) }
                }
            }
        }
        if (overflow.isNotEmpty() || overview.isNotEmpty()) ChatHeaderButton(
            onClick = rememberHapticClick { show = true },
            backdrop = backdrop,
        ) {
            Icon(Icons.Rounded.MoreHoriz, stringResource(R.string.maple_plugin_chat_header_more),
                Modifier.size(MapleDimens.ButtonIconSize), tint = MiuixTheme.colorScheme.onSurface)
        }
    }
    PluginChatTargetSheet(overflow, show, R.string.maple_plugin_chat_header_more, overviewCards = overview) { show = false }
}

@Composable
private fun PluginChatTargetSheet(targets: List<PluginTarget>, show: Boolean, @androidx.annotation.StringRes title: Int,
    overviewCards: List<PluginTarget> = emptyList(), dismiss: () -> Unit) {
    val open = LocalPluginOpen.current
    GlassBottomSheet(show = show, title = stringResource(title),
        backdrop = currentGlassOverlayBackdrop(), onDismissRequest = dismiss) { padding ->
        Column(Modifier.fillMaxWidth().padding(padding).navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(MapleDimens.PageHorizontal),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing)) {
            overviewCards.forEach { target ->
                key(target.entry.name, target.item.optString("id"), target.entry.generation, target.sessionId) {
                    PluginChatLiveView(target)
                }
            }
            if (targets.isNotEmpty()) Card {
                targets.forEach { target ->
                    BasicComponent(
                        title = pluginLabel(target.item),
                        summary = target.entry.title,
                        startAction = { PluginChatMark(target) },
                        onClick = rememberHapticClick { dismiss(); open(target) },
                    )
                }
            }
        }
    }
}

/** Preserve built-in command names; colliding plugin names remain separate, labelled rows. */
@Composable
internal fun pluginChatSlashItems(builtins: Set<String>): List<SlashItem> {
    val installed by PluginStore.installed.collectAsStateWithLifecycle()
    val sessionId = LocalPluginSession.current
    val actionLabel = stringResource(R.string.maple_plugin_chat_action_label)
    val locale = LocalConfiguration.current.locales[0].toLanguageTag()
    return remember(installed, sessionId, builtins, actionLabel, locale) {
        val targets = pluginTargets(installed, "composer.commands", sessionId) +
            installed.filter { it.enabled && it.error == null && it.generation > 0L }.flatMap { entry ->
                entry.commands.map { PluginTarget(entry, "commands", it, sessionId = sessionId) }
            }
        val counts = targets.groupingBy { it.item.optString("name").lowercase(java.util.Locale.ROOT) }.eachCount()
        targets.mapNotNull { target ->
            val name = target.item.optString("name")
            if (name.isBlank()) return@mapNotNull null
            val alias = name.replace(Regex("[^A-Za-z0-9_-]"), "-").trim('-').take(64)
            if (alias.isBlank()) return@mapNotNull null
            val conflict = name.lowercase(java.util.Locale.ROOT) in builtins || counts[name.lowercase(java.util.Locale.ROOT)] != 1
            val packageAlias = target.entry.name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_-]"), "-").take(24)
            val commandAlias = if (conflict) "$alias-$packageAlias-${if (target.surface == "commands") "cmd" else "ui"}" else alias
            SlashItem(
                key = commandAlias,
                title = actionLabel.format(pluginLabel(target.item), target.entry.title),
                icon = pluginTargetIcon(target) ?: Icons.Rounded.Extension,
                action = SlashAction.Plugin(target),
                detail = "/$commandAlias",
                keywords = listOf(name, pluginChatText(target.item.opt("description")),
                    pluginChatText(target.item.opt("hint"))).joinToString(" "),
            )
        }
    }
}
