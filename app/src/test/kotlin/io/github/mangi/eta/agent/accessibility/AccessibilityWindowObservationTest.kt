package io.github.mangi.eta.agent.accessibility

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Looper
import android.util.SparseArray
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, shadows = [WindowQueryShadow::class])
class AccessibilityWindowObservationTest {
    @Test
    fun mainDisplayQueryIgnoresActiveRootFromSecondaryDisplay() = withService { service ->
        val mainWindow = window(1, 0, "main.app")
        val secondaryWindow = window(11, 11, "secondary.app")
        shadowOf(service).setWindowsOnDisplay(0, listOf(mainWindow))
        shadowOf(service).setWindowsOnDisplay(11, listOf(secondaryWindow))
        shadowOf(service).setRootInActiveWindow(secondaryWindow.root)

        val observation = query { service.observeNodeSnapshot(1, displayId = 0, includeNodes = false) }

        assertEquals(AgentAccessibilityService.NodeSnapshotStatus.AVAILABLE, observation.status)
        assertEquals("main.app", observation.window?.packageName)
        assertEquals(0, observation.window?.displayId)
        assertNull(observation.snapshot)
        assertFalse(WindowQueryShadow.queriedOnMain)
    }

    @Test
    fun inaccessibleTopWindowDoesNotFallBackToWindowBehindIt() = withService { service ->
        val behind = window(1, 0, "behind.app", layer = 1)
        val top = window(2, 0, null, layer = 2)
        shadowOf(service).setWindowsOnDisplay(0, listOf(behind, top))

        val observation = query { service.observeNodeSnapshot(1, includeNodes = false) }

        assertEquals(AgentAccessibilityService.NodeSnapshotStatus.ROOT_UNAVAILABLE, observation.status)
        assertEquals(2, observation.window?.windowId)
        assertNull(observation.window?.packageName)
    }

    @Test
    fun missingTargetDisplayNeverUsesGlobalActiveRoot() = withService { service ->
        shadowOf(service).setRootInActiveWindow(window(1, 0, "main.app").root)
        val observation = query { service.observeNodeSnapshot(1, displayId = 11, includeNodes = false) }
        assertEquals(AgentAccessibilityService.NodeSnapshotStatus.NO_WINDOW, observation.status)
        assertNull(observation.window)
    }

