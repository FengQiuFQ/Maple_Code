package io.github.mangi.eta.ui.screens.home

import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.ui.components.chat.BalancePromptAction
import io.github.mangi.eta.ui.components.chat.LocalBalancePromptAction
import io.github.mangi.eta.ui.components.chat.LocalSubagentBackgroundAction
import io.github.mangi.eta.ui.components.chat.LocalSubagentShelfItems
import io.github.mangi.eta.ui.components.chat.LocalUserQuestionActions
import io.github.mangi.eta.ui.components.chat.UserQuestionActions
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.ui.components.chat.AgentChatBody
import io.github.mangi.eta.ui.components.chat.AgentConversationLoadState
import io.github.mangi.eta.ui.components.chat.AgentGoalModeUi
import io.github.mangi.eta.ui.components.chat.HomeStartContext
import io.github.mangi.eta.ui.components.chat.LocalHomeStartContext
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import io.github.mangi.eta.ui.components.LocalRoleplayChat
import io.github.mangi.eta.ui.components.LocalAgentBrowserSession
import io.github.mangi.eta.agent.browser.BrowserSessionRegistry
import io.github.mangi.eta.ui.components.chat.chatConversationCompositionKey
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.ConversationHistoryLoadState
import io.github.mangi.eta.ui.model.AgentHomeAction
import io.github.mangi.eta.ui.model.AgentModelPickerUiState
import io.github.mangi.eta.ui.model.roleplayChatUi
import io.github.mangi.eta.ui.state.ReplyVersionReducer
import io.github.mangi.eta.ui.components.plugin.LocalPluginNavigate
import io.github.mangi.eta.ui.components.plugin.LocalPluginSession
import io.github.mangi.eta.ui.components.plugin.LocalPluginComposerAvailable
import io.github.mangi.eta.ui.components.plugin.PluginActionHost
import io.github.mangi.eta.ui.components.plugin.PluginBeforeSendHost
import io.github.mangi.eta.ui.components.plugin.PluginChatSession
import io.github.mangi.eta.ui.components.plugin.PluginChatCommandDispatcher
import io.github.mangi.eta.ui.components.plugin.LocalPluginChatCommands
import io.github.mangi.eta.ui.components.plugin.LocalPluginCommand

/**
 * AgentChatHome：首屏为聊天主舞台。
 *
 * 顶部入口统一由 [io.github.mangi.eta.ui.app.AgentAppShell] 提供，
 * 本 Screen 只负责消息流、Run trace、工具摘要和底部输入框。
 */
