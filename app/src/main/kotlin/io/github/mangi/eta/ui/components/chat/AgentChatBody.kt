package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastCoerceIn
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.browser.AgentBrowserSession
import io.github.mangi.eta.agent.browser.BrowserSessionSnapshot
import io.github.mangi.eta.ui.components.browser.BrowserCompanionPane
import io.github.mangi.eta.ui.components.browser.ChatBrowserDockStage
import io.github.mangi.eta.ui.layout.DockedConversationPaneMinWidth
import io.github.mangi.eta.ui.layout.MaxChatContentWidth
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding
import io.github.mangi.eta.ui.layout.rememberWindowWidthDp
import io.github.mangi.eta.agent.imagegen.ImageGenToolCatalog
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.state.AgentConversationRevisionReducer
import io.github.mangi.eta.ui.layout.rememberFloatingBottomBarInsets
import io.github.mangi.eta.ui.markdown.StreamingMarkdownStateCache
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentContextUsageUi
import io.github.mangi.eta.ui.model.AgentContextUsageProjector
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.ConversationHistoryLoadState
import io.github.mangi.eta.ui.model.MessageEditUiState
import io.github.mangi.eta.ui.model.PendingFileReferenceUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolSummaryMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.theme.pluginTurnDivider
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.plugin.PluginChatTurnNotes
import io.github.mangi.eta.ui.components.plugin.LocalPluginOverlaySlot
import io.github.mangi.eta.ui.components.plugin.PluginMicroOverlay
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.screens.phone.PhoneSkillDraftCard
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import io.github.mangi.eta.ui.components.SpeechAutoReadAloud
import io.github.mangi.eta.ui.components.FloatingGlassIconButton
import io.github.mangi.eta.ui.components.SpeechPlaybackHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import kotlin.math.exp
import kotlin.math.min
import io.github.mangi.eta.ui.components.CharacterAvatar
import io.github.mangi.eta.ui.components.LocalAgentBrowserSession
import io.github.mangi.eta.ui.components.LocalRoleplayChat
import io.github.mangi.eta.ui.components.captureGlassBackdrop
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.rememberGlassBackdrop
import io.github.mangi.eta.ui.components.rememberRigidMotionBackdrop
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 聊天主体：消息流 + 底部输入框。
 *
 * AI 对话使用正向时间线：第一条消息从对话区顶部开始，后续回复顺序向下追加。
 * 空 assistant 占位不参与布局，避免刚发送时出现一个无内容消息节点。
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AgentChatBody(
    messages: List<AgentChatMessageUi>,
    modelPickerState: AgentModelPickerUiState,
    isCompacting: Boolean,
    isBranching: Boolean,
    input: String,
    isStreaming: Boolean,
    reasoningEffort: ReasoningEffort,
    availableReasoningEfforts: List<ReasoningEffort>,
    pendingImages: List<PendingImageUi>,
    pendingFileReferences: List<PendingFileReferenceUi>,
    queuedMessages: List<QueuedMessageUi> = emptyList(),
    inputSyncVersion: Int = 0,
    focusInputOnSync: Boolean = true,
    messageEdit: MessageEditUiState?,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    onCompactContext: () -> Unit,
    canCompactContext: Boolean,
    onModelSelected: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onInterruptAndSubmit: (String) -> Unit = onSubmit,
    onSteerQueuedMessage: (String) -> Unit = {},
    onRecallQueuedMessage: (String, String) -> Unit = { _, _ -> },
    onRemoveQueuedMessage: (String) -> Unit = {},
    onStop: () -> Unit,
    onAttachImage: (String) -> Unit,
    onRemoveImage: (String) -> Unit,
    onAttachFiles: (List<String>) -> Unit,
    onAttachFolder: (String) -> Unit,
    onAttachFilePath: (String) -> Unit,
    onRemoveFileReference: (String) -> Unit,
    onEditMessage: (String) -> Unit,
    onCancelMessageEdit: () -> Unit,
    onDeleteMessage: (String) -> Unit,
    onRegenerateMessage: (String) -> Unit,
    onBranchMessage: (String) -> Unit,
    onSelectReplyCandidate: (String, Int) -> Unit,
    onSuggestionClick: (String) -> Unit,
    onRunTraceClick: () -> Unit,
    onOpenBrowser: () -> Unit,
    onBrowserCompanionVisibilityChanged: (Boolean) -> Unit = {},
    hasEarlierMessages: Boolean = false,
    messageStartIndex: Int = 0,
    historyLoadState: ConversationHistoryLoadState = ConversationHistoryLoadState.Idle,
    onLoadEarlierMessages: () -> Unit = {},
    onHistoryViewportChanged: (Boolean) -> Unit = {},
    isDrawerOpen: Boolean = false,
    topInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
    ultraMode: Boolean = false,
    onUltraModeChange: (Boolean) -> Unit = {},
    goalMode: AgentGoalModeUi = AgentGoalModeUi(),
    onGoalModeArmedChange: (Boolean) -> Unit = {},
    mapleDiveArmed: Boolean = false,
    onMapleDiveArmedChange: (Boolean) -> Unit = {},
    onDraftGoalMaxContinuationsChange: (Int) -> Unit = {},
    showModelSetup: Boolean = false,
    onOpenMapleAccount: () -> Unit = {},
    onOpenModelProviders: () -> Unit = {},
    conversationId: String? = null,
    onOpenPhoneSkills: () -> Unit = {},
) {
    val visibleMessages = remember(messages, messageEdit?.targetMessageId, messageEdit?.preserveFollowingMessages) {
        AgentConversationRevisionReducer.visibleMessagesForEdit(
            messages = messages,
            targetMessageId = messageEdit?.takeUnless { it.preserveFollowingMessages }?.targetMessageId,
        ).filterNot { message ->
            message is AgentMessageUi && message.content.isBlank()
        }
    }
    val initialScrollIndex = remember {
        visibleMessages.toTimelineEntries().size + if (hasEarlierMessages) 1 else 0
    }
    val scrollState = rememberLazyListState(initialFirstVisibleItemIndex = initialScrollIndex)
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val isKeyboardVisible = imeBottomPx > 0
    val browserSession = LocalAgentBrowserSession.current
    val browserSnapshot = browserSession?.snapshots?.collectAsStateWithLifecycle()?.value
        ?: BrowserSessionSnapshot()
    val contextUsageProjector = remember { AgentContextUsageProjector() }
    val windowWidthDp = rememberWindowWidthDp()
    val isCompanionSupported = windowWidthDp >= DockedConversationPaneMinWidth
    var companionDismissed by rememberSaveable(browserSession.hashCode()) { mutableStateOf(false) }
    var companionHadStreaming by remember(browserSession) { mutableStateOf(isStreaming) }
    var companionActiveInTurn by remember(browserSession) { mutableStateOf(browserSnapshot.isAgentActive) }
    LaunchedEffect(isStreaming) {
        if (isStreaming) {
            companionActiveInTurn = browserSnapshot.isAgentActive || browserSnapshot.needsUserAttention
        }
    }
    LaunchedEffect(browserSnapshot.isAgentActive, browserSnapshot.needsUserAttention) {
        if (browserSnapshot.isAgentActive || browserSnapshot.needsUserAttention) {
            companionActiveInTurn = true
            companionDismissed = false
        }
    }
    LaunchedEffect(
        isCompanionSupported,
        isStreaming,
        browserSnapshot.available,
        browserSnapshot.isUserControlling,
        browserSnapshot.needsUserAttention,
    ) {
        if (!isCompanionSupported || browserSession == null) return@LaunchedEffect
        if (isStreaming) {
            companionHadStreaming = true
            return@LaunchedEffect
        }
        if (!companionHadStreaming || !browserSnapshot.available) return@LaunchedEffect
        if (browserSnapshot.isUserControlling || browserSnapshot.needsUserAttention) {
            browserSession.setIdlePaused(false)
            companionHadStreaming = false
            return@LaunchedEffect
        }
        if (companionActiveInTurn) {
            delay(1_100L)
        }
        companionDismissed = true
        companionHadStreaming = false
        companionActiveInTurn = false
        delay(280L)
        browserSession.setIdlePaused(true)
        delay(90_000L)
        browserSession.releaseIdlePageAsync()
    }
    val showCompanionPane = isCompanionSupported &&
        browserSession != null &&
        browserSnapshot.available &&
        !companionDismissed &&
        (companionActiveInTurn || browserSnapshot.isAgentActive || browserSnapshot.isUserControlling || browserSnapshot.needsUserAttention)
    LaunchedEffect(showCompanionPane) {
        onBrowserCompanionVisibilityChanged(showCompanionPane)
    }
    val contextUsage = remember(messages, modelPickerState.selectedModel) {
        contextUsageProjector.project(messages, modelPickerState.selectedModel)
    }
    val currentBrowserMessageId = remember(
        visibleMessages,
        browserSnapshot.available,
        browserSnapshot.lastAgentRunId,
        browserSnapshot.lastAgentToolCallId,
    ) {
        val runId = browserSnapshot.lastAgentRunId
        val toolCallId = browserSnapshot.lastAgentToolCallId
        if (!browserSnapshot.available || runId == null || toolCallId == null) {
            null
        } else {
            visibleMessages.lastOrNull { message ->
                message is ToolActivityMessageUi &&
                    message.toolName == "browser_use" &&
                    message.id.startsWith("$runId-tool-") &&
                    message.id.endsWith("-$toolCallId")
            }?.id
        }
    }
    var sentFromKeyboard by remember { mutableStateOf(false) }
    var keepBottomAnchored by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(isStreaming) {
        if (isStreaming && sentFromKeyboard) {
            keyboard?.hide()
            sentFromKeyboard = false
        }
    }

    LaunchedEffect(isDrawerOpen) {
        if (isDrawerOpen) {
            keyboard?.hide()
        }
    }

    val selection = remember { ChatSelectionState() }
    selection.orderedMessages = visibleMessages
    val selectionBackState = rememberNavigationEventState(NavigationEventInfo.None)
    NavigationBackHandler(
        state = selectionBackState,
        isBackEnabled = selection.active,
        onBackCompleted = { selection.exit() },
    )

    SpeechPlaybackHost {
        SpeechAutoReadAloud(messages = messages, isStreaming = isStreaming)
        CompositionLocalProvider(LocalChatSelection provides selection) {
        Row(modifier = modifier.fillMaxSize()) {
            AgentChatScaffold(
                visibleMessages = visibleMessages,
                hasMessages = visibleMessages.isNotEmpty() || hasEarlierMessages,
                scrollState = scrollState,
                input = input,
                modelPickerState = modelPickerState,
                isCompacting = isCompacting,
                isBranching = isBranching,
                isDrawerOpen = isDrawerOpen,
                contextUsage = contextUsage,
                isStreaming = isStreaming,
                reasoningEffort = reasoningEffort,
                availableReasoningEfforts = availableReasoningEfforts,
                pendingImages = pendingImages,
                pendingFileReferences = pendingFileReferences,
                queuedMessages = queuedMessages,
                inputSyncVersion = inputSyncVersion,
                focusInputOnSync = focusInputOnSync,
                messageEdit = messageEdit,
                showEmptySuggestions = !isKeyboardVisible,
                keepBottomAnchored = keepBottomAnchored,
                onBottomAnchorChanged = { keepBottomAnchored = it },
                onSubmit = { text ->
                    sentFromKeyboard = true
                    // 发送即重新锚定底部：用户从历史上方直接发送时，同帧内 isStreaming 与
                    // 新消息一起到位，立即回到底部并恢复后续的流式平滑跟底。
                    keepBottomAnchored = true
                    onSubmit(text)
                },
                onInterruptAndSubmit = { text ->
                    sentFromKeyboard = true
                    keepBottomAnchored = true
                    onInterruptAndSubmit(text)
                },
                onSteerQueuedMessage = { id ->
                    keepBottomAnchored = true
                    onSteerQueuedMessage(id)
                },
                onRecallQueuedMessage = onRecallQueuedMessage,
                onRemoveQueuedMessage = onRemoveQueuedMessage,
                onReasoningEffortChange = onReasoningEffortChange,
                onCompactContext = onCompactContext,
                canCompactContext = canCompactContext,
                onModelSelected = onModelSelected,
                onStop = onStop,
                onAttachImage = onAttachImage,
                onRemoveImage = onRemoveImage,
                onAttachFiles = onAttachFiles,
                onAttachFolder = onAttachFolder,
                onAttachFilePath = onAttachFilePath,
                onRemoveFileReference = onRemoveFileReference,
                onEditMessage = onEditMessage,
                onCancelMessageEdit = onCancelMessageEdit,
                onDeleteMessage = onDeleteMessage,
                onRegenerateMessage = onRegenerateMessage,
                onBranchMessage = onBranchMessage,
                onSelectReplyCandidate = onSelectReplyCandidate,
                onSuggestionClick = onSuggestionClick,
                onRunTraceClick = onRunTraceClick,
                onOpenBrowser = {
                    if (isCompanionSupported && browserSession != null && browserSnapshot.available && companionDismissed) {
                        companionDismissed = false
                    } else {
                        onOpenBrowser()
                    }
                },
                browserSession = browserSession,
                browserSnapshot = browserSnapshot,
                isKeyboardVisible = isKeyboardVisible,
                suppressedByCompanionPane = showCompanionPane,
                currentBrowserMessageId = currentBrowserMessageId,
                hasEarlierMessages = hasEarlierMessages,
                messageStartIndex = messageStartIndex,
                historyLoadState = historyLoadState,
                onLoadEarlierMessages = onLoadEarlierMessages,
                onHistoryViewportChanged = onHistoryViewportChanged,
                topInset = topInset,
                ultraMode = ultraMode,
                onUltraModeChange = onUltraModeChange,
                goalMode = goalMode,
                onGoalModeArmedChange = onGoalModeArmedChange,
                mapleDiveArmed = mapleDiveArmed,
                onMapleDiveArmedChange = onMapleDiveArmedChange,
                onDraftGoalMaxContinuationsChange = onDraftGoalMaxContinuationsChange,
                showModelSetup = showModelSetup,
                onOpenMapleAccount = onOpenMapleAccount,
                onOpenModelProviders = onOpenModelProviders,
                conversationId = conversationId,
                onOpenPhoneSkills = onOpenPhoneSkills,
                modifier = Modifier.weight(1f),
            )
            if (isCompanionSupported && browserSession != null) {
                val companionWidth = (windowWidthDp * 0.44f).coerceIn(380.dp, 540.dp)
                AnimatedVisibility(
                    visible = showCompanionPane,
                    enter = fadeIn(tween(180)) + expandHorizontally(
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 380f),
                        expandFrom = Alignment.End,
                    ),
                    exit = fadeOut(tween(140)) + shrinkHorizontally(
                        animationSpec = spring(dampingRatio = 0.92f, stiffness = 460f),
                        shrinkTowards = Alignment.End,
                    ),
                ) {
                    BrowserCompanionPane(
                        session = browserSession,
                        snapshot = browserSnapshot,
                        topInset = topInset,
                        onOpenFullBrowser = onOpenBrowser,
                        onDismiss = {
                            browserSession.setInlineUserControl(false)
                            companionDismissed = true
                            if (!isStreaming && !browserSnapshot.isAgentActive) {
                                browserSession.releaseIdlePageAsync()
                            }
                        },
                        modifier = Modifier.width(companionWidth),
                    )
                }
            }
        }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun AgentChatScaffold(
    visibleMessages: List<AgentChatMessageUi>,
    hasMessages: Boolean,
    scrollState: LazyListState,
    input: String,
    modelPickerState: AgentModelPickerUiState,
    isCompacting: Boolean,
    isBranching: Boolean,
    isDrawerOpen: Boolean,
    contextUsage: AgentContextUsageUi,
    isStreaming: Boolean,
    reasoningEffort: ReasoningEffort,
    availableReasoningEfforts: List<ReasoningEffort>,
    pendingImages: List<PendingImageUi>,
    pendingFileReferences: List<PendingFileReferenceUi>,
    queuedMessages: List<QueuedMessageUi>,
    inputSyncVersion: Int,
    focusInputOnSync: Boolean,
    messageEdit: MessageEditUiState?,
    showEmptySuggestions: Boolean,
    keepBottomAnchored: Boolean,
    onBottomAnchorChanged: (Boolean) -> Unit,
    onSubmit: (String) -> Unit,
    onInterruptAndSubmit: (String) -> Unit,
    onSteerQueuedMessage: (String) -> Unit,
    onRecallQueuedMessage: (String, String) -> Unit,
    onRemoveQueuedMessage: (String) -> Unit,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    onCompactContext: () -> Unit,
    canCompactContext: Boolean,
    onModelSelected: (String) -> Unit,
    onStop: () -> Unit,
    onAttachImage: (String) -> Unit,
    onRemoveImage: (String) -> Unit,
    onAttachFiles: (List<String>) -> Unit,
    onAttachFolder: (String) -> Unit,
    onAttachFilePath: (String) -> Unit,
    onRemoveFileReference: (String) -> Unit,
    onEditMessage: (String) -> Unit,
    onCancelMessageEdit: () -> Unit,
    onDeleteMessage: (String) -> Unit,
    onRegenerateMessage: (String) -> Unit,
    onBranchMessage: (String) -> Unit,
    onSelectReplyCandidate: (String, Int) -> Unit,
    onSuggestionClick: (String) -> Unit,
    onRunTraceClick: () -> Unit,
    onOpenBrowser: () -> Unit,
    browserSession: AgentBrowserSession?,
    browserSnapshot: BrowserSessionSnapshot,
    isKeyboardVisible: Boolean,
    suppressedByCompanionPane: Boolean,
    currentBrowserMessageId: String?,
    hasEarlierMessages: Boolean,
    messageStartIndex: Int,
    historyLoadState: ConversationHistoryLoadState,
    onLoadEarlierMessages: () -> Unit,
    onHistoryViewportChanged: (Boolean) -> Unit,
    topInset: Dp,
    ultraMode: Boolean,
    onUltraModeChange: (Boolean) -> Unit,
    goalMode: AgentGoalModeUi,
    onGoalModeArmedChange: (Boolean) -> Unit,
    mapleDiveArmed: Boolean,
    onMapleDiveArmedChange: (Boolean) -> Unit,
    onDraftGoalMaxContinuationsChange: (Int) -> Unit,
    showModelSetup: Boolean,
    onOpenMapleAccount: () -> Unit,
    onOpenModelProviders: () -> Unit,
    conversationId: String?,
    onOpenPhoneSkills: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val chatBackdrop = rememberGlassBackdrop()
    val chatGlass = rememberRigidMotionBackdrop(chatBackdrop)

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(
            left = 0.dp,
            top = 0.dp,
            right = 0.dp,
            bottom = 0.dp,
        ),
        bottomBar = {
            val isStreamingReplyText = isStreaming && visibleMessages.lastOrNull() is AgentMessageUi
            val selection = LocalChatSelection.current
            val selecting = selection?.active == true
            var showShareSheet by remember { mutableStateOf(false) }
            var shareMessages by remember { mutableStateOf<List<AgentChatMessageUi>>(emptyList()) }
            val inputAlpha by animateFloatAsState(
                targetValue = if (selecting) 0f else 1f,
                animationSpec = MapleMotion.standard(),
                label = "chat_input_alpha",
            )
            // 多选时输入栏保持组合（草稿与附件不丢），只淡出并让出点按；选择栏叠在上面。
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
            Box(modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = inputAlpha }) {
            AgentChatBottomBar(
                input = input,
                imeAvoidanceEnabled = !isDrawerOpen,
                isCompacting = isCompacting,
                contextUsage = contextUsage,
                showContextUsage = hasMessages,
                isStreaming = isStreaming,
                isStreamingReplyText = isStreamingReplyText,
                reasoningEffort = reasoningEffort,
                availableReasoningEfforts = availableReasoningEfforts,
                pendingImages = pendingImages,
                pendingFileReferences = pendingFileReferences,
                queuedMessages = queuedMessages,
                inputSyncVersion = inputSyncVersion,
                focusInputOnSync = focusInputOnSync,
                messageEdit = messageEdit,
                glassBackdrop = chatGlass,
                onSubmit = onSubmit,
                onInterruptAndSubmit = onInterruptAndSubmit,
                onSteerQueuedMessage = onSteerQueuedMessage,
                onRecallQueuedMessage = onRecallQueuedMessage,
                onRemoveQueuedMessage = onRemoveQueuedMessage,
                onReasoningEffortChange = onReasoningEffortChange,
                onCompactContext = onCompactContext,
                canCompactContext = canCompactContext,
                onStop = onStop,
                onAttachImage = onAttachImage,
                onRemoveImage = onRemoveImage,
                onAttachFiles = onAttachFiles,
                onAttachFolder = onAttachFolder,
                onAttachFilePath = onAttachFilePath,
                onRemoveFileReference = onRemoveFileReference,
                onCancelMessageEdit = onCancelMessageEdit,
                ultraMode = ultraMode,
                onUltraModeChange = onUltraModeChange,
                goalMode = goalMode,
                onGoalModeArmedChange = onGoalModeArmedChange,
                mapleDiveArmed = mapleDiveArmed,
                onMapleDiveArmedChange = onMapleDiveArmedChange,
                onDraftGoalMaxContinuationsChange = onDraftGoalMaxContinuationsChange,
                browserSession = browserSession,
                browserSnapshot = browserSnapshot,
                isKeyboardVisible = isKeyboardVisible,
                suppressedByCompanionPane = suppressedByCompanionPane,
                onOpenBrowser = onOpenBrowser,
            )
            if (selecting) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .pointerInput(Unit) { detectTapGestures { } },
                )
            }
            }
            if (selection != null) {
                MapleExpand(visible = selecting) {
                    ChatSelectionBar(
                        selection = selection,
                        onShare = {
                            shareMessages = selection.selectedMessages()
                            showShareSheet = shareMessages.isNotEmpty()
                        },
                    )
                }
                ChatShareSheet(
                    show = showShareSheet,
                    messages = shareMessages,
                    onDismiss = { showShareSheet = false },
                    onDismissFinished = { selection.exit() },
                )
            }
            }
        },
    ) { innerPadding ->
        val bottomPadding = innerPadding.calculateBottomPadding()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .captureGlassBackdrop(if (hasMessages) null else chatBackdrop),
        ) {
            if (!hasMessages) {
                EmptyChatState(
                    showSuggestions = showEmptySuggestions,
                    onSuggestionClick = onSuggestionClick,
                    showModelSetup = showModelSetup,
                    onOpenMapleAccount = onOpenMapleAccount,
                    onOpenModelProviders = onOpenModelProviders,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topInset, bottom = bottomPadding),
                )
            } else {
                AgentConversationMessages(
                    visibleMessages = visibleMessages,
                    messagesBackdrop = chatBackdrop,
                    scrollState = scrollState,
                    isStreaming = isStreaming,
                    topInset = topInset,
                    bottomInset = bottomPadding,
                    keepBottomAnchored = keepBottomAnchored,
                    onBottomAnchorChanged = onBottomAnchorChanged,
                    onSuggestionClick = onSuggestionClick,
                    onRunTraceClick = onRunTraceClick,
                    onOpenBrowser = onOpenBrowser,
                    onEditMessage = onEditMessage,
                    onDeleteMessage = onDeleteMessage,
                    onRegenerateMessage = onRegenerateMessage,
                    onBranchMessage = onBranchMessage,
                    onSelectReplyCandidate = onSelectReplyCandidate,
                    onEditGeneratedImage = onAttachImage,
                    messageActionsEnabled = !isStreaming && !isCompacting && messageEdit == null,
                    editTargetMessageId = messageEdit?.targetMessageId,
                    currentBrowserMessageId = currentBrowserMessageId,
                    hasEarlierMessages = hasEarlierMessages,
                    messageStartIndex = messageStartIndex,
                    historyLoadState = historyLoadState,
                    onLoadEarlierMessages = onLoadEarlierMessages,
                    onHistoryViewportChanged = onHistoryViewportChanged,
                    conversationId = conversationId,
                    onOpenPhoneSkills = onOpenPhoneSkills,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (LocalPluginOverlaySlot.current?.value != null) {
                val waitingForAnswer = isStreaming && visibleMessages.any {
                    it is ToolActivityMessageUi && it.toolName == io.github.mangi.eta.agent.question.UserQuestion.TOOL_NAME &&
                        it.status == io.github.mangi.eta.ui.model.ToolActivityStatusUi.Running
                }
                PluginMicroOverlay(
                    Modifier.align(Alignment.TopCenter).padding(top = topInset, bottom = bottomPadding)
                        .clipToBounds().padding(MapleDimens.PageHorizontal),
                    allowed = !isDrawerOpen && !waitingForAnswer,
                )
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AgentConversationMessages(
    visibleMessages: List<AgentChatMessageUi>,
    scrollState: LazyListState,
    isStreaming: Boolean,
    bottomInset: Dp,
    keepBottomAnchored: Boolean,
    onBottomAnchorChanged: (Boolean) -> Unit,
    assistantOverlay: Boolean = false,
    messagesBackdrop: LayerBackdrop? = null,
    topInset: Dp = 0.dp,
    onSuggestionClick: (String) -> Unit = {},
    onRunTraceClick: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onEditMessage: (String) -> Unit = {},
    onDeleteMessage: (String) -> Unit = {},
    onRegenerateMessage: (String) -> Unit = {},
    onBranchMessage: (String) -> Unit = {},
    onSelectReplyCandidate: (String, Int) -> Unit = { _, _ -> },
    onEditGeneratedImage: ((String) -> Unit)? = null,
    messageActionsEnabled: Boolean = false,
    editTargetMessageId: String? = null,
    currentBrowserMessageId: String? = null,
    hasEarlierMessages: Boolean = false,
    messageStartIndex: Int = 0,
    historyLoadState: ConversationHistoryLoadState = ConversationHistoryLoadState.Idle,
    onLoadEarlierMessages: () -> Unit = {},
    onHistoryViewportChanged: (Boolean) -> Unit = {},
    conversationId: String? = null,
    onOpenPhoneSkills: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    // 上一版条目只作复用比对，不参与组合观察。
    val timelineCache = remember { TimelineEntriesCache() }
    val timelineEntries = remember(visibleMessages) {
        visibleMessages.toTimelineEntries(previous = timelineCache.entries)
    }
    SideEffect { timelineCache.entries = timelineEntries }
    val activeWorkProcessKey = if (isStreaming) {
        (timelineEntries.lastOrNull() as? AgentTimelineEntry.WorkProcess)?.key
    } else {
        null
    }
    // 复制按钮只出现在每轮对话的最终结果上，中间步骤的过渡文本不提供复制入口。
    // 流式进行中当前这一轮尚未收尾，此时的“最后一条正文”只是中间步骤，不标记。
    val metadataCache = remember { AgentChatMetadataCache() }
    val metadata = remember(visibleMessages, isStreaming) { metadataCache.resolve(visibleMessages, isStreaming) }
    val finalResultMessageIds = metadata.finalResultMessageIds
    // 每轮结束后在最终回答下方列出本轮写入或修改的文件，带打开入口。
    val turnFileReferences = metadata.turnFileReferences
    val branchMessageIds = metadata.branchMessageIds
    // 本轮以失败、中断、停止或空结果收尾时，在这条状态消息下给出重新生成入口；
    // 角色对话也一样，从这一轮的用户消息起重新发送。
    val retryNoticeId = remember(visibleMessages, isStreaming) {
        (visibleMessages.lastOrNull() as? SystemNoticeMessageUi)
            ?.takeIf { !isStreaming && it.code in RetryableNoticeCodes }
            ?.id
    }
    // 首个片段到达前空白回答会被过滤，列表尾部仍是用户消息：此时显示真实的等待状态。
    // 已收起的重试提示不显示，跳过它看尾部：重试成功后、首个片段到达前同样显示等待状态。
    // 目标续跑标记之后、下一轮首个片段到达前同样是等待状态。
    val awaitingFirstOutput = isStreaming && !assistantOverlay && visibleMessages.lastOrNull { message ->
        !(message is SystemNoticeMessageUi && message.code == SystemNoticeCode.ModelRetry && !message.running)
    }.let { tail ->
        tail is UserMessageUi || (
            tail is SystemNoticeMessageUi && (
                tail.code == SystemNoticeCode.GoalContinued ||
                    tail.code == SystemNoticeCode.BackgroundSubagentsReturned
                )
            )
    }
    val haptics = rememberMapleHaptics()
    val context = LocalContext.current
    // 流式消息的渲染会话按 id 提升到列表层持有：item 滚出视口被 LazyColumn 销毁后，
    // 滑回时复用同一解析会话与打字机进度，避免整段内容重新解析并重放显现动画。
    val streamingMarkdownCache = remember { StreamingMarkdownStateCache() }
    val streamingMarkdownStates = streamingMarkdownCache.states
    val streamingMessageIds = remember(metadata.streamingMessageIds) {
        metadata.streamingMessageIds.also { ids ->
            ids.forEach { streamingMarkdownCache.getOrCreate(it) }
        }
    }
    LaunchedEffect(streamingMarkdownCache, streamingMessageIds) {
        snapshotFlow { streamingMarkdownCache.unusedMessageIds(streamingMessageIds) }
            .collect { unused ->
                if (unused.isNotEmpty()) streamingMarkdownCache.discardUnused(streamingMessageIds)
            }
    }
    val earlierMessagesItemCount = if (hasEarlierMessages) 1 else 0
    val bottomItemIndex = timelineEntries.size + earlierMessagesItemCount
    val isUserDragging by scrollState.interactionSource.collectIsDraggedAsState()
    val isAtBottom by remember(scrollState) {
        derivedStateOf { !scrollState.canScrollForward }
    }
    val isListMeasured by remember(scrollState) {
        derivedStateOf {
            scrollState.layoutInfo.let { it.totalItemsCount > 0 && it.viewportEndOffset > it.viewportStartOffset }
        }
    }
    val densityScale = LocalDensity.current.density
    val coroutineScope = rememberCoroutineScope()
    var expandSuppressVersion by remember { mutableIntStateOf(0) }
    var suppressAutoReanchor by remember { mutableStateOf(false) }

    LaunchedEffect(expandSuppressVersion) {
        if (expandSuppressVersion == 0) return@LaunchedEffect
        suppressAutoReanchor = true
        delay(EXPAND_REANCHOR_SUPPRESS_MS)
        suppressAutoReanchor = false
    }

    val onExpandItem = remember(onBottomAnchorChanged) {
        {
            suppressAutoReanchor = true
            expandSuppressVersion += 1
            onBottomAnchorChanged(false)
        }
    }

    LaunchedEffect(
        isListMeasured,
        isUserDragging,
        isAtBottom,
        keepBottomAnchored,
        suppressAutoReanchor,
    ) {
        if (!isListMeasured) return@LaunchedEffect
        val next = resolveKeepBottomAnchored(
            current = keepBottomAnchored,
            isUserDragging = isUserDragging,
            isAtBottom = isAtBottom,
            suppressAutoReanchor = suppressAutoReanchor,
        )
        if (next != keepBottomAnchored) {
            onBottomAnchorChanged(next)
        }
    }

    val tailMessage = visibleMessages.lastOrNull() as? AgentMessageUi
    val currentTailMessage by rememberUpdatedState(tailMessage)
    // 显现进度属于尾部条目的高频状态；列表作用域只观察离散化后的布尔值。
    val isTailRendering by remember {
        derivedStateOf {
            currentTailMessage?.let { message ->
                streamingMarkdownStates[message.id]?.let { state ->
                    state.revealedContent != message.content
                }
            } == true
        }
    }
    var isBottomSettling by remember { mutableStateOf(isStreaming) }

    LaunchedEffect(isStreaming, isTailRendering, keepBottomAnchored, isUserDragging) {
        if (!keepBottomAnchored || isUserDragging) {
            isBottomSettling = false
        } else if (isStreaming || isTailRendering) {
            isBottomSettling = true
        } else if (isBottomSettling) {
            // 显现完成后还会切换稳定排版并插入操作行，等其完成测量并对齐底部后收口。
            withFrameNanos { }
            withFrameNanos { }
            withTimeoutOrNull(BOTTOM_SETTLE_TIMEOUT_MS) {
                snapshotFlow { !scrollState.canScrollForward }.first { it }
            }
            isBottomSettling = false
        }
    }

    val historyPaging = rememberChatHistoryPaging(
        scrollState = scrollState,
        entries = timelineEntries,
        messageStartIndex = messageStartIndex,
        messageCount = visibleMessages.size,
        hasEarlier = hasEarlierMessages,
        loadState = historyLoadState,
        enabled = !isStreaming && editTargetMessageId == null,
        canReleasePages = !isTailRendering && !isBottomSettling,
        keepBottomAnchored = keepBottomAnchored,
        onBottomAnchorChanged = onBottomAnchorChanged,
        onLoadEarlier = onLoadEarlierMessages,
        onViewportChanged = onHistoryViewportChanged,
    )

    val shouldFollowBottom by rememberUpdatedState(
        resolveBottomFollowEnabled(
            isStreaming = isStreaming,
            keepBottomAnchored = keepBottomAnchored,
            isUserDragging = isUserDragging,
            isBottomSettling = isBottomSettling,
        )
    )
    val currentBottomItemIndex by rememberUpdatedState(bottomItemIndex)
    val bottomFollowDecisions = remember(scrollState) {
        Channel<BottomFollowDecision>(Channel.CONFLATED)
    }

    LaunchedEffect(isStreaming, keepBottomAnchored) {
        if (isStreaming && keepBottomAnchored) {
            suppressAutoReanchor = false
        }
        if (shouldRequestInitialBottom(
                isStreaming = isStreaming,
                keepBottomAnchored = keepBottomAnchored,
                isUserDragging = isUserDragging,
            )
        ) {
            scrollState.requestScrollToItem(currentBottomItemIndex)
        }
    }

    // 流式输出及渲染收尾期间发布最新的跟底距离。历史消息中的步骤/思考展开同样会改变
    // 列表高度，但那是用户主动查看内容，不能被误判成尾部文字增长。
    LaunchedEffect(scrollState) {
        snapshotFlow {
            if (!shouldFollowBottom) return@snapshotFlow BottomFollowDecision()
            val layoutInfo = scrollState.layoutInfo
            val sentinel = layoutInfo.visibleItemsInfo.firstOrNull { item ->
                item.key == ChatBottomSentinelKey
            }
            resolveBottomFollowDecision(
                enabled = true,
                bottomItemIndex = currentBottomItemIndex,
                sentinelBottom = sentinel?.let { it.offset + it.size },
                // 输入器高度属于滚动内容的 bottom inset，而不是滚动容器高度。
                // 跟底目标应是 afterContentPadding 之前的正文边界。
                viewportEnd = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding,
                lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index,
            )
        }
            .distinctUntilChanged()
            .collect { decision -> bottomFollowDecisions.trySend(decision) }
    }

    // 一个持续存在的帧时钟从当前屏幕位置追向最新目标。新字符继续到达时只更新目标，
    // 不取消并重启动画，因此速度连续；用户开始拖动后，enabled=false 会立即停止跟随。
    LaunchedEffect(scrollState, bottomFollowDecisions) {
        var remainingDistancePx = 0f
        var requestIndex: Int? = null
        var previousFrameNanos = 0L

        fun accept(decision: BottomFollowDecision) {
            remainingDistancePx = decision.scrollByPx.toFloat()
            requestIndex = decision.requestIndex
        }

        while (currentCoroutineContext().isActive) {
            if (remainingDistancePx <= 0f && requestIndex == null) {
                accept(bottomFollowDecisions.receive())
                previousFrameNanos = 0L
            }
            while (true) {
                val latest = bottomFollowDecisions.tryReceive().getOrNull() ?: break
                accept(latest)
            }

            if (!shouldFollowBottom) {
                remainingDistancePx = 0f
                requestIndex = null
                continue
            }

            val targetIndex = requestIndex
            if (targetIndex != null) {
                scrollState.requestScrollToItem(targetIndex)
                requestIndex = null
                remainingDistancePx = 0f
                continue
            }
            if (remainingDistancePx <= 0f) continue

            val frameNanos = withFrameNanos { it }
            val elapsedSeconds = if (previousFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameNanos - previousFrameNanos) / 1_000_000_000f).fastCoerceIn(0f, 0.05f)
            }
            previousFrameNanos = frameNanos

            while (true) {
                val latest = bottomFollowDecisions.tryReceive().getOrNull() ?: break
                accept(latest)
            }
            if (!shouldFollowBottom || requestIndex != null || remainingDistancePx <= 0f) continue

            val step = smoothBottomFollowStep(
                distancePx = remainingDistancePx,
                elapsedSeconds = elapsedSeconds,
                density = densityScale,
            )
            var consumedStep = 0f
            try {
                scrollState.scroll {
                    scrollBy(step)
                    consumedStep = step
                }
                remainingDistancePx = if (consumedStep > 0f) {
                    (remainingDistancePx - consumedStep).coerceAtLeast(0f)
                } else {
                    0f
                }
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                remainingDistancePx = 0f
            }
        }
    }

    // 滚动层保持整屏，输入器作为后绘制浮层；输入器高度进入列表的
    // afterContentPadding，确保跟到底部时最后一行停在输入器上方。
    val showScrollToBottom = !keepBottomAnchored && !isAtBottom
    // 两个浮层只采样消息列表，按钮自身不进入录制层。
    val messagesGlass = rememberRigidMotionBackdrop(messagesBackdrop)
    val displayRegex = rememberDisplayRegexEngine()
    CompositionLocalProvider(LocalOnChatItemExpand provides onExpandItem, LocalDisplayRegex provides displayRegex) {
        Box(modifier = modifier.clipToBounds()) {
            LazyColumn(
                state = scrollState,
                verticalArrangement = Arrangement.Top,
                modifier = Modifier
                    .fillMaxSize()
                    .captureGlassBackdrop(messagesBackdrop)
                    .scrollEndHaptic()
                    .nestedScroll(historyPaging.scrollConnection)
                    .overScrollVertical(),
                contentPadding = PaddingValues(
                    top = topInset + if (assistantOverlay) 8.dp else 10.dp,
                    bottom = bottomInset + 14.dp,
                ),
                overscrollEffect = null,
            ) {
                if (hasEarlierMessages) {
                    item(key = ChatHistoryBoundaryKey) {
                        AgentHistoryLoadStatus(
                            state = historyLoadState,
                            enabled = !isStreaming && editTargetMessageId == null,
                            onRetry = historyPaging.retry,
                        )
                    }
                }
                itemsIndexed(
                    items = timelineEntries,
                    key = { _, entry -> entry.key },
                    contentType = { _, entry -> entry.contentType() },
                ) { index, entry ->
                    val itemModifier = Modifier.animateItem(
                        fadeInSpec = MapleMotion.standard(),
                        placementSpec = null,
                        // 历史轮次被编辑、删除或重新生成时必须立即退出；退出动画会让已从
                        // 状态中裁掉的旧消息继续绘制，并与同位置的新流式消息短暂重叠。
                        fadeOutSpec = null,
                    )
                    when (entry) {
                        is AgentTimelineEntry.Message -> {
                            val message = entry.message
                            val turnFiles = turnFileReferences[message.id]
                            val divide = !assistantOverlay && index > 0 && message is UserMessageUi &&
                                (timelineEntries[index - 1] as? AgentTimelineEntry.Message)?.message !is UserMessageUi
                            val row = if (divide) itemModifier.pluginTurnDivider() else itemModifier
                            Column(modifier = row.fillMaxWidth()) {
                            ChatSelectableRow(message = message, modifier = Modifier) {
                            ChatMessageItem(
                                message = message,
                                assistantOverlay = assistantOverlay,
                                retainedStreamingState = (message as? AgentMessageUi)
                                    ?.let { streamingMarkdownStates[it.id] },
                                onSuggestionClick = onSuggestionClick,
                                onRunTraceClick = onRunTraceClick,
                                onOpenBrowser = onOpenBrowser,
                                showBrowserShortcut = message is ToolActivityMessageUi &&
                                    message.toolName == "browser_use" &&
                                    message.id == currentBrowserMessageId,
                                showCopyAction = message !is AgentMessageUi ||
                                    message.characterEditable || message.id in finalResultMessageIds,
                                showMessageActions = !assistantOverlay && (
                                    message.id in finalResultMessageIds ||
                                        message.id == retryNoticeId ||
                                        (message is AgentMessageUi && message.characterEditable)
                                    ),
                                showBranchAction = !assistantOverlay && message.id in branchMessageIds,
                                onBranchMessage = onBranchMessage,
                                isEditing = message.id == editTargetMessageId,
                                onEditMessage = onEditMessage,
                                onDeleteMessage = onDeleteMessage,
                                onRegenerateMessage = onRegenerateMessage,
                                onSelectReplyCandidate = onSelectReplyCandidate,
                                onEditGeneratedImage = if (!assistantOverlay) onEditGeneratedImage else null,
                                messageActionsEnabled = messageActionsEnabled && LocalChatSelection.current?.active != true,
                            )
                            }
                            if (!assistantOverlay && message.id in finalResultMessageIds) {
                                PluginChatTurnNotes(
                                    messageId = message.id,
                                    modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal,
                                        vertical = MapleDimens.PageTopSpacing),
                                )
                            }
                            if (turnFiles != null && !assistantOverlay) {
                                AgentTurnFilesCard(
                                    files = turnFiles,
                                    artifactOwnerId = message.id,
                                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 4.dp),
                                )
                            }
                            }
                        }

                        is AgentTimelineEntry.WorkProcess -> {
                            AgentWorkProcess(
                                id = entry.key,
                                active = entry.key == activeWorkProcessKey,
                                messages = entry.messages,
                                assistantOverlay = assistantOverlay,
                                onOpenBrowser = onOpenBrowser,
                                currentBrowserMessageId = currentBrowserMessageId,
                                retainedStreamingStates = streamingMarkdownStates,
                                modifier = itemModifier,
                            )
                        }
                    }
                }
                item(key = ChatBottomSentinelKey) {
                    // 等待行放在底部哨兵条目内：跟底距离按哨兵底边计算，条目索引保持不变。
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MapleExpand(visible = awaitingFirstOutput) {
                            AwaitingFirstOutputRow()
                        }
                        if (!assistantOverlay && conversationId != null) {
                            PhoneSkillDraftCard(
                                conversationId = conversationId,
                                context = context,
                                onOpenSkills = onOpenPhoneSkills,
                            )
                        }
                        Spacer(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = showScrollToBottom,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = bottomInset + 8.dp),
                enter = fadeIn(MapleMotion.fast()) + scaleIn(MapleMotion.spatial(), initialScale = 0.82f),
                exit = fadeOut(MapleMotion.exit()) + scaleOut(MapleMotion.spatial(), targetScale = 0.86f),
            ) {
                val scrollToBottom: () -> Unit = {
                    haptics.click()
                    suppressAutoReanchor = false
                    onBottomAnchorChanged(true)
                    coroutineScope.launch {
                        scrollState.animateScrollToItem(bottomItemIndex)
                    }
                }
                FloatingGlassIconButton(
                    onClick = scrollToBottom,
                    backdrop = if (assistantOverlay) null else messagesGlass,
                    size = 40.dp,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowDownward,
                        contentDescription = stringResource(R.string.ui_back_to_bottom_32282e),
                        modifier = Modifier.size(18.dp),
                        tint = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                    )
                }
            }
        }
    }
}

