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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.components.maple.MapleBanner
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleWordmark
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.model.AgentModelSetupTarget
import io.github.mangi.eta.ui.model.ConversationModeUi
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import io.github.mangi.eta.ui.screens.workspace.WorkspacePickerSheet
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 首页起始面板需要、但聊天主体本身不持有的数据：最近对话、只差 Key 的服务商与对应动作。
 * 由 AgentHomeScreen 提供，空会话页读取；不经过 AgentChatBody 的长参数链。
 */
@Immutable
internal data class HomeStartContext(
    val recentConversations: List<ConversationSummaryUi> = emptyList(),
    val currentConversationId: String? = null,
    val pendingKeyProvider: AgentModelSetupTarget? = null,
    val onOpenConversation: (String) -> Unit = {},
    val onOpenProvider: (String) -> Unit = {},
)

internal val LocalHomeStartContext = compositionLocalOf { HomeStartContext() }

internal data class HomeSuggestion(
    val title: String,
    val icon: ImageVector,
    val prompt: String,
)

private const val RECENT_LIMIT = 3
private val HomeBannerWidth = 220.dp

/**
 * 空会话首页：左对齐的问候、工作区入口、快速开始与最近对话，参照编码助手首页的信息结构，
 * 行与卡片全部是 MIUIX 组件，和设置页同一套排版。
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
) {
    val context = LocalHomeStartContext.current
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewport)
                .padding(horizontal = MapleDimens.PageHorizontal, vertical = 16.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            // 品牌字标：位图左侧自带约 5% 留白，宽 220dp 时字形左缘正好与下方问候语对齐；
            // 下方留白同样来自位图本身，所以与问候语之间只留很小的间距。
            // 揭幕后循环扫光；侧栏展开遮住聊天页时停下（见 LocalMapleBannerActive）。
            MapleBanner(
                wordmark = MapleWordmark.MapleCode,
                maxWidth = HomeBannerWidth,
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
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            WorkspaceChip(modifier = Modifier.padding(horizontal = 8.dp))
            Spacer(modifier = Modifier.height(20.dp))

            MapleExpand(visible = showModelSetup) {
                AgentModelSetupCard(
                    onOpenMapleAccount = onOpenMapleAccount,
                    onOpenModelProviders = onOpenModelProviders,
                    pendingKeyProvider = context.pendingKeyProvider,
                    onOpenProvider = context.onOpenProvider,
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
                                startAction = { SuggestionIcon(item.icon) },
                                onClick = rememberHapticClick { onSuggestionClick(item.prompt) },
                            )
                        }
                    }
                }
            }

            MapleExpand(visible = showSuggestions && recent.isNotEmpty()) {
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
                                    SuggestionIcon(Icons.Rounded.ChatBubbleOutline, quiet = true)
                                },
                                endActions = {
                                    if (conversation.mode == ConversationModeUi.Chat && conversation.isActiveRun) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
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
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun SuggestionIcon(icon: ImageVector, quiet: Boolean = false) {
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val tint = if (quiet) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .padding(end = MapleDimens.IconEndPadding + 4.dp)
            .size(32.dp)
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
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.FolderOpen,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(6.dp))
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

/** 只差 API Key 时的接入引导主体：说清是哪个服务商、哪个模型，按钮直达它的设置页。 */
@Composable
internal fun PendingKeySetup(
    target: AgentModelSetupTarget,
    onOpenProvider: (String) -> Unit,
    onOpenMapleAccount: () -> Unit,
    service: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = if (target.modelName.isBlank()) {
                stringResource(R.string.maple_chat_setup_missing_key_no_model, target.providerName)
            } else {
                stringResource(R.string.maple_chat_setup_missing_key, target.providerName, target.modelName)
            },
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
        MaplePrimaryButton(
            text = stringResource(R.string.maple_chat_setup_fill_key),
            onClick = { onOpenProvider(target.providerId) },
            modifier = Modifier.fillMaxWidth(),
        )
        MapleSecondaryButton(
            text = stringResource(R.string.maple_chat_setup_sign_in, service),
            onClick = onOpenMapleAccount,
        )
    }
}
