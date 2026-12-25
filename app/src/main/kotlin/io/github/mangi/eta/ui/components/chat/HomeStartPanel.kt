package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.components.maple.MapleBanner
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleWordmark
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.plugin.LocalPluginOpen
import io.github.mangi.eta.ui.components.plugin.LocalPluginSession
import io.github.mangi.eta.ui.components.plugin.PluginChatMark
import io.github.mangi.eta.ui.components.plugin.PluginTarget
import io.github.mangi.eta.ui.components.plugin.pluginChatText
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargetIcon
import io.github.mangi.eta.ui.components.plugin.pluginTargets
import io.github.mangi.eta.ui.model.AgentModelSetupTarget
import io.github.mangi.eta.ui.model.ConversationModeUi
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import io.github.mangi.eta.ui.screens.workspace.WorkspacePickerSheet
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/**
 * 首页起始面板需要、但聊天主体本身不持有的数据：最近对话与只差 Key 的服务商。
 * 由 AgentHomeScreen 提供，空会话页读取；不经过 AgentChatBody 的长参数链。
 */
@Immutable
internal data class HomeStartContext(
    val recentConversations: List<ConversationSummaryUi> = emptyList(),
    val currentConversationId: String? = null,
    val pendingKeyProvider: AgentModelSetupTarget? = null,
    val onOpenConversation: (String) -> Unit = {},
)

internal val LocalHomeStartContext = compositionLocalOf { HomeStartContext() }

internal data class HomeSuggestion(
    val title: String,
    val icon: ImageVector,
    val prompt: String,
    val subtitle: String = prompt,
    val pluginTarget: PluginTarget? = null,
)

private const val RECENT_LIMIT = 3
private const val STARTER_LIMIT = 6

internal fun homeStartSuggestions(
    defaults: List<HomeSuggestion>,
    installed: List<PluginEntry>,
    sessionId: String,
    showDefaults: Boolean,
): List<HomeSuggestion> {
    val builtins = defaults.takeIf { showDefaults }.orEmpty().take(STARTER_LIMIT)
    val starters = pluginTargets(installed, "emptyState.starters", sessionId).take(STARTER_LIMIT - builtins.size)
    return builtins + starters.map { target ->
        HomeSuggestion(
            title = pluginLabel(target.item),
            icon = pluginTargetIcon(target) ?: Icons.Rounded.Extension,
            prompt = "",
            subtitle = pluginChatText(target.item.opt("subtitle")).ifBlank {
                pluginChatText(target.item.opt("description")).ifBlank { target.entry.title }
            },
            pluginTarget = target,
        )
    }
}

internal fun homeStartColumns(availableWidth: Dp, fontScale: Float): Int =
    if (availableWidth >= MapleDimens.HomeActionTwoColumnMinWidth && fontScale <= 1.2f) 2 else 1

/**
 * 空会话首页：左对齐的问候、工作区和单列建议，插件入口单独排在建议下方。
 * 内容不够一屏时整体垂直居中，超过一屏时可以滚动，小屏与横屏都不会被输入框盖住。
 */