/** 本轮以这些状态收尾时，状态消息下提供重新生成。 */
private val RetryableNoticeCodes = setOf(
    SystemNoticeCode.RuntimeFailed,
    SystemNoticeCode.EmptyResult,
    SystemNoticeCode.Interrupted,
    SystemNoticeCode.Stopped,
)

/** 已发送、模型尚未返回任何内容时的等待行，与回答正文同一左边距。 */
@Composable
private fun AwaitingFirstOutputRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AITypingIndicator()
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = stringResource(R.string.maple_chat_waiting_first_token),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal data class BottomFollowDecision(
    val scrollByPx: Int = 0,
    val requestIndex: Int? = null,
)

internal fun resolveBottomFollowDecision(
    enabled: Boolean,
    bottomItemIndex: Int,
    sentinelBottom: Int?,
    viewportEnd: Int,
    lastVisibleIndex: Int?,
): BottomFollowDecision {
    if (!enabled) return BottomFollowDecision()
    val overflow = sentinelBottom?.minus(viewportEnd)
    return when {
        overflow != null && overflow > 0 -> BottomFollowDecision(scrollByPx = overflow)
        sentinelBottom == null &&
            lastVisibleIndex != null &&
            lastVisibleIndex < bottomItemIndex -> BottomFollowDecision(requestIndex = bottomItemIndex)
        else -> BottomFollowDecision()
    }
}

