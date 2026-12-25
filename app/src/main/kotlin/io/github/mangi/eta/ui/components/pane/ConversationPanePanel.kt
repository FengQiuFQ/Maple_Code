package io.github.mangi.eta.ui.components.pane

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.ClipData
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.data.repository.ConversationGroup
import io.github.mangi.eta.data.repository.ConversationGroupRepository
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.screens.groups.ConversationGroupPickerSheet
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.plugin.PluginDrawerFeedStatus
import io.github.mangi.eta.ui.components.plugin.PluginDrawerFeeds
import io.github.mangi.eta.ui.components.plugin.PluginDrawerSessionBadge
import io.github.mangi.eta.ui.components.plugin.PluginDrawerShortcuts
import io.github.mangi.eta.ui.components.plugin.PluginSessionActionHost
import io.github.mangi.eta.ui.components.plugin.pluginLabel
import io.github.mangi.eta.ui.components.plugin.pluginTargetIcon
import io.github.mangi.eta.ui.components.plugin.rememberPluginDrawerFeeds
import kotlinx.coroutines.launch
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassPopupSizing
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.glassPopupAnchorContent
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import io.github.mangi.eta.ui.components.CharacterAvatar
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.captureGlassBackdrop
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.label
import io.github.mangi.eta.ui.components.rememberGlassBackdrop
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.rememberRigidMotionBackdrop
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import java.util.Calendar
import java.util.TimeZone

@Stable
private class PaneBarInsets {
    var top by mutableStateOf(0.dp)
    var bottom by mutableStateOf(0.dp)
}

private class ConversationRowAnchor {
    var coordinates: LayoutCoordinates? = null

    fun bounds(): Rect = coordinates?.takeIf { it.isAttached }?.boundsInWindow() ?: Rect.Zero
}

private enum class ConversationPaneContentType {
    Workbench,
    GroupFilter,
    Empty,
    Section,
    Conversation,
}

