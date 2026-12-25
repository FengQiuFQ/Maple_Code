package io.github.mangi.eta.agent.voice

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.ComposeView
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.phone.GlowPalette
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import io.github.mangi.eta.agent.runtime.GuiControlStatus
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.voice.ui.EtaVoiceUiState
import io.github.mangi.eta.ui.model.AgentMessageUi
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = EtaApp::class)
class MapleDiveOverlayTest {
    private val accessibility by lazy { connectMapleDiveAccessibility() }

    @Before
    fun useManualVsync() {
        // 边缘光持续循环；用虚拟时间显式驱动帧，避免 idle() 反复追赶下一次 vsync。
        ShadowChoreographer.setPaused(true)
        accessibility.get()
    }

    @After
    fun disconnect() {
        accessibility.destroy()
    }

    @Test
    fun serviceRejectsDirectOpenAndChatMirrorWithoutAccessibility() {
        accessibility.get().onUnbind(null)
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        try {
            val service = controller.get()
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_MAPLE_DIVE), 0, 1)
            assertFalse(MapleDiveEntry.active.value)
            MapleDiveEntry.startMirror(service, "blocked")
            assertNull(MapleDiveEntry.mirror.value)
        } finally {
            controller.destroy()
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test
    fun overlayReopensWithoutReplacingSessionAndReturnsFocusOnCollapse() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        val before = MapleDiveSettingsStore.current(service)
        val dive = Intent(EtaAssistantOverlayService.ACTION_MAPLE_DIVE)
        fun field(name: String) = service.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(service)
        try {
            MapleDiveSettingsStore.update(service) { it.copy(topInput = false, showInput = true) }
            service.onStartCommand(dive, 0, 1)
            assertTrue(MapleDiveEntry.active.value)
            assertFalse(EtaAssistantOverlayService.hasFreshVisibleEntry())
            assertEquals(false, field("entryInputPending"))
            val session = field("conversationKey")
            val params = field("windowParams") as WindowManager.LayoutParams
            assertEquals(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, params.gravity)
            assertEquals(WindowManager.LayoutParams.MATCH_PARENT, params.width)
            assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, params.type)
            val captions = (field("captions\$delegate") as Lazy<*>).value as MapleDiveCaptionHost
            val glow = captions.javaClass.getDeclaredField("view").apply { isAccessible = true }
            val ambient = glow.get(captions) as View
            assertFalse(captions.visible)
            assertTrue((ambient.layoutParams as WindowManager.LayoutParams).flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
            captions.show(MapleDiveEntry.Caption("idle-test"))
            captions.show(MapleDiveEntry.Caption("idle-test", complete = true))
            assertSame(ambient, glow.get(captions))
            assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, params.height)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL != 0)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            val expand = service.javaClass.getDeclaredMethod("setDiveExpanded", Boolean::class.java, Boolean::class.java)
                .apply { isAccessible = true }
            expand.invoke(service, true, true)
            assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            expand.invoke(service, false, false)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            MapleDiveSettingsStore.update(service) { it.copy(topInput = true) }
            service.onStartCommand(dive, 0, 2)
            assertSame(params, field("windowParams"))
            assertEquals(Gravity.TOP or Gravity.CENTER_HORIZONTAL, params.gravity)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            assertEquals(session, field("conversationKey"))
            assertSame(ambient, glow.get(captions))
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_SHOW), 0, 3)
            assertNull(glow.get(captions))
            assertFalse(MapleDiveEntry.active.value)
            assertNotEquals(session, field("conversationKey"))
        } finally {
            MapleDiveSettingsStore.update(service) { before }
            controller.destroy()
            ShadowSettings.setCanDrawOverlays(false)
        }
        assertFalse(MapleDiveEntry.active.value)
    }

    @Test
    fun confirmedSpeechWaitsForRuntimeAndSurvivesForegroundHandoffUntilExplicitStop() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        val before = MapleDiveSettingsStore.current(service)
        fun field(name: String) = service.javaClass.getDeclaredField(name).apply { isAccessible = true }
        val segment = service.javaClass.getDeclaredMethod("submitDiveSegment", String::class.java)
            .apply { isAccessible = true }
        val handle = service.javaClass.getDeclaredMethod("handleRuntimeEvent", String::class.java, AgentEvent::class.java)
            .apply { isAccessible = true }
        try {
            MapleDiveSettingsStore.update(service) { it.copy(showInput = true) }
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_MAPLE_DIVE), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            field("activeRunId").set(service, "spoken")
            field("diveListening").set(service, true)
            field("diveSpeechDraft").set(service, "请")
            service.javaClass.getDeclaredMethod("setDiveExpanded", Boolean::class.java, Boolean::class.java)
                .apply { isAccessible = true }.invoke(service, false, false)
            assertTrue(field("diveListening").getBoolean(service))
            val queued = field("diveSegments").get(service) as ArrayDeque<*>
            segment.invoke(service, "打开搜索")
            assertEquals(listOf("请打开搜索"), queued.toList())
            assertNull(field("pendingDiveSupplement").get(service))
            field("pendingDiveSupplement").set(service, "spoken")
            val original = requireNotNull(field("windowView").get(service))
            handle.invoke(service, "spoken", AgentEvent.RunStarted(0, 0, 1, false))
            handle.invoke(service, "spoken", AgentEvent.GuiControlChanged(GuiControlStatus.Acquired))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(field("diveRunReady").getBoolean(service))
            assertSame(original, field("windowView").get(service))
            assertTrue(MapleDiveEntry.active.value)
            val captions = (field("captions\$delegate").get(service) as Lazy<*>).value as MapleDiveCaptionHost
            assertFalse(captions.visible)
            assertTrue(field("diveListening").getBoolean(service))
            segment.invoke(service, "只填入")
            service.javaClass.getDeclaredMethod("endDiveListening").apply { isAccessible = true }.invoke(service)
            handle.invoke(service, "spoken", AgentEvent.GuiControlChanged(GuiControlStatus.Released))
            handle.invoke(service, "spoken", AgentEvent.GuiControlChanged(GuiControlStatus.Acquired))
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(original, field("windowView").get(service))
            assertEquals(listOf("请打开搜索", "只填入"), queued.toList())
            val expand = service.javaClass.getDeclaredMethod("setDiveExpanded", Boolean::class.java, Boolean::class.java)
                .apply { isAccessible = true }
            expand.invoke(service, true, true)
            val params = field("windowParams").get(service) as WindowManager.LayoutParams
            assertEquals(0, params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            assertTrue(EtaAssistantOverlayService.dismissForForegroundOperation(service, "spoken"))
            assertSame(original, field("windowView").get(service))
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            service.onStartCommand(Intent(AssistantSpeechForeground.ACTION_STOP), 0, 2)
            segment.invoke(service, "过期尾句")
            assertTrue(queued.isEmpty())
        } finally {
            field("activeRunId").set(service, null)
            controller.destroy()
            MapleDiveSettingsStore.update(service) { before }
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test
    fun onlyTextStreamsAndHidingInputDoesNotEndTheAnswer() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        val before = MapleDiveSettingsStore.current(service)
        val active = service.javaClass.getDeclaredField("activeRunId").apply { isAccessible = true }
        val handle = service.javaClass.getDeclaredMethod("handleRuntimeEvent", String::class.java, AgentEvent::class.java)
            .apply { isAccessible = true }
        val looper = shadowOf(Looper.getMainLooper())
        val clock = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + clock)
        val recomposer = Recomposer(scope.coroutineContext)
        fun delta(kind: AgentEvent.AssistantBlockKind, text: String, waitMs: Long = 100) {
            handle.invoke(service, "stream", AgentEvent.AssistantBlockDelta(1, kind, kind.ordinal, text.length, text))
            looper.idleFor(Duration.ofMillis(waitMs))
        }
        try {
            MapleDiveSettingsStore.update(service) { it.copy(showInput = true) }
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_MAPLE_DIVE), 0, 1)
            active.set(service, "stream")
            val captions = service.javaClass.getDeclaredMethod("getCaptions").apply { isAccessible = true }
                .invoke(service) as MapleDiveCaptionHost
            delta(AgentEvent.AssistantBlockKind.THINKING, "内部推理")
            delta(AgentEvent.AssistantBlockKind.TOOL_CALL, "工具参数")
            assertFalse(captions.visible)
            delta(AgentEvent.AssistantBlockKind.TEXT, "第一句", waitMs = 0)
            assertTrue(captions.visible)
            MapleDiveSettingsStore.update(service) { it.copy(showInput = false) }
            looper.idle()
            assertFalse(MapleDiveEntry.active.value)
            delta(AgentEvent.AssistantBlockKind.TEXT, "，第二句")
            assertTrue(captions.visible)
            active.set(service, null)
            // 让逐字显示、停留与淡出共用 Robolectric 的虚拟时间，避免依赖系统窗口的真实时钟。
            val view = captions.javaClass.getDeclaredField("view").apply { isAccessible = true }
                .get(captions) as ComposeView
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            view.setParentCompositionContext(recomposer)
            fun runFrame() {
                Snapshot.sendApplyNotifications()
                looper.idleFor(Duration.ofMillis(16))
                clock.sendFrame(SystemClock.uptimeMillis() * 1_000_000L)
                looper.idle()
            }
            fun windowHeight(): Int {
                repeat(18) { runFrame() }
                view.measure(
                    View.MeasureSpec.makeMeasureSpec(784, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1700, View.MeasureSpec.AT_MOST),
                )
                return view.measuredHeight
            }
            assertEquals("Glow should fill the screen with input hidden", 1700, windowHeight())
            MapleDiveSettingsStore.update(service) { it.copy(edgeGlow = false) }
            assertTrue("Turning off glow must leave only the text", windowHeight() in 1..1699)
            MapleDiveSettingsStore.update(service) { it.copy(edgeGlow = true) }
            assertEquals(1700, windowHeight())
            captions.show(MapleDiveEntry.Caption("stream", "第一句，第二句", complete = true))
            assertTrue("Glow must end before the reply expires", windowHeight() in 1..1699)
            repeat(325) { frame ->
                if (frame == 165) {
                    assertTrue(captions.visible)
                    MapleDiveSettingsStore.update(service) {
                        it.copy(caption = it.caption.copy(size = MapleDiveCaptionStyle.Size.EXTRA_LARGE))
                    }
                }
                runFrame()
            }
            assertFalse(captions.visible)
            assertFalse(view.isAttachedToWindow)
        } finally {
            recomposer.cancel()
            scope.cancel()
            active.set(service, null)
            controller.destroy()
            MapleDiveSettingsStore.update(service) { before }
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test
    fun postActionTextStreamsBeforeReleaseAndStaysThroughToolsUntilRetry() {
        ShadowSettings.setCanDrawOverlays(true)
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        val before = MapleDiveSettingsStore.current(service)
        val active = service.javaClass.getDeclaredField("activeRunId").apply { isAccessible = true }
        val handle = service.javaClass.getDeclaredMethod("handleRuntimeEvent", String::class.java, AgentEvent::class.java)
            .apply { isAccessible = true }
        fun event(value: AgentEvent) {
            handle.invoke(service, "stream", value)
            shadowOf(Looper.getMainLooper()).idle()
        }
        try {
            MapleDiveSettingsStore.update(service) { it.copy(showInput = true) }
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_MAPLE_DIVE), 0, 1)
            active.set(service, "stream")
            val captions = service.javaClass.getDeclaredMethod("getCaptions").apply { isAccessible = true }
                .invoke(service) as MapleDiveCaptionHost
            event(AgentEvent.GuiControlChanged(GuiControlStatus.Acquired))
            event(AgentEvent.AssistantBlockDelta(2, AgentEvent.AssistantBlockKind.TEXT, 0, 2, "已查"))
            assertTrue(captions.visible)
            event(AgentEvent.AssistantBlockDelta(2, AgentEvent.AssistantBlockKind.TEXT, 1, 2, "详情"))
            event(AgentEvent.AssistantBlockEnd(2, AgentEvent.AssistantBlockKind.TEXT, 1, contentChars = 2))
            val frame = captions.javaClass.getDeclaredField("frame\$delegate").apply { isAccessible = true }
            fun text() = ((frame.get(captions) as androidx.compose.runtime.State<*>).value as MapleDiveEntry.Caption).text
            assertEquals("已查\n详情", text())
            event(AgentEvent.ToolStarted(2, "next", "observe_screen", ""))
            assertTrue(captions.visible)
            event(AgentEvent.AssistantBlockDelta(3, AgentEvent.AssistantBlockKind.TEXT, 0, 2, "结果"))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            assertEquals("结果", text())
            assertTrue(captions.visible)
            event(AgentEvent.ModelRetryScheduled(3, 1, 4, 2000, "STREAM_INCOMPLETE"))
            assertFalse(captions.visible)
        } finally {
            active.set(service, null)
            controller.destroy()
            MapleDiveSettingsStore.update(service) { before }
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test
    fun hiddenReceiptSurvivesIpcButDoesNotSuppressErrors() {
        val context = accessibility.get()
        val receipt = AgentRuntimeWire.RunResult("quiet", true, "已打开", showCaption = false)
        val decoded = AgentRuntimeWire.runResultFromBundle(AgentRuntimeWire.toBundle(receipt))
        assertFalse(decoded.showCaption)
        assertEquals("", MapleDiveEntry.answer(context, decoded, "进行中"))
        assertEquals("已打开", MapleDiveEntry.answer(context, decoded.copy(showCaption = true)))
        assertEquals("执行失败", MapleDiveEntry.answer(context, decoded.copy(ok = false, error = "执行失败")))
    }

    @Test
    fun ordinaryAssistantKeepsItsExistingTextCoalescingWindow() {
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        val active = service.javaClass.getDeclaredField("activeRunId").apply { isAccessible = true }
        val handle = service.javaClass.getDeclaredMethod("handleRuntimeEvent", String::class.java, AgentEvent::class.java)
            .apply { isAccessible = true }
        val state = service.javaClass.getDeclaredField("uiState\$delegate").apply { isAccessible = true }
        fun messages() = (state.get(service) as androidx.compose.runtime.State<*>).value.let {
            (it as EtaVoiceUiState).messages.filterIsInstance<AgentMessageUi>()
        }
        val looper = shadowOf(Looper.getMainLooper())
        try {
            active.set(service, "assistant")
            handle.invoke(service, "assistant", AgentEvent.AssistantBlockDelta(
                1, AgentEvent.AssistantBlockKind.TEXT, 0, 4, "普通回答",
            ))
            looper.idle()
            assertTrue(messages().isEmpty())
            looper.idleFor(Duration.ofMillis(49))
            assertTrue(messages().isEmpty())
            looper.idleFor(Duration.ofMillis(1))
            assertEquals("普通回答", messages().single().content)
        } finally {
            active.set(service, null)
            controller.destroy()
        }
    }

    @Test
    fun mirrorOnlyShowsLatestAnswerWithoutAnInputWindowOrTouchTarget() {
        val controller = Robolectric.buildService(EtaAssistantOverlayService::class.java).create()
        val service = controller.get()
        fun field(target: Any, name: String) = target.javaClass.getDeclaredField(name)
            .apply { isAccessible = true }.get(target)
        val before = MapleDiveSettingsStore.current(service)
        try {
            MapleDiveSettingsStore.update(service) { it.copy(showInput = false) }
            ShadowSettings.setCanDrawOverlays(false)
            MapleDiveEntry.startMirror(service, "blocked")
            assertNull(MapleDiveEntry.mirror.value)
            ShadowSettings.setCanDrawOverlays(true)
            MapleDiveEntry.startMirror(service, "old")
            MapleDiveEntry.startMirror(service, "new")
            MapleDiveEntry.mirrorText("new", "正在整理")
            MapleDiveEntry.mirrorText("old", "过期内容")
            MapleDiveEntry.clearMirror("old")
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_DIVE_MIRROR), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(MapleDiveEntry.Caption("new", "正在整理"), MapleDiveEntry.mirror.value)
            assertNull(field(service, "windowView"))
            assertFalse(MapleDiveEntry.active.value)
            val host = field(service, "captions\$delegate") as Lazy<*>
            val caption = checkNotNull(host.value)
            val view = field(caption, "view") as View
            val params = view.layoutParams as WindowManager.LayoutParams
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE != 0)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
            assertEquals(0, params.fitInsetsTypes)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN != 0)
            assertEquals(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, params.type)
            assertEquals(Gravity.TOP or Gravity.START, params.gravity)
            assertTrue(params.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS != 0)
            val display = android.graphics.Point()
            @Suppress("DEPRECATION")
            service.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(display)
            assertEquals(display.x, params.width)
            assertEquals(display.y, params.height)
            assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING, params.softInputMode)
            MapleDiveEntry.mirrorText("new", "")
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(view, field(caption, "view"))
            assertFalse((caption as MapleDiveCaptionHost).visible)
            MapleDiveSettingsStore.update(service) { it.copy(glowPalette = GlowPalette.OCEAN) }
            MapleDiveEntry.mirrorText("new", "继续整理")
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(caption.visible)
            assertSame(view, field(caption, "view"))
            MapleDiveEntry.finishMirror(service, "new", AgentRuntimeWire.RunResult("new", true, "整理好了"))
            MapleDiveEntry.mirrorText("new", "迟到的增量")
            assertEquals(MapleDiveEntry.Caption("new", "整理好了", true), MapleDiveEntry.mirror.value)
            shadowOf(Looper.getMainLooper()).idle()
            assertSame(view, field(caption, "view"))
            service.onStartCommand(Intent(EtaAssistantOverlayService.ACTION_SHOW), 0, 2)
            assertNull(field(caption, "view"))
            assertNull(MapleDiveEntry.mirror.value)
        } finally {
            controller.destroy()
            MapleDiveEntry.mirror.value?.let { MapleDiveEntry.clearMirror(it.runId) }
            MapleDiveSettingsStore.update(service) { before }
            ShadowSettings.setCanDrawOverlays(false)
        }
    }
}
