package io.github.mangi.eta.ui.screens.terminal

import io.github.mangi.eta.ui.components.MapleIcons
import android.content.ClipData
import android.util.LruCache
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.isLinux
import io.github.mangi.eta.ui.state.TerminalBlockUi
import io.github.mangi.eta.ui.state.UserTerminalStore
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.TopLayer
import io.github.mangi.eta.ui.components.ansiPlainText
import io.github.mangi.eta.ui.components.ansiToAnnotatedString
import io.github.mangi.eta.ui.components.captureGlassBackdrop
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.plugin.PluginTerminalActions
import io.github.mangi.eta.ui.components.rememberGlassBackdrop
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassPopup
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 用户手动终端：块式输出（命令、输出、退出码），给人用；与 AI 工具调用的任务模型分开。
 * 会话由 [UserTerminalStore] 持有，离开页面后正在运行的命令仍在常驻会话里继续。
 */
@Composable
internal fun UserTerminalScreen(
    store: UserTerminalStore,
    onOpenEnvironment: () -> Unit,
    onOpenConsole: (() -> Unit)? = null,
    initialInput: String? = null,
) {
    val liveState = store.uiState.collectAsStateWithLifecycle()
    // 命令输出只刷新块列表，工具栏、输入与弹层只读取会话状态。
    val state by remember(liveState) {
        derivedStateOf { liveState.value.copy(blocks = emptyList()) }
    }
    val hasBlocks by remember(liveState) {
        derivedStateOf { liveState.value.blocks.isNotEmpty() }
    }
    val input = rememberTextFieldState(initialText = initialInput.orEmpty())
    var showTasks by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var followTrigger by remember { mutableIntStateOf(0) }
    LifecycleStartEffect(store) {
        val refresh = scope.launch { store.refreshLinuxReady() }
        store.refreshDaemonTasks()
        onStopOrDispose { refresh.cancel() }
    }
    val showLinuxGuide = state.environment.isLinux && !state.linuxReady
    val terminalChanged = stringResource(R.string.maple_plugin_seams_terminal_changed)
    val pluginInsert: (String) -> Unit = remember(store, input, state.activeSessionId, state.cwd, terminalChanged) {
        val sessionId = state.activeSessionId
        val cwd = state.cwd
        val insert: (String) -> Unit = { text ->
            val current = store.uiState.value
            check(sessionId != null && current.activeSessionId == sessionId && current.cwd == cwd) { terminalChanged }
            input.setTextAndPlaceCursorAtEnd(text)
        }
        insert
    }

    fun submit() {
        val command = input.text.toString().trim()
        if (command.isEmpty()) return
        followTrigger += 1
        // 运行中输入发给前台进程 stdin，否则作为新命令执行。
        if (state.running) {
            store.sendInput(command)
        } else {
            store.send(command)
        }
        input.clearText()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        TerminalToolbar(
            environment = state.environment,
            linuxEnvironment = state.linuxEnvironment,
            onSwitchEnvironment = { environment -> scope.launch { store.switchEnvironment(environment) } },
            sessionCount = state.sessions.size,
            daemonRunning = state.daemonTasks.any { it.running },
            onOpenSessions = { showSessions = true },
            onOpenTasks = {
                store.refreshDaemonTasks()
                showTasks = true
            },
            modeTarget = if (onOpenConsole != null) TerminalModeTarget.CONSOLE else null,
            onSwitchMode = { onOpenConsole?.invoke() },
        )
        PluginTerminalActions(
            terminalId = state.activeSessionId.orEmpty(),
            cwd = state.cwd,
            enabled = !showLinuxGuide && state.activeSessionId != null,
            onInsert = pluginInsert,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            // 引导、空态与输出列表三种主体之间淡入淡出，避免环境就绪或首条输出到达时硬切。
            val body = when {
                showLinuxGuide -> TerminalBody.LinuxGuide
                !hasBlocks -> TerminalBody.Empty
                else -> TerminalBody.Blocks
            }
            MapleCrossfade(state = body, modifier = Modifier.fillMaxSize()) { target ->
                when (target) {
                    TerminalBody.LinuxGuide -> LinuxGuide(onOpenEnvironment = onOpenEnvironment)
                    TerminalBody.Empty -> EmptyHint(state.failMessage)
                    TerminalBody.Blocks -> LiveBlockList(
                        store = store,
                        sessionId = state.activeSessionId,
                        followTrigger = followTrigger,
                        onReinput = { input.setTextAndPlaceCursorAtEnd(it) },
                    )
                }
            }
        }
        if (!showLinuxGuide) {
            InputPanel(
                input = input,
                cwd = state.cwd,
                running = state.running,
                onSubmit = ::submit,
                onStop = store::stop,
            )
        }
    }

    DaemonTasksDialog(
        show = showTasks,
        tasks = state.daemonTasks,
        onDismiss = { showTasks = false },
        onStop = store::stopDaemonTask,
        onLoadLogs = store::daemonLogs,
    )

    SessionListDialog(
        show = showSessions,
        rows = state.sessions.map { session ->
            SessionDialogRow(
                id = session.id,
                environment = session.environment,
                subtitle = session.cwd,
                active = session.id == state.activeSessionId,
                running = session.running,
                alive = session.alive,
            )
        },
        onDismiss = { showSessions = false },
        onSelect = store::switchSession,
        onRestart = store::restartSession,
        onClose = store::closeSession,
        onNew = store::newSession,
    )
}

