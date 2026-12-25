package io.github.mangi.eta.agent.runtime

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.os.Handler
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.overlay.AgentOverlayClearance
import io.github.mangi.eta.agent.overlay.AgentScreenshotOverlays
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.ui.AgentOverlayCapsule
import io.github.mangi.eta.agent.overlay.ui.AgentOverlayGlow
import io.github.mangi.eta.agent.overlay.ui.AgentGestureOverlayLayer
import io.github.mangi.eta.agent.overlay.ui.AgentResultCard
import io.github.mangi.eta.agent.overlay.ui.screenCornerRadii
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplaySnapshot
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.AgentAppTheme
import kotlin.concurrent.thread
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.AndroidUiDispatcher
import io.github.mangi.eta.agent.approval.ApprovalCenter
import io.github.mangi.eta.agent.approval.ApprovalSettingsStore
import io.github.mangi.eta.agent.approval.LiftableRestriction
import io.github.mangi.eta.agent.approval.PhoneTexts
import io.github.mangi.eta.agent.overlay.localizedText
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.overlay.ui.BALL_WINDOW_DP
import io.github.mangi.eta.agent.overlay.ui.PhoneApprovalOverlay
import io.github.mangi.eta.agent.overlay.ui.PhoneBall
import io.github.mangi.eta.agent.overlay.ui.PhoneCapsuleInfo
import io.github.mangi.eta.agent.overlay.ui.capsuleIconCenter
import io.github.mangi.eta.agent.overlay.ui.overlayPhaseAccent
import io.github.mangi.eta.agent.phone.AccessibilityAutoRestore
import io.github.mangi.eta.agent.phone.OverlayDock
import io.github.mangi.eta.agent.phone.PhoneApps
import io.github.mangi.eta.agent.phone.PhoneControlSettings
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskHost
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.phone.PhoneTaskNotifier
import io.github.mangi.eta.agent.phone.PhoneTaskState
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.ui.app.MainActivity
import io.github.mangi.eta.ui.components.maple.MapleMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

/**
 * 托管 Agent Runtime 运行期的系统浮窗（边缘氛围光、顶部状态胶囊与底部结果卡片），
 * 统一封装 WindowManager 窗口生命周期、分档尺寸伸缩、手势让路穿透及系统返回拦截。
 */
