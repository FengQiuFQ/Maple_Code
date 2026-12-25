package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.TerminalKey
import io.github.mangi.eta.agent.terminal.TerminalModifiers
import io.github.mangi.eta.ui.state.ConsoleStore
import io.github.mangi.eta.ui.state.ConsoleFrame
import io.github.mangi.eta.ui.state.ConsoleUiState
import io.github.mangi.eta.ui.state.UserTerminalStore
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.plugin.PluginTerminalActions
import io.github.mangi.eta.ui.components.captureGlassBackdrop
import io.github.mangi.eta.ui.components.rememberGlassBackdrop
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 终端入口：PTY 可用时默认进入交互式控制台，块式终端作为“跑一条命令看结果”的简洁模式。 */
@Composable
internal fun TerminalEntryScreen(
    terminalStore: UserTerminalStore,
    consoleStore: ConsoleStore,
    onOpenEnvironment: () -> Unit,
    initialCwd: String? = null,
    initialInput: String? = null,
) {
    val ptySupportedFlow = remember(consoleStore) {
        consoleStore.uiState.map { it.ptySupported }.distinctUntilChanged()
    }
    val initialPtySupported = remember(consoleStore) { consoleStore.uiState.value.ptySupported }
    val ptySupported by ptySupportedFlow.collectAsStateWithLifecycle(
        initialValue = initialPtySupported,
    )
    val hasInitialParams = initialCwd != null || initialInput != null
    var consoleMode by rememberSaveable { mutableStateOf(!hasInitialParams) }
    var initialParamsHandled by rememberSaveable { mutableStateOf(!hasInitialParams) }
    var initialSessionOpened by rememberSaveable { mutableStateOf(false) }
    var environmentReady by remember(terminalStore, consoleStore) { mutableStateOf(initialPtySupported != null) }
    val scope = rememberCoroutineScope()
    // 入口统一刷新，两个终端页面不再各自重复探测；首次真实状态就绪后才创建会话。
    LifecycleStartEffect(terminalStore, consoleStore) {
        val refresh = scope.launch {
            terminalStore.refreshLinuxReady()
            consoleStore.refreshLinuxEnvironment()
            consoleStore.probePtySupport()
            environmentReady = true
            terminalStore.refreshDaemonTasks()
        }
        onStopOrDispose { refresh.cancel() }
    }
    LaunchedEffect(environmentReady, initialCwd, initialInput) {
        if (environmentReady && !initialParamsHandled) {
            initialSessionOpened = terminalStore.openInputSession(initialCwd)
            initialParamsHandled = true
        }
    }
    when {
        // 冷进入只等待终端所需的真实配置；热进入立即复用会话，刷新在后台进行。
        !environmentReady || ptySupported == null || !initialParamsHandled -> Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.surface),
            contentAlignment = Alignment.Center,
        ) {
            MapleLoadingState(text = stringResource(R.string.maple_state_loading))
        }
        consoleMode && ptySupported == true -> ConsoleScreen(
            store = consoleStore,
            terminalStore = terminalStore,
            onExitConsole = { consoleMode = false },
            onOpenEnvironment = onOpenEnvironment,
        )
        else -> UserTerminalScreen(
            store = terminalStore,
            onOpenEnvironment = onOpenEnvironment,
            initialInput = initialInput.takeIf { initialSessionOpened },
            onOpenConsole = if (ptySupported == true) {
                { consoleMode = true }
            } else {
                null
            },
        )
    }
}