internal fun smoothBottomFollowStep(
    distancePx: Float,
    elapsedSeconds: Float,
    density: Float,
): Float {
    if (distancePx <= 0f || elapsedSeconds <= 0f) return 0f
    if (distancePx <= BOTTOM_FOLLOW_SNAP_DISTANCE_PX) return distancePx

    val frameSeconds = elapsedSeconds.coerceAtMost(BOTTOM_FOLLOW_MAX_FRAME_SECONDS)
    val easedStep = distancePx * (1f - exp(-frameSeconds / BOTTOM_FOLLOW_RESPONSE_SECONDS))
    val speedLimitedStep = BOTTOM_FOLLOW_MAX_SPEED_DP_PER_SECOND * density * frameSeconds
    return min(distancePx, min(easedStep.coerceAtLeast(BOTTOM_FOLLOW_MIN_STEP_PX), speedLimitedStep))
}

internal sealed interface AgentTimelineEntry {
    val key: String

    data class Message(
        val message: AgentChatMessageUi,
    ) : AgentTimelineEntry {
        // 参数流转入自检时工具消息 id 会改变，沿用筹备行的槽位，避免扫光和计时重新开始。
        override val key: String = if (message is ToolActivityMessageUi &&
            message.toolName == io.github.mangi.eta.agent.widget.InlineWidget.TOOL_NAME
        ) message.slotId ?: message.id else message.id
    }