    @Test
    fun windowEventsNeverEnumerateWindows() = withService { service ->
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
            shadowOf(this).setWindowId(11)
        })
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED).apply {
            shadowOf(this).setWindowId(1)
        })
        assertEquals(0, WindowQueryShadow.queries)
    }

    @Test
    fun uiActivityEventsWakeOnlyTheirDisplayWithoutWindowQueries() = withService { service ->
        val eventTypes = listOf(
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
        )
        eventTypes.forEach { eventType ->
            val event = AccessibilityEvent(eventType).apply {
                ReflectionHelpers.setField(this, "mSourceDisplayId", 3)
            }
            val displayId = event.displayId
            val otherDisplayId = if (displayId == 3) 0 else 3
            val anchor = service.currentUiActivitySequence(displayId)
            val otherAnchor = service.currentUiActivitySequence(otherDisplayId)

            service.onAccessibilityEvent(event)

            assertTrue(service.currentUiActivitySequence(displayId) > anchor)
            assertEquals(otherAnchor, service.currentUiActivitySequence(otherDisplayId))
        }
        assertEquals(0, WindowQueryShadow.queries)
    }

    @Test
    fun uiActivityStateClearsWhenServiceDisconnects() = withService { service ->
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
            ReflectionHelpers.setField(this, "mSourceDisplayId", 3)
        }
        service.onAccessibilityEvent(event)
        assertTrue(service.currentUiActivitySequence(event.displayId) > 0L)

        service.onUnbind(null)

        assertEquals(0L, service.currentUiActivitySequence(event.displayId))
        assertFalse(query { service.awaitUiActivity(0L, 5_000L, event.displayId) })
    }

    @Test
    fun uiActivityWaitsNeverBlockMainThread() = withService { service ->
        assertFalse(service.awaitUiActivity(0L, 5_000L))
        assertEquals(0L, service.awaitUiSettle(0L, "swipe"))
    }

    @Test
    fun rebindingSameServiceInvalidatesPreviousConnectionToken() = withService { service ->
        val previous = ReflectionHelpers.getField<Long>(service, "serviceToken")
        service.onUnbind(null)
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
        assertNotEquals(previous, ReflectionHelpers.getField<Long>(service, "serviceToken"))
    }

    @Test
    fun pasteTimeoutDoesNotRestoreClipboardBeforeStartedActionReturns() = withService { service ->
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("original", "原内容"))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val root = AccessibilityNodeInfo().apply {
            packageName = "editor.app"
            isEditable = true
            isFocused = true
            isEnabled = true
            isVisibleToUser = true
            text = ""
            setTextSelection(0, 0)
        }
        shadowOf(root).setOnPerformActionListener { action, _ ->
            if (action == AccessibilityNodeInfo.ACTION_PASTE) {
                started.countDown()
                release.await(6, TimeUnit.SECONDS)
                true
            } else false
        }
        val window = window(1, 0, "editor.app")
        shadowOf(window).setRoot(root)
        shadowOf(service).setWindowsOnDisplay(0, listOf(window))
        val caller = Executors.newSingleThreadExecutor()
        val verifier = Executors.newSingleThreadExecutor()
        try {
            val result = caller.submit<AgentAccessibilityService.NodeActionResult> { service.pasteText("新内容") }
            val checked = verifier.submit {
                try {
                    assertTrue(started.await(3, TimeUnit.SECONDS))
                    assertEquals("ACTION_OUTCOME_UNKNOWN", result.get(5, TimeUnit.SECONDS).code)
                    assertEquals("新内容", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
                } finally {
                    release.countDown()
                }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(7)
            while (started.count > 0 && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(1L)
            }
            checked.get(2, TimeUnit.SECONDS)
            assertEquals("原内容", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        } finally {
            release.countDown()
            caller.shutdownNow()
            verifier.shutdownNow()
        }
    }

    @Test
    fun directWriteToAnUnfocusedEditorWaitsForTheSameNodeWithoutTypingOrPasting() = withService { service ->
        val value = StringBuilder()
        val actions = mutableListOf<Int>()
        val root = AccessibilityNodeInfo().apply {
            packageName = "editor.app"
            className = "android.widget.EditText"
            isEditable = true
            isEnabled = true
            isVisibleToUser = true
            text = value
            setBoundsInScreen(android.graphics.Rect(5, 10, 400, 100))
        }
        shadowOf(root).setOnPerformActionListener { action, args ->
            actions += action
            if (action == AccessibilityNodeInfo.ACTION_SET_TEXT) {
                val replacement = args.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE)
                android.os.Handler(Looper.getMainLooper()).postDelayed({
                    value.append(replacement)
                    service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED))
                }, 30)
                true
            } else false
        }
        val window = window(1, 0, "editor.app")
        shadowOf(window).setRoot(root)
        shadowOf(service).setWindowsOnDisplay(0, listOf(window))
        val snapshot = requireNotNull(query { service.captureNodeSnapshot(10) })
        val caller = Executors.newSingleThreadExecutor()
        try {
            val pending = caller.submit<AgentAccessibilityService.NodeActionResult> {
                service.setTextNode(snapshot, snapshot.nodes.single().index, "北京🍁")
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!pending.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(5))
                Thread.sleep(1L)
            }
            val result = pending.get(1, TimeUnit.SECONDS)
            assertTrue(result.toString(), result.ok)
            assertEquals(true, result.verified)
            assertEquals("北京🍁", value.toString())
            assertEquals(listOf(AccessibilityNodeInfo.ACTION_SET_TEXT), actions)
        } finally {
            caller.shutdownNow()
        }
    }

    @Test
    fun forcedClipboardPasteSkipsSetTextPastesAndRestoresClipboard() = withService { service ->
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("original", "原内容"))
        var setTextCalls = 0
        var pastedClip: String? = null
        // 窗口读取会复制节点；共享编辑器内容让副本也能读回粘贴结果。
        val editorText = StringBuilder("前缀")
        val root = AccessibilityNodeInfo().apply {
            packageName = "editor.app"
            isEditable = true
            isFocused = true
            isEnabled = true
            isVisibleToUser = true
            text = editorText
            setTextSelection(2, 2)
        }
        shadowOf(root).setOnPerformActionListener { action, _ ->
            when (action) {
                AccessibilityNodeInfo.ACTION_SET_TEXT -> {
                    setTextCalls++
                    true
                }
                AccessibilityNodeInfo.ACTION_PASTE -> {
                    pastedClip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
                    editorText.append(pastedClip.orEmpty())
                    true
                }
                else -> false
            }
        }
        val window = window(1, 0, "editor.app")
        shadowOf(window).setRoot(root)
        shadowOf(service).setWindowsOnDisplay(0, listOf(window))
        val caller = Executors.newSingleThreadExecutor()
        try {
            val pending = caller.submit<AgentAccessibilityService.NodeActionResult> {
                service.pasteTextViaClipboard("很长的一段正文")
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!pending.isDone && System.nanoTime() < deadline) {
                shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(1L)
            }
            val result = pending.get(1, TimeUnit.SECONDS)
            assertTrue(result.toString(), result.ok)
            assertEquals("ACTION_PASTE", result.method)
            assertEquals(true, result.verified)
            assertTrue(result.clipboardWritten)
            assertEquals(0, setTextCalls)
            assertEquals("很长的一段正文", pastedClip)
            assertEquals("原内容", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        } finally {
            caller.shutdownNow()
        }
    }

    @Test
    fun forcedClipboardPasteRejectsMissingFocusWithoutTouchingClipboard() = withService { service ->
        val clipboard = service.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("original", "原内容"))
        shadowOf(service).setWindowsOnDisplay(0, listOf(window(1, 0, "viewer.app")))

        val result = query { service.pasteTextViaClipboard("正文") }

        assertFalse(result.ok)
        assertEquals("NO_FOCUSED_EDITABLE", result.code)
        assertFalse(result.clipboardWritten)
        assertEquals("原内容", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    private fun window(id: Int, displayId: Int, packageName: String?, layer: Int = 1): AccessibilityWindowInfo =
        AccessibilityWindowInfo.obtain().also { window ->
            shadowOf(window).apply {
                setId(id)
                setDisplayId(displayId)
                setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                setLayer(layer)
                if (packageName != null) setRoot(AccessibilityNodeInfo().apply { this.packageName = packageName })
            }
        }

    private fun <T> query(block: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        return try {
            executor.submit<T> { block() }.get(3, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    private fun withService(block: (AgentAccessibilityService) -> Unit) {
        WindowQueryShadow.queries = 0
        WindowQueryShadow.queriedOnMain = false
        val controller = Robolectric.buildService(AgentAccessibilityService::class.java).create()
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(controller.get(), "onServiceConnected")
            block(controller.get())
        } finally {
            controller.destroy()
        }
    }
}

@Implements(AccessibilityService::class)
class WindowQueryShadow : ShadowAccessibilityService() {
    @Implementation
    override fun getWindowsOnAllDisplays(): SparseArray<List<AccessibilityWindowInfo>> {
        queries++
        queriedOnMain = queriedOnMain || Looper.myLooper() == Looper.getMainLooper()
        return super.getWindowsOnAllDisplays()
    }

    companion object {
        var queries = 0
        var queriedOnMain = false
    }
}