/**
 * 控制台：PTY 全屏视图，面向 TUI 与交互式 CLI。
 * 网格区域本身是输入目标，输入法与硬件键盘的输入直接编码为终端字节；键条补齐软键盘没有的按键。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ConsoleScreen(
    store: ConsoleStore,
    terminalStore: UserTerminalStore,
    onExitConsole: () -> Unit,
    onOpenEnvironment: () -> Unit,
) {
    // PTY 帧只交给网格消费；工具栏、键盘与会话弹层不跟随每次终端输出重组。
    val screenStateFlow = remember(store) {
        store.uiState.map { it.copy(frame = ConsoleFrame()) }.distinctUntilChanged()
    }
    val initialScreenState = remember(store) { store.uiState.value.copy(frame = ConsoleFrame()) }
    val state by screenStateFlow.collectAsStateWithLifecycle(
        initialValue = initialScreenState,
    )
    val daemonTasksFlow = remember(terminalStore) {
        terminalStore.uiState.map { it.daemonTasks }.distinctUntilChanged()
    }
    val initialDaemonTasks = remember(terminalStore) { terminalStore.uiState.value.daemonTasks }
    val daemonTasks by daemonTasksFlow.collectAsStateWithLifecycle(
        initialValue = initialDaemonTasks,
    )
    var showTasks by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var composing by remember { mutableStateOf("") }
    var followTrigger by remember { mutableIntStateOf(0) }
    val modifierKeys = remember { ConsoleModifierKeys() }
    val keyboard = remember { ConsoleKeyboardController() }
    val keyboardVisible = WindowInsets.isImeVisible
    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inputSink = remember(store, modifierKeys) {
        object : ConsoleInputSink {
            override fun onText(text: String, modifiers: TerminalModifiers) {
                followTrigger += 1
                store.sendText(text, modifierKeys.consume(modifiers))
            }

            override fun onKey(key: TerminalKey, modifiers: TerminalModifiers) {
                followTrigger += 1
                store.sendKey(key, modifierKeys.consume(modifiers))
            }

            override fun onComposingChange(text: String) {
                composing = text
            }
        }
    }
    val terminalChanged = stringResource(R.string.maple_plugin_seams_terminal_changed)
    val pluginInsert: (String) -> Unit = remember(store, state.activeSessionId, terminalChanged) {
        val sessionId = state.activeSessionId
        val insert: (String) -> Unit = { text ->
            val current = store.uiState.value
            check(sessionId != null && current.activeSessionId == sessionId && current.connected && !current.exited) {
                terminalChanged
            }
            store.paste(text)
        }
        insert
    }
    LaunchedEffect(keyboard) { keyboard.show() }
    val themeForeground = MiuixTheme.colorScheme.onSurface
    val themeBackground = MiuixTheme.colorScheme.surface
    LaunchedEffect(themeForeground, themeBackground) {
        store.setThemeColors(themeForeground.toArgb().toLong() and 0xFFFFFFFFL, themeBackground.toArgb().toLong() and 0xFFFFFFFFL)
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
            onSwitchEnvironment = store::switchEnvironment,
            sessionCount = state.sessions.size,
            daemonRunning = daemonTasks.any { it.running },
            onOpenSessions = { showSessions = true },
            onOpenTasks = {
                terminalStore.refreshDaemonTasks()
                showTasks = true
            },
            modeTarget = TerminalModeTarget.BLOCKS,
            onSwitchMode = onExitConsole,
        )
        PluginTerminalActions(
            terminalId = state.activeSessionId.orEmpty(),
            cwd = null,
            enabled = state.connected && !state.exited,
            onInsert = pluginInsert,
        )
        LiveConsoleGrid(
            store = store,
            composing = composing,
            followTrigger = followTrigger,
            onGridSize = { cols, rows -> store.open(state.environment, cols, rows) },
            onReconnect = store::reconnect,
            onOpenEnvironment = onOpenEnvironment,
            modifier = Modifier
                .weight(1f)
                .consoleTextInput(inputSink, keyboard)
                .pointerInput(keyboard) { detectTapGestures { keyboard.show() } },
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(MiuixTheme.colorScheme.dividerLine),
        )
        ConsoleKeyBar(
            modifierKeys = modifierKeys,
            keyboardVisible = keyboardVisible,
            onKey = { inputSink.onKey(it, TerminalModifiers.NONE) },
            onText = { inputSink.onText(it, TerminalModifiers.NONE) },
            onPaste = {
                scope.launch {
                    val clip = clipboard.getClipEntry()?.clipData ?: return@launch
                    val text = (0 until clip.itemCount)
                        .joinToString("") { clip.getItemAt(it).coerceToText(context) }
                    if (text.isNotEmpty()) {
                        followTrigger += 1
                        store.paste(text)
                    }
                }
            },
            onToggleKeyboard = { if (keyboardVisible) keyboard.hide() else keyboard.show() },
        )
    }

    DaemonTasksDialog(
        show = showTasks,
        tasks = daemonTasks,
        onDismiss = { showTasks = false },
        onStop = terminalStore::stopDaemonTask,
        onLoadLogs = terminalStore::daemonLogs,
    )

    SessionListDialog(
        show = showSessions,
        rows = state.sessions.map { session ->
            SessionDialogRow(
                id = session.id,
                environment = session.environment,
                subtitle = "",
                active = session.id == state.activeSessionId,
                running = !session.exited,
                alive = !session.exited,
            )
        },
        onDismiss = { showSessions = false },
        onSelect = store::switchSession,
        onRestart = store::restartSession,
        onClose = store::closeSession,
        onNew = store::newSession,
    )
}

private val GRID_HORIZONTAL_PADDING = 8.dp

private data class ConsolePlaceholder(val message: String, val failed: Boolean)

/** 软键盘动画期间网格高度逐帧变化；停稳后再同步尺寸，避免程序被连续的 SIGWINCH 反复重绘。 */
private const val RESIZE_SETTLE_MS = 120L

