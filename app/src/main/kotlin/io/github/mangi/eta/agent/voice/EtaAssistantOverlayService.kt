package io.github.mangi.eta.agent.voice

import io.github.mangi.eta.data.model.TtsProvider
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.SpeechSettingsRepository
import io.github.mangi.eta.ui.components.openSpeechSettings
import io.github.mangi.eta.ui.components.SpeechPlaybackErrors
import io.github.mangi.eta.ui.components.LocalSpeechPlayback
import io.github.mangi.eta.ui.components.LocalSpeechPlaybackEnabled
import android.os.PowerManager
import android.Manifest
import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import android.view.inputmethod.InputMethodManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.overlay.AgentOverlayClearance
import io.github.mangi.eta.agent.overlay.AgentOverlayVisibilityPolicy
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.runtime.AgentRuntimeService
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.archive.AgentExternalArchivePayload
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeClient
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.MainActivity
import io.github.mangi.eta.ui.conversationHandoffStartMode
import io.github.mangi.eta.ui.conversationHandoffOptions
import io.github.mangi.eta.agent.overlay.AgentScreenshotOverlays
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.state.AgentRunEventCoalescer
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.UserMessageUi
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import io.github.mangi.eta.agent.voice.ui.EtaSpeechPhase
import io.github.mangi.eta.agent.voice.ui.EtaSpeechState
import io.github.mangi.eta.agent.voice.ui.EtaVoicePanel
import io.github.mangi.eta.agent.voice.ui.EtaVoicePhase
import io.github.mangi.eta.agent.voice.ui.EtaVoiceUiState
import io.github.mangi.eta.agent.voice.ui.MapleDiveComposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.mangi.eta.agent.voice.asr.SpeechInputController
import io.github.mangi.eta.agent.voice.tts.SpeechPlaybackController

/**
 * Maple_Code 数字助理的用户界面窗口。
 *
 * 系统助理使用全屏窗口，MapleDive 只占输入栏的区域。两者共享语音和 Runtime，
 * 切换入口时重新建立会话，不混用历史或助理采集的屏幕上下文。
 */