    data class WorkProcess(
        override val key: String,
        val messages: List<AgentChatMessageUi>,
    ) : AgentTimelineEntry
}

/**
 * 投影层只替换真正变化的消息实例；工作过程分组若成员实例全部未变，就复用上一版条目，
 * 让已结束的分组在正文流式刷新时保持参数同一性并跳过重组。
 */
internal fun List<AgentChatMessageUi>.toTimelineEntries(
    previous: List<AgentTimelineEntry> = emptyList(),
): List<AgentTimelineEntry> {
    // 流式输出通常只替换末尾消息；未变前缀直接复用，不再逐 token 重建整段历史的分组映射。
    var messageIndex = 0
    var reusableEntryCount = 0
    while (reusableEntryCount < previous.size) {
        val entry = previous[reusableEntryCount]
        val messageCount = when (entry) {
            is AgentTimelineEntry.Message -> {
                if (getOrNull(messageIndex) !== entry.message) break
                1
            }
            is AgentTimelineEntry.WorkProcess -> {
                val nextMessageIndex = messageIndex + entry.messages.size
                if (nextMessageIndex > size ||
                    entry.messages.indices.any { index -> entry.messages[index] !== this[messageIndex + index] } ||
                    getOrNull(nextMessageIndex)?.isWorkProcessMessage() == true
                ) break
                entry.messages.size
            }
        }
        messageIndex += messageCount
        reusableEntryCount += 1
    }
    if (messageIndex == size && reusableEntryCount == previous.size) return previous

    return buildList {
        addAll(previous.subList(0, reusableEntryCount))
        val previousWorkByMessageId = previous.asSequence()
            .drop(reusableEntryCount)
            .filterIsInstance<AgentTimelineEntry.WorkProcess>()
            .flatMap { entry -> entry.messages.asSequence().map { it.id to entry } }
            .toMap()
        val workMessages = mutableListOf<AgentChatMessageUi>()

        fun flushWorkProcess() {
            if (workMessages.isEmpty()) return
            // 历史页可能从同一工作过程的中间开始；前插补齐后保留已显示分组的身份和滚动锚点。
            // 工具活动接替参数准备占位后 id 会变；连同 slotId 一起比对，分组不因此换身份重建。
            val messageIds = workMessages.flatMapTo(HashSet()) { message ->
                listOfNotNull(message.id, (message as? ToolActivityMessageUi)?.slotId)
            }
            val previousEntry = workMessages.firstNotNullOfOrNull { message ->
                previousWorkByMessageId[message.id]
                    ?: (message as? ToolActivityMessageUi)?.slotId?.let(previousWorkByMessageId::get)
            }?.takeIf { entry -> entry.messages.all { it.id in messageIds } }
            val key = previousEntry?.key ?: "work-${workMessages.first().id}"
            val reusable = previousEntry?.takeIf { entry ->
                entry.messages.size == workMessages.size &&
                    entry.messages.indices.all { index -> entry.messages[index] === workMessages[index] }
            }
            add(reusable ?: AgentTimelineEntry.WorkProcess(key = key, messages = workMessages.toList()))
            workMessages.clear()
        }

        for (index in messageIndex until this@toTimelineEntries.size) {
            val message = this@toTimelineEntries[index]
            if (message.isWorkProcessMessage()) {
                workMessages += message
            } else {
                flushWorkProcess()
                add(AgentTimelineEntry.Message(message))
            }
        }
        flushWorkProcess()
    }
}

