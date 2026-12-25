package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.ClipData
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.mangi.eta.ui.state.ComposerDraftStore
import io.github.mangi.eta.ui.state.AgentUltraMode
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import io.github.mangi.eta.ui.markdown.EditorialLineHeightStyle
import io.github.mangi.eta.ui.model.AgentContextUsageUi
import io.github.mangi.eta.ui.model.PendingFileReferenceUi
import io.github.mangi.eta.ui.model.PendingImageUi
import io.github.mangi.eta.ui.model.QueuedMessageUi
import io.github.mangi.eta.ui.components.SpeechDictationButton
import io.github.mangi.eta.ui.components.SpeechInputFeedback
import io.github.mangi.eta.ui.components.rememberSpeechInput
import io.github.mangi.eta.ui.components.mapleGlassDropShadow
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.ui.components.plugin.LocalPluginActiveComposerSession
import io.github.mangi.eta.ui.components.plugin.LocalPluginOpen
import io.github.mangi.eta.ui.components.plugin.LocalPluginSession
import io.github.mangi.eta.ui.components.plugin.PluginChatComposer
import io.github.mangi.eta.ui.components.plugin.PluginChatDocks
import io.github.mangi.eta.ui.components.plugin.PluginMentionInput
import io.github.mangi.eta.ui.components.plugin.PluginMentions
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShape
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import io.github.mangi.eta.ui.theme.pluginComposerSurface
import io.github.mangi.eta.ui.theme.pluginSendBorder
import io.github.mangi.eta.ui.theme.sendFill
import io.github.mangi.eta.ui.theme.sendText
import io.github.mangi.eta.ui.theme.sendShape
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.LocalChatImagePreviewer
import io.github.mangi.eta.ui.components.LocalRoleplayChat
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.label
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

private val SendButtonVisualSize = ChatInputActionIconSize
private val SendIconSize = 16.dp
/** 停止方块的边长：输入中途的小停止键 / 主按钮（32dp 圆）里的停止键。 */
private val StopGlyphSize = 9.dp
private val PrimaryStopGlyphSize = 12.dp

// 输入器上方的排队条、附件条与编辑提示都向上展开：高度走空间弹簧（可打断、无过冲），透明度走短缓动。
private val InputStripEnter: EnterTransition =
    fadeIn(MapleMotion.standard()) +
        expandVertically(animationSpec = MapleMotion.spatial(), expandFrom = Alignment.Bottom)
private val InputStripExit: ExitTransition =
    fadeOut(MapleMotion.exit()) +
        shrinkVertically(animationSpec = MapleMotion.spatial(), shrinkTowards = Alignment.Bottom)