private enum class TerminalBody { LinuxGuide, Empty, Blocks }

@Composable
private fun LiveBlockList(store: UserTerminalStore, sessionId: String?, followTrigger: Int, onReinput: (String) -> Unit) {
    val blocksFlow = remember(store) { store.uiState.map { it.blocks }.distinctUntilChanged() }
    val initialBlocks = remember(store) { store.uiState.value.blocks }
    val blocks by blocksFlow.collectAsStateWithLifecycle(initialValue = initialBlocks)
    BlockList(sessionId = sessionId, blocks = blocks, followTrigger = followTrigger, onReinput = onReinput)
}
private const val BLOCK_BOTTOM_SENTINEL_KEY = "terminal-block-bottom-sentinel"

@Composable
private fun BlockList(
    sessionId: String?,
    blocks: List<TerminalBlockUi>,
    followTrigger: Int,
    onReinput: (String) -> Unit,
) {
    key(sessionId) {
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = blocks.size)
        val tail = blocks.lastOrNull()
        val contentKey = remember(
            blocks.size,
            tail?.id,
            tail?.revision,
            tail?.running,
            tail?.exitCode,
            tail?.truncated,
        ) {
            listOf(blocks.size, tail?.id, tail?.revision, tail?.running, tail?.exitCode, tail?.truncated)
        }
        val autoFollow = rememberTerminalAutoFollow(listState = listState, contentKey = contentKey)
        LaunchedEffect(followTrigger) {
            if (followTrigger > 0) {
                autoFollow.snapToBottom()
            }
        }
        val listBackdrop = rememberGlassBackdrop()
        val scrollButtonTransition = updateTransition(
            targetState = autoFollow.showScrollToBottom,
            label = "blockListScrollToBottom",
        )
        val buttonActive = scrollButtonTransition.currentState || scrollButtonTransition.targetState
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(autoFollow.nestedScrollConnection)
                    .captureGlassBackdrop(if (buttonActive) listBackdrop else null),
                // 尾部 1.dp 哨兵与 14.dp 间距共同构成底边距，既保持原留白，也让单块高于整屏时能直接滚到块尾。
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 0.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(items = blocks, key = { it.id }, contentType = { it.isSystem }) { block ->
                    Box(modifier = mapleAnimateItem()) {
                        if (block.isSystem) {
                            SystemBlock(block)
                        } else {
                            CommandBlock(block = block, onReinput = onReinput)
                        }
                    }
                }
                item(key = BLOCK_BOTTOM_SENTINEL_KEY, contentType = "terminal-bottom-sentinel") {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp),
                    )
                }
            }
            TerminalScrollToBottomButton(
                transition = scrollButtonTransition,
                backdrop = listBackdrop,
                onClick = { autoFollow.scrollToBottom(animate = true) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CommandBlock(
    block: TerminalBlockUi,
    onReinput: (String) -> Unit,
) {
    var showMenu by remember { mutableStateOf(false) }
    var blockBounds by remember { mutableStateOf(Rect.Zero) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val colors = MiuixTheme.colorScheme
    val exitCode = block.exitCode
    val failed = exitCode != null && exitCode != 0
    val haptics = rememberMapleHaptics()
    Box {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { blockBounds = it.boundsInWindow() }
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                    onLongClick = {
                        haptics.longPress()
                        showMenu = true
                    },
                ),
        ) {
            if (block.cwdAtStart.isNotEmpty()) {
                Text(
                    text = block.cwdAtStart,
                    style = MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace),
                    color = colors.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = blockHeader(block.command, promptColor = if (failed) colors.error else colors.primary),
                style = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
                color = colors.onSurface,
                modifier = Modifier.padding(top = 2.dp),
            )
            if (block.output.isNotEmpty()) {
                val parsedOutput = rememberTerminalOutput(block)
                Text(
                    text = parsedOutput,
                    style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
                    color = colors.onSurface.copy(alpha = 0.86f),
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            BlockFooter(block = block, failed = failed)
        }
        BlockMenu(
            show = showMenu,
            hasOutput = block.output.isNotEmpty(),
            anchorBounds = blockBounds,
            onDismiss = { showMenu = false },
            onCopyCommand = { scope.launch { clipboard.setPlainText(block.command) } },
            onCopyOutput = {
                scope.launch {
                    val plain = withContext(Dispatchers.Default) { ansiPlainText(block.output) }
                    clipboard.setPlainText(plain)
                }
            },
            onReinput = { onReinput(block.command) },
        )
    }
}

private data class TerminalRenderedOutput(val source: String, val text: AnnotatedString)

/** 保留最近可见块的派生文本；重新进入终端直接复用，流式更新只在后台重解析。 */
private val terminalOutputCache = LruCache<Long, TerminalRenderedOutput>(32)

@Composable
private fun rememberTerminalOutput(block: TerminalBlockUi): AnnotatedString {
    val cached = terminalOutputCache.get(block.id)?.takeIf { it.source == block.output }?.text
    val rendered by produceState(cached, block.id, block.output) {
        value = withContext(Dispatchers.Default) {
            val output = ansiToAnnotatedString(block.output)
            terminalOutputCache.put(block.id, TerminalRenderedOutput(block.output, output))
            output
        }
    }
    return rendered ?: AnnotatedString("")
}

@Composable
private fun BlockFooter(block: TerminalBlockUi, failed: Boolean) {
    val colors = MiuixTheme.colorScheme
    val labels = buildList {
        if (failed) add(stringResource(R.string.terminal_exit_code, block.exitCode ?: 0) to colors.error)
        if (block.truncated) add(stringResource(R.string.terminal_output_truncated) to colors.onSurfaceVariantSummary)
    }
    if (!block.running && labels.isEmpty()) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 6.dp),
    ) {
        if (block.running) {
            InfiniteProgressIndicator(size = 12.dp)
            Text(
                text = stringResource(R.string.terminal_running),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary,
            )
        }
        labels.forEach { (text, color) ->
            Text(text = text, style = MiuixTheme.textStyles.footnote2, color = color)
        }
    }
}

@Composable
private fun blockHeader(command: String, promptColor: Color): AnnotatedString =
    remember(command, promptColor) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = promptColor, fontWeight = FontWeight.Bold)) { append("❯ ") }
            append(command)
        }
    }