private fun AgentTimelineEntry.contentType(): Any = when (this) {
    is AgentTimelineEntry.WorkProcess -> AgentTimelineEntry.WorkProcess::class
    is AgentTimelineEntry.Message -> message::class
}

private fun AgentChatMessageUi.isWorkProcessMessage(): Boolean =
    this is ThinkingMessageUi ||
        this is ToolSummaryMessageUi ||
        (this is ToolActivityMessageUi && toolName != ImageGenToolCatalog.TOOL_NAME &&
            toolName != io.github.mangi.eta.agent.question.UserQuestion.TOOL_NAME &&
            !isWidgetCard())

/**
 * 一轮对话里成功写入或修改过的文件，挂在该轮最终回答（没有正文时是最后一条系统提示）下面。
 * 同一文件多次修改只列一次；先写入后修改仍记为写入。流式传输中的当前轮次不列出，结束后出现。
 */
internal fun resolveTurnFileReferences(
    messages: List<AgentChatMessageUi>,
    isStreaming: Boolean = false,
): Map<String, List<io.github.mangi.eta.agent.model.format.AgentFileReference>> {
    val result = HashMap<String, List<io.github.mangi.eta.agent.model.format.AgentFileReference>>()
    val turnFiles = LinkedHashMap<String, io.github.mangi.eta.agent.model.format.AgentFileReference>()
    var anchorId: String? = null

    fun flush() {
        val anchor = anchorId
        if (anchor != null && turnFiles.isNotEmpty()) result[anchor] = turnFiles.values.toList()
        turnFiles.clear()
        anchorId = null
    }

    messages.forEach { message ->
        when (message) {
            is UserMessageUi -> flush()
            is AgentMessageUi -> anchorId = message.id
            is SystemNoticeMessageUi -> if (anchorId == null || turnFiles.isNotEmpty()) anchorId = message.id
            is ToolActivityMessageUi -> if (message.status == io.github.mangi.eta.ui.model.ToolActivityStatusUi.Success) {
                io.github.mangi.eta.agent.model.format.AgentFileReference.decode(message.command)?.let { file ->
                    val key = "${file.environment}:${file.path}"
                    val earlier = turnFiles[key]
                    turnFiles[key] = if (earlier?.action == io.github.mangi.eta.agent.model.format.AgentFileReference.ACTION_WRITE) earlier else file
                }
            }
            else -> Unit
        }
    }
    if (isStreaming) turnFiles.clear() else flush()
    return result
}

