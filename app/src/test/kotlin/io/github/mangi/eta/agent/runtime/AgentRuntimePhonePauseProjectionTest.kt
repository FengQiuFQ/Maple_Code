package io.github.mangi.eta.agent.runtime

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.AndroidUiDispatcher
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.agent.approval.ApprovalActionReceiver
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.overlay.AgentOverlayPhase
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.AgentOverlayStatus
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.runtime.ipc.AgentRuntimeWire
import io.github.mangi.eta.agent.runtime.ipc.AgentUiHandoffPayload
import io.github.mangi.eta.agent.virtualdisplay.VirtualDisplaySnapshot
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowSettings
import java.time.Duration
import kotlin.coroutines.ContinuationInterceptor

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = EtaApp::class,
    shadows = [PromotedPhoneNotificationManagerShadow::class],
)
@LooperMode(LooperMode.Mode.PAUSED)
class AgentRuntimePhonePauseProjectionTest {
    @Test
    fun pauseAndResumeUpdateMonitorAndNotificationWithoutAnotherPhoneStep() = fixture { host, manager, runId ->
        val task = requireNotNull(PhoneTaskMonitor.active.value)
        val log = PhoneTaskMonitor.log.value
        assertEquals(runId, task.runId)
        assertFalse(PhoneTaskMonitor.paused.value)
        assertLiveAction(manager, ApprovalActionReceiver.ACTION_TASK_PAUSE, chronometer = true)

        host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.PAUSED, status = AgentOverlayStatus.Paused)
        assertTrue(PhoneTaskMonitor.paused.value)
        val paused = assertLiveAction(manager, ApprovalActionReceiver.ACTION_TASK_RESUME, chronometer = false)
        assertSame(task, PhoneTaskMonitor.active.value)
        assertEquals(log, PhoneTaskMonitor.log.value)

        // 同一暂停阶段的推理事件不重复发布通知。
        host.overlayState = host.overlayState.copy(round = host.overlayState.round + 1)
        assertSame(paused, shadowOf(manager).getNotification(LIVE_ID))