@Composable
internal fun ConversationPanePanel(
    state: ConversationPaneUiState,
    width: Dp,
    listState: LazyListState,
    isRevealed: () -> Boolean,
    activeModelLabel: String?,
    hasPermissionAttention: Boolean,
    onSearchChange: (String) -> Unit,
    onNewConversation: () -> Unit,
    onConversationSelected: (String) -> Unit,
    onConversationTogglePin: (ConversationSummaryUi) -> Unit,
    onConversationRename: (ConversationSummaryUi) -> Unit,
    onConversationExport: (ConversationSummaryUi) -> Unit,
    onConversationBranch: (ConversationSummaryUi) -> Unit = {},
    onConversationDelete: (ConversationSummaryUi) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModelProviders: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenScheduledTasks: () -> Unit = {},
    onOpenCharacters: () -> Unit,
    onOpenPermissions: () -> Unit,
    modifier: Modifier = Modifier,
    onConversationReference: (ConversationSummaryUi) -> Unit = {},
    onConversationDragStart: () -> Unit = {},
    onOpenConversationGroups: () -> Unit = {},
) {
    // state.conversations 已由 AgentAppState 按标题、预览与消息内容过滤；分组筛选在此基础上再过滤。
    val query = state.searchQuery.trim()
    val isSearching = query.isNotBlank()
    val groupsState by ConversationGroupRepository.state.collectAsStateWithLifecycle()
    val pluginFeeds = rememberPluginDrawerFeeds(isRevealed)
    val groupFilter = groupsState.filter
    val visibleConversations = remember(state.conversations, groupFilter, groupsState.assignments) {
        if (groupFilter == null) state.conversations
        else state.conversations.filter { groupsState.assignments[it.id] == groupFilter }
    }
    val groups = remember(visibleConversations) { visibleConversations.groupForDrawer() }
    // “移到分组”面板当前处理的会话。
    var movingConversationId by remember { mutableStateOf<String?>(null) }
    val containerColor = conversationPaneContainerColor()
    // 侧栏根节点与列表容器各铺一层 containerColor；主题壁纸下它们半透明，取样底图也叠上这两层，
    // 顶栏、底栏和按钮玻璃模糊出的颜色才与侧栏露出的背景一致。侧栏在静止的壁纸上滑动，
    // 取样层按侧栏提供的平移量逐帧重录（LocalGlassSourceShift），壁纸始终按当前位置对齐。
    val paneVeil = remember(containerColor) { containerColor.compositeOver(containerColor) }
    val paneBackdrop = rememberGlassBackdrop(
        containerColor = containerColor,
        wallpaperVeil = paneVeil,
    )
    // 侧栏里的玻璃与取样内容一起随侧栏移动，开合过程中玻璃自身不逐帧重画，跟着重录的取样层更新。
    val paneGlass = rememberRigidMotionBackdrop(paneBackdrop)
    val barInsets = remember { PaneBarInsets() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) keyboard?.hide()
    }
    // 取样层常驻：收起时侧栏在可视区外不会被绘制；开合起点不再增删取样节点、整段重录列表。
    val bodyCaptureModifier = Modifier.captureGlassBackdrop(paneBackdrop)
    val listScrollModifier = Modifier
        .scrollEndHaptic()
        .overScrollVertical()
    val flingBehavior = androidx.compose.foundation.gestures.ScrollableDefaults.flingBehavior()
    // 顶栏、底栏没有模糊可用（关闭了渐进模糊或系统不支持）、侧栏底色又是半透明（主题壁纸）时，
    // 列表在两条栏下方渐隐，字标、搜索框和按钮下面不透出会话标题。
    val fadeUnderBars = containerColor.alpha < 1f &&
        (paneBackdrop == null || !LocalAppearanceSettings.current.progressiveBlurEnabled)
    val barFadeModifier = if (fadeUnderBars) {
        Modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val top = barInsets.top.toPx()
                if (top > 0f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to Color.Black,
                            startY = top * 0.6f,
                            endY = top,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
                val bottom = barInsets.bottom.toPx()
                if (bottom > 0f) {
                    drawRect(
                        brush = Brush.verticalGradient(
                            0f to Color.Black,
                            1f to Color.Transparent,
                            startY = size.height - bottom,
                            endY = size.height - bottom * 0.4f,
                        ),
                        blendMode = BlendMode.DstIn,
                    )
                }
            }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .background(containerColor),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // 测量顶栏与底栏真实高度（含安全区与 IME），同步给滚动画布的 contentPadding，
            // 使列表自然穿梭于顶底浮层之下并分别被各自 backdrop 采样，同时避免 Subcompose 重组开销。
            Layout(
                modifier = Modifier.fillMaxSize(),
                content = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(containerColor)
                            .then(bodyCaptureModifier),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .then(barFadeModifier)
                                .clipToBounds()
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                                )
                                .then(listScrollModifier),
                            contentPadding = PaddingValues(
                                top = barInsets.top + 10.dp,
                                bottom = barInsets.bottom + 10.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(ConversationPanelMetrics.RowGap),
                            flingBehavior = flingBehavior,
                            overscrollEffect = null,
                        ) {
                            if (!isSearching) {
                                item(key = "pane_workbench", contentType = ConversationPaneContentType.Workbench) {
                                    Column {
                                        PaneWorkbenchSection(
                                            activeModelLabel = activeModelLabel,
                                            onOpenModelProviders = onOpenModelProviders,
                                            onOpenCharacters = onOpenCharacters,
                                            onOpenTools = onOpenTools,
                                            onOpenSkills = onOpenSkills,
                                            onOpenScheduledTasks = onOpenScheduledTasks,
                                        )
                                        PluginDrawerShortcuts()
                                        PluginDrawerFeedStatus(pluginFeeds)
                                    }
                                }
                            }

                            if (groupsState.groups.isNotEmpty()) {
                                item(key = "pane_group_filter", contentType = ConversationPaneContentType.GroupFilter) {
                                    PaneGroupFilterStrip(
                                        groups = groupsState.groups,
                                        selectedGroupId = groupFilter,
                                        onSelect = ConversationGroupRepository::setFilter,
                                        onManage = onOpenConversationGroups,
                                    )
                                }
                            }

                            if (visibleConversations.isEmpty()) {
                                item(key = "pane_empty_conversations", contentType = ConversationPaneContentType.Empty) {
                                    EmptyConversations(
                                        isSearching = isSearching,
                                        groupFiltered = groupFilter != null && state.conversations.isNotEmpty(),
                                    )
                                }
                            } else {
                                groups.forEachIndexed { groupIndex, group ->
                                    item(key = "section-${group.section}", contentType = ConversationPaneContentType.Section) {
                                        ConversationSectionHeader(
                                            group = group,
                                            isFirstSection = groupIndex == 0,
                                            hasWorkbenchAbove = !isSearching,
                                        )
                                    }
                                    items(
                                        items = group.items,
                                        key = { it.id },
                                        contentType = { ConversationPaneContentType.Conversation },
                                    ) { conversation ->
                                        ConversationHistoryRow(
                                            conversation = conversation,
                                            selected = conversation.id == state.selectedConversationId,
                                            backdrop = paneGlass,
                                            pluginFeeds = pluginFeeds,
                                            onClick = { onConversationSelected(conversation.id) },
                                            onTogglePin = { onConversationTogglePin(conversation) },
                                            onRename = { onConversationRename(conversation) },
                                            onExport = { onConversationExport(conversation) },
                                            onBranch = { onConversationBranch(conversation) },
                                            onDelete = { onConversationDelete(conversation) },
                                            onReference = { onConversationReference(conversation) },
                                            onDragStart = onConversationDragStart,
                                            groupName = if (groupFilter == null) groupsState.groupOf(conversation.id)?.name else null,
                                            onMoveToGroup = { movingConversationId = conversation.id },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    ConversationPaneTopBar(
                        containerColor = containerColor,
                        backdrop = paneGlass,
                        isRevealed = isRevealed,
                        onNewConversation = onNewConversation,
                    )
                    ConversationPaneBottomDock(
                        query = state.searchQuery,
                        isRevealed = isRevealed,
                        hasPermissionAttention = hasPermissionAttention,
                        containerColor = containerColor,
                        backdrop = paneGlass,
                        onSearchChange = onSearchChange,
                        onOpenPermissions = onOpenPermissions,
                        onOpenSettings = onOpenSettings,
                    )
                },
            ) { measurables, constraints ->
                val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
                val topBar = measurables[1].measure(looseConstraints)
                val bottomDock = measurables[2].measure(looseConstraints)
                val topDp = topBar.height.toDp()
                val bottomDp = bottomDock.height.toDp()
                if (barInsets.top != topDp) barInsets.top = topDp
                if (barInsets.bottom != bottomDp) barInsets.bottom = bottomDp
                val body = measurables[0].measure(constraints)
                layout(constraints.maxWidth, constraints.maxHeight) {
                    body.placeRelative(0, 0)
                    topBar.placeRelative(0, 0)
                    bottomDock.placeRelative(0, constraints.maxHeight - bottomDock.height)
                }
            }

            ConversationGroupPickerSheet(
                conversationId = movingConversationId,
                onDismiss = { movingConversationId = null },
            )

            // 侧栏物理右侧细微收边，保证浅/深/纯黑模式下与右侧聊天舞台始终保持利落边界。
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(0.5.dp)
                    .background(conversationPaneEdgeBorderColor()),
            )
        }
    }
}

