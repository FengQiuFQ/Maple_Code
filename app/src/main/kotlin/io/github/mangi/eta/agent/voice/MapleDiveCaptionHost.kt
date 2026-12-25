package io.github.mangi.eta.agent.voice

import android.content.Context
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.ui.AgentOverlayGlow
import io.github.mangi.eta.agent.overlay.ui.screenCornerRadii
import io.github.mangi.eta.agent.phone.MapleDiveSettings
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.runtime.GuiControlCoordinator
import io.github.mangi.eta.agent.runtime.glowLayoutParams
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController
import io.github.mangi.eta.agent.voice.ui.MapleDiveCaption
import io.github.mangi.eta.agent.voice.ui.MapleDiveCaptionText
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.AgentAppTheme
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled

/** 字幕窗口与输入栏分离，文字区域始终穿透触摸，也不接管输入法或返回键。 */
internal class MapleDiveCaptionHost(
    private val context: Context,
    private val createView: (Context, @Composable () -> Unit) -> ComposeView,
    private val onExpired: (String) -> Unit,
) {
    private var view: ComposeView? = null
    private var frame by mutableStateOf<MapleDiveEntry.Caption?>(null)
    var listening by mutableStateOf(false)
    // 只有光带时仍应立即刷新首个正文分片。
    val visible: Boolean get() = view != null && !frame?.text.isNullOrBlank()
    fun needsFirstText(round: Int): Boolean = !visible || frame?.round != round

    /** null 表示输入栏待机；发送、换轮和字幕消失都不重建光带。 */
    fun show(next: MapleDiveEntry.Caption? = null) {
        if (next?.complete == true && next.text.isBlank()) {
            expire(next.runId)
            return
        }
        frame = next
        if (view != null) return
        val accessibility = AgentAccessibilityService.current() ?: return
        val caption = createView(accessibility) {
            val appearance by AppearanceSettingsRepository.settingsFlow()
                .collectAsStateWithLifecycle(initialValue = AppearanceSettings())
            AgentAppTheme(appearance = appearance) {
                CompositionLocalProvider(LocalSquircleEnabled provides false) {
                    Content(frame)
                }
            }
        }
        try {
            val wm = accessibility.getSystemService(WindowManager::class.java)
            wm.addView(caption, layoutParams(wm))
            view = caption
        } catch (failure: RuntimeException) {
            AndroidAgentLogger.warn("MapleDive caption attach failed: ${failure.javaClass.simpleName}")
            caption.disposeComposition()
            frame = null
            if (next != null) onExpired(next.runId)
        }
    }

    private fun layoutParams(wm: WindowManager) =
        wm.glowLayoutParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY).apply {
            title = context.getString(R.string.maple_dive_title)
        }

    fun resize() {
        val current = view ?: return
        val wm = current.context.getSystemService(WindowManager::class.java)
        val next = layoutParams(wm)
        if (current.layoutParams.width != next.width || current.layoutParams.height != next.height) {
            wm.updateViewLayout(current, next)
        }
    }

    private fun expire(runId: String) {
        if (MapleDiveEntry.active.value) frame = null else clear()
        onExpired(runId)
    }

    @Composable
    private fun Content(current: MapleDiveEntry.Caption?) {
        val settings by MapleDiveSettingsStore.settings.collectAsStateWithLifecycle()
        val inputActive by MapleDiveEntry.active.collectAsStateWithLifecycle()
        val safe = WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)
        val listeningVisibility = remember { MutableTransitionState(false) }
        listeningVisibility.targetState = listening
        var listeningHeight by remember { mutableIntStateOf(0) }
        val listeningGap = if (listeningVisibility.currentState || listeningVisibility.targetState) {
            with(LocalDensity.current) { listeningHeight.toDp() }.coerceAtLeast(MapleDimens.ButtonHeight)
        } else 0.dp
        Box {
            // 光带自身负责渐入。退出只淡出，不缩放屏幕轮廓，也不重置仍在显示的正文。
            AnimatedVisibility(
                visible = settings.edgeGlow && (inputActive || current?.complete == false),
                enter = EnterTransition.None,
                exit = fadeOut(MapleMotion.exit()),
            ) { RunningGlow(current?.runId, current?.complete != false, settings) }
            AnimatedVisibility(
                visibleState = listeningVisibility,
                enter = fadeIn(MapleMotion.fast()),
                exit = fadeOut(MapleMotion.exit()),
                modifier = Modifier.windowInsetsPadding(safe.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(top = MapleDimens.PageTopSpacing),
            ) {
                MapleDiveCaptionText(
                    text = stringResource(R.string.maple_dive_composer_speech_listening),
                    appearance = settings.caption.copy(size = MapleDiveCaptionStyle.Size.SMALL),
                    modifier = Modifier.onSizeChanged { listeningHeight = it.height },
                )
            }
            if (current == null || current.text.isBlank()) return@Box
            val inputGap = if (inputActive && settings.showInput && !listening) MapleDimens.ButtonHeight else 0.dp
            Box(Modifier.windowInsetsPadding(safe).padding(
                top = MapleDimens.PageTopSpacing + MapleDimens.CardContentPadding +
                    maxOf(listeningGap, if (settings.topInput) inputGap else 0.dp),
                bottom = MapleDimens.PageTopSpacing + MapleDimens.CardContentPadding + if (settings.topInput) 0.dp else inputGap,
            )) {
                key(current.runId) {
                    MapleDiveCaption(current.text, current.complete, settings.caption) {
                        if (frame == current) expire(current.runId)
                    }
                }
            }
        }
    }

    @Composable
    private fun RunningGlow(runId: String?, idle: Boolean, settings: MapleDiveSettings) {
        val gui by GuiControlCoordinator.shared.state.collectAsStateWithLifecycle()
        if (gui.ownerRunId != null && gui.ownerRunId != runId) return
        // 等到确认物理屏可用才点亮，虚拟屏的每一帧无需触发字幕重组。
        val display by VirtualDisplayController.snapshots.collectAsStateWithLifecycle()
        val showOnMain by remember { derivedStateOf { !display.active && !display.materializingToMain } }
        if (!showOnMain) return
        AgentOverlayGlow(
            state = if (gui.userPaused) AgentOverlayState.Initial.copy(phase = AgentOverlayPhase.PAUSED)
                else AgentOverlayState.Initial,
            corners = remember(LocalConfiguration.current) { context.screenCornerRadii() },
            palette = settings.glowPalette,
            brightness = settings.glowBrightness.percent / 100f * if (idle) 0.65f else 1f,
        )
    }

    fun clear() {
        frame = null
        listening = false
        val current = view ?: return
        view = null
        runCatching { current.context.getSystemService(WindowManager::class.java).removeViewImmediate(current) }
        current.disposeComposition()
    }
}