        host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.RUNNING, status = AgentOverlayStatus.Continuing)
        assertFalse(PhoneTaskMonitor.paused.value)
        assertLiveAction(manager, ApprovalActionReceiver.ACTION_TASK_PAUSE, chronometer = true)
        assertSame(task, PhoneTaskMonitor.active.value)
        assertEquals(log, PhoneTaskMonitor.log.value)
    }

    @Test
    fun endingPausedTaskClearsPauseAndLiveNotificationEvenIfOverlayRemainsPaused() = fixture { host, manager, runId ->
        host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.PAUSED, status = AgentOverlayStatus.Paused)
        assertTrue(PhoneTaskMonitor.paused.value)
        assertNotNull(shadowOf(manager).getNotification(LIVE_ID))

        PhoneTaskMonitor.finish(runId, ok = false, cancelled = true)
        drainUi()

        assertEquals(AgentOverlayPhase.PAUSED, host.overlayState.phase)
        assertFalse(PhoneTaskMonitor.paused.value)
        assertTrue(requireNotNull(PhoneTaskMonitor.active.value).ended != null)
        assertNull(shadowOf(manager).getNotification(LIVE_ID))

        PhoneTaskMonitor.clearEnded()
        drainUi()
        host.overlayState = AgentOverlayState.Initial
        host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.PAUSED, status = AgentOverlayStatus.Paused)
        assertNull(PhoneTaskMonitor.active.value)
        assertFalse(PhoneTaskMonitor.paused.value)
        assertNull(shadowOf(manager).getNotification(LIVE_ID))
    }

    @Test
    fun liveUpdateToggleChangesCurrentPresentationWithoutAnotherPhoneStep() = fixture { host, manager, _ ->
        val context = RuntimeEnvironment.getApplication()
        val task = requireNotNull(PhoneTaskMonitor.active.value)
        val log = PhoneTaskMonitor.log.value
        host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.PAUSED, status = AgentOverlayStatus.Paused)

        // 没有当前浮窗时，切换显示模式不绕过运行时的前台隐藏策略。
        PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = false) }
        drainUi()
        assertNull(shadowOf(manager).getNotification(LIVE_ID))
        assertFalse(host.isCapsuleVisible)
        PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = true) }
        drainUi()
        assertLiveAction(manager, ApprovalActionReceiver.ACTION_TASK_RESUME, chronometer = false)

        ShadowSettings.setCanDrawOverlays(true)
        host.showAmbient()
        assertFalse(host.isCapsuleVisible)
        PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = false) }
        drainUi()
        assertNull(shadowOf(manager).getNotification(LIVE_ID))
        assertTrue(host.isCapsuleVisible)
        assertTrue(PhoneTaskMonitor.paused.value)

        PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = true) }
        drainUi()
        assertLiveAction(manager, ApprovalActionReceiver.ACTION_TASK_RESUME, chronometer = false)
        assertFalse(host.isCapsuleVisible)
        assertSame(task, PhoneTaskMonitor.active.value)
        assertEquals(log, PhoneTaskMonitor.log.value)
    }

    @Test
    fun diveComposerReplacesTheSecondCapsuleOnlyOnThePhysicalScreen() {
        var current: RuntimeRunRegistry.Run? = null
        fixture(displayed = { current }) { host, _, runId ->
            ShadowSettings.setCanDrawOverlays(true)
            PhoneControlSettingsStore.update(RuntimeEnvironment.getApplication()) { it.copy(useLiveUpdate = false) }
            drainUi()
            val request = AgentRuntimeWire.RunRequest(
                runId = runId, prompt = "等待", images = emptyList(),
                config = AgentModelClient.ModelConfig(baseUrl = "", apiKey = "", model = "test", systemPrompt = ""),
                handoff = AgentRuntimeWire.EntryHandoff(runId, AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE, "{}"),
            )
            current = RuntimeRunRegistry.Run(request, AgentRuntimeSession(runId))
            MapleDiveEntry.setActive(true)
            try {
                host.showAmbient()
                assertFalse(host.isCapsuleVisible)
                host.updateVirtualDisplay(VirtualDisplaySnapshot(active = true))
                host.showAmbient()
                assertTrue(host.isCapsuleVisible)
                host.updateVirtualDisplay(VirtualDisplaySnapshot.Inactive)
                host.showAmbient()
                assertFalse(host.isCapsuleVisible)
                host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.PAUSED)
                host.showAmbient()
                assertTrue(host.isCapsuleVisible)
                host.overlayState = host.overlayState.copy(phase = AgentOverlayPhase.RUNNING)
                host.showAmbient()
                assertFalse(host.isCapsuleVisible)
                MapleDiveEntry.setActive(false)
                host.showAmbient()
                assertTrue(host.isCapsuleVisible)
            } finally {
                MapleDiveEntry.setActive(false)
                host.removeAmbientWindows()
            }
        }
    }

    @Test
    fun mapleDiveDoesNotStackAnotherGlowOverTheCaptionOrLoseVirtualDisplayTransitions() {
        var current: RuntimeRunRegistry.Run? = null
        fixture(displayed = { current }) { host, _, runId ->
            ShadowSettings.setCanDrawOverlays(true)
            val glow = host.javaClass.getDeclaredField("glowView").apply { isAccessible = true }
            for (source in listOf(AgentRuntimeWire.MAPLE_DIVE_HANDOFF_SOURCE, AgentRuntimeWire.AGENT_UI_HANDOFF_SOURCE)) {
                val request = AgentRuntimeWire.RunRequest(
                    runId = runId, prompt = "测试", images = emptyList(),
                    config = AgentModelClient.ModelConfig(baseUrl = "", apiKey = "", model = "test", systemPrompt = ""),
                    handoff = AgentRuntimeWire.EntryHandoff(runId, source, AgentUiHandoffPayload("chat", mapleDive = true).toJson()),
                )
                current = RuntimeRunRegistry.Run(request, AgentRuntimeSession(runId))
                host.showAmbient()
                host.showAmbient()
                assertNull(glow.get(host))
                host.updateVirtualDisplay(VirtualDisplaySnapshot(active = true))
                assertNotNull(glow.get(host))
                host.updateVirtualDisplay(VirtualDisplaySnapshot.Inactive)
                assertNull(glow.get(host))
                host.removeAmbientWindows()
            }
            current = null
            host.showAmbient()
            assertNotNull(glow.get(host))
            host.removeAmbientWindows()
        }
    }

    private fun fixture(
        displayed: () -> RuntimeRunRegistry.Run? = { null },
        action: (AgentRuntimeOverlayHost, NotificationManager, String) -> Unit,
    ) {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        shadowOf(manager).setNotificationsEnabled(true)
        val settings = PhoneControlSettingsStore.current(context)
        PhoneControlSettingsStore.update(context) { it.copy(useLiveUpdate = true, returnWhenDone = false) }
        val owner = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = owner.get()
        val host = AgentRuntimeOverlayHost(
            serviceContext = context,
            lifecycleOwner = activity,
            savedStateRegistryOwner = activity,
            mainHandler = Handler(Looper.getMainLooper()),
            currentDisplayedRun = displayed,
            isKeepScreenOn = { false },
            onPause = {},
            onResume = {},
            onStop = {},
            onSupplement = { _, _ -> },
            onDismissResult = {},
            onOpenEtaFromResult = {},
        )
        val runId = "phone-pause-${System.nanoTime()}"
        try {
            PhoneTaskMonitor.clearEnded()
            PhoneTaskMonitor.ensureStarted(runId, AgentRunController())
            host.attach()
            drainUi()
            action(host, manager, runId)
        } finally {
            PhoneTaskMonitor.finish(runId, ok = false, cancelled = true)
            drainUi()
            host.detachAndDestroy()
            drainUi()
            PhoneTaskMonitor.clearEnded()
            PhoneTaskMonitor.setPaused(false)
            PhoneControlSettingsStore.update(context) { settings }
            manager.cancelAll()
            ShadowSettings.setCanDrawOverlays(false)
            owner.pause().stop().destroy()
            drainUi()
        }
    }

    private fun drainUi() {
        val dispatcher = requireNotNull(AndroidUiDispatcher.Main[ContinuationInterceptor]) as AndroidUiDispatcher
        // Compose 的 Main 调度器跨 Robolectric 用例缓存，Looper.reset 会丢掉其已登记的回调。
        // 驱动同一个真实队列及帧回调，不替换任务状态或直接调用投影函数。
        val callback = AndroidUiDispatcher::class.java.getDeclaredField("dispatchCallback").apply {
            isAccessible = true
        }.get(dispatcher)
        repeat(6) {
            Snapshot.sendApplyNotifications()
            (callback as Runnable).run()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            (callback as Choreographer.FrameCallback).doFrame(SystemClock.uptimeMillis() * 1_000_000L)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun assertLiveAction(manager: NotificationManager, expected: String, chronometer: Boolean): Notification {
        val notification = requireNotNull(shadowOf(manager).getNotification(LIVE_ID)) { "Live phone notification is missing" }
        assertEquals(expected, shadowOf(notification.actions[0].actionIntent).savedIntent.action)
        assertEquals(chronometer, notification.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        return notification
    }

    private companion object {
        const val LIVE_ID = 4_301
    }
}

/** Robolectric 尚未实现该系统能力；其余通知发布、读取和取消仍走内置 shadow。 */
@Implements(NotificationManager::class)
class PromotedPhoneNotificationManagerShadow : ShadowNotificationManager() {
    @Implementation(minSdk = 36)
    protected fun canPostPromotedNotifications(): Boolean = true
}