@Composable
internal fun HomeStartPanel(
    suggestions: List<HomeSuggestion>,
    showSuggestions: Boolean,
    showModelSetup: Boolean,
    onSuggestionClick: (String) -> Unit,
    onOpenMapleAccount: () -> Unit,
    onOpenModelProviders: () -> Unit,
    modifier: Modifier = Modifier,
    installed: List<PluginEntry> = PluginStore.installed.collectAsStateWithLifecycle().value,
) {
    val context = LocalHomeStartContext.current
    val sessionId = LocalPluginSession.current
    val openPlugin = LocalPluginOpen.current
    val actions = homeStartSuggestions(suggestions, installed, sessionId, showSuggestions && !showModelSetup)
    val pluginActions = actions.filter { it.pluginTarget != null }
    val recent = remember(context.recentConversations, context.currentConversationId) {
        context.recentConversations
            .asSequence()
            .filter { it.id != context.currentConversationId && it.title.isNotBlank() }
            .sortedByDescending { it.updatedAtMillis }
            .take(RECENT_LIMIT)
            .toList()
    }
    BoxWithConstraints(modifier = modifier) {
        val viewport = maxHeight
        val columns = homeStartColumns(maxWidth - MapleDimens.PageHorizontal * 2, LocalDensity.current.fontScale)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewport)
                .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.CardContentPadding),
            verticalArrangement = Arrangement.Center,
        ) {
            MapleBanner(
                wordmark = MapleWordmark.MapleCode,
                maxWidth = MapleDimens.HomeBannerWidth,
                sweep = true,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.ui_how_can_i_help_you_e75391),
                style = MiuixTheme.textStyles.title1.copy(
                    fontSize = 26.sp,
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                ),
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = MapleDimens.GroupSpacing),
            )
            Spacer(modifier = Modifier.height(10.dp))
            WorkspaceChip(modifier = Modifier.padding(horizontal = MapleDimens.PageTopSpacing))
            Spacer(modifier = Modifier.height(20.dp))

            MapleExpand(visible = showModelSetup) {
                AgentModelSetupCard(
                    onOpenMapleAccount = onOpenMapleAccount,
                    onOpenModelProviders = onOpenModelProviders,
                    providerNeedsKey = context.pendingKeyProvider != null,
                    modifier = Modifier.padding(bottom = MapleDimens.GroupSpacing),
                )
            }

            MapleExpand(visible = showSuggestions && !showModelSetup) {
                Column {
                    SectionLabel(stringResource(R.string.maple_home_section_try))
                    Card(modifier = Modifier.padding(bottom = MapleDimens.GroupSpacing)) {
                        suggestions.forEach { item ->
                            BasicComponent(
                                title = item.title,
                                summary = item.prompt,
                                startAction = { SuggestionIcon(item.icon, MiuixTheme.colorScheme.primary,
                                    Modifier.padding(end = MapleDimens.GroupSpacing)) },
                                onClick = rememberHapticClick { onSuggestionClick(item.prompt) },
                            )
                        }
                    }
                }
            }
            MapleExpand(visible = pluginActions.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.padding(bottom = MapleDimens.GroupSpacing),
                    verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing),
                ) {
                    pluginActions.chunked(columns).forEachIndexed { rowIndex, row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing)) {
                            row.forEachIndexed { columnIndex, item ->
                                HomeActionCard(item, rowIndex * columns + columnIndex, Modifier.weight(1f)) {
                                    item.pluginTarget?.let(openPlugin)
                                }
                            }
                            if (row.size < columns) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            MapleExpand(visible = showSuggestions && recent.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                Column {
                    SectionLabel(stringResource(R.string.maple_home_section_recent))
                    Card {
                        recent.forEach { conversation ->
                            BasicComponent(
                                title = conversation.title,
                                summary = listOf(conversation.timeLabel, conversation.preview)
                                    .filter(String::isNotBlank)
                                    .joinToString(" · "),
                                startAction = {
                                    SuggestionIcon(Icons.Rounded.ChatBubbleOutline, MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        Modifier.padding(end = MapleDimens.GroupSpacing))
                                },
                                endActions = {
                                    if (conversation.mode == ConversationModeUi.Chat && conversation.isActiveRun) {
                                        Box(
                                            modifier = Modifier
                                                .size(MapleDimens.PageTopSpacing)
                                                .clip(CircleShape)
                                                .background(MiuixTheme.colorScheme.primary),
                                        )
                                    }
                                },
                                onClick = rememberHapticClick { context.onOpenConversation(conversation.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(bottom = MapleDimens.PageTopSpacing),
    )
}

@Composable
private fun HomeActionCard(item: HomeSuggestion, index: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val tint = when (index % 4) {
        0 -> MapleTone.Positive.color()
        1 -> lerp(colors.primary, colors.error, 0.32f)
        2 -> MapleTone.Warning.color()
        else -> colors.primary
    }
    Card(
        modifier = modifier.heightIn(min = MapleDimens.HomeActionMinHeight),
        cornerRadius = MapleDimens.ButtonCorner,
        insideMargin = PaddingValues(MapleDimens.GroupSpacing),
        colors = CardDefaults.defaultColors(color = lerp(colors.surface, colors.onSurface, 0.035f)),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = rememberHapticClick(onClick),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding), verticalAlignment = Alignment.CenterVertically) {
            val target = item.pluginTarget
            if (target != null && pluginTargetIcon(target) == null) PluginChatMark(target)
            else SuggestionIcon(item.icon, tint)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MapleDimens.PageTopSpacing / 2)) {
                Text(item.title, style = MiuixTheme.textStyles.footnote1, fontWeight = FontWeight.Medium,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle.replace(Regex("\\s+"), " ").trim(), style = MiuixTheme.textStyles.footnote2,
                    color = colors.onSurfaceVariantSummary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SuggestionIcon(icon: ImageVector, tint: Color, modifier: Modifier = Modifier) {
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    Box(
        modifier = modifier
            .size(MapleDimens.InlineButtonHeight)
            .clip(CircleShape)
            .background(tint.copy(alpha = if (isDark) 0.16f else 0.10f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(17.dp),
            tint = tint,
        )
    }
}

/** 当前工作区：点开工作区面板切换文件夹。 */
@Composable
private fun WorkspaceChip(modifier: Modifier = Modifier) {
    val selection by WorkspaceSelectionStore.state.collectAsStateWithLifecycle()
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val label = if (selection.isDefault) {
        stringResource(R.string.maple_home_workspace_default)
    } else {
        selection.current.displayName
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .maplePressScale(interaction)
            .clip(CircleShape)
            .background(MiuixTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.07f else 0.045f))
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = rememberHapticClick { showPicker = true },
            )
            .padding(start = 10.dp, end = MapleDimens.GroupSpacing / 2,
                top = MapleDimens.GroupSpacing / 2, bottom = MapleDimens.GroupSpacing / 2),
    ) {
        Icon(
            imageVector = Icons.Rounded.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(MapleDimens.PluginCapsuleIconSize),
            tint = MiuixTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(MapleDimens.GroupSpacing / 2))
        Text(
            text = stringResource(R.string.maple_home_workspace_label, label),
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
            color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
    WorkspacePickerSheet(show = showPicker, onDismissRequest = { showPicker = false })
}