@Composable
internal fun AgentHomeScreen(
    state: AgentChatHomeUiState,
    modelPickerState: AgentModelPickerUiState,
    conversationKey: String?,
    onAction: (AgentHomeAction) -> Unit,
    isLoadingConversation: Boolean = false,
    conversationLoadFailed: Boolean = false,
    historyLoadState: ConversationHistoryLoadState = ConversationHistoryLoadState.Idle,
    isDrawerOpen: Boolean = false,
    isBranching: Boolean = false,
    topInset: Dp = 0.dp,
    onBrowserCompanionVisibilityChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    onOpenPhoneSkills: () -> Unit = {},
    recentConversations: List<ConversationSummaryUi> = emptyList(),
) {
    // key 内保持完整分支，避免提前返回遗留无法转换为 DEX 的编译器标记。
    key(chatConversationCompositionKey(conversationKey)) {
        if (!state.isConversationLoaded) {
            AgentConversationLoadState(
                isLoading = isLoadingConversation,
                failed = conversationLoadFailed,
                onRetry = { onAction(AgentHomeAction.RetryConversationLoad) },
                modifier = modifier,
            )
        } else {
            val browser = remember(conversationKey) {
                BrowserSessionRegistry.get(conversationKey ?: BrowserSessionRegistry.MANUAL_SESSION_KEY)
            }
            val currentOnAction by rememberUpdatedState(onAction)
            val homeStart = remember(recentConversations, conversationKey, modelPickerState.pendingKeyProvider) {
                HomeStartContext(
                    recentConversations = recentConversations,
                    currentConversationId = conversationKey,
                    pendingKeyProvider = modelPickerState.pendingKeyProvider,
                    onOpenConversation = { id -> currentOnAction(AgentHomeAction.OpenRecentConversation(id)) },
                )
            }
            // 子代理收纳入口与“转到后台”动作：列表只取子代理工具行，结构不变时不让入口重组。
            val subagentItems = remember(state.messages) {
                state.messages.filterIsInstance<ToolActivityMessageUi>()
                    .filter { it.toolName == AgentSubagentToolCatalog.TOOL_NAME }
            }
            val moveSubagentToBackground = remember {
                { messageId: String -> currentOnAction(AgentHomeAction.MoveSubagentToBackground(messageId)) }
            }
            // 余额不足卡片的按钮：当前模型就是 Maple_AI 时去充值，否则换用 Maple_AI。
            val balanceMapleAi = modelPickerState.selectedModel?.providerId == MapleBrand.PROVIDER_ID
            val balancePromptAction = remember(balanceMapleAi) {
                BalancePromptAction(mapleAi = balanceMapleAi) { currentOnAction(AgentHomeAction.OpenBalancePrompt) }
            }
            val questionActions = remember(state.questionDrafts, state.isStreaming, state.messageEdit) {
                UserQuestionActions(
                    drafts = state.questionDrafts,
                    interactive = state.isStreaming && state.messageEdit == null,
                    onToggle = { id, question, option -> currentOnAction(AgentHomeAction.QuestionOptionToggled(id, question, option)) },
                    onCustomFocus = { id, question -> currentOnAction(AgentHomeAction.QuestionCustomAnswerFocused(id, question)) },
                    onCustomText = { id, question, text -> currentOnAction(AgentHomeAction.QuestionCustomTextChanged(id, question, text)) },
                    onNavigate = { id, question -> currentOnAction(AgentHomeAction.QuestionPageChanged(id, question)) },
                    onConfirm = { id, question, text -> currentOnAction(AgentHomeAction.SubmitQuestionAnswer(id, question, text)) },
                )
            }
            val displayedMessages = remember(state.messages, state.replyVersions) { ReplyVersionReducer.displayMessages(state) }
            val parentPluginNavigate = LocalPluginNavigate.current
            val pluginCommands = LocalPluginChatCommands.current ?: remember { PluginChatCommandDispatcher() }
            CompositionLocalProvider(
                LocalRoleplayChat provides state.roleplayChatUi(),
                LocalAgentBrowserSession provides browser,
                LocalHomeStartContext provides homeStart,
                LocalSubagentShelfItems provides subagentItems,
                LocalSubagentBackgroundAction provides moveSubagentToBackground,
                LocalBalancePromptAction provides balancePromptAction,
                LocalUserQuestionActions provides questionActions,
                LocalPluginSession provides conversationKey.orEmpty(),
                LocalPluginComposerAvailable provides true,
                LocalPluginChatCommands provides pluginCommands,
                LocalPluginCommand provides pluginCommands::dispatch,
                LocalPluginNavigate provides { page, params ->
                    when (page) {
                        "browser" -> { currentOnAction(AgentHomeAction.OpenBrowser); true }
                        "account", "maple-account" -> { currentOnAction(AgentHomeAction.OpenMapleAccount); true }
                        "providers", "models", "model-providers" -> { currentOnAction(AgentHomeAction.OpenModelProviders); true }
                        "trace", "run-trace" -> { currentOnAction(AgentHomeAction.ExpandRunTrace); true }
                        "phone-skills" -> { onOpenPhoneSkills(); true }
                        else -> parentPluginNavigate(page, params)
                    }
                },
            ) {
                PluginActionHost {
                PluginBeforeSendHost()
                PluginChatSession(messages = displayedMessages, hasEarlierMessages = state.hasEarlierMessages) {
                AgentChatBody(
                    messages = displayedMessages,
                    modelPickerState = modelPickerState,
                    topInset = topInset,
                    isCompacting = state.isCompacting,
                    isBranching = isBranching,
                    input = state.input,
                    isStreaming = state.isStreaming,
                    reasoningEffort = state.reasoningEffort,
                    availableReasoningEfforts = state.availableReasoningEfforts,
                    pendingImages = state.pendingImages,
                    pendingFileReferences = state.pendingFileReferences,
                    queuedMessages = state.queuedMessages,
                    inputSyncVersion = state.inputSyncVersion,
                    focusInputOnSync = state.focusInputOnSync,
                    messageEdit = state.messageEdit,
                    onReasoningEffortChange = { onAction(AgentHomeAction.ReasoningEffortChanged(it)) },
                    onCompactContext = { onAction(AgentHomeAction.CompactContext) },
                    canCompactContext = state.canCompactContext,
                    onModelSelected = { onAction(AgentHomeAction.ModelSelected(it)) },
                    onSubmit = { text -> onAction(AgentHomeAction.SubmitMessage(text)) },
                    onInterruptAndSubmit = { text -> onAction(AgentHomeAction.InterruptAndSubmitMessage(text)) },
                    onSteerQueuedMessage = { id -> onAction(AgentHomeAction.SteerQueuedMessage(id)) },
                    onRecallQueuedMessage = { id, draft -> onAction(AgentHomeAction.RecallQueuedMessage(id, draft)) },
                    onRemoveQueuedMessage = { id -> onAction(AgentHomeAction.RemoveQueuedMessage(id)) },
                    onStop = { onAction(AgentHomeAction.StopRun) },
                    onAttachImage = { uri -> onAction(AgentHomeAction.ImageAttached(uri)) },
                    onRemoveImage = { id -> onAction(AgentHomeAction.RemoveImage(id)) },
                    onAttachFiles = { uris -> onAction(AgentHomeAction.FilesAttached(uris)) },
                    onAttachFolder = { uri -> onAction(AgentHomeAction.FolderAttached(uri)) },
                    onAttachFilePath = { path -> onAction(AgentHomeAction.FilePathAttached(path)) },
                    onRemoveFileReference = { id -> onAction(AgentHomeAction.RemoveFileReference(id)) },
                    onEditMessage = { id -> onAction(AgentHomeAction.EditMessage(id)) },
                    onCancelMessageEdit = { onAction(AgentHomeAction.CancelMessageEdit) },
                    onDeleteMessage = { id -> onAction(AgentHomeAction.DeleteMessage(id)) },
                    onRegenerateMessage = { id -> onAction(AgentHomeAction.RegenerateMessage(id)) },
                    onBranchMessage = { id ->
                        conversationKey?.let { onAction(AgentHomeAction.BranchConversation(it, id)) }
                    },
                    onSelectReplyCandidate = { id, index -> onAction(AgentHomeAction.SelectReplyCandidate(id, index)) },
                    onSuggestionClick = { prompt ->
                        onAction(AgentHomeAction.SubmitMessage(prompt))
                    },
                    onRunTraceClick = { onAction(AgentHomeAction.ExpandRunTrace) },
                    onOpenBrowser = { onAction(AgentHomeAction.OpenBrowser) },
                    onBrowserCompanionVisibilityChanged = onBrowserCompanionVisibilityChanged,
                    hasEarlierMessages = state.hasEarlierMessages,
                    messageStartIndex = state.messageStartIndex,
                    historyLoadState = historyLoadState,
                    onLoadEarlierMessages = { onAction(AgentHomeAction.LoadEarlierMessages) },
                    onHistoryViewportChanged = { onAction(AgentHomeAction.HistoryViewportChanged(it)) },
                    isDrawerOpen = isDrawerOpen,
                    modifier = modifier,
                    ultraMode = state.ultraMode,
                    onUltraModeChange = { enabled -> onAction(AgentHomeAction.UltraModeChanged(enabled)) },
                    // 角色会话只开放任务列表，不提供目标模式。
                    goalMode = AgentGoalModeUi(
                        conversationId = conversationKey,
                        available = state.isConversationLoaded && state.roleplay == null,
                        armed = state.goalModeArmed,
                        draftMaxContinuations = state.draftGoalMaxContinuations,
                    ),
                    onGoalModeArmedChange = { armed -> onAction(AgentHomeAction.GoalModeArmedChanged(armed)) },
                    mapleDiveArmed = state.mapleDiveArmed,
                    onMapleDiveArmedChange = { armed -> onAction(AgentHomeAction.MapleDiveArmedChanged(armed)) },
                    onDraftGoalMaxContinuationsChange = { limit -> onAction(AgentHomeAction.DraftGoalMaxContinuationsChanged(limit)) },
                    // 服务商列表加载完成且没有任何可用模型时才显示接入引导，避免启动瞬间闪现。
                    showModelSetup = modelPickerState.isLoaded && modelPickerState.providerGroups.isEmpty(),
                    onOpenMapleAccount = { onAction(AgentHomeAction.OpenMapleAccount) },
                    onOpenModelProviders = { onAction(AgentHomeAction.OpenModelProviders) },
                    conversationId = conversationKey,
                    onOpenPhoneSkills = onOpenPhoneSkills,
                )
                }
                }
            }
        }
    }
}