internal class EtaAssistantOverlayService : Service(), LifecycleOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancellationExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "EtaAssistantRuntimeCancel")
    }
    private val runtimeClient = AgentRuntimeClient(this, AndroidAgentLogger)
    private val runMessageProjector = AgentRunMessageProjector()
    private val eventCoalescer = AgentRunEventCoalescer()
    private var deltaFlushJob: Job? = null
    private var speechLevel by mutableFloatStateOf(0f)
    private var speechState by mutableStateOf(EtaSpeechState())
    private var speechSettings by mutableStateOf<SpeechSettings?>(null)
    private var speechHeld = false
    private var diveSpeechDraft = ""
    private var unconfirmedDiveDraft = ""
    private var diveListening = false
    private var diveRunReady = false
    private val diveSegments = ArrayDeque<String>()
    private val speechForeground by lazy { AssistantSpeechForeground(this) }
    private val playback by lazy {
        SpeechPlaybackController(this, scope, beforePlayback = speechForeground::playback, afterPlayback = speechForeground::stop)
    }
    private val speechInput by lazy {
        SpeechInputController(
            context = this,
            scope = scope,
            automaticEndpoint = true,
            beforeCapture = { speechForeground.recording(continuous = mapleDive) },
            afterCapture = speechForeground::stop,
            onResult = { text ->
                speechState = EtaSpeechState()
                submitPromptInternal(text, fromSpeech = true)
            },
        )
    }
    private var conversationKey = "eta_assistant_${UUID.randomUUID()}"
    private var conversationHistory = emptyList<AgentModelClient.ConversationMessage>()
    private var mapleDive = false
    private var diveExpanded by mutableStateOf(true)
    private var diveFocus by mutableStateOf(false)
    private val diveTouchRegion = Rect()
    private val diveClearance = object : AgentOverlayClearance.Host {
        override fun capsuleTouchBounds(): Rect? {
            val view = windowView?.takeIf { it.isAttachedToWindow } ?: return null
            val location = IntArray(2).also(view::getLocationOnScreen)
            return Rect(diveTouchRegion).apply {
                if (isEmpty) set(0, 0, view.width, view.height)
                offset(location[0], location[1])
            }
        }

        override fun yieldCapsule() = setTouchable(false)
        // 保持可见；手势完成就交还麦克风和停止按钮，不等普通胶囊的淡入计时。
        override fun scheduleCapsuleRestore(delayMs: Long) = setTouchable(true)
        override fun cancelRestore() = Unit

        private fun setTouchable(enabled: Boolean) {
            val view = windowView?.takeIf { it.isAttachedToWindow } ?: return
            val params = windowParams ?: return
            val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            params.flags = if (enabled) params.flags and flag.inv() else params.flags or flag
            windowManager?.updateViewLayout(view, params)
        }
    }
    private var pendingDiveSupplement: String? = null
    private var mirrorJob: Job? = null
    private var mirrorRunId: String? = null
    private val captions by lazy {
        MapleDiveCaptionHost(this, ::createComposeView) { runId ->
            if (runId == mirrorRunId) {
                endMirror()
                stopSelf()
            } else if (mapleDive && activeRunId == null && windowView == null) stopSelf()
        }
    }
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_SCREEN_OFF) return
            if (mapleDive) dismissAndStop()
            else if (mirrorRunId != null) {
                endMirror()
                stopSelf()
            }
        }
    }

    private var windowManager: WindowManager? = null
    private var windowView: ComposeView? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var detachingWindowView: View? = null
    private val windowDetachCallbacks = mutableListOf<(Boolean) -> Unit>()
    private var backInvokedDispatcher: OnBackInvokedDispatcher? = null
    private var backInvokedCallback: OnBackInvokedCallback? = null
    private var runJob: Job? = null
    private var dismissalJob: Job? = null
    private var activeRunId: String? = null
    private var entryGeneration = 0L
    private var presentedEntryGeneration = -1L
    @Volatile
    private var entryShownUptimeMs = 0L
    private var entryInputPending = false
    private var entryEntranceComplete by mutableStateOf(false)
    private var entryContentReady = false
    private var entryScreenContext: EtaAssistantScreenContext? = null
    private var hiddenForForegroundOperation = false
    private var handoffInProgress by mutableStateOf(false)
    private var handoffExitRequested by mutableStateOf(false)
    private val inputText = TextFieldState()
    private var inputFocusRequestKey by mutableIntStateOf(-1)
    private var uiState by mutableStateOf(EtaVoiceUiState())

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    override fun onCreate() {
        super.onCreate()
        activeService = this
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        scope.launch(Dispatchers.Main.immediate) {
            AgentAccessibilityService.connected.collect { connected ->
                if (!connected && (mapleDive || mirrorRunId != null)) {
                    if (mapleDive) dismissAndStop() else {
                        endMirror()
                        stopSelf()
                    }
                }
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            MapleDiveSettingsStore.settings.distinctUntilChangedBy { it.showInput to it.topInput }.collect {
                if (!mapleDive) return@collect
                if (it.showInput) {
                    updateDiveLayout()
                } else {
                    MapleDiveEntry.setActive(false)
                    removeWindow()
                    if (activeRunId == null && !captions.visible) {
                        captions.clear()
                        stopSelf()
                    }
                }
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            SpeechSettingsRepository.settingsFlow().collect { settings ->
                val wasEnabled = speechSettings?.recognitionEnabled == true
                speechSettings = settings
                if (wasEnabled && !settings.recognitionEnabled) {
                    cancelSpeech()
                    if (windowView != null && activeRunId == null) entryInputPending = true
                }
                presentEntryInput()
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            speechInput.state.collect { state ->
                speechLevel = state.level
                if (diveListening && !state.active) endDiveListening()
                if (state.preview.isNotBlank() || diveListening && state.active) {
                    val preview = if (mapleDive) diveSpeechDraft + state.preview else state.preview
                    if (preview != inputText.text.toString()) inputText.setTextAndPlaceCursorAtEnd(preview)
                }
                val newError = state.error != speechState.message
                speechState = EtaSpeechState(
                    phase = state.phase,
                    // 连接、聆听、识别中的阶段播报由语音条目与波形承担，反馈条只保留错误提示，
                    // 避免与语音界面重复叙事。
                    message = state.error,
                    configureAvailable = state.configureAvailable,
                    feedbackIsError = state.error != null,
                    holdToTalk = speechHeld && state.active,
                )
                if (mapleDive && newError && !state.error.isNullOrBlank()) {
                    if (activeRunId == null) captions.show(MapleDiveEntry.Caption("speech", state.error, complete = true))
                    else Toast.makeText(this@EtaAssistantOverlayService, state.error, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            AssistantSpeechForeground.ACTION_STOP -> { cancelSpeech(); playback.stop() }
            ACTION_SHOW -> showEntry(intent.getStringExtra(EXTRA_SCREEN_CONTEXT_ID))
            ACTION_MAPLE_DIVE -> showEntry(null, dive = true)
            ACTION_DIVE_MIRROR -> startMirror()
            ACTION_HANDOFF_READY -> finishHandoff()
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mapleDive || mirrorRunId != null) captions.resize()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        endMirror()
        if (mapleDive) captions.clear()
        if (mapleDive) MapleDiveEntry.setActive(false)
        entryGeneration++
        entryShownUptimeMs = 0L
        EtaAssistantScreenContexts.release(entryScreenContext?.id)
        entryScreenContext = null
        cancelCurrentRun()
        removeWindow()
        AgentOverlayClearance.detach(diveClearance)
        scope.cancel()
        cancellationExecutor.shutdown()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    private fun startMirror() {
        val runId = MapleDiveEntry.mirror.value?.runId
        if (runId == null || MapleDiveEntry.missingPermission(this) != null) {
            if (runId != null) MapleDiveEntry.clearMirror(runId)
            if (activeRunId == null && windowView == null) stopSelf()
            return
        }
        if (runId == mirrorRunId) return
        if (activeRunId != null || windowView != null) {
            MapleDiveEntry.clearMirror(runId)
            return
        }
        endMirror()
        MapleDiveSettingsStore.init(this)
        mirrorRunId = runId
        mirrorJob = scope.launch(Dispatchers.Main.immediate) {
            MapleDiveEntry.mirror.collect { next ->
                if (next?.runId == runId) captions.show(next)
            }
        }
    }

    private fun endMirror() {
        val runId = mirrorRunId ?: return
        mirrorRunId = null
        mirrorJob?.cancel()
        mirrorJob = null
        MapleDiveEntry.clearMirror(runId)
        captions.clear()
    }

    private fun showEntry(screenContextId: String?, dive: Boolean = false) {
        if (dive) MapleDiveEntry.missingPermission(this)?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            if (windowView == null && activeRunId == null && mirrorRunId == null) stopSelf()
            return
        }
        endMirror()
        if (!Settings.canDrawOverlays(this)) {
            EtaAssistantScreenContexts.release(screenContextId)
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_permission_missing") {
                "Maple_Code assistant overlay permission is missing"
            }
            stopSelf()
            return
        }
        if (dive && mapleDive && MapleDiveEntry.active.value) {
            if (activeRunId == null) setDiveExpanded(true, focus = false)
            return
        }
        // 长按电源键的按下/松开或双路派发可能跨越 1s 去重窗后再次到达，
        // 浮窗仍处于刚唤起的初始空闲态时直接合并，避免重建窗口重播入场光效。
        if (!dive && isFreshVisibleEntry()) {
            if (entryScreenContext == null && screenContextId != null) {
                entryScreenContext = EtaAssistantScreenContexts.find(screenContextId)
            } else if (entryScreenContext?.id != screenContextId) {
                EtaAssistantScreenContexts.release(screenContextId)
            }
            return
        }
        dismissalJob?.cancel()
        dismissalJob = null
        cancelCurrentRun()
        if (entryScreenContext?.id != screenContextId) {
            EtaAssistantScreenContexts.release(entryScreenContext?.id)
            entryScreenContext = EtaAssistantScreenContexts.find(screenContextId)
        }
        removeWindow()
        if (mapleDive != dive || dive) {
            conversationKey = (if (dive) "maple_dive_" else "eta_assistant_") + UUID.randomUUID()
            conversationHistory = emptyList()
            captions.clear()
            diveExpanded = true
            diveFocus = false
            mapleDive = dive
            MapleDiveEntry.setActive(false)
            if (dive) MapleDiveSettingsStore.init(this)
        }
        val generation = ++entryGeneration
        presentedEntryGeneration = -1L
        entryInputPending = !dive
        entryEntranceComplete = false
        entryContentReady = false
        inputFocusRequestKey = -1
        inputText.clearText()
        uiState = EtaVoiceUiState()
        hiddenForForegroundOperation = false
        handoffInProgress = false
        handoffExitRequested = false
        presentEntry(generation)
    }

    private fun presentEntry(generation: Long) {
        if (generation != entryGeneration || presentedEntryGeneration == generation) return
        presentedEntryGeneration = generation
        showWindow()
        if (windowView == null) {
            entryShownUptimeMs = 0L
            stopSelf()
            return
        }
        entryShownUptimeMs = SystemClock.uptimeMillis()
        if (mapleDive) {
            MapleDiveEntry.setActive(true)
            MapleDiveEntry.prepareObservation(this)
            captions.show()
        }
        presentEntryInput()
    }

    private fun isFreshVisibleEntry(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean =
        !mapleDive && shouldCoalesceFreshEntry(
            hasWindow = windowView != null,
            isDetaching = detachingWindowView != null,
            isDismissing = dismissalJob != null,
            hiddenForForegroundOperation = hiddenForForegroundOperation,
            handoffInProgress = handoffInProgress,
            handoffExitRequested = handoffExitRequested,
            hasActiveRun = activeRunId != null,
            hasMessages = uiState.messages.isNotEmpty(),
            entryShownUptimeMs = entryShownUptimeMs,
            nowUptimeMs = nowUptimeMs,
        )

    private fun presentEntryInput() {
        if (mapleDive || !entryInputPending || windowView == null || activeRunId != null) return
        val settings = speechSettings ?: return
        val canRecord = settings.recognitionEnabled &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // 文字模式先完成唤醒光效和输入栏显现，最后才交接焦点并请求键盘。
        if (!canRecord && (!entryEntranceComplete || !entryContentReady)) return
        entryInputPending = false
        if (canRecord) {
            startSpeech()
        } else {
            if (settings.recognitionEnabled) {
                speechState = EtaSpeechState(errorRes = R.string.voice_audio_permission)
            }
            showKeyboard()
        }
    }

    private fun startSpeech(holdToTalk: Boolean = false) {
        if ((!mapleDive && activeRunId != null) || pendingDiveSupplement != null || speechSettings?.recognitionEnabled != true) return
        entryInputPending = false
        playback.stop()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                dismissAndStop()
            } catch (_: RuntimeException) {
                speechState = EtaSpeechState(errorRes = R.string.voice_audio_permission)
            }
            return
        }
        inputFocusRequestKey = -1
        if (mapleDive) {
            diveSpeechDraft = inputText.text.toString()
            diveListening = true
            setDiveExpanded(true, focus = false)
        } else inputText.clearText()
        updateSoftInput(visible = false)
        windowView?.let { view ->
            (getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager)
                ?.hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
        }
        speechLevel = 0f
        speechHeld = holdToTalk
        speechState = EtaSpeechState(phase = EtaSpeechPhase.STARTING, holdToTalk = holdToTalk)
        speechInput.start(holdToTalk = holdToTalk, onSegment = if (mapleDive) ::submitDiveSegment else null)
    }

    /** 只接收 ASR 确认的句子。草稿只拼到第一句，预览文本永远不作为下一次输入。 */
    private fun submitDiveSegment(text: String) {
        if (!mapleDive || !diveListening || text.isBlank()) return
        diveSegments.addLast((diveSpeechDraft + text).trim())
        diveSpeechDraft = ""
        if (speechInput.state.value.preview.isEmpty()) inputText.clearText()
        drainDiveSegments()
    }

    private fun drainDiveSegments() {
        if (diveSegments.isEmpty() || pendingDiveSupplement != null) return
        val runId = activeRunId
        if (runId != null && !diveRunReady) return
        val prompt = diveSegments.joinToString("\n")
        diveSegments.clear()
        if (runId == null) submitPromptInternal(prompt, fromSpeech = true)
        else supplement(runId, prompt, spoken = true)
    }

    private fun endDiveListening() {
        diveListening = false
        inputText.setTextAndPlaceCursorAtEnd(unconfirmedDiveDraft.ifBlank { diveSpeechDraft })
        unconfirmedDiveDraft = ""
        diveSpeechDraft = ""
        if (!diveFocus && inputText.text.isBlank() && activeRunId != null) diveExpanded = false
    }

    private fun cancelSpeech() {
        diveSegments.clear()
        if (diveListening) endDiveListening()
        speechInput.cancel()
        speechHeld = false
        speechState = EtaSpeechState()
    }

    private fun switchToKeyboard() {
        speechInput.cancel()
        speechState = EtaSpeechState()
        showKeyboard()
    }

    private fun showWindow() {
        if (windowView != null) return
        val generation = entryGeneration
        if (mapleDive) {
            AgentAccessibilityService.current()?.let { showDiveWindow(it) }
            return
        }
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val view = createComposeView {
            val appearance by AppearanceSettingsRepository.settingsFlow()
                .collectAsStateWithLifecycle(initialValue = AppearanceSettings())
            AgentAppTheme(
                appearance = appearance,
            ) {
                // ColorOS 在 Overlay 窗口切换期间可能短暂使用软件画布；RuntimeShader
                // 无法在该画布绘制，因此浮窗统一使用 Miuix 的圆角回退路径。
                CompositionLocalProvider(LocalSquircleEnabled provides false,
                    LocalSpeechPlayback provides playback,
                    LocalSpeechPlaybackEnabled provides (speechSettings?.let { it.tts != TtsProvider.NONE } == true)) {
                    SpeechPlaybackErrors(playback)
                    EtaVoicePanel(
                        state = uiState,
                        speech = speechState,
                        recognitionEnabled = speechSettings?.recognitionEnabled,
                        entranceComplete = entryEntranceComplete,
                        onEntranceFinished = {
                            if (generation == entryGeneration) {
                                entryEntranceComplete = true
                                presentEntryInput()
                            }
                        },
                        onContentReady = {
                            if (generation == entryGeneration) {
                                entryContentReady = true
                                presentEntryInput()
                            }
                        },
                        onInputFocus = {
                            entryInputPending = false
                            if (!speechState.active && speechState.hasFeedback) {
                                speechState = EtaSpeechState()
                            }
                        },
                        speechLevel = { speechLevel },
                        onMicrophone = ::startSpeech,
                        onCancelSpeech = ::cancelSpeech,
                        onFinishSpeech = { speechInput.finish() },
                        onOpenSpeechSettings = {
                            openSpeechSettings(this)
                            dismissAndStop()
                        },
                        onKeyboard = ::switchToKeyboard,
                        input = inputText,
                        inputFocusRequestKey = inputFocusRequestKey,
                        onInputEdited = {
                            if (!speechState.active && speechState.hasFeedback) {
                                speechState = EtaSpeechState()
                            }
                        },
                        onSuggestionClick = ::submitPrompt,
                        onSubmit = ::submitInput,
                        onStop = ::stopCurrentRun,
                        onClose = ::dismissAndStop,
                        canOpenConversation = activeRunId == null &&
                            uiState.messages.any { message ->
                                message is AgentMessageUi && message.content.isNotBlank()
                            },
                        handoffRunning = handoffInProgress,
                        exitRequested = handoffExitRequested,
                        onOpenConversation = ::openConversation,
                    )
                }
            }
        }
        // 窗口由 Service 通过 WindowManager 挂载，Activity.setShowWhenLocked 无法作用于该窗口。
        @Suppress("DEPRECATION")
        val showWhenLocked = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                showWhenLocked or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.START
            dimAmount = 0f
            setFitInsetsTypes(0)
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            title = "EtaAssistantOverlay"
        }
        attachWindow(wm, view, params)
    }

    private fun showDiveWindow(accessibility: AgentAccessibilityService) {
        val wm = accessibility.getSystemService(WindowManager::class.java)
        val view = createComposeView(accessibility) {
            val appearance by AppearanceSettingsRepository.settingsFlow()
                .collectAsStateWithLifecycle(initialValue = AppearanceSettings())
            val settings by MapleDiveSettingsStore.settings.collectAsStateWithLifecycle()
            // 浮窗只使用用户最后一句和运行状态。推理、工具进度和正文不需要重组输入栏。
            val lastInput by remember {
                derivedStateOf { (uiState.messages.lastOrNull { it is UserMessageUi } as? UserMessageUi)?.content.orEmpty() }
            }
            val running by remember { derivedStateOf { uiState.phase == EtaVoicePhase.PROCESSING } }
            AgentAppTheme(appearance = appearance) {
                CompositionLocalProvider(LocalSquircleEnabled provides false) {
                    val root = LocalView.current
                    val keepScreenOn by AgentRuntimeService.keepScreenOn.collectAsStateWithLifecycle()
                    SideEffect { root.keepScreenOn = keepScreenOn }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        MapleDiveComposer(
                            // 窗口尺寸不随动画变化，透明两侧仍交给下方应用。
                            modifier = Modifier.onGloballyPositioned {
                                val bounds = it.boundsInRoot()
                                diveTouchRegion.set(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
                                root.rootSurfaceControl?.setTouchableRegion(Region(diveTouchRegion))
                            },
                            input = inputText,
                            expanded = diveExpanded,
                            lastInput = if (settings.showInput) lastInput else "",
                            speech = speechState,
                            speechLevel = speechLevel,
                            running = running,
                            recognitionEnabled = speechSettings?.recognitionEnabled == true,
                            focusInput = diveFocus,
                            onExpand = { focus -> setDiveExpanded(true, focus) },
                            onCollapse = { setDiveExpanded(false) },
                            onSubmit = ::submitInput,
                            onMic = {
                                if (speechState.active) speechInput.finish()
                                else {
                                    if (activeRunId == null) captions.show()
                                    startSpeech()
                                }
                            },
                            onStop = ::stopCurrentRun,
                            onClose = ::dismissAndStop,
                        )
                    }
                }
            }
        }
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && diveExpanded && !speechState.active) {
                setDiveExpanded(false)
            }
            false
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT,
        ).apply {
            title = getString(R.string.maple_dive_title)
            y = (MapleDimens.PageTopSpacing.value * resources.displayMetrics.density).toInt()
            setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            applyDiveLayout(this)
        }
        attachWindow(wm, view, params)
    }

    private fun setDiveExpanded(expanded: Boolean, focus: Boolean = expanded) {
        if (!mapleDive) return
        // 收起只是改变外观。明确切换到键盘才退出常听。
        if (expanded && focus && diveListening) cancelSpeech()
        if (diveExpanded == expanded && diveFocus == (expanded && focus)) return
        diveExpanded = expanded
        diveFocus = expanded && focus
        updateDiveLayout()
    }

    private fun applyDiveLayout(params: WindowManager.LayoutParams) {
        val top = MapleDiveSettingsStore.settings.value.topInput
        params.gravity = Gravity.CENTER_HORIZONTAL or if (top) Gravity.TOP else Gravity.BOTTOM
        params.flags = if (diveFocus) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        @Suppress("DEPRECATION")
        val adjust = if (top) WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            else WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        params.softInputMode = adjust or if (diveFocus) WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
    }

    private fun updateDiveLayout() {
        val view = windowView ?: return
        val params = windowParams ?: return
        if (!diveFocus && params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0) {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
        }
        val flags = params.flags
        val gravity = params.gravity
        val softInputMode = params.softInputMode
        applyDiveLayout(params)
        if (flags != params.flags || gravity != params.gravity || softInputMode != params.softInputMode) {
            windowManager?.updateViewLayout(view, params)
        }
        if (diveFocus && !view.hasFocus()) view.requestFocus()
    }

    private fun attachWindow(wm: WindowManager, view: ComposeView, params: WindowManager.LayoutParams) {
        runCatching { wm.addView(AgentScreenshotOverlays.register(view), params) }.onFailure { throwable ->
            if (mapleDive) {
                Toast.makeText(this, getString(R.string.maple_dive_launcher_action_failed,
                    throwable.localizedMessage ?: throwable.javaClass.simpleName), Toast.LENGTH_LONG).show()
            }
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_add_failed") {
                "Maple_Code assistant overlay addView failed: type=${throwable.javaClass.simpleName}"
            }
            return
        }
        windowManager = wm
        windowView = view
        windowParams = params
        if (mapleDive) AgentOverlayClearance.attach(diveClearance)
        registerSystemBackCallback(view)
        if (!mapleDive || diveFocus) view.requestFocus()
    }

    private fun createComposeView(viewContext: Context = this, content: @Composable () -> Unit): ComposeView =
        ComposeView(viewContext).apply {
            if (viewContext === this@EtaAssistantOverlayService) setLayerType(View.LAYER_TYPE_HARDWARE, null)
            isFocusableInTouchMode = true
            setViewTreeLifecycleOwner(this@EtaAssistantOverlayService)
            setViewTreeSavedStateRegistryOwner(this@EtaAssistantOverlayService)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent(content)
        }

    private fun registerSystemBackCallback(view: View) {
        unregisterSystemBackCallback()
        val dispatcher = view.findOnBackInvokedDispatcher()
        if (dispatcher == null) {
            AndroidAgentLogger.warn("Maple_Code assistant overlay back dispatcher unavailable")
            return
        }
        val callback = OnBackInvokedCallback {
            if (mapleDive) setDiveExpanded(false) else dismissAndStop()
        }
        dispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_OVERLAY,
            callback,
        )
        backInvokedDispatcher = dispatcher
        backInvokedCallback = callback
    }

    private fun unregisterSystemBackCallback() {
        val dispatcher = backInvokedDispatcher
        val callback = backInvokedCallback
        backInvokedDispatcher = null
        backInvokedCallback = null
        if (dispatcher != null && callback != null) {
            dispatcher.unregisterOnBackInvokedCallback(callback)
        }
    }

    private fun showKeyboard() {
        entryInputPending = false
        uiState = uiState.copy(phase = EtaVoicePhase.READY)
        updateSoftInput(visible = true)
        inputFocusRequestKey++
    }

    private fun submitInput() {
        val prompt = inputText.text.toString().trim()
        if (prompt.isBlank() || pendingDiveSupplement != null) return
        val runId = activeRunId ?: return submitPrompt(prompt)
        if (!mapleDive) return
        supplement(runId, prompt, spoken = false)
    }

    private fun supplement(runId: String, prompt: String, spoken: Boolean) {
        // 在模型返回前也能改口。仅追加到原任务；回执不明时保留草稿，不自动重发。
        pendingDiveSupplement = runId
        if (!spoken) setDiveExpanded(false)
        scope.launch {
            val outcome = runtimeClient.steerRun(runId, prompt)
            withContext(Dispatchers.Main.immediate) {
                if (pendingDiveSupplement != runId) return@withContext
                pendingDiveSupplement = null
                if (outcome is AgentRuntimeClient.SteerOutcome.Accepted) {
                    if (!spoken && inputText.text.toString().trim() == prompt) inputText.clearText()
                    drainDiveSegments()
                } else {
                    if (spoken && outcome is AgentRuntimeClient.SteerOutcome.Rejected) {
                        // 旧任务刚好封口，明确未接收的句子在其结束后作为新请求派发。
                        diveSegments.addFirst(prompt)
                        diveRunReady = false
                        if (activeRunId == null) drainDiveSegments()
                        return@withContext
                    }
                    if (spoken) {
                        // 回执丢失的句子只恢复为草稿，不拼入后续口述、不自动重发。
                        if (diveListening) unconfirmedDiveDraft = listOf(unconfirmedDiveDraft, prompt)
                            .filter(String::isNotBlank).joinToString("\n")
                        else inputText.setTextAndPlaceCursorAtEnd(prompt)
                        drainDiveSegments()
                    }
                    Toast.makeText(this@EtaAssistantOverlayService, R.string.maple_dive_supplement_unconfirmed,
                        Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun submitPrompt(prompt: String) = submitPromptInternal(prompt, fromSpeech = false)

    private fun submitPromptInternal(prompt: String, fromSpeech: Boolean) {
        val normalized = prompt.trim()
        if (normalized.isBlank() || activeRunId != null) return
        if (mapleDive) MapleDiveEntry.missingPermission(this)?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }
        entryInputPending = false
        inputFocusRequestKey = -1
        val continuous = mapleDive && fromSpeech && diveListening
        if (!continuous) cancelSpeech()
        playback.stop()
        val capture = entryScreenContext
        val sessionKey = conversationKey
        val history = conversationHistory
        val isDiveRun = mapleDive
        if (!continuous) inputText.clearText()
        diveRunReady = false
        activeRunId = UUID.randomUUID().toString()
        val runId = activeRunId ?: return
        val sentAtMillis = System.currentTimeMillis()
        uiState = uiState.copy(
            phase = EtaVoicePhase.PROCESSING,
            messages = uiState.messages + UserMessageUi(
                id = "user-$runId",
                content = normalized,
                sentAtMillis = sentAtMillis,
            ),
        )
        if (isDiveRun) {
            captions.show(MapleDiveEntry.Caption(runId))
            if (!continuous) setDiveExpanded(false)
        } else updateSoftInput(visible = false)
        runJob = scope.launch {
            val speechConfig = if (fromSpeech) SpeechSettingsRepository.settings() else null
            val screen = capture?.snapshot() ?: EtaAssistantScreenContext.Snapshot()
            val runImages = listOfNotNull(screen.image)
            val config = AgentModelClient.loadConfig()
            val payload = AgentExternalArchivePayload(
                userText = normalized,
                conversationKey = sessionKey,
                title = normalized.take(40),
                sentAtMillis = sentAtMillis,
            )
            // 用户可能在加载模型配置或准备图片时已点停止，勿在取消消息之后再启动旧任务。
            ensureActive()
            val result = runtimeClient.run(
                request = AgentRuntimeWire.RunRequest(
                    runId = runId,
                    prompt = normalized,
                    assistantScreenContext = screen.text,
                    config = config,
                    images = runImages,
                    history = history,
                    modelSessionId = sessionKey,
                    handoff = AgentRuntimeWire.EntryHandoff(
                        id = "$sessionKey:$runId",
                        source = if (isDiveRun) AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE
                            else AgentRuntimeWire.ETA_VOICE_HANDOFF_SOURCE,
                        payload = payload.toJson(),
                        dismissEntrySurfaceOnForegroundOperation = !isDiveRun,
                    ),
                ),
                onEvent = { event -> handleRuntimeEvent(runId, event) },
            )
            val shouldStopAfterResult = withContext(Dispatchers.Main.immediate) {
                if (activeRunId != runId) return@withContext false
                flushPendingDelta(runId)
                activeRunId = null
                runJob = null
                if (result.contextSnapshot != null) {
                    conversationHistory = result.contextSnapshot.messages
                } else if (result.ok) {
                    conversationHistory = conversationHistory +
                        AgentModelClient.buildUserHistoryMessage(normalized, runImages) + result.transcript
                }
                if (result.ok) {
                    uiState = uiState.copy(
                        phase = EtaVoicePhase.READY,
                        messages = finishRunMessages(runId, result),
                    )
                } else {
                    uiState = uiState.copy(
                        phase = EtaVoicePhase.ERROR,
                        messages = finishRunMessages(runId, result),
                    )
                }
                if (isDiveRun) {
                    hiddenForForegroundOperation = false
                    diveRunReady = false
                    // 回答恰好在补充输入期间完成时，不打断键盘、听写或覆盖草稿。
                    if (!diveFocus && !speechState.active) setDiveExpanded(false)
                    if (windowView == null && MapleDiveSettingsStore.settings.value.showInput) {
                        diveExpanded = diveListening
                        showWindow()
                        MapleDiveEntry.setActive(windowView != null)
                        if (windowView == null) cancelSpeech()
                    }
                    val text = MapleDiveEntry.answer(this@EtaAssistantOverlayService, result)
                    captions.show(MapleDiveEntry.Caption(runId, text, complete = true))
                    drainDiveSegments()
                }
                if (!hiddenForForegroundOperation && windowView?.isShown == true && result.ok &&
                    getSystemService(PowerManager::class.java).isInteractive &&
                    !diveListening && speechConfig?.autoSpeak == true && speechConfig.tts != TtsProvider.NONE) {
                    val messageId = uiState.messages.filterIsInstance<AgentMessageUi>().lastOrNull()?.id ?: runId
                    playback.speak(messageId, result.content, settings = speechConfig)
                }
                if (!isDiveRun && !hiddenForForegroundOperation) {
                    updateSoftInput(visible = false)
                }
                hiddenForForegroundOperation
            }
            runtimeClient.ackResult(runId)
            if (shouldStopAfterResult) {
                withContext(Dispatchers.Main.immediate) {
                    if (activeRunId == null && sessionKey == conversationKey && hiddenForForegroundOperation) {
                        removeWindow()
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun handleRuntimeEvent(runId: String, event: AgentEvent) {
        scope.launch(Dispatchers.Main.immediate) {
            if (activeRunId != runId) return@launch
            if (mapleDive && event is AgentEvent.RunStarted) {
                diveRunReady = true
                drainDiveSegments()
            }
            if (AgentOverlayVisibilityPolicy.shouldDismissEntrySurfaceFor(event)) {
                hideForForegroundOperation()
            }
            if (event is AgentEvent.AssistantBlockDelta) {
                if (event.kind == AgentEvent.AssistantBlockKind.TOOL_CALL || event.delta.isEmpty()) return@launch
                eventCoalescer.append(runId, event)?.let { ready ->
                    uiState = projectRuntimeEvent(runId, ready, uiState)
                }
                if (mapleDive &&
                    event.kind == AgentEvent.AssistantBlockKind.TEXT && captions.needsFirstText(event.round)) {
                    flushPendingDelta(runId)
                    return@launch
                }
                if (deltaFlushJob?.isActive != true) {
                    deltaFlushJob = scope.launch(Dispatchers.Main.immediate) {
                        delay(if (mapleDive) MapleDiveEntry.CAPTION_INTERVAL_MS else 50L)
                        deltaFlushJob = null
                        if (activeRunId == runId) flushPendingDelta(runId)
                    }
                }
            } else {
                flushPendingDelta(runId)
                if (mapleDive && MapleDiveEntry.clearsCaption(event)) captions.show(MapleDiveEntry.Caption(runId))
                uiState = projectRuntimeEvent(runId, event, uiState)
            }
        }
    }

    private fun flushPendingDelta(runId: String) {
        deltaFlushJob?.cancel()
        deltaFlushJob = null
        eventCoalescer.flush(runId)?.let { event ->
            uiState = projectRuntimeEvent(runId, event, uiState)
        }
    }

    private fun projectRuntimeEvent(
        runId: String,
        event: AgentEvent,
        state: EtaVoiceUiState,
    ): EtaVoiceUiState {
        var messages = runMessageProjector.applyEvent(runId, event, state.messages)
        if (mapleDive) MapleDiveEntry.textRound(event)?.let { round ->
            captions.show(MapleDiveEntry.Caption(runId, runMessageProjector.captionText(runId, round, messages), round = round))
        }
        var phase = state.phase
        when (event) {
            is AgentEvent.UserSupplementReceived -> {
                val id = "user-$runId-supplement-${event.index}"
                if (messages.none { it.id == id }) {
                    messages = messages + UserMessageUi(id = id, content = event.text, sentAtMillis = event.sentAtMillis)
                }
            }
            is AgentEvent.RunFailed -> phase = EtaVoicePhase.ERROR
            else -> Unit
        }
        return state.copy(messages = messages, phase = phase)
    }

    private fun finishRunMessages(
        runId: String,
        result: AgentRuntimeWire.RunResult,
    ): List<AgentChatMessageUi> {
        var messages = runMessageProjector.finalizeText(
            runId,
            runMessageProjector.finalizeThinking(runId, uiState.messages),
        )
        if (!result.ok) {
            messages = runMessageProjector.failRunningTools(
                result.error ?: SYNTHETIC_RUNTIME_FAILED,
                messages,
            )
        }
        val notice = when {
            result.ok && result.content.isBlank() -> SystemNoticeCode.EmptyResult
            !result.ok && (
                result.error == LEGACY_STOPPED_ERROR ||
                    result.error == SYNTHETIC_STOPPED ||
                    result.error == "Stopped" ||
                    result.error == getString(R.string.runtime_err_stopped)
                ) -> SystemNoticeCode.Stopped
            !result.ok -> SystemNoticeCode.RuntimeFailed
            else -> null
        }
        messages = AgentRunMessageProjector.applyResult(
            runId, messages, result.content, notice,
            detail = result.error.takeIf { notice == SystemNoticeCode.RuntimeFailed },
        )
        runMessageProjector.clearRun(runId)
        return messages
    }

    private fun stopCurrentRun() {
        if (mapleDive) {
            pendingDiveSupplement = null
            cancelSpeech()
        }
        val runId = activeRunId
        if (runId != null) {
            flushPendingDelta(runId)
            activeRunId = null
            requestRuntimeCancellation(runId)
            runJob?.cancel()
            runJob = null
            uiState = uiState.copy(
                phase = EtaVoicePhase.READY,
                messages = runMessageProjector.failRunningTools(
                    SYNTHETIC_STOPPED,
                    runMessageProjector.finalizeText(
                        runId,
                        runMessageProjector.finalizeThinking(runId, uiState.messages),
                    ),
                ),
            )
            runMessageProjector.clearRun(runId)
            if (mapleDive) {
                captions.show(MapleDiveEntry.Caption(runId, getString(R.string.runtime_err_stopped), complete = true))
                setDiveExpanded(false)
            } else {
                updateSoftInput(visible = true)
                inputFocusRequestKey++
            }
        } else {
            dismissAndStop()
        }
    }

    private fun cancelCurrentRun() {
        pendingDiveSupplement = null
        playback.stop()
        cancelSpeech()
        val runId = activeRunId ?: return
        flushPendingDelta(runId)
        activeRunId = null
        requestRuntimeCancellation(runId)
        runJob?.cancel()
        runJob = null
    }

    private fun requestRuntimeCancellation(runId: String) {
        runCatching {
            cancellationExecutor.execute { runtimeClient.cancelRun(runId) }
        }
    }

    private fun updateSoftInput(visible: Boolean) {
        if (mapleDive) {
            updateDiveLayout()
            return
        }
        val wm = windowManager ?: return
        val view = windowView ?: return
        val params = windowParams ?: return
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
            if (visible) {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            } else {
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            }
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun hideForForegroundOperation(onComplete: ((Boolean) -> Unit)? = null) {
        if (mapleDive) {
            // 前台应用只需要输入焦点；常听、停止按钮和草稿跟随本次会话。
            setDiveExpanded(diveExpanded, focus = false)
            onComplete?.invoke(true)
            return
        }
        hiddenForForegroundOperation = true
        EtaVoiceInteractionSession.requestHideForForegroundOperation(this)
        removeWindow(onComplete)
    }

    private fun removeWindow(onComplete: ((Boolean) -> Unit)? = null) {
        entryShownUptimeMs = 0L
        entryInputPending = false
        playback.stop()
        cancelSpeech()
        unregisterSystemBackCallback()
        detachingWindowView?.let { detachingView ->
            onComplete?.let(windowDetachCallbacks::add)
            if (!detachingView.isAttachedToWindow) {
                finishWindowDetach(success = true)
            }
            return
        }

        val view = windowView
        val wm = windowManager
        if (view == null || wm == null) {
            windowView = null
            windowParams = null
            windowManager = null
            onComplete?.invoke(true)
            return
        }

        onComplete?.let(windowDetachCallbacks::add)
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit

            override fun onViewDetachedFromWindow(view: View) {
                view.removeOnAttachStateChangeListener(this)
                finishWindowDetach(success = true)
            }
        }
        detachingWindowView = view
        view.addOnAttachStateChangeListener(attachListener)

        val removed = runCatching {
            // addView 到首次 traversal 之间也必须撤回窗口，否则切换入口后旧 View 仍会挂载。
            if (view.isAttachedToWindow) {
                if (view.hasWindowFocus()) {
                    getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
                }
                wm.removeView(view)
            } else {
                wm.removeViewImmediate(view)
            }
            view.disposeComposition()
            true
        }.getOrElse { throwable ->
            view.removeOnAttachStateChangeListener(attachListener)
            AndroidAgentLogger.warnThrottled("eta_assistant_overlay_remove_failed") {
                "Maple_Code assistant overlay removeView failed: type=${throwable.javaClass.simpleName}"
            }
            false
        }
        if (!removed) {
            finishWindowDetach(success = false)
            return
        }

        AgentOverlayClearance.detach(diveClearance)
        diveTouchRegion.setEmpty()
        windowView = null
        windowParams = null
        windowManager = null
        if (!view.isAttachedToWindow) {
            view.removeOnAttachStateChangeListener(attachListener)
            finishWindowDetach(success = true)
        }
    }

    private fun finishWindowDetach(success: Boolean) {
        detachingWindowView = null
        val callbacks = windowDetachCallbacks.toList()
        windowDetachCallbacks.clear()
        callbacks.forEach { callback -> callback(success) }
    }

    private fun dismissAndStop() {
        if (dismissalJob?.isActive == true) return
        entryGeneration++
        EtaAssistantScreenContexts.release(entryScreenContext?.id)
        entryScreenContext = null
        cancelCurrentRun()
        if (mapleDive) {
            MapleDiveEntry.setActive(false)
            captions.clear()
            removeWindow()
            stopSelf()
            return
        }
        handoffExitRequested = true
        dismissalJob = scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_EXIT_DURATION_MS)
            removeWindow()
            stopSelf()
        }
    }

    private fun openConversation() {
        if (handoffInProgress || activeRunId != null || uiState.messages.isEmpty()) return
        handoffInProgress = true
        AndroidAgentLogger.info("Maple_Code assistant handoff requested")
        updateSoftInput(visible = false)
        val intent = Intent(this, MainActivity::class.java)
            .setAction(ACTION_OPEN_CONVERSATION)
            .putExtra(EXTRA_CONVERSATION_KEY, conversationKey)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION,
            )
        val creatorOptions = ActivityOptions.makeBasic().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                pendingIntentCreatorBackgroundActivityStartMode = conversationHandoffStartMode()
            }
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            HANDOFF_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            creatorOptions.toBundle(),
        )
        runCatching { pendingIntent.send(this, 0, null, null, null, null, conversationHandoffOptions()) }
            .onFailure {
                handoffInProgress = false
                AndroidAgentLogger.warn("Maple_Code assistant handoff activity launch failed")
                return
            }
        scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_TIMEOUT_MS)
            if (handoffInProgress) {
                AndroidAgentLogger.warn("Maple_Code assistant handoff timed out waiting for chat")
                handoffInProgress = false
            }
        }
    }

    private fun finishHandoff() {
        if (!handoffInProgress) return
        if (handoffExitRequested) return
        AndroidAgentLogger.info("Maple_Code assistant handoff chat ready")
        handoffExitRequested = true
        scope.launch(Dispatchers.Main.immediate) {
            delay(HANDOFF_EXIT_DURATION_MS)
            handoffInProgress = false
            removeWindow()
            stopSelf()
        }
    }

    internal companion object {
        const val ACTION_MAPLE_DIVE = "io.github.mangi.eta.agent.voice.MAPLE_DIVE"
        const val ACTION_DIVE_MIRROR = "io.github.mangi.eta.agent.voice.DIVE_MIRROR"
        const val ACTION_SHOW = "io.github.mangi.eta.agent.voice.SHOW"
        const val ACTION_OPEN_CONVERSATION = "io.github.mangi.eta.agent.voice.OPEN_CONVERSATION"
        const val EXTRA_CONVERSATION_KEY = "io.github.mangi.eta.agent.voice.extra.CONVERSATION_KEY"
        private const val EXTRA_SCREEN_CONTEXT_ID = "assistant_screen_context_id"
        private const val ACTION_HANDOFF_READY = "io.github.mangi.eta.agent.voice.HANDOFF_READY"
        private const val HANDOFF_TIMEOUT_MS = 5_000L
        private const val HANDOFF_EXIT_DURATION_MS = 220L
        private const val HANDOFF_REQUEST_CODE = 0x455441
        private const val LEGACY_STOPPED_ERROR = "已停止"
        private const val SYNTHETIC_STOPPED = "eta_status:stopped"
        private const val SYNTHETIC_RUNTIME_FAILED = "eta_status:runtime_failed"
        private const val FOREGROUND_DISMISS_TIMEOUT_MS = 2_000L
        internal const val FRESH_ENTRY_COALESCE_WINDOW_MS = 5_000L
        private val mainHandler = Handler(Looper.getMainLooper())

        @Volatile
        private var activeService: EtaAssistantOverlayService? = null

        fun hasFreshVisibleEntry(nowUptimeMs: Long = SystemClock.uptimeMillis()): Boolean =
            activeService?.isFreshVisibleEntry(nowUptimeMs) == true

        internal fun shouldCoalesceFreshEntry(
            hasWindow: Boolean,
            isDetaching: Boolean,
            isDismissing: Boolean,
            hiddenForForegroundOperation: Boolean,
            handoffInProgress: Boolean,
            handoffExitRequested: Boolean,
            hasActiveRun: Boolean,
            hasMessages: Boolean,
            entryShownUptimeMs: Long,
            nowUptimeMs: Long,
            coalesceWindowMs: Long = FRESH_ENTRY_COALESCE_WINDOW_MS,
        ): Boolean {
            if (!hasWindow || isDetaching || isDismissing) return false
            if (hiddenForForegroundOperation || handoffInProgress || handoffExitRequested) return false
            if (hasActiveRun || hasMessages) return false
            if (entryShownUptimeMs <= 0L) return false
            return nowUptimeMs - entryShownUptimeMs in 0L..coalesceWindowMs
        }

        /**
         * Maple_Code 自己拥有入口浮层，直接关闭并等待具体 View detach；不能按包名猜测，
         * 因为入口、Runtime 与结果浮层都属于同一个包。
         */
        fun dismissForForegroundOperation(context: Context, runId: String): Boolean {
            val service = activeService
            if (service == null) {
                EtaVoiceInteractionSession.requestHideForForegroundOperation(context)
                return true
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                if (service.activeRunId != runId) return false
                service.hideForForegroundOperation()
                return service.mapleDive || service.windowView == null && service.detachingWindowView == null
            }

            val completed = CountDownLatch(1)
            val dismissed = AtomicBoolean(false)
            mainHandler.post {
                val current = activeService
                if (current == null) {
                    EtaVoiceInteractionSession.requestHideForForegroundOperation(context)
                    dismissed.set(true)
                    completed.countDown()
                } else if (current !== service || current.activeRunId != runId) {
                    completed.countDown()
                } else {
                    current.hideForForegroundOperation { success ->
                        dismissed.set(success)
                        completed.countDown()
                    }
                }
            }
            return try {
                completed.await(FOREGROUND_DISMISS_TIMEOUT_MS, TimeUnit.MILLISECONDS) &&
                    dismissed.get()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        fun show(context: Context, screenContextId: String?) {
            context.applicationContext.startService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java)
                    .setAction(ACTION_SHOW)
                    .putExtra(EXTRA_SCREEN_CONTEXT_ID, screenContextId),
            )
        }

        fun dismiss(context: Context) {
            context.applicationContext.stopService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java),
            )
        }

        fun notifyHandoffReady(context: Context) {
            context.applicationContext.startService(
                Intent(context.applicationContext, EtaAssistantOverlayService::class.java)
                    .setAction(ACTION_HANDOFF_READY),
            )
        }
    }
}