/**
 * Agent 输入器始终保持同一空间结构，聚焦、输入和执行过程只改变状态，不搬动操作入口。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AgentChatInputBar(
    input: String,
    isCompacting: Boolean,
    contextUsage: AgentContextUsageUi,
    showContextUsage: Boolean,
    isStreaming: Boolean,
    reasoningEffort: ReasoningEffort,
    availableReasoningEfforts: List<ReasoningEffort>,
    pendingImages: List<PendingImageUi>,
    pendingFileReferences: List<PendingFileReferenceUi>,
    queuedMessages: List<QueuedMessageUi> = emptyList(),
    inputSyncVersion: Int = 0,
    focusInputOnSync: Boolean = true,
    isEditingMessage: Boolean,
    editHasLaterTurns: Boolean,
    preserveFollowingMessages: Boolean,
    onReasoningEffortChange: (ReasoningEffort) -> Unit,
    onCompactContext: () -> Unit,
    canCompactContext: Boolean,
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
    onCancelMessageEdit: () -> Unit,
    glassBackdrop: Backdrop? = null,
    modifier: Modifier = Modifier,
    ultraMode: Boolean = false,
    onUltraModeChange: (Boolean) -> Unit = {},
    goalMode: AgentGoalModeUi = AgentGoalModeUi(),
    onGoalModeArmedChange: (Boolean) -> Unit = {},
    mapleDiveArmed: Boolean = false,
    onMapleDiveArmedChange: (Boolean) -> Unit = {},
    onDraftGoalMaxContinuationsChange: (Int) -> Unit = {},
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val haptics = rememberMapleHaptics()
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    var inputFocused by remember { mutableStateOf(false) }
    // 草稿跟随输入框而不是会话：外部没有指定内容（分支、撤回排队消息、编辑）时，接上一次没发出去的草稿，
    // 切换会话、新建会话或重新打开应用后都还在。
    val initialDraft = remember {
        AppContextPromptCodec.parse(if (isEditingMessage) input else input.ifEmpty { ComposerDraftStore.text(context) })
    }
    val textFieldState = rememberTextFieldState(initialText = initialDraft.request)
    val pluginSession = LocalPluginSession.current
    val pluginOpen = LocalPluginOpen.current
    val currentPluginSession by rememberUpdatedState(pluginSession)
    val editingForDraft by rememberUpdatedState(isEditingMessage)
    val currentActiveComposerSession by rememberUpdatedState(LocalPluginActiveComposerSession.current)
    LaunchedEffect(pluginSession, textFieldState) {
        PluginStore.insertions.collect { insertion ->
            val activeSessionId = currentActiveComposerSession()
            if (insertion.canApply(currentPluginSession, activeSessionId, textFieldState.text, editingForDraft)) {
                textFieldState.edit {
                    val range = selection
                    replace(range.min, range.max, insertion.text)
                    selection = TextRange(range.min + insertion.text.length)
                }
                focusRequester.requestFocus()
                if (insertion.requireEmptyDraft) keyboard?.show()
            } else if (insertion.requireEmptyDraft && insertion.sessionId == currentPluginSession &&
                insertion.sessionId == activeSessionId && !editingForDraft && textFieldState.text.isNotEmpty()) {
                Toast.makeText(context, R.string.maple_plugin_toolcard_draft_kept, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val slash = remember(textFieldState) { SlashInput(textFieldState) }
    val mentions = remember(textFieldState) { PluginMentionInput(textFieldState) }
    val conversationTitles = LocalConversationReferenceTitles.current
    val unnamedConversation = stringResource(R.string.conversation_unnamed)
    // 粘贴的会话 ID 显示成带下划线的标题；轻点打开预览（见 conversationLinkTaps）。
    val conversationLinkStyle = conversationLinkStyle()
    val conversationOutput = remember(conversationTitles, unnamedConversation, conversationLinkStyle) {
        ConversationReferenceOutputTransformation(conversationTitles, unnamedConversation, conversationLinkStyle)
    }
    val inputScrollState = rememberScrollState()
    val inputLayout = remember { ConversationTextLayoutHolder() }
    // 从侧栏拖进来的会话（或菜单“插入引用”）：在光标处插入会话 ID，显示成链接，发送时带上标题快照。
    val conversationDrag = io.github.mangi.eta.ui.components.pane.LocalConversationDragState.current
    LaunchedEffect(conversationDrag, textFieldState) {
        conversationDrag?.insertions?.collect { id -> textFieldState.insertConversationReference(id) }
    }
    // 附加的应用与“手机操控”只在本地暂存，发送时以尾部块写进请求（见 AppContextPromptCodec）。
    var pendingApps by remember { mutableStateOf(initialDraft.apps) }
    var phoneControl by remember { mutableStateOf(initialDraft.phoneControl && !mapleDiveArmed) }
    var phoneScreenMode by remember { mutableStateOf(initialDraft.screenMode) }
    var showPhoneSetup by remember { mutableStateOf(false) }
    var showMapleDiveSheet by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(mapleDiveArmed, showMapleDiveSheet) {
        if (mapleDiveArmed) {
            phoneControl = false
            if (!showMapleDiveSheet) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }
    // 输入内容实时写入草稿；编辑旧消息时输入框里是那条消息，不覆盖草稿。
    val diveArmedForSubmission by rememberUpdatedState(mapleDiveArmed)
    LaunchedEffect(textFieldState) {
        snapshotFlow { AppContextPromptCodec.append(textFieldState.text.toString(), pendingApps, phoneControl && !diveArmedForSubmission, phoneScreenMode) }
            .collect { draft -> if (!editingForDraft) ComposerDraftStore.update(context, draft) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ComposerDraftStore.flush() }
    val speechSettings by remember { SpeechSettingsRepository.settingsFlow() }.collectAsStateWithLifecycle(initialValue = null)
    val recognitionEnabled = speechSettings?.recognitionEnabled == true
    val quickMessages by remember {
        ContextExtensionsRepository.state.map { it.quickMessages }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = ContextExtensionsRepository.snapshot().quickMessages)
    val dictation = rememberSpeechInput(
        onHoldResult = { recognized ->
            val spoken = recognized.trim()
            if (spoken.isEmpty()) return@rememberSpeechInput
            val draft = textFieldState.text.toString()
            val toSubmit = if (draft.isBlank()) {
                spoken
            } else {
                textFieldState.edit {
                    val range = selection
                    replace(range.min, range.max, spoken)
                    selection = TextRange(range.min + spoken.length)
                }
                textFieldState.text.toString().trim()
            }
            val command = if (!isEditingMessage && pendingImages.isEmpty() && pendingFileReferences.isEmpty() &&
                pendingApps.isEmpty() && !phoneControl
            ) slash.pluginSubmission() else null
            textFieldState.clearText()
            if (command != null) {
                slash.pluginCommand = null
                pluginOpen(command)
            } else {
                onSubmit(AppContextPromptCodec.appendForSubmission(context, toSubmit, pendingApps, phoneControl && !diveArmedForSubmission, phoneScreenMode))
            }
            pendingApps = emptyList()
            phoneControl = false
        },
        onResult = { recognized ->
            textFieldState.edit {
                val range = selection
                replace(range.min, range.max, recognized)
                selection = TextRange(range.min + recognized.length)
            }
        },
    )
    val dictationState by dictation.state.collectAsStateWithLifecycle()
    var holdCancelling by remember { mutableStateOf(false) }
    val isHoldingSpeech =
        dictationState.active && dictationState.holdToTalk &&
            dictationState.phase != io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase.RECOGNIZING
    LaunchedEffect(isHoldingSpeech) {
        if (!isHoldingSpeech) holdCancelling = false
    }
    LaunchedEffect(isEditingMessage, recognitionEnabled) { dictation.cancel() }
    var wasEditingMessage by remember { mutableStateOf(isEditingMessage) }
    var syncedVersion by remember { mutableIntStateOf(inputSyncVersion) }
    // 输入框“空 / 空白”只在真正变化时通知重组：逐字输入不再让整个输入器（模型、附件、按钮）每个字符重组一次。
    val inputBlank by remember(textFieldState) { derivedStateOf { textFieldState.text.isBlank() } }
    val inputEmpty by remember(textFieldState) { derivedStateOf { textFieldState.text.isEmpty() } }
    val canSend = !inputBlank ||
        pendingImages.isNotEmpty() ||
        pendingFileReferences.isNotEmpty() ||
        pendingApps.isNotEmpty()

    LaunchedEffect(isEditingMessage, inputSyncVersion) {
        // 编辑态与排队消息撤回由外部业务状态驱动；普通输入只保留在本地，避免每个字符把聊天舞台
        // 的消息流、滚动和 Markdown 一起带入重组。
        val versionChanged = inputSyncVersion != syncedVersion
        if (isEditingMessage || wasEditingMessage || versionChanged) {
            // 退出编辑时外部给回的是空内容，接回编辑前的草稿。
            val leavingEdit = wasEditingMessage && !isEditingMessage
            val source = if (leavingEdit) input.ifEmpty { ComposerDraftStore.text(context) } else input
            val parsedInput = AppContextPromptCodec.parse(source)
            slash.pluginCommand = null
            textFieldState.setTextAndPlaceCursorAtEnd(parsedInput.request)
            pendingApps = parsedInput.apps
            phoneControl = parsedInput.phoneControl && !mapleDiveArmed
            phoneScreenMode = parsedInput.screenMode
        }
        if (isEditingMessage || (versionChanged && input.isNotEmpty() && focusInputOnSync)) {
            focusRequester.requestFocus()
            keyboard?.show()
        }
        wasEditingMessage = isEditingMessage
        syncedVersion = inputSyncVersion
    }

    // 目标与任务列表：输入框上方的进度条和控制行的目标按钮共用同一个面板。
    val conversationTasks = rememberConversationTasks(goalMode.conversationId)
    var showGoalSheet by rememberSaveable(goalMode.conversationId) { mutableStateOf(false) }
    val accessSheet = rememberSaveable { mutableStateOf(false) }
    val reasoningSheet = rememberSaveable { mutableStateOf(false) }
    val contextPopover = remember { mutableStateOf(false) }
    var attachmentRequest by remember { mutableStateOf<SlashAction.Attach?>(null) }
    val armPhone: () -> Unit = {
        showPhoneSetup = true
    }
    val host = LocalSlashHost.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val hasStatus = showContextUsage && contextUsage.contextTokens != null
    val canReason = remember(availableReasoningEfforts) {
        AgentUltraMode.thinkingStops(availableReasoningEfforts.ifEmpty { listOf(ReasoningEffort.DEFAULT) }).size > 1
    }

    Column(
        modifier = modifier
            .fillMaxWidth(),
    ) {
        if (host != null) {
            val copyIdLabel = stringResource(R.string.maple_chat_copy_conversation_id)
            SlashMenu(
                input = slash,
                host = host,
                active = inputFocused && !dictationState.active && !showPhoneSetup && !showMapleDiveSheet && !showGoalSheet &&
                    !accessSheet.value && !reasoningSheet.value && !contextPopover.value,
                availability = SlashAvailability(
                    editing = isEditingMessage, running = isStreaming || isCompacting,
                    compact = canCompactContext && !isStreaming && !isCompacting && !isEditingMessage,
                    status = hasStatus, reasoning = canReason, hasConversation = goalMode.conversationId != null,
                    roleplay = !goalMode.available, image = host.imageModel, changingModel = host.changingModel,
                    branching = host.branching,
                ),
                conversationId = goalMode.conversationId,
                quickMessages = quickMessages,
            ) { command ->
                // 跳转或新建可能当帧销毁输入器；先把已移除命令的草稿交回原存储。
                val draft = AppContextPromptCodec.append(textFieldState.text.toString(), pendingApps, phoneControl && !mapleDiveArmed, phoneScreenMode)
                if (!isEditingMessage) ComposerDraftStore.update(context, draft)
                if (command != SlashAction.Chat.Phone && command != SlashAction.Chat.CopyId &&
                    command != SlashAction.Chat.Stop && command != SlashAction.Chat.Compact) {
                    keyboard?.hide()
                    focus.clearFocus()
                }
                when (command) {
                    SlashAction.Chat.Phone -> armPhone()
                    SlashAction.Chat.Compact -> onCompactContext()
                    SlashAction.Chat.Model -> host.requestModel.value = true
                    SlashAction.Chat.Reasoning -> reasoningSheet.value = true
                    SlashAction.Chat.Goal -> showGoalSheet = true
                    SlashAction.Chat.Access -> accessSheet.value = true
                    SlashAction.Chat.Status -> contextPopover.value = true
                    SlashAction.Chat.New -> host.newConversation()
                    SlashAction.Chat.Branch -> goalMode.conversationId?.let { host.branch(it, draft) }
                    SlashAction.Chat.Stop -> onStop()
                    SlashAction.Chat.CopyId -> goalMode.conversationId?.let { id ->
                        scope.launch {
                            clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(copyIdLabel, id)))
                        }
                    }
                    is SlashAction.Attach -> attachmentRequest = command
                    is SlashAction.Plugin -> pluginOpen(command.target.copy(
                        draft = textFieldState.text.toString(),
                        extra = org.json.JSONObject(command.target.extra.toString())
                            .put("args", "").put("value", org.json.JSONObject().put("args", "")),
                    ))
                }
            }
        }
        PluginMentions(
            input = mentions,
            active = inputFocused && !dictationState.active && !showPhoneSetup && !showMapleDiveSheet && !showGoalSheet &&
                !accessSheet.value && !reasoningSheet.value && !contextPopover.value,
        )
        PluginChatDocks()
        if (recognitionEnabled) SpeechInputFeedback(dictation, holdCancelling = holdCancelling)
        AgentTaskStripSlot(
            tasks = conversationTasks,
            onClick = { showGoalSheet = true },
            modifier = Modifier.padding(bottom = 8.dp),
        )
        SubagentShelfSlot(modifier = Modifier.padding(bottom = 8.dp))
        AnimatedVisibility(
            visible = queuedMessages.isNotEmpty(),
            enter = InputStripEnter,
            exit = InputStripExit,

        ) {
            AgentChatQueueStrip(
                queuedMessages = queuedMessages,
                isStreaming = isStreaming,
                onSteer = onSteerQueuedMessage,
                onRecall = { id -> onRecallQueuedMessage(id, textFieldState.text.toString()) },
                onRemove = onRemoveQueuedMessage,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }
        AnimatedVisibility(
            visible = pendingFileReferences.isNotEmpty(),
            enter = InputStripEnter,
            exit = InputStripExit,

        ) {
            PendingFileReferenceStrip(
                references = pendingFileReferences,
                onRemoveReference = onRemoveFileReference,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = pendingApps.isNotEmpty(),
            enter = InputStripEnter,
            exit = InputStripExit,
        ) {
            PendingAppStrip(
                apps = pendingApps,
                onRemove = { packageName -> pendingApps = pendingApps.filterNot { it.packageName == packageName } },
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = phoneControl && !mapleDiveArmed && !isEditingMessage,
            enter = InputStripEnter,
            exit = InputStripExit,
        ) {
            PhoneControlChip(
                onRemove = { phoneControl = false },
                screenMode = phoneScreenMode,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = mapleDiveArmed && !isEditingMessage,
            enter = InputStripEnter,
            exit = InputStripExit,
        ) {
            PhoneControlChip(
                onRemove = { onMapleDiveArmedChange(false) },
                modifier = Modifier.padding(bottom = 8.dp),
                label = stringResource(R.string.maple_dive_title),
                removeDescription = stringResource(R.string.maple_phone_ui_remove),
                icon = Icons.Rounded.Layers,
            )
        }

        AnimatedVisibility(
            visible = pendingImages.isNotEmpty(),
            enter = InputStripEnter,
            exit = InputStripExit,

        ) {
            PendingImageStrip(
                images = pendingImages,
                onRemoveImage = onRemoveImage,
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        // 快捷消息只在输入框为空、且不在编辑旧消息时出现；点按只填入输入框，不直接发送。
        AnimatedVisibility(
            visible = quickMessages.isNotEmpty() && !isEditingMessage && inputEmpty,
            enter = InputStripEnter,
            exit = InputStripExit,
        ) {
            QuickMessageStrip(
                messages = quickMessages,
                onPick = { message ->
                    textFieldState.setTextAndPlaceCursorAtEnd(message.content)
                    focusRequester.requestFocus()
                    keyboard?.show()
                },
                modifier = Modifier.padding(bottom = 8.dp),
            )
        }

        AnimatedVisibility(
            visible = isEditingMessage,
            enter = InputStripEnter,
            exit = InputStripExit,
        ) {
            Text(
                text = if (preserveFollowingMessages) {
                    stringResource(R.string.chat_edit_preserve_following)
                } else if (editHasLaterTurns) {
                    stringResource(R.string.chat_edit_replace_later)
                } else {
                    stringResource(R.string.chat_edit_replace_message)
                },
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                // 与输入框内正文同一起点（容器 10dp + 文本 8dp）。
                modifier = Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
            )
        }

        PluginChatComposer(draft = { textFieldState.text.toString() }, isStreaming = isStreaming || isCompacting)

        val pluginTheme = LocalPluginTheme.current
        val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
        val inputBg = if (!isDark && MiuixTheme.colorScheme.surfaceContainer == MiuixTheme.colorScheme.surface) {
            Color(0xFFF5F6F8)
        } else {
            MiuixTheme.colorScheme.surfaceContainer
        }
        val defaultInputBorderColor = MiuixTheme.colorScheme.outline.copy(alpha = 0.5f)
        val inputBorderColor by animateColorAsState(
            targetValue = when {
                isHoldingSpeech && holdCancelling -> StatusError.copy(alpha = 0.45f)
                isHoldingSpeech -> MiuixTheme.colorScheme.primary.copy(alpha = 0.38f)
                else -> defaultInputBorderColor
            },
            animationSpec = MapleMotion.fast(),
            label = "input_container_border",
        )
        val inputBorderWidth by animateDpAsState(
            targetValue = if (isHoldingSpeech) 1.dp else 0.5.dp,
            animationSpec = MapleMotion.spatial(),
            label = "input_container_border_width",
        )
        val inputShape = remember { GlassShape(24.dp) }
        val pluginComposer = pluginComposerSurface(inputShape)
        // Ultra：两道流光线条沿输入框边缘快速流动，尾部散成小像素；按住说话时让位给语音描边。
        val marqueeActive = ultraMode && !isHoldingSpeech
        val marqueeClock = rememberUltraClock(marqueeActive)
        val marqueePresence by animateFloatAsState(
            targetValue = if (marqueeActive) 1f else 0f,
            animationSpec = MapleMotion.standard(),
            label = "ultra_marquee",
        )
        val marqueePalette = ultraPalette()
        var inputContainerTopPx by remember { mutableFloatStateOf(0f) }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coordinates ->
                    inputContainerTopPx = coordinates.boundsInWindow().top
                },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .mapleGlassDropShadow(inputShape)
                    .then(pluginComposer ?: Modifier.glassPanel(
                        backdrop = glassBackdrop,
                        shape = inputShape,
                        style = GlassDefaults.style(isDark),
                        material = GlassMaterials.puredThinGlass(isDark),
                        stroke = GlassEdgeStrokes.forTheme(
                            isDark = isDark,
                            light = GlassEdgeStrokes.SmallLight,
                            dark = GlassEdgeStrokes.SmallDark,
                        ),
                        shadow = null,
                        shading = false,
                        fallback = Modifier
                            .squircleSurface(
                                color = inputBg,
                                cornerRadius = 24.dp,
                            )
                            .squircleBorder(
                                width = inputBorderWidth,
                                color = inputBorderColor,
                                cornerRadius = 24.dp,
                            ),
                    ))
                    .then(
                        if (isHoldingSpeech && glassBackdrop != null && isRuntimeShaderSupported()) {
                            Modifier.border(inputBorderWidth, inputBorderColor, inputShape)
                        } else {
                            Modifier
                        },
                    )
                    .ultraPixelMarquee(
                        palette = marqueePalette,
                        cornerRadius = 24.dp,
                        presence = { marqueePresence },
                        time = { marqueeClock.floatValue },
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 36.dp)
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    // 占位文字与输入正文共用同一行高，首字输入时基线不跳动。
                    val inputTextStyle = MiuixTheme.textStyles.body1.copy(
                        lineHeight = 22.sp,
                        lineHeightStyle = EditorialLineHeightStyle,
                    )
                    val character = LocalRoleplayChat.current
                    if (inputBlank) {
                        val hintColor by animateColorAsState(
                            targetValue = when {
                                isHoldingSpeech && holdCancelling -> StatusError
                                isHoldingSpeech -> MiuixTheme.colorScheme.primary
                                else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                            },
                            animationSpec = MapleMotion.fast(),
                            label = "input_hint_color",
                        )
                        Text(
                            text = when {
                                isHoldingSpeech && holdCancelling ->
                                    stringResource(R.string.speech_hold_release_to_cancel)
                                isHoldingSpeech -> stringResource(R.string.voice_release_to_send)
                                // 角色对话的占位文字跟随角色，避免“交给 Eta”打断沉浸感。
                                character != null && isStreaming ->
                                    stringResource(R.string.chat_character_typing, character.characterName)
                                character != null -> stringResource(R.string.chat_character_input_hint, character.characterName)
                                isStreaming -> stringResource(R.string.chat_eta_working)
                                else -> stringResource(R.string.chat_input_hint)
                            },
                            style = inputTextStyle,
                            color = hintColor,
                        )
                    }
                    BasicTextField(
                        state = textFieldState,
                        outputTransformation = conversationOutput,
                        onTextLayout = { getResult -> inputLayout.layout = getResult },
                        scrollState = inputScrollState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .conversationLinkTaps(textFieldState, inputScrollState, inputLayout)
                            .onPreviewKeyEvent { mentions.onKey?.invoke(it) == true || slash.onKey?.invoke(it) == true }
                            .focusRequester(focusRequester)
                            .onFocusChanged { inputFocused = it.isFocused },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        textStyle = inputTextStyle.copy(color = MiuixTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MiuixTheme.colorScheme.primary),
                        lineLimits = TextFieldLineLimits.MultiLine(
                            minHeightInLines = 1,
                            maxHeightInLines = 6,
                        ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 左侧一组只占剩余宽度：右侧的停止与发送先按原尺寸量好，空间不够时由左侧让出，不会被挤压变形。
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (isEditingMessage) {
                            IconButton(
                                onClick = onCancelMessageEdit,
                                minWidth = ChatInputActionSize,
                                minHeight = ChatInputActionSize,
                            ) {
                                Icon(
                                    imageVector = MapleIcons.Close,
                                    contentDescription = stringResource(R.string.ui_cancel_edit_c698df),
                                    modifier = Modifier.size(ChatInputActionIconSize),
                                    tint = MiuixTheme.colorScheme.onSurface,
                                )
                            }
                        } else {
                            AgentAttachmentPickerButton(
                                requested = attachmentRequest,
                                onRequestHandled = { attachmentRequest = null },
                                glassBackdrop = glassBackdrop,
                                inputContainerTopPx = inputContainerTopPx,
                                onAttachImage = onAttachImage,
                                onAttachFiles = onAttachFiles,
                                onAttachFolder = onAttachFolder,
                                onAttachFilePath = onAttachFilePath,
                                pluginDraft = { textFieldState.text.toString() },
                                onAttachApp = { app ->
                                    if (pendingApps.none { it.packageName == app.packageName }) {
                                        pendingApps = pendingApps + app
                                    }
                                },
                                onPhoneControl = armPhone,
                                onMapleDive = {
                                    haptics.click()
                                    dictation.cancel()
                                    keyboard?.hide()
                                    showMapleDiveSheet = true
                                },
                            )

                            Spacer(modifier = Modifier.width(2.dp))

                            // 访问权限与思考强度在任何模型上都显示，不随模型能力消失。
                            AgentAccessControl(sheet = accessSheet)

                            Spacer(modifier = Modifier.width(6.dp))

                            if (goalMode.available) {
                                AgentGoalButton(
                                    goalMode = goalMode,
                                    goal = conversationTasks.goal,
                                    onClick = { showGoalSheet = true },
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }

                            ThinkingEffortControl(
                                sheet = reasoningSheet,
                                effort = reasoningEffort,
                                ultraMode = ultraMode,
                                options = availableReasoningEfforts,
                                enabled = !isStreaming,
                                onEffortChange = onReasoningEffortChange,
                                onUltraModeChange = onUltraModeChange,
                                // 运行中打开输入框（聚焦或已有内容）时右侧会多出停止键：思考胶囊收成图标让出宽度。
                                compact = isStreaming && (inputFocused || canSend),
                            )
                        }
                    }

                        if (hasStatus) {
                            AgentContextUsageButton(
                                popover = contextPopover,
                                usage = contextUsage,
                                onCompact = onCompactContext,
                                canCompact = canCompactContext && !isStreaming,
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        if (recognitionEnabled) {
                            SpeechDictationButton(
                                controller = dictation,
                                enabled = !isCompacting,
                                holdCancelling = holdCancelling,
                                onHoldCancellingChange = { holdCancelling = it },
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                        }

                        val showStreamingSend = isStreaming && !isCompacting && canSend
                        val submitCurrentDraft: (Boolean) -> Unit = { interrupt ->
                            if (canSend) {
                                dictation.cancel()
                                val command = if (!isEditingMessage && pendingImages.isEmpty() &&
                                    pendingFileReferences.isEmpty() && pendingApps.isEmpty() && !phoneControl
                                ) slash.pluginSubmission() else null
                                if (command != null) {
                                    textFieldState.clearText()
                                    slash.pluginCommand = null
                                    pluginOpen(command)
                                } else {
                                    val submittedText = AppContextPromptCodec.appendForSubmission(
                                        context, textFieldState.text.toString(), pendingApps, phoneControl && !mapleDiveArmed, phoneScreenMode,
                                    )
                                    textFieldState.clearText()
                                    pendingApps = emptyList()
                                    phoneControl = false
                                    if (interrupt) {
                                        onInterruptAndSubmit(submittedText)
                                    } else {
                                        onSubmit(submittedText)
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = showStreamingSend,
                            enter = fadeIn(MapleMotion.fast()) + scaleIn(MapleMotion.spatial(), initialScale = 0.78f) + expandHorizontally(MapleMotion.spatial()),
                            exit = fadeOut(MapleMotion.exit()) + scaleOut(MapleMotion.spatial(), targetScale = 0.78f) + shrinkHorizontally(MapleMotion.spatial()),
                        ) {
                            IconButton(
                                onClick = {
                                    haptics.click()
                                    onStop()
                                },
                                minWidth = ChatInputActionSize,
                                minHeight = ChatInputActionSize,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(SendButtonVisualSize)
                                        .clip(CircleShape)
                                        .background(MiuixTheme.colorScheme.surfaceContainerHigh),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    StopGlyph(
                                        color = MiuixTheme.colorScheme.onSurface,
                                        size = StopGlyphSize,
                                        contentDescription = stringResource(R.string.chat_stop),
                                    )
                                }
                            }
                        }

                        val showPrimaryStop = isStreaming && !showStreamingSend
                        val sendCircleSize = 32.dp
                        val ink = MiuixTheme.colorScheme.onSurface.copy(alpha = 1f)
                        val sendShape = pluginTheme?.sendShape() ?: CircleShape
                        val themedSendFill = pluginTheme?.sendFill(MiuixTheme.colorScheme) ?: MiuixTheme.colorScheme.primary
                        val themedSendText = pluginTheme?.sendText(MiuixTheme.colorScheme) ?: MiuixTheme.colorScheme.onPrimary
                        val sendButtonColor by animateColorAsState(
                            targetValue = when {
                                // 停止与发送同色，运行中只换图标；不用正文色整块填充（浅色下是一整块黑）。
                                showPrimaryStop -> themedSendFill
                                canSend -> themedSendFill
                                else -> ink.copy(alpha = if (isDark) 0.08f else 0.06f)
                            },
                            animationSpec = MapleMotion.fast(),
                            label = "send_button_color",
                        )
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(sendShape)
                                .combinedClickable(
                                    enabled = isStreaming || canSend,
                                    onClick = {
                                        haptics.click()
                                        if (showPrimaryStop) {
                                            onStop()
                                        } else {
                                            submitCurrentDraft(false)
                                        }
                                    },
                                    onLongClick = if (showStreamingSend) {
                                        {
                                            haptics.longPress()
                                            submitCurrentDraft(true)
                                        }
                                    } else {
                                        null
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(sendCircleSize)
                                    .clip(sendShape)
                                    .background(sendButtonColor)
                                    .then(pluginSendBorder(sendShape)),
                                contentAlignment = Alignment.Center,
                            ) {
                                AnimatedContent(
                                    targetState = showPrimaryStop,
                                    transitionSpec = {
                                        (fadeIn(MapleMotion.fast()) + scaleIn(MapleMotion.spatial(), initialScale = 0.72f))
                                            .togetherWith(
                                                fadeOut(MapleMotion.exit()) +
                                                    scaleOut(MapleMotion.spatial(), targetScale = 0.72f)
                                            )
                                    },
                                    label = "send_stop_icon",
                                ) { stopIcon ->
                                    if (stopIcon) {
                                        StopGlyph(
                                            color = themedSendText,
                                            size = PrimaryStopGlyphSize,
                                            contentDescription = stringResource(R.string.chat_stop),
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.ArrowUpward,
                                            contentDescription = if (isEditingMessage && preserveFollowingMessages) {
                                                stringResource(R.string.chat_save_message)
                                            } else {
                                                stringResource(R.string.chat_send)
                                            },
                                            modifier = Modifier.size(17.dp),
                                            tint = if (canSend) {
                                                themedSendText
                                            } else {
                                                ink.copy(alpha = if (isDark) 0.28f else 0.24f)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                }
            }
        }
    }

    MapleDiveStartSheet(
        show = showMapleDiveSheet,
        onDismiss = { showMapleDiveSheet = false },
        onStart = { showInput ->
            phoneControl = false
            onMapleDiveArmedChange(!showInput)
            if (showInput) {
                MapleDiveEntry.open(context)
            }
        },
        glassBackdrop = glassBackdrop,
    )

    PhoneControlSetupDialog(
        show = showPhoneSetup,
        onDismiss = { showPhoneSetup = false },
        onReady = { mode ->
            showPhoneSetup = false
            onMapleDiveArmedChange(false)
            phoneControl = true
            phoneScreenMode = mode
            haptics.confirm()
        },
        onOpenVirtualSettings = LocalSlashHost.current?.openVirtualDisplaySettings?.let { open -> {
            showPhoneSetup = false
            open()
        } },
    )

    AgentGoalSheet(
        show = showGoalSheet,
        goalMode = goalMode,
        tasks = conversationTasks,
        resumeSubmits = !isStreaming && !isCompacting && !isEditingMessage &&
            textFieldState.text.isBlank() && pendingImages.isEmpty() && pendingFileReferences.isEmpty(),
        onArmedChange = onGoalModeArmedChange,
        onDraftMaxContinuationsChange = onDraftGoalMaxContinuationsChange,
        onSubmitPrompt = onSubmit,
        onDismiss = { showGoalSheet = false },
    )
}

@Composable
private fun PendingImageStrip(
    images: List<PendingImageUi>,
    onRemoveImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val imagePreviewer = LocalChatImagePreviewer.current
    val itemBounds = remember { HashMap<String, Rect>() }
    var previousCount by remember { mutableIntStateOf(images.size) }
    LaunchedEffect(images.size) {
        if (images.size > previousCount && images.isNotEmpty()) {
            listState.animateScrollToItem(images.lastIndex)
        }
        previousCount = images.size
    }
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        itemsIndexed(
            items = images,
            key = { _, item -> item.id },
        ) { index, image ->
            Box(
                modifier = Modifier
                    .animateItem(
                        fadeInSpec = null,
                        placementSpec = MapleMotion.spatial(),
                        fadeOutSpec = MapleMotion.exit(),
                    )
                    .attachmentItemEntrance()
                    .size(64.dp)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) itemBounds[image.id] = coords.boundsInWindow()
                    }
                    .graphicsLayer {
                        alpha = if (imagePreviewer?.isPresenting(PendingImagesGroupKey, index) == true) 0f else 1f
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(MiuixTheme.colorScheme.surfaceContainer)
                    .border(
                        width = 0.5.dp,
                        color = MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                    )
                    .then(
                        if (imagePreviewer != null) {
                            Modifier.clickable {
                                imagePreviewer.open(
                                    images = images.map { it.dataUrl },
                                    initialIndex = index,
                                    groupKey = PendingImagesGroupKey,
                                    sourceBoundsProvider = { page -> images.getOrNull(page)?.let { itemBounds[it.id] } },
                                    sourceCornerRadius = 12.dp,
                                )
                            }
                        } else {
                            Modifier
                        },
                    ),
            ) {
                rememberDataUrlBitmap(image.dataUrl)?.let { bitmap ->
                    Image(
                        bitmap = bitmap,
                        contentDescription = stringResource(R.string.chat_view_image),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                }
                // 可见圆点保持小巧，触控区放大到右上角 32dp，避免误触缩略图。
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(32.dp)
                        .clickable(interactionSource = null, indication = null) { onRemoveImage(image.id) },
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(4.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.ui_remove_image_089db3),
                            modifier = Modifier.size(11.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
        }
    }
}

private const val PendingImagesGroupKey = "pending_images_strip"

/**
 * 停止图标：直接画圆角方块。Material 的 Stop 图标在 24 视口里只占一半，缩到按钮里只剩几个像素。
 */
@Composable
private fun StopGlyph(
    color: Color,
    size: Dp,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .semantics { this.contentDescription = contentDescription }
            .size(size)
            .clip(RoundedCornerShape(size * 0.25f))
            .background(color),
    )
}