private data class WorkbenchEntry(
    val icon: ImageVector,
    val title: String,
    val trailingValue: String? = null,
    val onClick: () -> Unit,
)

@Composable
private fun PaneWorkbenchSection(
    activeModelLabel: String?,
    onOpenModelProviders: () -> Unit,
    onOpenCharacters: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenScheduledTasks: () -> Unit = {},
) {
    val modelSummary = activeModelLabel?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.conversation_model_unconfigured)
    val entries = listOf(
        WorkbenchEntry(
            icon = MapleIcons.Processor,
            title = stringResource(R.string.conversation_dock_models),
            trailingValue = modelSummary,
            onClick = onOpenModelProviders,
        ),
        WorkbenchEntry(
            icon = MapleIcons.Contacts,
            title = stringResource(R.string.conversation_dock_characters),
            onClick = onOpenCharacters,
        ),
        WorkbenchEntry(
            icon = MapleIcons.GridView,
            title = stringResource(R.string.route_tools),
            onClick = onOpenTools,
        ),
        WorkbenchEntry(
            icon = MapleIcons.BookOutline,
            title = stringResource(R.string.route_skills),
            onClick = onOpenSkills,
        ),
        WorkbenchEntry(
            icon = MapleIcons.ClockOutline,
            title = stringResource(R.string.route_scheduled_tasks),
            onClick = onOpenScheduledTasks,
        ),
    )

    val cardColor = conversationPaneCardColor()
    val dividerIndent = ConversationPanelMetrics.WorkbenchRowHorizontalPadding +
        ConversationPanelMetrics.WorkbenchIconSize +
        ConversationPanelMetrics.WorkbenchIconGap

    val colors = MiuixTheme.colorScheme
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConversationPanelMetrics.PaneHorizontalPadding),
        colors = CardDefaults.defaultColors(color = cardColor),
    ) {
        entries.forEachIndexed { index, entry ->
            WorkbenchRow(entry = entry)
            if (index < entries.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(
                        start = dividerIndent,
                        end = ConversationPanelMetrics.WorkbenchRowHorizontalPadding,
                    ),
                    thickness = 0.5.dp,
                    color = colors.dividerLine.copy(alpha = 0.45f),
                )
            }
        }
    }
}

