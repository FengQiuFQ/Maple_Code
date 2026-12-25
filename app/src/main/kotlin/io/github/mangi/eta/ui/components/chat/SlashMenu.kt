package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Quickreply
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.ConversationReferenceCodec
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.lore.QuickMessage
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.ui.app.LocalNavAccessibleRoute
import io.github.mangi.eta.ui.components.maple.*
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.plugin.pluginChatSlashItems
import io.github.mangi.eta.ui.components.plugin.BindPluginChatCommands
import io.github.mangi.eta.ui.components.plugin.PluginTarget
import io.github.mangi.eta.ui.components.plugin.pluginChatText
import org.json.JSONObject

/** 键盘事件留在输入框；菜单窗口不拿焦点，不挤压消息列表或改变底部跟随状态。 */
internal class SlashInput(val field: TextFieldState) {
    val token by derivedStateOf { SlashToken.at(field.text, field.selection) }
    var dismissed by mutableStateOf<SlashToken?>(null)
    var onKey: ((KeyEvent) -> Boolean)? = null
    var pluginCommand: Pair<String, PluginTarget>? = null

    var pluginItems: List<SlashItem> = emptyList()

    fun pluginSubmission(): PluginTarget? {
        val text = field.text.toString().trimStart()
        if (!text.startsWith('/')) return null
        val name = text.drop(1).takeWhile { !it.isWhitespace() }
        val selected = pluginCommand?.takeIf { it.first == name }?.second
        val typed = pluginItems.singleOrNull { it.enabled && it.key == name }?.action as? SlashAction.Plugin
        val target = selected ?: typed?.target ?: return null
        val raw = text.substring(1 + name.length)
        val args = raw.trim()
        return target.copy(draft = field.text.toString(), extra = JSONObject()
            .put("args", if (target.surface == "commands") raw else args)
            .put("value", JSONObject().put("args", args)))
    }
}

internal class AboveInput(private val gap: Int, private val safeTop: Int, private val safeBottom: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ): IntOffset {
        val bottom = minOf(anchorBounds.top - gap, safeBottom, windowSize.height)
        return IntOffset(anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (bottom - popupContentSize.height).coerceAtLeast(safeTop))
    }
}

@Composable
internal fun SlashMenu(
    input: SlashInput,
    host: SlashHost,
    active: Boolean,
    availability: SlashAvailability,
    conversationId: String?,
    quickMessages: List<QuickMessage>,
    onCommand: (SlashAction.Command) -> Unit,
) {
    val builtinCommands = slashCommands(availability)
    val pluginItems = pluginChatSlashItems(
        setOf("skill", "mcp", "tool", "ref", "phone", "goal", "reasoning", "access", "compact", "status",
            "model", "stop", "new", "fork", "id", "photo", "file", "folder", "path", "app", "quick",
            "permission", "plan", "help", "export", "terminal", "features", "clear"),
    )
    SideEffect { input.pluginItems = if (availability.image) emptyList() else pluginItems }
    DisposableEffect(input) { onDispose { input.pluginItems = emptyList() } }
    BindPluginChatCommands { name, args ->
        val action = builtinCommands.firstOrNull { it.key.equals(name, ignoreCase = true) && it.enabled }
            ?.action as? SlashAction.Command
        if (action == null || args.isNotBlank()) false
        else { onCommand(action); true }
    }
    val token = input.token
    LaunchedEffect(token) { if (token != input.dismissed) input.dismissed = null }
    val show = active && !host.drawerOpen && LocalNavAccessibleRoute.current == AppRoute.Home &&
        token != null && token != input.dismissed
    val opacity by animateFloatAsState(if (show) 1f else 0f, MapleMotion.fast(), label = "slash_presence")
    val scale by animateFloatAsState(if (show) 1f else 0.98f, MapleMotion.spatial(), label = "slash_scale")
    val density = LocalDensity.current
    val window = LocalWindowInfo.current.containerSize
    val inset = WindowInsets.statusBars.getTop(density)
    val bottom = window.height - maxOf(WindowInsets.ime.getBottom(density), WindowInsets.navigationBars.getBottom(density))
    var width by remember { mutableIntStateOf(0) }
    var top by remember { mutableIntStateOf(0) }
    // 锚点始终在输入器顶部，收起时只移除窗口；相同尺寸下再次唤起不依赖新一轮测量。
    Box(Modifier.fillMaxWidth().onGloballyPositioned {
        width = it.size.width
        top = it.positionInWindow().y.toInt()
    }) {
        if (!show && opacity == 0f) return@Box
        var lastToken by remember { mutableStateOf(token) }
        if (show) SideEffect { lastToken = token }
        val current = token ?: lastToken ?: return@Box
        val gap = MapleDimens.PageTopSpacing
        val position = remember(density, inset, bottom) { AboveInput(with(density) { gap.roundToPx() }, inset, bottom) }
        val height = with(density) { (minOf(top, bottom) - inset).toDp() } - gap * 2
        val dismiss = { input.dismissed = current }
        val back = {
            if (current.section != null) input.field.replaceSlash(current, "/") else dismiss()
            Unit
        }
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            isBackEnabled = show,
            onBackCompleted = back,
        )
        if (width == 0) return@Box
        if (height < MapleDimens.CommandRowHeight) return@Box
        Popup(
            popupPositionProvider = position,
            onDismissRequest = dismiss,
            properties = PopupProperties(focusable = false),
        ) {
                SlashResults(
                    input, host, availability, current, quickMessages, conversationId, builtinCommands + pluginItems,
                    enabled = show, onBack = back, onCommand = onCommand,
                    modifier = Modifier.width(with(density) { width.toDp() })
                        .heightIn(max = minOf(height, MapleDimens.CommandMenuHeight))
                        .graphicsLayer {
                            alpha = opacity
                            scaleX = scale
                            scaleY = scale
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        },
                )
        }
    }
}