/**
 * 一轮对话（两条用户消息之间）里最后一条 Agent 正文视为最终结果，其余为中间步骤。
 * 流式传输期间当前轮次尚未结束，最后一轮不标记，等传输结束后复制按钮才出现；
 * 之前已结束轮次的最终结果不受影响。
 */
internal fun resolveFinalResultMessageIds(
    messages: List<AgentChatMessageUi>,
    isStreaming: Boolean = false,
): Set<String> {
    val ids = LinkedHashSet<String>()
    var lastAgentMessageId: String? = null
    messages.forEach { message ->
        when (message) {
            is UserMessageUi -> {
                lastAgentMessageId?.let(ids::add)
                lastAgentMessageId = null
            }
            is AgentMessageUi -> lastAgentMessageId = message.id
            else -> Unit
        }
    }
    if (!isStreaming) {
        lastAgentMessageId?.let(ids::add)
    }
    return ids
}

@Composable
private fun AgentChatBottomBar(
    imeAvoidanceEnabled: Boolean,
    input: String,
    isCompacting: Boolean,
    contextUsage: AgentContextUsageUi,
    showContextUsage: Boolean,
    isStreaming: Boolean,
    isStreamingReplyText: Boolean = false,
    reasoningEffort: ReasoningEffort,
    availableReasoningEfforts: List<ReasoningEffort>,
    pendingImages: List<PendingImageUi>,
    pendingFileReferences: List<PendingFileReferenceUi>,
    queuedMessages: List<QueuedMessageUi>,
    inputSyncVersion: Int,
    focusInputOnSync: Boolean,
    messageEdit: MessageEditUiState?,
    glassBackdrop: Backdrop?,
    onSubmit: (String) -> Unit,
    onInterruptAndSubmit: (String) -> Unit,
    onSteerQueuedMessage: (String) -> Unit,
    onRecallQueuedMessage: (String, String) -> Unit,
    onRemoveQueuedMessage: (String) -> Unit,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    onCompactContext: () -> Unit,
    canCompactContext: Boolean,
    onStop: () -> Unit,
    onAttachImage: (String) -> Unit,
    onRemoveImage: (String) -> Unit,
    onAttachFiles: (List<String>) -> Unit,
    onAttachFolder: (String) -> Unit,
    onAttachFilePath: (String) -> Unit,
    onRemoveFileReference: (String) -> Unit,
    onCancelMessageEdit: () -> Unit,
    ultraMode: Boolean,
    onUltraModeChange: (Boolean) -> Unit,
    goalMode: AgentGoalModeUi,
    onGoalModeArmedChange: (Boolean) -> Unit,
    mapleDiveArmed: Boolean,
    onMapleDiveArmedChange: (Boolean) -> Unit,
    onDraftGoalMaxContinuationsChange: (Int) -> Unit,
    browserSession: AgentBrowserSession? = null,
    browserSnapshot: BrowserSessionSnapshot = BrowserSessionSnapshot(),
    isKeyboardVisible: Boolean = false,
    suppressedByCompanionPane: Boolean = false,
    onOpenBrowser: () -> Unit = {},
) {
    val surface = MiuixTheme.colorScheme.surface
    val bottomBarInsets = rememberFloatingBottomBarInsets(
        baseInsets = WindowInsets.navigationBars,
        fixedBottomPadding = 10.dp,
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (imeAvoidanceEnabled) Modifier.imePadding() else Modifier),
    ) {
        if (browserSession != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalCutoutPadding(),
            ) {
                ChatBrowserDockStage(
                    session = browserSession,
                    snapshot = browserSnapshot,
                    isStreaming = isStreaming,
                    isStreamingReplyText = isStreamingReplyText,
                    isKeyboardVisible = isKeyboardVisible,
                    hasInputDeckConflict = queuedMessages.isNotEmpty() ||
                        pendingImages.isNotEmpty() ||
                        pendingFileReferences.isNotEmpty() ||
                        messageEdit != null,
                    suppressedByCompanionPane = suppressedByCompanionPane,
                    glassBackdrop = glassBackdrop,
                    onOpenFullBrowser = onOpenBrowser,
                    modifier = Modifier
                        .widthIn(max = MaxChatContentWidth)
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp),
                )
            }
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            // 底部以连续垂直渐隐承接悬浮输入胶囊，上方灵动浏览器舞台保持玻璃通透悬浮。
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.26f to surface.copy(alpha = surface.alpha * 0.86f),
                            0.55f to surface.copy(alpha = surface.alpha * 0.98f),
                            1.0f to surface,
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalCutoutPadding(),
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = MaxChatContentWidth)
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(bottomBarInsets)
                        .padding(top = 12.dp, start = 14.dp, end = 14.dp, bottom = 10.dp),
                ) {
                    AgentChatInputBar(
                        input = input,
                        isCompacting = isCompacting,
                        contextUsage = contextUsage,
                        showContextUsage = showContextUsage,
                        isStreaming = isStreaming,
                        reasoningEffort = reasoningEffort,
                        availableReasoningEfforts = availableReasoningEfforts,
                        pendingImages = pendingImages,
                        pendingFileReferences = pendingFileReferences,
                        queuedMessages = queuedMessages,
                        inputSyncVersion = inputSyncVersion,
                        focusInputOnSync = focusInputOnSync,
                        isEditingMessage = messageEdit != null,
                        editHasLaterTurns = messageEdit?.hasLaterTurns == true,
                        preserveFollowingMessages = messageEdit?.preserveFollowingMessages == true,
                        onSubmit = onSubmit,
                        onInterruptAndSubmit = onInterruptAndSubmit,
                        onSteerQueuedMessage = onSteerQueuedMessage,
                        onRecallQueuedMessage = onRecallQueuedMessage,
                        onRemoveQueuedMessage = onRemoveQueuedMessage,
                        onReasoningEffortChange = onReasoningEffortChange,
                        onCompactContext = onCompactContext,
                        canCompactContext = canCompactContext,
                        onStop = onStop,
                        onAttachImage = onAttachImage,
                        onRemoveImage = onRemoveImage,
                        onAttachFiles = onAttachFiles,
                        onAttachFolder = onAttachFolder,
                        onAttachFilePath = onAttachFilePath,
                        onRemoveFileReference = onRemoveFileReference,
                        onCancelMessageEdit = onCancelMessageEdit,
                        glassBackdrop = glassBackdrop,
                        ultraMode = ultraMode,
                        onUltraModeChange = onUltraModeChange,
                        goalMode = goalMode,
                        onGoalModeArmedChange = onGoalModeArmedChange,
                        mapleDiveArmed = mapleDiveArmed,
                        onMapleDiveArmedChange = onMapleDiveArmedChange,
                        onDraftGoalMaxContinuationsChange = onDraftGoalMaxContinuationsChange,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

private const val BOTTOM_FOLLOW_RESPONSE_SECONDS = 0.085f
private const val BOTTOM_FOLLOW_MAX_FRAME_SECONDS = 0.05f
private const val BOTTOM_FOLLOW_MAX_SPEED_DP_PER_SECOND = 720f
private const val BOTTOM_FOLLOW_MIN_STEP_PX = 0.5f
private const val BOTTOM_FOLLOW_SNAP_DISTANCE_PX = 0.75f
private const val EXPAND_REANCHOR_SUPPRESS_MS = 350L
private const val BOTTOM_SETTLE_TIMEOUT_MS = 600L

private class TimelineEntriesCache {
    var entries: List<AgentTimelineEntry> = emptyList()
}

internal fun resolveKeepBottomAnchored(
    current: Boolean,
    isUserDragging: Boolean,
    isAtBottom: Boolean,
    suppressAutoReanchor: Boolean = false,
): Boolean = when {
    isUserDragging -> isAtBottom
    suppressAutoReanchor -> current
    isAtBottom -> true
    else -> current
}

internal fun resolveBottomFollowEnabled(
    isStreaming: Boolean,
    keepBottomAnchored: Boolean,
    isUserDragging: Boolean,
    isBottomSettling: Boolean = false,
): Boolean = (isStreaming || isBottomSettling) && keepBottomAnchored && !isUserDragging

internal fun shouldRequestInitialBottom(
    isStreaming: Boolean,
    keepBottomAnchored: Boolean,
    isUserDragging: Boolean,
): Boolean = isStreaming && keepBottomAnchored && !isUserDragging

@Composable
private fun EmptyChatState(
    showSuggestions: Boolean,
    onSuggestionClick: (String) -> Unit,
    showModelSetup: Boolean,
    onOpenMapleAccount: () -> Unit,
    onOpenModelProviders: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val character = LocalRoleplayChat.current
    val suggestions = listOf(
        HomeSuggestion(
            title = stringResource(R.string.ui_analyze_current_screen_ebf08f),
            icon = Icons.Rounded.DocumentScanner,
            prompt = stringResource(R.string.suggestion_analyze_screen_prompt),
        ),
        HomeSuggestion(
            title = stringResource(R.string.ui_open_wechat_6b2c28),
            icon = Icons.Rounded.RocketLaunch,
            prompt = stringResource(R.string.suggestion_open_wechat_prompt),
        ),
        HomeSuggestion(
            title = stringResource(R.string.ui_browse_the_web_da7afb),
            icon = Icons.Rounded.Language,
            prompt = stringResource(R.string.suggestion_browse_web_prompt),
        ),
        HomeSuggestion(
            title = stringResource(R.string.ui_check_memory_pressure_2d9600),
            icon = Icons.Rounded.Terminal,
            prompt = stringResource(R.string.suggestion_memory_pressure_prompt),
        ),
    )

    if (character == null) {
        HomeStartPanel(
            suggestions = suggestions,
            showSuggestions = showSuggestions,
            showModelSetup = showModelSetup,
            onSuggestionClick = onSuggestionClick,
            onOpenMapleAccount = onOpenMapleAccount,
            onOpenModelProviders = onOpenModelProviders,
            modifier = modifier.fillMaxSize(),
        )
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = 56.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
            CharacterAvatar(
                name = character.characterName,
                avatarPath = character.avatarPath,
                size = 68.dp,
                shape = CircleShape,
                borderWidth = 0.5.dp,
                borderColor = if (isDark) {
                    Color.White.copy(alpha = 0.14f)
                } else {
                    Color.Black.copy(alpha = 0.08f)
                },
            )
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = character.characterName,
                style = MiuixTheme.textStyles.title2.copy(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.2).sp,
                ),
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.chat_character_story_start),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}