internal class AgentRuntimeOverlayHost(
    private val serviceContext: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val savedStateRegistryOwner: SavedStateRegistryOwner,
    private val mainHandler: Handler,
    private val currentDisplayedRun: () -> RuntimeRunRegistry.Run?,
    private val isKeepScreenOn: () -> Boolean,
    private val onPause: (String?) -> Unit,
    private val onResume: () -> Unit,
    private val onStop: (String?) -> Unit,
    private val onSupplement: (String?, String) -> Unit,
    private val onDismissResult: (RuntimeRunRegistry.Run?) -> Unit,
    private val onOpenEtaFromResult: (RuntimeRunRegistry.Run?) -> Unit,
) {

    private var windowManager: WindowManager? = null
    private var glowView: ComposeView? = null
    private var diveAmbient = false
    internal var capsuleView: ComposeView? = null
    private var resultCardView: ComposeView? = null
    private var glowParams: WindowManager.LayoutParams? = null
    private var capsuleParams: WindowManager.LayoutParams? = null
    private var resultCardParams: WindowManager.LayoutParams? = null
    private var resultCardBack: Pair<OnBackInvokedDispatcher, OnBackInvokedCallback>? = null

    /** 窗口只投影当前手机控制者；各运行的状态保留在自己的记录中。 */
    private val state = mutableStateOf(AgentOverlayState.Initial)
    private val virtualDisplayState = mutableStateOf(VirtualDisplaySnapshot.Inactive)
    private val capsuleExpanded = mutableStateOf(false)
    private val capsuleSupplementFocusable = mutableStateOf(false)
    /** Agent 手势穿过胶囊时为 true：窗口不可触摸，胶囊淡出让路。 */
    private val capsuleYielded = mutableStateOf(false)
    private val restoreCapsule = Runnable { setCapsuleYielded(false) }

    // ── 手机操控：确认卡窗口、小球窗口、胶囊拖动与停靠 ──
    private var approvalView: ComposeView? = null
    private var approvalWindowManager: WindowManager? = null
    private var ballView: ComposeView? = null
    private var ballParams: WindowManager.LayoutParams? = null

    // ── 胶囊与小球互换时的过渡：旧窗口先脱离当前状态，动画结束后再移除 ──
    /** 当前胶囊窗口的“收成小球”开关；每个胶囊窗口一份，新旧窗口互不影响。 */
    private var capsuleDissolving: MutableState<Boolean>? = null
    private var ballLeaving: MutableState<Boolean>? = null
    private var dissolvingCapsuleView: View? = null
    private var leavingBallView: View? = null
    private var ballExitJob: Job? = null
    private val dissolveFallback = Runnable { finishCapsuleDissolve(dissolvingCapsuleView) }
    private val approvalState = mutableStateOf(ApprovalCenter.State())
    private val phoneInfo = mutableStateOf<PhoneCapsuleInfo?>(null)
    private val phoneSettings = mutableStateOf(PhoneControlSettings())
    private val ballIdle = mutableStateOf(false)
    private var phoneScope: CoroutineScope? = null
    private var placementJob: Job? = null
    private var iconPackage: String? = null
    private var iconBitmap: ImageBitmap? = null
    private var lastEndedRunId: String? = null
    private val approvalListener: (ApprovalCenter.State) -> Unit = { next -> mainHandler.post { syncApprovalWindow(next) } }
    private val ballIdleRunnable = Runnable { setBallIdle(true) }
    private val autoCollapseRunnable = Runnable {
        if (phoneSettings.value.autoCollapse && !capsuleExpanded.value && phoneInfo.value != null) collapseToBall()
    }
    private val taskHost = object : PhoneTaskHost {
        override fun pause(runId: String) { mainHandler.post { onPause(runId) } }
        override fun resume() { mainHandler.post { onResume() } }
        override fun stop(runId: String) { onStop(runId) }
        override fun openApp(runId: String) { mainHandler.post { openMapleCode() } }
    }

    private val clearanceHost = object : AgentOverlayClearance.Host {
        override fun capsuleTouchBounds(): Rect? {
            val view = capsuleView?.takeIf { it.isAttachedToWindow } ?: return null
            val location = IntArray(2).also(view::getLocationOnScreen)
            val slop = dpToPx(CAPSULE_CLEARANCE_SLOP_DP)
            return Rect(
                location[0] - slop,
                location[1] - slop,
                location[0] + view.width + slop,
                location[1] + view.height + slop,
            )
        }

        override fun yieldCapsule() = setCapsuleYielded(true)

        override fun scheduleCapsuleRestore(delayMs: Long) {
            mainHandler.removeCallbacks(restoreCapsule)
            mainHandler.postDelayed(restoreCapsule, delayMs)
        }

        override fun cancelRestore() = mainHandler.removeCallbacks(restoreCapsule)
    }

    var overlayState: AgentOverlayState
        get() = state.value
        set(value) {
            val wasPaused = state.value.phase == AgentOverlayPhase.PAUSED
            state.value = value
            // 暂停与继续本身没有手机操作记录，也要立即同步操控页与系统通知。
            if (wasPaused != (value.phase == AgentOverlayPhase.PAUSED)) {
                onPhoneTask(PhoneTaskMonitor.active.value, ApprovalSettingsStore.settings.value.lifted)
            }
        }

    val virtualDisplayActive: Boolean
        get() = virtualDisplayState.value.active

    val isCapsuleVisible: Boolean
        get() = capsuleView != null

    val isResultCardVisible: Boolean
        get() = resultCardView != null

    fun attach() {
        AgentOverlayClearance.attach(clearanceHost)
        ApprovalSettingsStore.init(serviceContext)
        PhoneControlSettingsStore.init(serviceContext)
        ApprovalCenter.overlayRenderer = ::canDrawOverlay
        ApprovalCenter.addListener(approvalListener)
        PhoneTaskMonitor.host = taskHost
        runCatching { AccessibilityAutoRestore.sync(serviceContext) }
        val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)
        phoneScope = scope
        scope.launch {
            combine(PhoneTaskMonitor.active, ApprovalSettingsStore.settings) { task, approval -> task to approval.lifted }
                .collect { (task, lifted) -> onPhoneTask(task, lifted) }
        }
        scope.launch {
            PhoneControlSettingsStore.settings.collect { next ->
                val presentationChanged = phoneSettings.value.useLiveUpdate != next.useLiveUpdate
                phoneSettings.value = next
                if (presentationChanged) {
                    onPhoneTask(PhoneTaskMonitor.active.value, ApprovalSettingsStore.settings.value.lifted)
                }
            }
        }
    }

    fun detachAndDestroy() {
        AgentOverlayClearance.detach(clearanceHost)
        ApprovalCenter.removeListener(approvalListener)
        if (ApprovalCenter.overlayRenderer != null) ApprovalCenter.overlayRenderer = null
        if (PhoneTaskMonitor.host === taskHost) PhoneTaskMonitor.host = null
        phoneScope?.cancel()
        phoneScope = null
        removeApprovalWindow()
        removeAllWindows()
    }

    fun updateVirtualDisplay(snapshot: VirtualDisplaySnapshot): Boolean {
        val wasActive = virtualDisplayState.value.active
        virtualDisplayState.value = snapshot
        if (wasActive != snapshot.active) {
            if (diveAmbient) {
                if (snapshot.active) windowManager?.let(::addGlowWindow) else removeGlowWindow()
            }
            if (!snapshot.active) VirtualDisplayController.setStageExpanded(false)
            updateCapsuleWindowBounds()
            return true
        }
        return false
    }

    fun resetExpansion() {
        capsuleExpanded.value = false
    }

    fun setKeepScreenOn(enabled: Boolean) {
        capsuleView?.keepScreenOn = enabled
    }

    fun showAmbient() {
        val request = currentDisplayedRun()?.request
        // 主屏已有输入栏和停止键。仅在暂停接管或使用虚拟屏时恢复额外的控制面板。
        if (request?.handoff?.source == AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE &&
            MapleDiveEntry.active.value && !virtualDisplayActive && state.value.phase != AgentOverlayPhase.PAUSED) {
            if (diveAmbient || capsuleView != null || ballView != null) removeAmbientWindows()
            return
        }
        if (capsuleView != null || ballView != null) return
        val liveUpdate = phoneInfo.value?.ended == false && PhoneTaskNotifier.liveUpdateAvailable(serviceContext)
        if (glowView != null || diveAmbient) {
            if (!liveUpdate) windowManager?.let(::addCapsuleWindow)
            return
        }
        // TYPE_ACCESSIBILITY_OVERLAY 免 SYSTEM_ALERT_WINDOW 权限；仅回退态（无障碍未启用）才需检查
        if (AgentAccessibilityService.current() == null && !Settings.canDrawOverlays(serviceContext)) return
        val wm = overlayContext().getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        windowManager = wm

        // MapleDive 的字幕和流光共用一个穿透窗口，避免两个应用悬浮窗叠加后阻断触摸。
        diveAmbient = request?.handoff?.source == AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE || request?.isMapleDiveChat == true
        if (!diveAmbient || virtualDisplayActive) addGlowWindow(wm)
        if (!liveUpdate) addCapsuleWindow(wm)
    }

    private fun addGlowWindow(wm: WindowManager) {
        // ── 氛围光窗口：全屏触摸穿透，彩虹光圈（后台虚拟屏运行时隐藏流光，仅承载全屏破壁动画） ─
        val glow = createOverlayComposeView {
            Box(modifier = Modifier.fillMaxSize()) {
                AgentOverlayGlow(
                    state = state.value,
                    corners = overlayContext().screenCornerRadii(),
                    virtualDisplay = virtualDisplayState.value,
                    edgeBeam = !diveAmbient && phoneSettings.value.edgeGlow,
                )
                AgentGestureOverlayLayer()
            }
        }
        val glowLp = wm.glowLayoutParams(overlayType())
        runCatching { wm.addView(AgentScreenshotOverlays.register(glow), glowLp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_glow_add_view_failed") {
                "Agent runtime glow addView failed: type=${throwable.safeLogType()}"
            }
        }
        glowView = glow
        glowParams = glowLp
    }

    private fun removeGlowWindow() {
        glowView?.let { view -> runCatching { windowManager?.removeView(view) } }
        glowView = null
        glowParams = null
    }

    private fun addCapsuleWindow(wm: WindowManager, fromBall: Boolean = false) {
        // ── 状态胶囊窗口：状态栏下方居中，收起时一句状态（含微缩镜），点击展开控制与画廊视窗 ─
        val dissolving = mutableStateOf(false)
        val enterOrigin = if (fromBall) capsuleEnterOrigin() else null
        var self: ComposeView? = null
        val capsule = createOverlayComposeView {
            val controlRun = currentDisplayedRun()
            val controlRunId = controlRun?.runId
            val request = controlRun?.request
            val diveEntry = request?.handoff?.source == AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE
            val diveInput = if (diveEntry) {
                if (MapleDiveSettingsStore.settings.collectAsStateWithLifecycle().value.showInput) {
                    request.prompt.take(160).replace('\n', ' ').replace('\r', ' ')
                } else null
            } else null
            AgentOverlayCapsule(
                state = if (diveEntry || request?.isMapleDiveChat == true) state.value.copy(thought = "") else state.value,
                diveInput = diveInput,
                expanded = capsuleExpanded.value,
                yielded = capsuleYielded.value,
                onToggleExpanded = ::toggleCapsule,
                // 正在收进小球的旧窗口不再改动当前胶囊的窗口尺寸。
                onCollapsedSettled = { if (capsuleView === self) onCapsuleCollapsedSettled() },
                onPause = {
                    VirtualDisplayController.setUserControlling(false)
                    onPause(controlRunId)
                },
                onResume = {
                    VirtualDisplayController.setUserControlling(false)
                    onResume()
                },
                onStop = { onStop(controlRunId) },
                onSupplementModeChange = ::setCapsuleInputMode,
                onSupplement = { onSupplement(controlRunId, it) },
                virtualDisplay = virtualDisplayState.value,
                onTakeOverVirtualDisplay = {
                    VirtualDisplayController.setUserControlling(true)
                    onPause(controlRunId)
                },
                onResumeVirtualDisplay = {
                    VirtualDisplayController.setUserControlling(false)
                    onResume()
                },
                onFullscreenVirtualDisplay = ::requestFullscreenVirtualDisplay,
                onTapVirtualCanvas = { nx, ny, longPress ->
                    VirtualDisplayController.dispatchUserTapOnCanvas(nx, ny, longPress)
                },
                onSwipeVirtualCanvas = { sx, sy, ex, ey, durationMs ->
                    VirtualDisplayController.dispatchUserSwipeOnCanvas(sx, sy, ex, ey, durationMs)
                },
                phone = phoneInfo.value,
                onCollapseToBall = ::collapseToBall,
                onReturnToApp = ::openMapleCode,
                onDrag = ::dragCapsule,
                onDragEnd = ::settleCapsule,
                dissolving = dissolving.value,
                onDissolved = { finishCapsuleDissolve(self) },
                enterOrigin = enterOrigin,
            )
        }
        self = capsule
        val capsuleLp = capsuleLayoutParams()
        capsule.keepScreenOn = isKeepScreenOn()
        runCatching { wm.addView(AgentScreenshotOverlays.register(capsule), capsuleLp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_capsule_add_view_failed") {
                "Agent runtime capsule addView failed: type=${throwable.safeLogType()}"
            }
            return
        }
        capsuleView = capsule
        capsuleParams = capsuleLp
        capsuleDissolving = dissolving
        scheduleAutoCollapse()
    }

    fun showResultCard(): Boolean {
        if (windowManager == null && (AgentAccessibilityService.current() != null || Settings.canDrawOverlays(serviceContext))) {
            windowManager = overlayContext().getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        }
        val wm = windowManager ?: return false
        if (resultCardView != null) return true
        val card = createOverlayComposeView {
            val resultRun = currentDisplayedRun()
            AgentResultCard(
                state = state.value,
                onClose = { onDismissResult(resultRun) },
                onOpenEta = { onOpenEtaFromResult(resultRun) },
                hasVirtualDisplayApp = virtualDisplayState.value.active &&
                    virtualDisplayState.value.packageName.isNotBlank(),
                onOpenVirtualApp = {
                    thread(name = "eta-vd-result-handoff", isDaemon = true) {
                        VirtualDisplayController.handoffToMainDisplay(serviceContext)
                        mainHandler.post { onDismissResult(resultRun) }
                    }
                },
            )
        }
        val lp = resultCardLayoutParams()
        runCatching { wm.addView(AgentScreenshotOverlays.register(card), lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_result_card_add_view_failed") {
                "Agent runtime result card addView failed: type=${throwable.safeLogType()}"
            }
            return true
        }
        resultCardView = card
        resultCardParams = lp
        registerResultCardBack(card)
        card.requestFocus()
        return true
    }

    fun setCapsuleInputMode(focusable: Boolean) {
        capsuleSupplementFocusable.value = focusable
        if (capsuleExpanded.value) updateCapsuleWindowBounds(expanding = true)
        val wm = windowManager ?: return
        val capsule = capsuleView ?: return
        val lp = capsuleParams ?: return
        val nextFlags = if (focusable) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        if (lp.flags == nextFlags) return
        lp.flags = nextFlags
        runCatching { wm.updateViewLayout(capsule, lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_capsule_focus_update_failed") {
                "Agent runtime capsule focus update failed: type=${throwable.safeLogType()}"
            }
        }
    }

    fun removeAmbientWindows() {
        diveAmbient = false
        removeBallWindow()
        finishCapsuleDissolve(dissolvingCapsuleView)
        mainHandler.removeCallbacks(restoreCapsule)
        capsuleYielded.value = false
        capsuleView?.keepScreenOn = false
        capsuleView?.let { view -> runCatching { windowManager?.removeView(view) } }
        removeGlowWindow()
        capsuleView = null
        capsuleParams = null
    }

    fun removeAllWindows() {
        diveAmbient = false
        removeBallWindow()
        finishCapsuleDissolve(dissolvingCapsuleView)
        mainHandler.removeCallbacks(restoreCapsule)
        capsuleYielded.value = false
        capsuleView?.keepScreenOn = false
        unregisterResultCardBack()
        resultCardView?.let { view -> runCatching { windowManager?.removeView(view) } }
        capsuleView?.let { view -> runCatching { windowManager?.removeView(view) } }
        removeGlowWindow()
        resultCardView = null
        capsuleView = null
        resultCardParams = null
        capsuleParams = null
        windowManager = null
    }

    /**
     * 让路时同步切换触摸穿透：标志位立刻生效保证手势不被截走，视觉过渡交给胶囊内的动画。
     * 恢复时先淡入再收回触摸，两者顺序无关紧要，因为恢复发生在手势结束之后。
     */
    private fun setCapsuleYielded(yielded: Boolean) {
        if (!yielded) mainHandler.removeCallbacks(restoreCapsule)
        capsuleYielded.value = yielded
        val wm = windowManager ?: return
        val capsule = capsuleView ?: return
        val lp = capsuleParams ?: return
        val nextFlags = if (yielded) {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        if (lp.flags == nextFlags) return
        lp.flags = nextFlags
        runCatching { wm.updateViewLayout(capsule, lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_capsule_clearance_failed") {
                "Agent runtime capsule clearance update failed: type=${throwable.safeLogType()}"
            }
        }
    }

    private fun toggleCapsule() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        val expand = !capsuleExpanded.value
        if (!expand) scheduleAutoCollapse()
        VirtualDisplayController.setStageExpanded(expand && virtualDisplayState.value.active)
        // 先把窗口扩到展开档再开始动画；收起由胶囊在动画结束后回调 onCollapsedSettled 缩窗。
        if (expand) updateCapsuleWindowBounds(expanding = true)
        capsuleExpanded.value = expand
    }

    private fun onCapsuleCollapsedSettled() {
        if (!capsuleExpanded.value) {
            VirtualDisplayController.setStageExpanded(false)
            updateCapsuleWindowBounds(expanding = false)
        }
    }

    private fun updateCapsuleWindowBounds(expanding: Boolean = capsuleExpanded.value) {
        val vdActive = virtualDisplayState.value.active
        val focusable = capsuleSupplementFocusable.value
        // 虚拟屏激活时窗口宽度固定为展开档，避免展开/收起修改 WindowManager 宽度引发居中水平跳帧。
        val widthDp = if (vdActive) {
            CAPSULE_STAGE_WINDOW_WIDTH_DP
        } else {
            CAPSULE_WINDOW_WIDTH_DP
        }
        val heightDp = when {
            focusable && expanding -> CAPSULE_SUPPLEMENT_HEIGHT_DP
            expanding && vdActive -> CAPSULE_STAGE_HEIGHT_DP
            expanding && phoneInfo.value != null -> CAPSULE_PHONE_HEIGHT_DP
            expanding -> CAPSULE_CONTROLS_HEIGHT_DP
            else -> CAPSULE_COLLAPSED_HEIGHT_DP
        }
        setCapsuleWindowSize(widthDp, heightDp)
    }

    private fun setCapsuleWindowSize(widthDp: Int, heightDp: Int) {
        val wm = windowManager ?: return
        val capsule = capsuleView ?: return
        val lp = capsuleParams ?: return
        val width = dpToPx(widthDp)
        val height = dpToPx(heightDp)
        if (lp.width == width && lp.height == height) return
        lp.width = width
        lp.height = height
        lp.x = dockedCapsuleX(width)
        runCatching { wm.updateViewLayout(capsule, lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_capsule_resize_failed") {
                "Agent runtime capsule resize failed: type=${throwable.safeLogType()}"
            }
        }
    }

    private fun requestFullscreenVirtualDisplay() {
        capsuleExpanded.value = false
        VirtualDisplayController.setStageExpanded(false)
        thread(name = "eta-vd-fullscreen-handoff", isDaemon = true) {
            VirtualDisplayController.handoffToMainDisplay(serviceContext)
        }
    }

    /**
     * 结果卡片是任务结束后的停留界面，系统返回应先关闭它，而不是退回底下的应用。
     * 窗口需可获焦才能收到返回；卡片外仍是 FLAG_NOT_TOUCH_MODAL，触摸照常穿透到下层。
     */
    private fun registerResultCardBack(view: View) {
        unregisterResultCardBack()
        val dispatcher = view.findOnBackInvokedDispatcher() ?: run {
            AndroidAgentLogger.warn("Agent runtime result card back dispatcher unavailable")
            return
        }
        val resultRun = currentDisplayedRun()
        val callback = OnBackInvokedCallback { onDismissResult(resultRun) }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        resultCardBack = dispatcher to callback
    }

    private fun unregisterResultCardBack() {
        val (dispatcher, callback) = resultCardBack ?: return
        resultCardBack = null
        runCatching { dispatcher.unregisterOnBackInvokedCallback(callback) }
    }

    // ───────────────────────── 手机操控 ─────────────────────────

    private fun canDrawOverlay(): Boolean =
        AgentAccessibilityService.current() != null || Settings.canDrawOverlays(serviceContext)

    private fun onPhoneTask(task: PhoneTaskState?, lifted: Set<LiftableRestriction>) {
        if (task == null) {
            PhoneTaskMonitor.setPaused(false)
            PhoneTaskNotifier.cancelLive(serviceContext)
            phoneInfo.value = null
            removeBallWindow()
            return
        }
        if (task.packageName != iconPackage) {
            iconPackage = task.packageName
            iconBitmap = task.packageName?.let { pkg ->
                PhoneApps.iconBitmap(serviceContext, pkg, OVERLAY_ICON_PX)?.asImageBitmap()
            }
        }
        phoneInfo.value = PhoneCapsuleInfo(
            icon = iconBitmap,
            appLabel = task.appLabel,
            steps = task.stepCount,
            startedAtElapsedMs = task.startedAtElapsedMs,
            ended = task.ended != null,
            recent = task.recent,
            lifted = lifted,
        )
        val paused = task.ended == null && state.value.phase == AgentOverlayPhase.PAUSED
        PhoneTaskMonitor.setPaused(paused)
        if (task.ended == null && PhoneTaskNotifier.liveUpdateAvailable(serviceContext)) {
            // 进度在系统的实时活动里：不再显示悬浮胶囊或小球，只留边缘光。
            val action = task.recent.lastOrNull()?.let { serviceContext.getString(PhoneTexts.kindLabel(it.kind)) }
                ?: state.value.status.localizedText(serviceContext.resources)
            PhoneTaskNotifier.updateLive(serviceContext, task, action, paused)
            removeCapsuleOnly()
            removeBallWindow()
        } else {
            PhoneTaskNotifier.cancelLive(serviceContext)
            // 只在当前已显示氛围光时恢复胶囊；前台隐藏的浮窗不由模式切换重新创建。
            if (task.ended == null && (glowView != null || diveAmbient)) showAmbient()
        }
        val end = task.ended ?: return
        if (lastEndedRunId == task.runId) return
        lastEndedRunId = task.runId
        removeBallWindow()
        // 屏上会话直接在当前应用中展示结果，避免普通手机任务的延迟跳转打断下一轮。
        if (task.mapleDive) return
        PhoneTaskNotifier.postFinished(serviceContext, conversationIdOf(currentDisplayedRun()), end)
        if (phoneSettings.value.returnWhenDone && (end == PhoneTaskEnd.FINISHED || end == PhoneTaskEnd.FAILED)) {
            // 先让结果卡出现，再回到 Maple_Code 的对话。
            mainHandler.postDelayed({ onOpenEtaFromResult(currentDisplayedRun()) }, RETURN_DELAY_MS)
        }
    }

    private fun conversationIdOf(run: RuntimeRunRegistry.Run?): String = run?.request?.handoff
        ?.takeIf { it.source == AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE }
        ?.let { AgentUiHandoffPayload.from(it.payload).conversationId }
        .orEmpty()

    /** 回到 Maple_Code：打开正在运行的这段对话；任务继续在后台进行。 */
    private fun openMapleCode() {
        val conversationId = conversationIdOf(currentDisplayedRun())
        val intent = Intent(serviceContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply {
                if (conversationId.isNotBlank()) {
                    action = MainActivity.ACTION_OPEN_CONVERSATION_ID
                    putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId)
                }
            }
        runCatching { serviceContext.startActivity(intent) }.onFailure { throwable ->
            AndroidAgentLogger.warn("Phone overlay open app failed: type=${throwable.safeLogType()}")
        }
    }

    private fun syncApprovalWindow(next: ApprovalCenter.State) {
        approvalState.value = next
        if (next.isEmpty) {
            removeApprovalWindow()
            return
        }
        if (approvalView != null || !canDrawOverlay()) return
        val wm = overlayContext().getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        // 有确认或交还时卡片优先：展开的胶囊先收回，避免遮挡。
        if (capsuleExpanded.value) toggleCapsule()
        val view = createOverlayComposeView {
            PhoneApprovalOverlay(
                state = approvalState.value,
                onChoice = { id, choice -> ApprovalCenter.resolve(id, choice) },
                onContinue = { id -> ApprovalCenter.continueHandoff(id) },
                onStop = { id -> ApprovalCenter.stopHandoff(id) },
            )
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = navigationBarHeightPx()
        }
        runCatching { wm.addView(AgentScreenshotOverlays.register(view), lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_approval_add_view_failed") {
                "Agent runtime approval addView failed: type=${throwable.safeLogType()}"
            }
            return
        }
        approvalView = view
        approvalWindowManager = wm
    }

    private fun removeApprovalWindow() {
        approvalView?.let { view -> runCatching { approvalWindowManager?.removeView(view) } }
        approvalView = null
        approvalWindowManager = null
    }

    /**
     * 收成小球：小球从胶囊里的应用图标处长出来，再弹到离图标近的一侧屏幕边（高度不变）；
     * 胶囊同时朝图标收拢淡出，动画结束后移除。离图标近的一侧会记成小球的停靠侧。
     */
    private fun collapseToBall() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        val wm = windowManager ?: return
        val capsule = capsuleView ?: return
        val capsuleLp = capsuleParams ?: return
        if (ballView != null) return
        capsuleExpanded.value = false
        VirtualDisplayController.setStageExpanded(false)
        val icon = capsuleIconOnScreen(capsuleLp)
        val left = icon.x < screenWidthPx() / 2
        if (left != phoneSettings.value.ballOnLeft) {
            PhoneControlSettingsStore.update(serviceContext) { it.copy(ballOnLeft = left) }
            phoneSettings.value = PhoneControlSettingsStore.snapshot()
        }
        val leaving = mutableStateOf(false)
        val ball = createOverlayComposeView {
            PhoneBall(
                info = phoneInfo.value,
                phase = state.value.phase,
                accent = overlayPhaseAccent(state.value.phase),
                idleOpacity = phoneSettings.value.idleOpacity,
                idle = ballIdle.value,
                onTap = ::expandFromBall,
                onHoldStop = { onStop(currentDisplayedRun()?.runId) },
                onDrag = ::dragBall,
                onDragEnd = ::settleBall,
                leaving = leaving.value,
            )
        }
        val size = dpToPx(BALL_WINDOW_DP)
        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 起点在胶囊图标上，setBallIdle 再用弹簧把它送到屏幕边。
            x = icon.x - size / 2
            y = (icon.y - size / 2).coerceIn(statusBarHeightPx(), (screenHeightPx() - size).coerceAtLeast(0))
            windowAnimations = 0
        }
        runCatching { wm.addView(AgentScreenshotOverlays.register(ball), lp) }.onFailure { throwable ->
            AndroidAgentLogger.warnThrottled("runtime_ball_add_view_failed") {
                "Agent runtime ball addView failed: type=${throwable.safeLogType()}"
            }
            // 小球没能出现：胶囊留在原处，不收起。
            return
        }
        ballView = ball
        ballParams = lp
        ballLeaving = leaving
        dissolveCapsule(capsule, capsuleLp)
        setBallIdle(false)
    }

    /** 胶囊脱离当前状态、停止接收触摸，朝图标收拢；收拢结束（或兜底超时）后移除窗口。 */
    private fun dissolveCapsule(view: ComposeView, lp: WindowManager.LayoutParams) {
        finishCapsuleDissolve(dissolvingCapsuleView)
        val wm = windowManager
        capsuleView = null
        capsuleParams = null
        view.keepScreenOn = false
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { wm?.updateViewLayout(view, lp) }
        dissolvingCapsuleView = view
        capsuleDissolving?.value = true
        capsuleDissolving = null
        mainHandler.removeCallbacks(dissolveFallback)
        mainHandler.postDelayed(dissolveFallback, TRANSITION_FALLBACK_MS)
    }

    private fun finishCapsuleDissolve(view: View?) {
        if (view == null || view !== dissolvingCapsuleView) return
        mainHandler.removeCallbacks(dissolveFallback)
        dissolvingCapsuleView = null
        runCatching { windowManager?.removeView(view) }
    }

    private fun removeCapsuleOnly() {
        val view = capsuleView ?: return
        runCatching { windowManager?.removeView(view) }
        capsuleView = null
        capsuleParams = null
    }

    /**
     * 从小球展开：胶囊在停靠位置从应用图标处放大出现；小球同时飞向胶囊图标、收小淡出，
     * 到位后移除。小球离开期间不接收触摸。
     */
    private fun expandFromBall() {
        val wm = windowManager ?: return
        val ball = ballView ?: return
        val ballLp = ballParams ?: return
        addCapsuleWindow(wm, fromBall = true)
        // 胶囊没能出现：小球留在原处。
        if (capsuleView == null) return
        mainHandler.removeCallbacks(ballIdleRunnable)
        placementJob?.cancel()
        ballView = null
        ballParams = null
        val leaving = ballLeaving
        ballLeaving = null
        removeLeavingBall()
        leavingBallView = ball
        leaving?.value = true
        ballLp.flags = ballLp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(ball, ballLp) }
        val scope = phoneScope
        val target = capsuleParams?.let(::capsuleIconOnScreen)
        if (scope == null || target == null) {
            removeLeavingBall()
            return
        }
        val startX = ballLp.x
        val startY = ballLp.y
        val endX = target.x - ballLp.width / 2
        val endY = target.y - ballLp.height / 2
        ballExitJob = scope.launch {
            try {
                Animatable(0f).animateTo(1f, MapleMotion.spatial()) {
                    ballLp.x = startX + ((endX - startX) * value).toInt()
                    ballLp.y = startY + ((endY - startY) * value).toInt()
                    runCatching { wm.updateViewLayout(ball, ballLp) }
                }
            } finally {
                if (leavingBallView === ball) removeLeavingBall()
            }
        }
    }

    private fun removeLeavingBall() {
        val view = leavingBallView ?: return
        leavingBallView = null
        ballExitJob?.cancel()
        ballExitJob = null
        runCatching { windowManager?.removeView(view) }
    }

    private fun removeBallWindow() {
        mainHandler.removeCallbacks(ballIdleRunnable)
        removeLeavingBall()
        ballView?.let { view -> runCatching { windowManager?.removeView(view) } }
        ballView = null
        ballParams = null
        ballLeaving = null
    }

    /** 胶囊窗口里应用图标中心的屏幕坐标（按窗口位置与胶囊布局推算，不受动画中的缩放影响）。 */
    private fun capsuleIconOnScreen(lp: WindowManager.LayoutParams): Point {
        val offset = capsuleIconOffsetPx(lp.width)
        return Point(lp.x + offset.x, lp.y + offset.y)
    }

    private fun capsuleIconOffsetPx(windowWidthPx: Int): Point {
        val density = serviceContext.resources.displayMetrics.density
        val center = capsuleIconCenter((windowWidthPx / density).dp, virtualDisplayState.value.active)
        return Point((center.x.value * density).toInt(), (center.y.value * density).toInt())
    }

    /** 从小球展开时胶囊放大的支点：图标在窗口里的横向比例，纵向取收起态中线。 */
    private fun capsuleEnterOrigin(): TransformOrigin {
        val width = dpToPx(if (virtualDisplayState.value.active) CAPSULE_STAGE_WINDOW_WIDTH_DP else CAPSULE_WINDOW_WIDTH_DP)
            .coerceAtLeast(1)
        return TransformOrigin((capsuleIconOffsetPx(width).x.toFloat() / width).coerceIn(0f, 1f), 0.5f)
    }

    private fun setBallIdle(idle: Boolean) {
        mainHandler.removeCallbacks(ballIdleRunnable)
        ballIdle.value = idle
        val lp = ballParams ?: return
        animateWindowX(ballView, lp, ballDockX(lp.width, hidden = idle))
        if (!idle) mainHandler.postDelayed(ballIdleRunnable, BALL_IDLE_MS)
    }

    private fun dragBall(dx: Float, dy: Float) {
        placementJob?.cancel()
        mainHandler.removeCallbacks(ballIdleRunnable)
        ballIdle.value = false
        val lp = ballParams ?: return
        val view = ballView ?: return
        lp.x += dx.toInt()
        lp.y = (lp.y + dy.toInt()).coerceIn(statusBarHeightPx(), screenHeightPx() - lp.height)
        runCatching { windowManager?.updateViewLayout(view, lp) }
    }

    private fun settleBall() {
        val lp = ballParams ?: return
        val left = lp.x + lp.width / 2 < screenWidthPx() / 2
        PhoneControlSettingsStore.update(serviceContext) { it.copy(ballOnLeft = left, dockY = dockFraction(lp.y)) }
        phoneSettings.value = PhoneControlSettingsStore.snapshot()
        animateWindowX(ballView, lp, ballDockX(lp.width, hidden = false))
        mainHandler.postDelayed(ballIdleRunnable, BALL_IDLE_MS)
    }

    private fun dragCapsule(dx: Float, dy: Float) {
        placementJob?.cancel()
        mainHandler.removeCallbacks(autoCollapseRunnable)
        val lp = capsuleParams ?: return
        val view = capsuleView ?: return
        lp.x += dx.toInt()
        lp.y = (lp.y + dy.toInt()).coerceIn(statusBarHeightPx(), screenHeightPx() - lp.height)
        runCatching { windowManager?.updateViewLayout(view, lp) }
    }

    /** 胶囊松手：拖出屏幕边就收成小球，否则吸附到左、中、右三档之一并记住。 */
    private fun settleCapsule() {
        val lp = capsuleParams ?: return
        val width = screenWidthPx()
        val outside = dpToPx(EDGE_MARGIN_DP * 2)
        if (lp.x + lp.width < outside || lp.x > width - outside) {
            val left = lp.x + lp.width / 2 < width / 2
            PhoneControlSettingsStore.update(serviceContext) { it.copy(ballOnLeft = left, dockY = dockFraction(lp.y)) }
            phoneSettings.value = PhoneControlSettingsStore.snapshot()
            collapseToBall()
            return
        }
        val center = lp.x + lp.width / 2
        val dock = when {
            center < width / 3 -> OverlayDock.LEFT
            center > width * 2 / 3 -> OverlayDock.RIGHT
            else -> OverlayDock.CENTER
        }
        PhoneControlSettingsStore.update(serviceContext) { it.copy(dock = dock, dockY = dockFraction(lp.y)) }
        phoneSettings.value = PhoneControlSettingsStore.snapshot()
        animateWindowX(capsuleView, lp, dockedCapsuleX(lp.width))
        scheduleAutoCollapse()
    }

    private fun scheduleAutoCollapse() {
        mainHandler.removeCallbacks(autoCollapseRunnable)
        if (phoneSettings.value.autoCollapse) mainHandler.postDelayed(autoCollapseRunnable, AUTO_COLLAPSE_MS)
    }

    /** 窗口横向位置用阻尼弹簧移动，可被下一次拖动打断。 */
    private fun animateWindowX(view: View?, lp: WindowManager.LayoutParams, target: Int) {
        val target0 = view ?: return
        placementJob?.cancel()
        val scope = phoneScope ?: run {
            lp.x = target
            runCatching { windowManager?.updateViewLayout(target0, lp) }
            return
        }
        placementJob = scope.launch {
            Animatable(lp.x.toFloat()).animateTo(target.toFloat(), MapleMotion.spatial()) {
                lp.x = value.toInt()
                runCatching { windowManager?.updateViewLayout(target0, lp) }
            }
        }
    }

    private fun dockedCapsuleX(windowWidth: Int): Int {
        val margin = dpToPx(EDGE_MARGIN_DP)
        return when (phoneSettings.value.dock) {
            OverlayDock.LEFT -> margin
            OverlayDock.CENTER -> (screenWidthPx() - windowWidth) / 2
            OverlayDock.RIGHT -> screenWidthPx() - windowWidth - margin
        }
    }

    /** 小球贴边；闲置时滑出去半个球。 */
    private fun ballDockX(windowWidth: Int, hidden: Boolean): Int {
        val inset = dpToPx(10)
        val shift = if (hidden) (windowWidth - inset * 2) / 2 + inset else 0
        return if (phoneSettings.value.ballOnLeft) -shift else screenWidthPx() - windowWidth + shift
    }

    private fun dockedY(): Int =
        statusBarHeightPx() + (phoneSettings.value.dockY * screenHeightPx()).toInt()

    private fun dockFraction(y: Int): Float =
        ((y - statusBarHeightPx()).toFloat() / screenHeightPx().coerceAtLeast(1)).coerceIn(0f, 0.9f)

    private fun screenWidthPx(): Int = serviceContext.resources.displayMetrics.widthPixels

    private fun screenHeightPx(): Int = serviceContext.resources.displayMetrics.heightPixels

    private fun navigationBarHeightPx(): Int {
        val metrics = (overlayContext().getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.currentWindowMetrics ?: return 0
        return metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
    }

    private fun createOverlayComposeView(content: @Composable () -> Unit): ComposeView =
        ComposeView(overlayContext()).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
            setContent {
                val appearance by AppearanceSettingsRepository.settingsFlow()
                    .collectAsStateWithLifecycle(initialValue = AppearanceSettings())
                AgentAppTheme(
                    appearance = appearance,
                ) {
                    // 部分 ROM 会给 TYPE_ACCESSIBILITY_OVERLAY 分配软件 Canvas；Miuix 的
                    // RuntimeShader 只检查系统版本，因此系统浮层统一使用无 RuntimeShader 的圆角回退。
                    CompositionLocalProvider(
                        LocalSquircleEnabled provides false,
                    ) {
                        content()
                    }
                }
            }
        }

    /**
     * 胶囊窗口使用固定宽度与分档高度，动画只在窗口内进行。
     * WRAP_CONTENT 会让每一帧的尺寸变化都触发 WindowManager 重新布局整个窗口，这是卡顿的来源；
     * 但窗口内透明区域同样会吞掉触摸（包括 Agent 自己注入的点击），所以高度只在需要时扩大。
     */
    private fun capsuleLayoutParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            dpToPx(if (virtualDisplayState.value.active) CAPSULE_STAGE_WINDOW_WIDTH_DP else CAPSULE_WINDOW_WIDTH_DP),
            dpToPx(CAPSULE_COLLAPSED_HEIGHT_DP),
            overlayType(),
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // 默认贴在状态栏下方居中；用户拖过之后按记住的左、中、右与高度放置。
            gravity = Gravity.TOP or Gravity.START
            x = dockedCapsuleX(width)
            y = dockedY()
            windowAnimations = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }

    private fun statusBarHeightPx(): Int {
        val metrics = (overlayContext().getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
            ?.currentWindowMetrics ?: return dpToPx(28)
        return metrics.windowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
            .top
            .takeIf { it > 0 } ?: dpToPx(28)
    }

    private fun resultCardLayoutParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            resultCardWindowHeightPx(),
            overlayType(),
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            // 半屏底部居中，窗口外触摸穿透
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

    private fun overlayType(): Int =
        // 无障碍服务可用时用 TYPE_ACCESSIBILITY_OVERLAY（免 SYSTEM_ALERT_WINDOW 权限，且截图
        // filterValidWindows 可过滤）；需用无障碍服务 context 创建，否则 BadTokenException
        if (AgentAccessibilityService.current() != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

    private fun overlayContext(): Context =
        AgentAccessibilityService.current() ?: serviceContext

    private fun resultCardWindowHeightPx(): Int =
        (serviceContext.resources.displayMetrics.heightPixels * RESULT_CARD_HEIGHT_RATIO).toInt()

    private fun dpToPx(dp: Int): Int =
        (dp * serviceContext.resources.displayMetrics.density).toInt()

    private companion object {
        const val RESULT_CARD_HEIGHT_RATIO = 0.5f
        const val CAPSULE_WINDOW_WIDTH_DP = 272
        const val CAPSULE_STAGE_WINDOW_WIDTH_DP = 324
        const val CAPSULE_COLLAPSED_HEIGHT_DP = 68
        const val CAPSULE_CONTROLS_HEIGHT_DP = 124
        const val CAPSULE_STAGE_HEIGHT_DP = 524
        const val CAPSULE_SUPPLEMENT_HEIGHT_DP = 260
        const val CAPSULE_PHONE_HEIGHT_DP = 300
        const val EDGE_MARGIN_DP = 12
        const val BALL_IDLE_MS = 3_000L
        const val AUTO_COLLAPSE_MS = 3_500L
        /** 注入点击只是一个点，目标控件常贴着胶囊边缘，判定范围向外多留一点。 */
        const val CAPSULE_CLEARANCE_SLOP_DP = 8
        const val RETURN_DELAY_MS = 800L
        /** 胶囊收拢动画没回调时的兜底移除时间（弹簧通常在 400ms 内停下）。 */
        const val TRANSITION_FALLBACK_MS = 900L
    }
}

/** 浮窗应用图标的位图边长（显示 26–30dp，按高密度屏留足像素）。 */
private const val OVERLAY_ICON_PX = 96

/** 使用整个显示屏，不让系统栏、刘海或输入法缩短光带。 */
@Suppress("DEPRECATION")
internal fun WindowManager.glowLayoutParams(type: Int): WindowManager.LayoutParams {
    val real = Point()
    defaultDisplay.getRealSize(real)
    return WindowManager.LayoutParams(
        real.x, real.y, type,
        WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        setFitInsetsTypes(0)
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
}