@Composable
private fun LiveConsoleGrid(
    store: ConsoleStore,
    composing: String,
    followTrigger: Int,
    onGridSize: (cols: Int, rows: Int) -> Unit,
    onReconnect: () -> Unit,
    onOpenEnvironment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by store.uiState.collectAsStateWithLifecycle()
    ConsoleGrid(
        state = state,
        composing = composing,
        followTrigger = followTrigger,
        onGridSize = onGridSize,
        onReconnect = onReconnect,
        onOpenEnvironment = onOpenEnvironment,
        modifier = modifier,
    )
}

@Composable
private fun ConsoleGrid(
    state: ConsoleUiState,
    composing: String,
    followTrigger: Int,
    onGridSize: (cols: Int, rows: Int) -> Unit,
    onReconnect: () -> Unit,
    onOpenEnvironment: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val cellStyle = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace)
    val glyphs = remember(textMeasurer, cellStyle) { ConsoleGlyphCache(textMeasurer, cellStyle) }
    val metrics = remember(glyphs) { glyphs.metrics() }
    val colors = MiuixTheme.colorScheme
    val palette = remember(colors.onSurface, colors.surface, colors.primary) {
        ConsolePalette(
            foreground = colors.onSurface,
            background = colors.surface,
            composing = colors.primary,
        )
    }
    val currentOnGridSize by rememberUpdatedState(onGridSize)
    val hasSession by rememberUpdatedState(state.activeSessionId != null)

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val cols = with(density) { ((maxWidth - GRID_HORIZONTAL_PADDING * 2).toPx() / metrics.width).toInt() }
        val rows = with(density) { (maxHeight.toPx() / metrics.height).toInt() }
        LaunchedEffect(cols, rows) {
            if (cols <= 0 || rows <= 0) return@LaunchedEffect
            if (hasSession) delay(RESIZE_SETTLE_MS)
            currentOnGridSize(cols, rows)
        }

        val frame = state.frame
        val disconnected = state.exited || state.failMessage != null
        key(state.activeSessionId) {
            val listState = rememberLazyListState(
                initialFirstVisibleItemIndex = frame.lines.lastIndex.coerceAtLeast(0),
            )
            val autoFollow = rememberTerminalAutoFollow(listState = listState, contentKey = frame)
            LaunchedEffect(followTrigger) {
                if (followTrigger > 0) {
                    autoFollow.snapToBottom()
                }
            }
            val listBackdrop = rememberGlassBackdrop()
            val scrollButtonTransition = updateTransition(
                targetState = autoFollow.showScrollToBottom && !disconnected,
                label = "consoleGridScrollToBottom",
            )
            val buttonActive = scrollButtonTransition.currentState || scrollButtonTransition.targetState
            val cursorLineIndex = frame.lines.size - frame.screenRows + frame.cursorRow
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(autoFollow.nestedScrollConnection)
                    .captureGlassBackdrop(if (buttonActive) listBackdrop else null),
                contentPadding = PaddingValues(horizontal = GRID_HORIZONTAL_PADDING),
            ) {
                itemsIndexed(
                    items = frame.lines,
                    key = { _, line -> line.id },
                    contentType = { _, _ -> "console-line" },
                ) { index, line ->
                    val onCursorLine = state.connected && index == cursorLineIndex
                    ConsoleGridLine(
                        line = line,
                        cursorCol = if (onCursorLine && frame.cursorVisible) frame.cursorCol else null,
                        composing = if (onCursorLine) composing else "",
                        composingCol = frame.cursorCol,
                        palette = palette,
                        metrics = metrics,
                        glyphs = glyphs,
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

        // 会话断开或失败的遮罩淡入淡出；过渡期间按进入时的文案渲染，不随新状态跳字。
        val closedMessage = stringResource(R.string.terminal_session_closed)
        val placeholder = if (state.exited || state.failMessage != null) {
            ConsolePlaceholder(
                message = state.failMessage ?: closedMessage,
                failed = state.failMessage != null,
            )
        } else {
            null
        }
        MapleCrossfade(state = placeholder, modifier = Modifier.fillMaxSize()) { target ->
            if (target != null) {
                TerminalPlaceholder(
                    icon = Icons.Rounded.Terminal,
                    message = target.message,
                    actionText = stringResource(R.string.terminal_reconnect),
                    onAction = onReconnect,
                    secondaryActionText = if (target.failed) stringResource(R.string.terminal_open_environment) else null,
                    onSecondaryAction = onOpenEnvironment,
                    modifier = Modifier.background(colors.surface),
                )
            }
        }
    }
}