/** 侧栏分组筛选：全部、各分组和“管理分组”，横向滑动；选中项用主色胶囊。 */
@Composable
private fun PaneGroupFilterStrip(
    groups: List<ConversationGroup>,
    selectedGroupId: String?,
    onSelect: (String?) -> Unit,
    onManage: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = ConversationPanelMetrics.SectionTopPadding),
        contentPadding = PaddingValues(horizontal = ConversationPanelMetrics.PaneHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "all") {
            PaneGroupChip(
                label = stringResource(R.string.maple_group_all),
                selected = selectedGroupId == null,
                onClick = {
                    haptics.tick()
                    onSelect(null)
                },
            )
        }
        items(groups, key = { it.id }) { group ->
            PaneGroupChip(
                label = group.name,
                selected = selectedGroupId == group.id,
                onClick = {
                    haptics.tick()
                    onSelect(group.id)
                },
            )
        }
        item(key = "manage") {
            PaneGroupChip(
                label = stringResource(R.string.maple_group_manage),
                selected = false,
                onClick = {
                    haptics.click()
                    onManage()
                },
            )
        }
    }
}

@Composable
private fun PaneGroupChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MiuixTheme.colorScheme
    val container by animateColorAsState(
        targetValue = if (selected) colors.primary else conversationPaneCardColor(),
        animationSpec = MapleMotion.fast(),
        label = "pane_group_chip",
    )
    val content by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurface,
        animationSpec = MapleMotion.fast(),
        label = "pane_group_chip_content",
    )
    val interactions = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .maplePressScale(interactions)
            .squircleSurface(color = container, cornerRadius = 16.dp)
            .clickable(
                interactionSource = interactions,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = content,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 160.dp),
        )
    }
}

@Composable
private fun WorkbenchRow(entry: WorkbenchEntry) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = ConversationPanelMetrics.WorkbenchRowMinHeight)
            .clickable(role = Role.Button, onClick = entry.onClick)
            .padding(
                horizontal = ConversationPanelMetrics.WorkbenchRowHorizontalPadding,
                vertical = 11.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = entry.icon,
            contentDescription = null,
            modifier = Modifier.size(ConversationPanelMetrics.WorkbenchIconSize),
            tint = colors.onSurface.copy(alpha = 0.85f),
        )
        Spacer(Modifier.width(ConversationPanelMetrics.WorkbenchIconGap))
        Text(
            text = entry.title,
            style = MiuixTheme.textStyles.body1.copy(fontSize = 15.sp),
            color = colors.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!entry.trailingValue.isNullOrEmpty()) {
            Text(
                text = entry.trailingValue,
                style = MiuixTheme.textStyles.footnote1,
                color = colors.onSurfaceVariantSummary,
                modifier = Modifier
                    .widthIn(max = 136.dp)
                    .padding(start = 8.dp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = MapleIcons.ChevronForward,
            contentDescription = null,
            modifier = Modifier
                .padding(start = 4.dp)
                .size(15.dp),
            tint = colors.onSurfaceVariantActions,
        )
    }
}