@Composable
private fun SlashResults(
    input: SlashInput,
    host: SlashHost,
    state: SlashAvailability,
    token: SlashToken,
    quickMessages: List<QuickMessage>,
    conversationId: String?,
    commands: List<SlashItem>,
    enabled: Boolean,
    onBack: () -> Unit,
    onCommand: (SlashAction.Command) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val titles = LocalConversationReferenceTitles.current
    val unnamed = stringResource(R.string.conversation_unnamed)
    val haptics = rememberMapleHaptics()
    var reload by remember { mutableIntStateOf(0) }
    val retry = stringResource(R.string.maple_slash_retry)
    val searching = token.section == null && token.query.isNotEmpty()
    val wantsSkills = !state.image && (searching || token.section == SlashSection.Skill)
    val wantsTools = !state.image && (searching || token.section == SlashSection.Tool)
    val wantsMcp = !state.image && (searching || token.section == SlashSection.Mcp || token.section == SlashSection.Tool)
    val skills by produceState<List<SlashItem>?>(null, reload, wantsSkills) {
        value = if (!wantsSkills) emptyList() else withContext(Dispatchers.IO) {
            runCatching {
                if (Prefs.isToolEnabled("skills_read")) {
                    slashSkills(SkillRuntime.createIndexService(context).contextForRun())
                } else emptyList()
            }.getOrElse { listOf(SlashItem("retry-skill", retry, Icons.Rounded.Refresh, SlashAction.Retry,
                it.message.orEmpty(), section = SlashSection.Skill)) }
        }
    }
    val tools by produceState<List<SlashItem>?>(null, reload, wantsTools, host.tools, state.roleplay) {
        value = if (!wantsTools) emptyList() else withContext(Dispatchers.IO) {
            runCatching { slashTools(context, host.tools, state.roleplay) }.getOrElse {
                listOf(SlashItem("retry-tool", retry, Icons.Rounded.Refresh, SlashAction.Retry,
                    it.message.orEmpty(), section = SlashSection.Tool))
            }
        }
    }
    val mcp by produceState<List<SlashItem>?>(null, reload, wantsMcp) {
        value = if (!wantsMcp) emptyList() else withContext(Dispatchers.IO) {
            runCatching { slashMcp(McpServerRepository.cachedEnabledServers()) }.getOrElse {
                listOf(SlashItem("retry-mcp", retry, Icons.Rounded.Refresh, SlashAction.Retry,
                    it.message.orEmpty(), section = SlashSection.Mcp))
            }
        }
    }
    val quick = remember(quickMessages) {
        quickMessages.map {
            SlashItem("quick:${it.id}", it.title, Icons.Rounded.Quickreply, SlashAction.Insert(it.content, false),
                it.content, section = SlashSection.Quick)
        }
    }
    val references = remember(titles, conversationId, unnamed, state.image, token.section == SlashSection.Reference) {
        if (state.image || token.section != SlashSection.Reference) emptyList() else titles.mapNotNull { (id, title) ->
            if (id == conversationId || id !in ConversationReferenceCodec.ids(id)) null
            else SlashItem("ref:$id", title.ifBlank { unnamed }, Icons.Rounded.ChatBubbleOutline,
                SlashAction.Reference(id), id, section = SlashSection.Reference)
        }
    }
    val items = remember(commands, quick, skills, tools, mcp, references, token) {
        val candidates = commands + skills.orEmpty() + tools.orEmpty() + mcp.orEmpty() + references +
            quick.takeIf { token.section == SlashSection.Quick || searching }.orEmpty()
        matchSlashItems(candidates, token).distinctBy { it.key }
    }
    val loading = when (token.section) {
        SlashSection.Skill -> skills == null
        SlashSection.Mcp -> mcp == null
        SlashSection.Tool -> tools == null || mcp == null
        SlashSection.Reference, SlashSection.Quick -> false
        else -> wantsSkills && skills == null || wantsTools && tools == null || wantsMcp && mcp == null
    }
    val list = rememberLazyListState()
    var selected by remember(token) { mutableIntStateOf(0) }
    LaunchedEffect(token) { list.scrollToItem(0) }
    LaunchedEffect(selected) {
        if (selected > 0 && list.layoutInfo.visibleItemsInfo.none { it.index == selected && it.offset + it.size <= list.layoutInfo.viewportEndOffset }) {
            list.scrollToItem(selected)
        } else if (selected == 0) list.scrollToItem(0)
    }
    fun choose(row: SlashItem) {
        if (!enabled || !row.enabled || input.token != token || input.dismissed == token) return
        haptics.click()
        val field = input.field
        when (val action = row.action) {
            SlashAction.Retry -> reload++
            is SlashAction.Browse -> field.replaceSlash(token, "/" + action.section.prefix)
            is SlashAction.Reference -> if (field.replaceSlash(token, "")) field.insertConversationReference(action.id)
            is SlashAction.Insert -> field.replaceSlash(token, action.text, action.word)
            is SlashAction.Plugin -> {
                val takesInput = action.target.surface == "commands" || action.target.item.optBoolean("takesInput") ||
                    pluginChatText(action.target.item.opt("hint")).isNotBlank()
                if (takesInput && field.text.take(token.start).isBlank()) {
                    if (field.replaceSlash(token, "/${row.key}", finishWord = true)) input.pluginCommand = row.key to action.target
                } else if (field.replaceSlash(token, "")) onCommand(action)
            }
            is SlashAction.Command -> if (field.replaceSlash(token, "")) onCommand(action)
        }
    }
    DisposableEffect(input) { onDispose { input.onKey = null } }
    SideEffect {
        input.onKey = handler@{ event ->
            if (!enabled || event.type != KeyEventType.KeyDown || event.isShiftPressed || event.isCtrlPressed ||
                event.isAltPressed || input.field.composition != null || input.token != token || input.dismissed == token
            ) return@handler false
            when (event.key) {
                Key.Escape -> onBack()
                Key.DirectionDown, Key.DirectionUp -> {
                    if (items.isEmpty()) return@handler false
                    val step = if (event.key == Key.DirectionDown) 1 else -1
                    selected = (selected + step + items.size) % items.size
                }
                Key.Enter, Key.NumPadEnter, Key.Tab -> {
                    val item = items.getOrNull(selected)?.takeIf { it.enabled } ?: return@handler false
                    choose(item)
                }
                else -> return@handler false
            }
            true
        }
    }
    val colors = MiuixTheme.colorScheme
    Column(
        modifier.squircleSurface(color = colors.surfaceContainer, cornerRadius = MapleDimens.ButtonCorner)
            .squircleBorder(width = 0.5.dp, color = colors.outline.copy(alpha = 0.45f), cornerRadius = MapleDimens.ButtonCorner)
            .padding(MapleDimens.PageTopSpacing),
    ) {
        if (token.section != null) {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onBack).heightIn(min = MapleDimens.InlineButtonHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, Modifier.size(MapleDimens.ButtonIconSize), tint = colors.primary)
                Text(stringResource(when (token.section) {
                    SlashSection.Skill -> R.string.maple_slash_skill
                    SlashSection.Mcp -> R.string.maple_slash_mcp
                    SlashSection.Tool -> R.string.maple_slash_tools
                    SlashSection.Reference -> R.string.maple_slash_reference
                    SlashSection.Quick -> R.string.maple_slash_quick
                }), color = colors.primary,
                    style = MiuixTheme.textStyles.footnote1, modifier = Modifier.padding(start = MapleDimens.IconEndPadding))
            }
        }
        if (items.isEmpty()) {
            val hint = when {
                loading -> R.string.maple_state_loading
                state.image && token.section != SlashSection.Quick -> R.string.maple_slash_image_only
                token.query.isNotEmpty() -> R.string.maple_slash_missing
                token.section == SlashSection.Reference -> R.string.maple_slash_no_others
                token.section == SlashSection.Skill -> R.string.maple_slash_no_skills
                token.section == SlashSection.Mcp -> R.string.maple_slash_no_mcp
                token.section == SlashSection.Quick -> R.string.maple_slash_no_quick
                else -> R.string.maple_slash_missing
            }
            if (loading) MapleLoadingState(stringResource(hint))
            else Text(stringResource(hint), color = colors.onSurfaceVariantSummary,
                modifier = Modifier.padding(MapleDimens.PageHorizontal), style = MiuixTheme.textStyles.footnote1)
        } else {
            MapleCrossfade(state = token.section to items, contentKey = { it.first }, modifier = Modifier.weight(1f, fill = false)) { (section, rows) ->
                val scroll = if (section == token.section) list else rememberLazyListState()
                LazyColumn(state = scroll, modifier = Modifier.fillMaxWidth()) {
                    itemsIndexed(rows, key = { _, item -> item.key }) { index, item ->
                        SlashRow(item, selected == index, Modifier) { choose(item) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SlashRow(item: SlashItem, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val colors = MiuixTheme.colorScheme
    val highlight by androidx.compose.animation.animateColorAsState(
        if (selected && item.enabled) colors.primary.copy(alpha = 0.10f) else colors.primary.copy(alpha = 0f),
        animationSpec = MapleMotion.fast(), label = "slash_highlight",
    )
    Row(
        modifier.fillMaxWidth().height(MapleDimens.CommandRowHeight)
            .clip(RoundedCornerShape(MapleDimens.GroupSpacing)).background(highlight)
            .maplePressScale(interaction).clickable(interactionSource = interaction, indication = null,
                enabled = item.enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = MapleDimens.PageHorizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ink = if (item.enabled) colors.onSurface else colors.disabledOnSecondaryVariant
        Icon(item.icon, null, Modifier.size(MapleDimens.ButtonIconSize), tint = if (selected) colors.primary else ink)
        Spacer(Modifier.width(MapleDimens.IconEndPadding))
        Text(item.title, color = ink, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MiuixTheme.textStyles.body2)
        if (item.section == null) {
            Text(item.detail, color = colors.onSurfaceVariantSummary, maxLines = 1,
                modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
                overflow = TextOverflow.Ellipsis, style = MiuixTheme.textStyles.footnote1)
        }
        if (item.action is SlashAction.Browse) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(MapleDimens.ButtonIconSize),
                tint = colors.onSurfaceVariantActions)
        }
    }
}
