package io.github.mangi.eta.ui.components.pane

import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastRoundToInt
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.app.LocalTopLayer
import io.github.mangi.eta.ui.model.ConversationPaneUiState
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.GlassRigidMotionEffect
import io.github.mangi.eta.ui.components.LocalGlassSourceShift
import io.github.mangi.eta.ui.components.TopLayerHost
import io.github.mangi.eta.ui.components.TopLayerState
import io.github.mangi.eta.ui.components.pageContainerColor
import io.github.mangi.eta.ui.components.maple.LocalMapleBannerActive
import androidx.compose.runtime.getValue

private object ConversationPaneMetrics {
    val PaneMaxWidth = 340.dp
    val PaneWidthFraction = 0.84f
    const val ChatScrimAlpha = 0.16f
    const val SettleDampingRatio = 1f
    const val SettleStiffness = 146f
    const val SettleVisibilityThresholdPx = 0.5f
    const val SettlePositionThresholdFraction = 0.5f
}

@Composable
fun ConversationSidePaneScaffold(
    state: ConversationPaneUiState,
    visible: Boolean,
    backHandlerEnabled: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
    onSearchChange: (String) -> Unit,
    onNewConversation: () -> Unit = {},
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
    activeModelLabel: String? = null,
    hasPermissionAttention: Boolean = false,
    onOpenConversationGroups: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    // 直接观察当前场景生命周期状态本身，需在进入 CREATED/STOPPED 时仍能收到变更，故不使用 collectAsStateWithLifecycle。
    val sceneLifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val navigationEventState = rememberNavigationEventState(NavigationEventInfo.None)
    val existingTopLayer = LocalTopLayer.current
    val fallbackTopLayer = if (existingTopLayer == null) remember { TopLayerState() } else null
    val activeTopLayer = existingTopLayer ?: fallbackTopLayer!!

    // 侧栏会话拖进聊天区插入引用：状态在这里持有，侧栏行写入，输入框读取插入请求。
    val dragState = remember { ConversationDragState() }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    CompositionLocalProvider(
        LocalTopLayer provides activeTopLayer,
        LocalConversationDragState provides dragState,
    ) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { overlayOrigin = it.positionInWindow() },
    ) {
        val density = LocalDensity.current
        val paneWidth = minOf(maxWidth * ConversationPaneMetrics.PaneWidthFraction, ConversationPaneMetrics.PaneMaxWidth)
        val paneWidthPx = with(density) { paneWidth.toPx() }
        val anchors = remember(paneWidthPx) {
            DraggableAnchors {
                ConversationPaneAnchor.Closed at 0f
                ConversationPaneAnchor.Open at paneWidthPx
            }
        }
        val paneDragState = remember {
            AnchoredDraggableState(
                initialValue = if (visible) ConversationPaneAnchor.Open else ConversationPaneAnchor.Closed,
                anchors = anchors,
            )
        }
        val settleAnimation = remember {
            spring<Float>(
                dampingRatio = ConversationPaneMetrics.SettleDampingRatio,
                stiffness = ConversationPaneMetrics.SettleStiffness,
                visibilityThreshold = ConversationPaneMetrics.SettleVisibilityThresholdPx,
            )
        }
        val flingBehavior = AnchoredDraggableDefaults.flingBehavior(
            state = paneDragState,
            positionalThreshold = { distance ->
                distance * ConversationPaneMetrics.SettlePositionThresholdFraction
            },
            animationSpec = settleAnimation,
        )
        val currentVisible by rememberUpdatedState(visible)
        val currentOnOpen by rememberUpdatedState(onOpen)
        val currentOnDismiss by rememberUpdatedState(onDismiss)
        val dragInteractions = remember { MutableInteractionSource() }
        val isDragging by dragInteractions.collectIsDraggedAsState()
        val isRevealed by remember(paneDragState) {
            derivedStateOf {
                val offset = paneDragState.offset
                !offset.isNaN() && offset > 0.5f
            }
        }
        // 聊天页是否被侧栏占用：只在侧栏打开或正朝打开方向运动时拦截点按与焦点。收起动画一开始
        // （目标已是 Closed）聊天页就恢复可点，不必等回弹落定才能点开输入框。
        val chatBlocked by remember(paneDragState) {
            derivedStateOf { isRevealed && paneDragState.targetValue == ConversationPaneAnchor.Open }
        }
        // 侧栏按延迟读取的方式拿到展开状态：开合起点不重组整个侧栏，只有用到它的底栏重组。
        val isRevealedProvider = remember(paneDragState) { { isRevealed } }
        // 侧栏展开时聊天页被遮住，页内品牌 Banner 的扫光停下。
        val chatBannerActive = remember(paneDragState) { { !isRevealed } }
        // 侧栏与聊天页都在静止的壁纸上平移：两边的取样层按平移量重录，顶栏、底栏、输入框与按钮玻璃里的
        // 壁纸与露出的壁纸对齐，动画途中和落定后都不错位。
        val glassShift = remember(paneDragState) { { paneDragState.offset } }
        // 拖动或回弹期间侧栏与聊天页整体平移，玻璃不随位置逐帧重画。
        GlassRigidMotionEffect { isDragging || paneDragState.isAnimationRunning }
        val panelListState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val focusManager = LocalFocusManager.current
        val keyboard = LocalSoftwareKeyboardController.current
        val closePane: () -> Unit = {
            focusManager.clearFocus()
            keyboard?.hide()
            if (currentVisible) {
                currentOnDismiss()
            } else {
                scope.launch { paneDragState.animateTo(ConversationPaneAnchor.Closed, settleAnimation) }
            }
        }
        LaunchedEffect(isRevealed) {
            if (isRevealed) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
        }

        SideEffect {
            paneDragState.updateAnchors(anchors)
        }

        LaunchedEffect(visible, paneWidthPx) {
            if (!visible && isRevealed) {
                focusManager.clearFocus()
                keyboard?.hide()
            }
            val target = if (visible) ConversationPaneAnchor.Open else ConversationPaneAnchor.Closed
            if (paneDragState.targetValue != target || paneDragState.settledValue != target) {
                paneDragState.animateTo(target, settleAnimation)
            }
        }

        LaunchedEffect(paneDragState) {
            conversationPaneSettledValues(paneDragState) { isDragging }.collectLatest { settledValue ->
                val settledOpen = settledValue == ConversationPaneAnchor.Open
                if (settledOpen != currentVisible) {
                    if (settledOpen) {
                        currentOnOpen()
                    } else {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        currentOnDismiss()
                    }
                }
            }
        }

        // NavDisplay 的退出条目在转场期间仍会保留组合；仅允许已稳定显示的首页
        // 处理侧栏返回，避免它抢先消费二级页面的第一次返回事件。
        NavigationBackHandler(
            state = navigationEventState,
            isBackEnabled = isRevealed &&
                backHandlerEnabled &&
                sceneLifecycleState == Lifecycle.State.RESUMED,
            onBackCompleted = closePane,
        )

        Box(
            modifier = Modifier.fillMaxSize()
                .clipToBounds()
                .background(pageContainerColor(conversationPaneContainerColor()))
                // 手势由共同容器拥有，侧栏和聊天舞台均可拖动；子级先处理滚动与选择。
                .anchoredDraggable(
                    state = paneDragState,
                    reverseDirection = false,
                    orientation = Orientation.Horizontal,
                    enabled = backHandlerEnabled && sceneLifecycleState == Lifecycle.State.RESUMED,
                    flingBehavior = flingBehavior,
                    interactionSource = dragInteractions,
                ),
            contentAlignment = AbsoluteAlignment.TopLeft,
        ) {
            // 两个槽位并排测量和放置，由同一位移推移；不在聊天内容下面叠放侧栏。
            // 侧栏保留组合，避免每次起手重新创建列表和搜索框。
            // 侧栏与聊天页同一个平移量：两边页内的玻璃取样层都按它重录（见 LocalGlassSourceShift）。
            CompositionLocalProvider(LocalGlassSourceShift provides glassShift) {
                Layout(
                    modifier = Modifier.fillMaxSize(),
                    content = {
                        // 语义与焦点的开关放在外层容器上：开合时只改这一层，侧栏本身的参数不变、跳过重组。
                        Box(
                            modifier = Modifier
                                .focusProperties { onEnter = { if (!isRevealed) cancelFocusChange() } }
                                .focusGroup()
                                .then(if (!isRevealed) Modifier.clearAndSetSemantics {} else Modifier),
                        ) {
                            ConversationPanePanel(
                                state = state,
                                width = paneWidth,
                                listState = panelListState,
                                isRevealed = isRevealedProvider,
                                activeModelLabel = activeModelLabel,
                                hasPermissionAttention = hasPermissionAttention,
                                onSearchChange = onSearchChange,
                                onNewConversation = onNewConversation,
                                onConversationSelected = onConversationSelected,
                                onConversationTogglePin = onConversationTogglePin,
                                onConversationRename = onConversationRename,
                                onConversationExport = onConversationExport,
                                onConversationBranch = onConversationBranch,
                                onConversationDelete = onConversationDelete,
                                onOpenSettings = onOpenSettings,
                                onOpenModelProviders = onOpenModelProviders,
                                onOpenTools = onOpenTools,
                                onOpenSkills = onOpenSkills,
                                onOpenScheduledTasks = onOpenScheduledTasks,
                                onOpenCharacters = onOpenCharacters,
                                onOpenPermissions = onOpenPermissions,
                                onConversationReference = { conversation ->
                                    closePane()
                                    dragState.insert(conversation.id)
                                },
                                onConversationDragStart = closePane,
                                onOpenConversationGroups = onOpenConversationGroups,
                            )
                        }
                        Box(
                            modifier = Modifier.fillMaxSize()
                                .background(MiuixTheme.colorScheme.background)
                                .onGloballyPositioned { dragState.targetBounds = it.windowBoundsOrZero() },
                        ) {
                            Box(
                                modifier = Modifier
                                    .focusProperties {
                                        onEnter = { if (chatBlocked) cancelFocusChange() }
                                    }
                                    .focusGroup()
                                    .then(if (chatBlocked) Modifier.clearAndSetSemantics {} else Modifier),
                            ) {
                                CompositionLocalProvider(LocalMapleBannerActive provides chatBannerActive) {
                                    content()
                                }
                            }
                            // 遮罩单独一层，只改图层透明度：开合时不重录聊天页的绘制内容。
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        alpha = conversationPaneMotion(paneDragState.offset, paneWidthPx).progress
                                    }
                                    .background(Color.Black.copy(alpha = ConversationPaneMetrics.ChatScrimAlpha)),
                            )
                            if (chatBlocked) {
                                Box(
                                    modifier = Modifier.fillMaxSize().clickable(
                                        interactionSource = null,
                                        indication = null,
                                        onClickLabel = stringResource(R.string.action_close),
                                        onClick = closePane,
                                    ),
                                )
                            }
                        }
                    },
                ) { measurables, constraints ->
                    val panel = measurables[0].measure(
                        Constraints.fixed(paneWidthPx.fastRoundToInt(), constraints.maxHeight),
                    )
                    val page = measurables[1].measure(
                        Constraints.fixed(constraints.maxWidth, constraints.maxHeight),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        // 物理左侧是会话区；不随 RTL 改变两个槽位的关系。
                        // 两个槽的布局位置固定。拖动只改图层平移，不为每个触摸采样重排子树。
                        panel.placeWithLayer(-panel.width, 0) {
                            translationX = conversationPaneMotion(paneDragState.offset, paneWidthPx).foregroundOffset.fastRoundToInt().toFloat()
                        }
                        page.placeWithLayer(0, 0) {
                            translationX = conversationPaneMotion(paneDragState.offset, paneWidthPx).foregroundOffset.fastRoundToInt().toFloat()
                        }
                    }
                }
            }
        }
        ConversationDragOverlay(state = dragState, origin = { overlayOrigin })
        if (fallbackTopLayer != null) {
            TopLayerHost(fallbackTopLayer)
        }
    }
    }
}