private suspend fun Clipboard.setPlainText(text: String) {
    setClipEntry(ClipEntry(ClipData.newPlainText(null, text)))
}

@Composable
private fun BlockMenu(
    show: Boolean,
    hasOutput: Boolean,
    anchorBounds: Rect,
    onDismiss: () -> Unit,
    onCopyCommand: () -> Unit,
    onCopyOutput: () -> Unit,
    onReinput: () -> Unit,
) {
    val copyCommandText = stringResource(R.string.terminal_copy_command)
    val copyOutputText = stringResource(R.string.terminal_copy_output)
    val reinputText = stringResource(R.string.terminal_reinput)
    val overlayBackdrop = currentGlassOverlayBackdrop()
    val haptics = rememberMapleHaptics()
    TopLayer {
        GlassPopup(
            show = show,
            onDismissRequest = onDismiss,
            anchorBounds = anchorBounds,
            backdrop = overlayBackdrop,
        ) {
            GlassPopupItem(
                text = copyCommandText,
                icon = MapleIcons.Copy,
                onClick = {
                    haptics.click()
                    onDismiss()
                    onCopyCommand()
                },
            )
            GlassPopupItem(
                text = copyOutputText,
                icon = MapleIcons.Copy,
                enabled = hasOutput,
                onClick = {
                    haptics.click()
                    onDismiss()
                    onCopyOutput()
                },
            )
            GlassPopupItem(
                text = reinputText,
                icon = MapleIcons.Reply,
                onClick = {
                    haptics.click()
                    onDismiss()
                    onReinput()
                },
            )
        }
    }
}