@Composable
private fun ConversationSectionHeader(
    group: ConversationDrawerGroup,
    isFirstSection: Boolean,
    hasWorkbenchAbove: Boolean,
) {
    val label = group.localizedLabel()
    val topPadding = when {
        isFirstSection && hasWorkbenchAbove -> ConversationPanelMetrics.FirstSectionTopPadding
        isFirstSection -> 8.dp
        else -> ConversationPanelMetrics.SectionTopPadding
    }
    val horizontalInset = ConversationPanelMetrics.PaneHorizontalPadding +
        ConversationPanelMetrics.RowHorizontalPadding

    Text(
        text = label,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.Medium,
        color = MiuixTheme.colorScheme.onBackgroundVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = horizontalInset,
                top = topPadding,
                end = horizontalInset,
                bottom = ConversationPanelMetrics.SectionBottomPadding,
            )
            .semantics { heading() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationHistoryRow(
    conversation: ConversationSummaryUi,
    selected: Boolean,
    backdrop: Backdrop?,
    pluginFeeds: PluginDrawerFeeds,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onBranch: () -> Unit,
    onDelete: () -> Unit,
    onReference: () -> Unit = {},
    onDragStart: () -> Unit = {},
    groupName: String? = null,
    onMoveToGroup: () -> Unit = {},
) {
    var showActionMenu by remember { mutableStateOf(false) }
    var rowBounds by remember { mutableStateOf(Rect.Zero) }
    val rowAnchor = remember { ConversationRowAnchor() }
    val hapticFeedback = LocalHapticFeedback.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val moreAnchor = rememberGlassPopupAnchor()
    val colors = MiuixTheme.colorScheme
    val isDark = colors.surface.luminance() < 0.5f

    val rowBackground = if (selected) {
        colors.tertiaryContainer.copy(alpha = if (isDark) 0.72f else 0.90f)
    } else {
        Color.Transparent
    }
    val rowModifier = Modifier.squircleSurface(
        color = rowBackground,
        cornerRadius = ConversationPanelMetrics.RowCornerRadius,
    )

    val titleColor = colors.onSurface
    val summaryColor = colors.onSurfaceVariantSummary
    val accentColor = colors.primary
    val avatarBorderColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }
    // 长按后继续拖动：收起菜单和侧栏，把会话拖进聊天区插入引用；长按不动仍弹菜单。
    val dragState = LocalConversationDragState.current
    val dragItem by rememberUpdatedState(
        ConversationDragItem(conversation.id, conversation.title.ifBlank { conversation.preview }),
    )
    val currentDragStart by rememberUpdatedState(onDragStart)
    val dragModifier = if (dragState != null) {
        Modifier.conversationDragSource(
            coordinates = { rowAnchor.coordinates },
            onDragStart = { position ->
                showActionMenu = false
                dragState.start(dragItem, position)
                currentDragStart()
            },
            onDrag = dragState::move,
            onDragEnd = { if (dragState.end()) haptics.confirm() },
            onDragCancel = dragState::cancel,
        )
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ConversationPanelMetrics.PaneHorizontalPadding),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ConversationPanelMetrics.RowMinHeight)
                .onGloballyPositioned {
                    rowAnchor.coordinates = it
                    // 普通滚动只保存坐标；只有已展开的行菜单才需要向组合发布窗口锚点。
                    if (showActionMenu && !selected) rowBounds = rowAnchor.bounds()
                }
                .then(dragModifier)
                .then(rowModifier)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (!selected) rowBounds = rowAnchor.bounds()
                        showActionMenu = true
                    },
                )
                .padding(
                    start = ConversationPanelMetrics.RowHorizontalPadding,
                    end = if (selected) 8.dp else ConversationPanelMetrics.RowHorizontalPadding,
                    top = ConversationPanelMetrics.RowVerticalPadding,
                    bottom = ConversationPanelMetrics.RowVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (conversation.characterName != null) {
                CharacterAvatar(
                    name = conversation.characterName,
                    avatarPath = conversation.characterAvatarPath,
                    size = ConversationPanelMetrics.CharacterAvatarSize,
                    shape = CircleShape,
                    borderWidth = 0.5.dp,
                    borderColor = avatarBorderColor,
                )
                Spacer(Modifier.width(ConversationPanelMetrics.CharacterAvatarGap))
            }

            Column(modifier = Modifier.weight(1f)) {
                val title = conversation.title.ifBlank { conversation.preview }
                Text(
                    text = title,
                    color = titleColor,
                    style = MiuixTheme.textStyles.body1.copy(fontSize = 15.sp),
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 标题与角色名相同（如尚未发起首轮对话的角色会话）时不再重复第二行。
                conversation.characterName?.takeIf { it != title }?.let { name ->
                    Text(
                        text = name,
                        style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                        color = summaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                groupName?.let { name ->
                    Text(
                        text = name,
                        style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                        color = summaryColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                conversation.runStatus?.let { status ->
                    Text(
                        text = status,
                        style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            PluginDrawerSessionBadge(sessionId = conversation.id, feeds = pluginFeeds)
            if (conversation.isActiveRun) {
                Box(
                    modifier = Modifier
                        .padding(start = ConversationPanelMetrics.ActiveDotGap)
                        .size(ConversationPanelMetrics.ActiveDotSize)
                        .clip(CircleShape)
                        .background(accentColor),
                )
            } else if (conversation.isPinned) {
                Icon(
                    imageVector = MapleIcons.Pin,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(start = 6.dp)
                        .size(16.dp),
                    tint = summaryColor.copy(alpha = 0.72f),
                )
            }

            if (selected) {
                val moreLabel = stringResource(R.string.action_more)
                Box(
                    modifier = Modifier
                        .padding(start = 4.dp)
                        .glassPopupAnchor(
                            anchor = moreAnchor,
                            cornerRadius = 14.dp,
                        )
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = moreLabel,
                        ) {
                            showActionMenu = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = MapleIcons.More,
                        contentDescription = moreLabel,
                        modifier = Modifier
                            .size(20.dp)
                            .glassPopupAnchorContent(moreAnchor),
                        tint = summaryColor,
                    )
                }
            }
        }

        // 将选中指示条放在左内边距留白区，普通与角色会话共用同一套选中反馈语言与左对齐节奏。
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 5.5.dp)
                    .width(2.5.dp)
                    .height(16.dp)
                    .clip(CircleShape)
                    .background(accentColor),
            )
        }

        val pinText = stringResource(
            if (conversation.isPinned) {
                R.string.action_unpin_conversation
            } else {
                R.string.action_pin_conversation
            },
        )
        val renameText = stringResource(R.string.action_rename)
        val exportText = stringResource(R.string.action_export)
        val copyIdText = stringResource(R.string.maple_chat_copy_conversation_id)
        val branchText = stringResource(R.string.maple_chat_branch_conversation)
        val referenceText = stringResource(R.string.maple_conv_insert_reference)
        val moveToGroupText = stringResource(R.string.maple_group_move)
        val deleteText = stringResource(R.string.action_delete)
        val overlayBackdrop = currentGlassOverlayBackdrop() ?: backdrop
        PluginSessionActionHost(conversation.id, composerAvailable = selected) { pluginActions, pluginBusy, openPlugin ->
            val menuContent: @Composable ColumnScope.() -> Unit = {
                GlassPopupItem(
                    text = pinText,
                    icon = MapleIcons.Pin,
                    onClick = {
                        showActionMenu = false
                        onTogglePin()
                    },
                )
                GlassPopupItem(
                    text = renameText,
                    icon = MapleIcons.Edit,
                    onClick = {
                        showActionMenu = false
                        onRename()
                    },
                )
                GlassPopupItem(
                    text = exportText,
                    icon = MapleIcons.Download,
                    onClick = {
                        showActionMenu = false
                        onExport()
                    },
                )
                GlassPopupItem(
                    text = copyIdText,
                    icon = MapleIcons.Copy,
                    onClick = {
                        showActionMenu = false
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(copyIdText, conversation.id)))
                            haptics.confirm()
                        }
                    },
                )
                GlassPopupItem(
                    text = moveToGroupText,
                    icon = MapleIcons.FolderOutline,
                    onClick = {
                        showActionMenu = false
                        onMoveToGroup()
                    },
                )
                if (dragState != null) {
                    GlassPopupItem(
                        text = referenceText,
                        icon = MapleIcons.Link,
                        onClick = {
                            showActionMenu = false
                            onReference()
                        },
                    )
                }
                GlassPopupItem(
                    text = branchText,
                    icon = io.github.mangi.eta.ui.components.chat.ChatActionIcons.Branch,
                    enabled = !conversation.isActiveRun,
                    onClick = {
                        showActionMenu = false
                        onBranch()
                    },
                )
                pluginActions.forEach { target ->
                    GlassPopupItem(
                        text = stringResource(R.string.maple_plugin_chat_action_label, pluginLabel(target.item), target.entry.title),
                        icon = pluginTargetIcon(target) ?: Icons.Rounded.Extension,
                        enabled = !pluginBusy,
                        onClick = {
                            showActionMenu = false
                            openPlugin(target)
                        },
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.padding(
                        horizontal = GlassPopupDefaults.DividerPaddingHorizontal,
                        vertical = GlassPopupDefaults.DividerPaddingVertical,
                    ),
                    thickness = GlassPopupDefaults.DividerThickness,
                )
                GlassPopupItem(
                    text = deleteText,
                    icon = MapleIcons.Delete,
                    contentColor = MiuixTheme.colorScheme.error,
                    onClick = {
                        showActionMenu = false
                        onDelete()
                    },
                )
            }
            TopLayer {
                if (selected) {
                    GlassTransformPopup(
                        show = showActionMenu,
                        onDismissRequest = { showActionMenu = false },
                        anchor = moreAnchor,
                        backdrop = overlayBackdrop,
                        sizing = GlassPopupSizing(maxHeight = Dp.Infinity),
                        anchorContent = {
                            Icon(
                                imageVector = MapleIcons.More,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = summaryColor,
                            )
                        },
                        // MIUIX probes only eight direct children; measure all actions as one column.
                        content = { Column(Modifier.fillMaxWidth()) { menuContent() } },
                    )
                } else {
                    GlassPopup(
                        show = showActionMenu,
                        onDismissRequest = { showActionMenu = false },
                        anchorBounds = rowBounds,
                        backdrop = overlayBackdrop,
                        sizing = GlassPopupSizing(maxHeight = Dp.Infinity),
                        // MIUIX probes only eight direct children; measure all actions as one column.
                        content = { Column(Modifier.fillMaxWidth()) { menuContent() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyConversations(isSearching: Boolean, groupFiltered: Boolean = false) {
    val primaryTextColor = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val badgeBg = conversationPaneCardColor()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                horizontal = ConversationPanelMetrics.PaneHorizontalPadding + 12.dp,
                vertical = ConversationPanelMetrics.EmptyVerticalPadding,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .squircleSurface(color = badgeBg, cornerRadius = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isSearching) MapleIcons.Search else ConversationPaneIcons.BrandMark,
                contentDescription = null,
                modifier = Modifier.size(if (isSearching) 24.dp else 20.dp),
                tint = primaryTextColor.copy(alpha = 0.72f),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(
                when {
                    isSearching -> R.string.conversation_no_results
                    groupFiltered -> R.string.maple_group_filter_empty
                    else -> R.string.conversation_empty
                },
            ),
            color = primaryTextColor,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
        )
        if (!isSearching && !groupFiltered) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.conversation_empty_hint),
                color = primaryTextColor.copy(alpha = 0.75f),
                style = MiuixTheme.textStyles.footnote1.copy(fontSize = 12.sp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

internal data class ConversationDrawerGroup(
    val section: ConversationDrawerSection,
    val items: List<ConversationSummaryUi>,
)

internal sealed interface ConversationDrawerSection {
    data object Pinned : ConversationDrawerSection
    data object Today : ConversationDrawerSection
    data class Dated(val label: String) : ConversationDrawerSection
}

@Composable
private fun ConversationDrawerGroup.localizedLabel(): String = when (val value = section) {
    ConversationDrawerSection.Pinned -> stringResource(R.string.conversation_section_pinned)
    ConversationDrawerSection.Today -> stringResource(R.string.conversation_section_today)
    is ConversationDrawerSection.Dated -> value.label
}

internal fun List<ConversationSummaryUi>.groupForDrawer(
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
): List<ConversationDrawerGroup> {
    if (isEmpty()) return emptyList()
    val calendar = Calendar.getInstance(timeZone).apply {
        timeInMillis = nowMillis
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStartMillis = calendar.timeInMillis
    calendar.add(Calendar.DAY_OF_YEAR, 1)
    val tomorrowStartMillis = calendar.timeInMillis
    val groups = mutableListOf<ConversationDrawerGroup>()
    var currentSection = first().drawerSection(todayStartMillis, tomorrowStartMillis)
    var currentItems = ArrayList<ConversationSummaryUi>()
    for (conversation in this) {
        val section = conversation.drawerSection(todayStartMillis, tomorrowStartMillis)
        if (section != currentSection) {
            groups += ConversationDrawerGroup(currentSection, currentItems)
            currentSection = section
            currentItems = ArrayList()
        }
        currentItems += conversation
    }
    groups += ConversationDrawerGroup(currentSection, currentItems)
    return groups
}

private fun ConversationSummaryUi.drawerSection(
    todayStartMillis: Long,
    tomorrowStartMillis: Long,
): ConversationDrawerSection = when {
    isPinned -> ConversationDrawerSection.Pinned
    isActiveRun || updatedAtMillis <= 0L ||
        (updatedAtMillis >= todayStartMillis && updatedAtMillis < tomorrowStartMillis) -> ConversationDrawerSection.Today
    else -> ConversationDrawerSection.Dated(timeLabel)
}