@Composable
private fun SystemBlock(block: TerminalBlockUi) {
    Text(
        text = block.output,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 底部输入区：当前目录在上、命令输入在下。回车直接执行；
 * 运行中输入框为空时尾部按钮变为停止，有内容时发送到前台进程的 stdin。
 */
@Composable
private fun InputPanel(
    input: TextFieldState,
    cwd: String,
    running: Boolean,
    onSubmit: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = MiuixTheme.colorScheme
    val canSend = input.text.isNotBlank()
    val haptics = rememberMapleHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
    ) {
        if (cwd.isNotEmpty()) {
            Text(
                text = cwd,
                style = MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace),
                color = colors.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
            )
        }
        TextField(
            state = input,
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
            label = stringResource(
                if (running) R.string.terminal_input_running_hint else R.string.terminal_input_hint,
            ),
            useLabelAsPlaceholder = true,
            keyboardOptions = KeyboardOptions(
                imeAction = ImeAction.Send,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { onSubmit() },
            textStyle = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
            trailingIcon = {
                val stopMode = running && !canSend
                IconButton(
                    onClick = {
                        haptics.click()
                        if (stopMode) onStop() else onSubmit()
                    },
                    enabled = stopMode || canSend,
                    minWidth = 36.dp,
                    minHeight = 36.dp,
                    backgroundColor = when {
                        stopMode -> colors.error.copy(alpha = 0.12f)
                        canSend -> colors.primary
                        else -> Color.Transparent
                    },
                    cornerRadius = 18.dp,
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    Icon(
                        imageVector = if (stopMode) Icons.Rounded.Stop else Icons.Rounded.ArrowUpward,
                        contentDescription = stringResource(
                            if (stopMode) R.string.terminal_stop else R.string.terminal_send,
                        ),
                        modifier = Modifier.size(18.dp),
                        tint = when {
                            stopMode -> colors.error
                            canSend -> colors.onPrimary
                            else -> colors.onSurfaceVariantSummary.copy(alpha = 0.5f)
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun LinuxGuide(onOpenEnvironment: () -> Unit) {
    TerminalPlaceholder(
        icon = Icons.Rounded.Terminal,
        message = stringResource(R.string.terminal_linux_not_ready),
        actionText = stringResource(R.string.terminal_open_environment),
        onAction = onOpenEnvironment,
    )
}

@Composable
private fun EmptyHint(message: String? = null) {
    TerminalPlaceholder(
        icon = Icons.Rounded.Terminal,
        message = message ?: stringResource(R.string.terminal_empty_hint),
    )
}

/** 终端区域的居中占位：空态、环境未就绪与会话断开共用同一种层级与留白。 */
@Composable
internal fun TerminalPlaceholder(
    icon: ImageVector,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionText: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .squircleBackground(colors.surfaceContainer, 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = colors.onSurfaceVariantSummary,
            )
        }
        Text(
            text = message,
            style = MiuixTheme.textStyles.footnote1,
            color = colors.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 14.dp),
        )
        if (actionText != null && onAction != null) {
            MapleInlineButton(
                text = actionText,
                onClick = onAction,
                primary = true,
                modifier = Modifier.padding(top = 18.dp),
            )
        }
        if (secondaryActionText != null && onSecondaryAction != null) {
            MapleInlineButton(
                text = secondaryActionText,
                onClick = onSecondaryAction,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}
