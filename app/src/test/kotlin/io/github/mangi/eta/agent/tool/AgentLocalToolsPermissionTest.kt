package io.github.mangi.eta.agent.tool

import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Rect
import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.AgentScreenObservationContract
import io.github.mangi.eta.agent.phone.MapleDivePlan
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.GuiControlCoordinator
import io.github.mangi.eta.agent.runtime.GuiControlStatus
import io.github.mangi.eta.agent.tool.device.GuiInteractionTools
import io.github.mangi.eta.agent.tool.device.diveEditor
import io.github.mangi.eta.agent.tool.device.normalizedPixel
import io.github.mangi.eta.agent.tool.device.PhoneObservationRegistry
import io.github.mangi.eta.core.AgentLogger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.After
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AgentLocalToolsPermissionTest {
    private val accessibility = lazy { connectMapleDiveAccessibility() }

    @After
    fun disconnect() {
        if (accessibility.isInitialized()) accessibility.value.destroy()
    }

    @Test
    fun diveNeverReadsThePhoneSwitchAndRechecksTheLiveServiceBeforeDispatch() {
        var reads = 0
        tools(
            mapleDive = true, rootAvailable = { true }, phoneEnabled = { error("unrelated switch") },
            screenObservationProvider = { reads++; projectionObservation() },
            beforeToolExecution = {
                accessibility.value.get().onUnbind(null)
                ToolExecutionDecision.Allow
            },
        ).use { tools ->
            val result = tools.execute(AgentModelClient.ToolCall("lost", "observe_screen", "{}"))
            assertEquals("ACCESSIBILITY_UNAVAILABLE", JSONObject(result.content).getString("code"))
            assertEquals(0, reads)
        }
    }

    @Test
    fun disabledPhoneControlRejectsGuiToolsBeforePreparingOrReadingTheScreen() {
        tools(
            phoneEnabled = { false },
            rootAvailable = { true },
            screenObservationProvider = { error("关闭手机操控后不应读取屏幕") },
            beforeToolExecution = { error("关闭手机操控后不应恢复无障碍或执行动作") },
        ).use { tools ->
            AgentToolRequirements.toolNames.filter(AgentToolRequirements::requiresGuiControl).forEach { name ->
                val result = JSONObject(tools.execute(AgentModelClient.ToolCall("disabled-$name", name, "{}")).content)
                assertFalse(name, result.getBoolean("ok"))
                assertEquals(name, "PHONE_CONTROL_OFF", result.getString("code"))
            }
        }
    }

    @Test
    fun phoneControlIsRecheckedAfterWaitingForGuiOwnership() {
        val enabled = AtomicBoolean(true)
        val coordinator = GuiControlCoordinator()
        val owner = coordinator.openRun("owner", AgentRunController())
        val queued = CountDownLatch(1)
        val waiting = coordinator.openRun("waiting", AgentRunController()) {
            if (it == GuiControlStatus.Waiting) queued.countDown()
        }
        val pool = Executors.newSingleThreadExecutor()
        val tools = tools(
            phoneEnabled = enabled::get,
            guiControl = waiting,
            screenObservationProvider = { error("排队时已关闭手机操控，不应读取屏幕") },
            beforeToolExecution = { error("排队时已关闭手机操控，不应恢复无障碍") },
        )
        try {
            owner.withAction { }
            val result = pool.submit<AgentModelClient.ToolResult> {
                tools.execute(AgentModelClient.ToolCall("queued", "observe_screen", "{}"))
            }
            assertTrue("手机工具未进入操作权队列", queued.await(2, TimeUnit.SECONDS))
            enabled.set(false)
            owner.release()

            assertEquals("PHONE_CONTROL_OFF", JSONObject(result.get(2, TimeUnit.SECONDS).content).getString("code"))
            assertNull(coordinator.state.value.ownerRunId)
        } finally {
            owner.close()
            tools.close()
            pool.shutdownNow()
        }
    }

    @Test
    fun mapleDiveRechecksSteeringAfterPreparationBeforeDispatch() {
        for (dive in listOf(true, false)) {
            val controller = AgentRunController()
            var reads = 0
            tools(
                mapleDive = dive,
                hasPendingSteering = { controller.hasPendingSteering },
                beforeToolExecution = {
                    controller.steer("change direction")
                    ToolExecutionDecision.Allow
                },
                screenObservationProvider = { reads++; projectionObservation() },
            ).use { tools ->
                val result = tools.execute(AgentModelClient.ToolCall("late", "observe_screen", "{}"))
                if (dive) assertEquals("PLAN_INTERRUPTED", JSONObject(result.content).getString("code"))
                assertEquals(if (dive) 0 else 1, reads)
                assertEquals(AgentRunController.SteeringMessage("change direction"), controller.pollSteeringMessage())
            }
        }
    }

    @Test
    fun phoneControlIsRecheckedAfterAccessibilityPreparation() {
        val enabled = AtomicBoolean(true)
        tools(
            phoneEnabled = enabled::get,
            screenObservationProvider = { error("准备期间已关闭手机操控，不应读取屏幕") },
            beforeToolExecution = {
                enabled.set(false)
                ToolExecutionDecision.Allow
            },
        ).use { tools ->
            val result = tools.execute(AgentModelClient.ToolCall("preparing", "observe_screen", "{}"))
            assertEquals("PHONE_CONTROL_OFF", JSONObject(result.content).getString("code"))
        }
    }

    @Test
    fun rejectedPhoneActionInvalidatesThePreviousObservation() {
        val enabled = AtomicBoolean(true)
        tools(
            phoneEnabled = enabled::get,
            screenObservationProvider = { observation("before-disable", false) },
        ).use { tools ->
            val observed = tools.execute(AgentModelClient.ToolCall("observe", "observe_screen", "{}"))
            assertTrue(JSONObject(observed.content).getBoolean("ok"))
            enabled.set(false)
            val disabled = tools.execute(AgentModelClient.ToolCall("disabled", "wait", "{}"))
            assertEquals("PHONE_CONTROL_OFF", JSONObject(disabled.content).getString("code"))

            enabled.set(true)
            val stale = tools.execute(AgentModelClient.ToolCall(
                "stale", "tap_element", """{"index":0,"observation_id":"before-disable"}""",
            ))
            assertEquals("NO_OBSERVATION", JSONObject(stale.content).getString("code"))
        }
    }

    @Test
    fun disabledPhoneControlStillAllowsReleasingGuiOwnership() {
        val coordinator = GuiControlCoordinator()
        val control = coordinator.openRun("owner", AgentRunController())
        control.withAction { }
        tools(phoneEnabled = { false }, guiControl = control).use { tools ->
            val result = tools.execute(AgentModelClient.ToolCall("release", "release_gui", "{}"))
            assertTrue(JSONObject(result.content).getBoolean("ok"))
            assertNull(coordinator.state.value.ownerRunId)
        }
    }

    @Test
    fun disabledPhoneControlStopsClockForegroundIntentsBeforePreparation() {
        tools(
            phoneEnabled = { false },
            deviceDirectEnabled = { true },
            beforeToolExecution = { error("关闭手机操控后不应准备前台 Intent") },
        ).use { tools ->
            listOf(
                "set_alarm" to """{"hour":8,"minute":30}""",
                "set_timer" to """{"duration_seconds":60}""",
            ).forEach { (name, arguments) ->
                val result = tools.execute(AgentModelClient.ToolCall(name, name, arguments))
                assertEquals(name, "PHONE_CONTROL_OFF", JSONObject(result.content).getString("code"))
            }
        }
    }

    @Test
    fun clockIntentRechecksPhoneControlAfterPreparation() {
        val enabled = AtomicBoolean(true)
        tools(
            phoneEnabled = enabled::get,
            deviceDirectEnabled = { true },
            beforeToolExecution = {
                enabled.set(false)
                ToolExecutionDecision.Allow
            },
        ).use { tools ->
            val result = tools.execute(AgentModelClient.ToolCall("timer", "set_timer", """{"duration_seconds":60}"""))
            assertEquals("PHONE_CONTROL_OFF", JSONObject(result.content).getString("code"))
        }
    }

    @Test
    fun clockIntentRechecksPhoneControlAfterWaitingForGuiOwnership() {
        val enabled = AtomicBoolean(true)
        val coordinator = GuiControlCoordinator()
        val owner = coordinator.openRun("owner", AgentRunController())
        val queued = CountDownLatch(1)
        val waiting = coordinator.openRun("timer", AgentRunController()) {
            if (it == GuiControlStatus.Waiting) queued.countDown()
        }
        val pool = Executors.newSingleThreadExecutor()
        val tools = tools(
            phoneEnabled = enabled::get,
            deviceDirectEnabled = { true },
            guiControl = waiting,
            beforeToolExecution = { error("排队期间关闭手机操控，不应准备前台 Intent") },
        )
        try {
            owner.withAction { }
            val result = pool.submit<AgentModelClient.ToolResult> {
                tools.execute(AgentModelClient.ToolCall("timer", "set_timer", """{"duration_seconds":60}"""))
            }
            assertTrue(queued.await(2, TimeUnit.SECONDS))
            enabled.set(false)
            owner.release()

            assertEquals("PHONE_CONTROL_OFF", JSONObject(result.get(2, TimeUnit.SECONDS).content).getString("code"))
            assertNull(coordinator.state.value.ownerRunId)
        } finally {
            owner.close()
            tools.close()
            pool.shutdownNow()
        }
    }

    @Test
    fun disabledPhoneControlDoesNotChangeIndependentDeviceOrTerminalPermissions() {
        AgentLocalTools(
            context = RuntimeEnvironment.getApplication() as Context,
            logger = NoOpLogger,
            rootAvailable = { false },
            phoneControlEnabled = { false },
            deviceDirectToolsEnabled = { true },
            terminalToolsEnabled = { true },
            beforeToolExecution = { ToolExecutionDecision.Reject("INDEPENDENT_TOOL_REACHED", it) },
        ).use { tools ->
            listOf("device_status", "terminal").forEach { name ->
                val result = tools.execute(AgentModelClient.ToolCall(name, name, "{}"))
                assertEquals(name, "INDEPENDENT_TOOL_REACHED", JSONObject(result.content).getString("code"))
            }
        }
    }

    @Test
    fun cancellationDuringObservationDoesNotPublishOrReturnALateSnapshot() {
        lateinit var instance: AgentLocalTools
        instance = tools(
            screenObservationProvider = {
                instance.close()
                observation("late", true)
            },
        )
        instance.use {
            assertThrows(AgentRunCancelledException::class.java) {
                it.execute(AgentModelClient.ToolCall("observe", "observe_screen", "{}"))
            }
        }
    }

    @Test
    fun lostVirtualDisplayDoesNotSilentlyObserveOrOperateTheMainDisplay() {
        tools(
            screenObservationProvider = { error("虚拟屏已失效，不应把观察路由到主屏") },
        ).use { tools ->
            AgentLocalTools::class.java.getDeclaredField("activeDisplayId").apply {
                isAccessible = true
                setInt(tools, 11)
            }
            listOf(
                "observe_screen" to "{}",
                "press_key" to """{"button":"BACK"}""",
            ).forEach { (name, arguments) ->
                val result = JSONObject(tools.execute(AgentModelClient.ToolCall(name, name, arguments)).content)
                assertFalse(result.getBoolean("ok"))
                assertEquals("DISPLAY_UNAVAILABLE", result.getString("code"))
            }
        }
    }

    @Test
    fun releaseAndUserTakeoverInvalidateBothNodesAndRawScreenCoordinates() {
        val coordinator = GuiControlCoordinator()
        val control = coordinator.openRun("gui-test", AgentRunController())
        val tools = tools(
            guiControl = control,
            screenObservationProvider = { observation("observed", it.includeScreenshot) },
            beforeToolExecution = { name ->
                if (name in setOf("observe_screen", "release_gui")) ToolExecutionDecision.Allow
                else ToolExecutionDecision.Reject("ACTION_REACHED", "动作执行前测试边界")
            },
        )
        fun call(name: String, arguments: String = "{}") = JSONObject(
            tools.execute(AgentModelClient.ToolCall(name, name, arguments)).content,
        )
        tools.use {
            assertTrue(call("observe_screen").getBoolean("ok"))
            assertEquals("ACTION_REACHED", call("tap", """{"x":1,"y":1,"coordinate_space":"screen"}""").getString("code"))
            assertTrue(call("release_gui").getBoolean("ok"))
            assertEquals("NO_OBSERVATION", call("tap", """{"x":1,"y":1,"coordinate_space":"screen"}""").getString("code"))
            assertEquals("NO_OBSERVATION", call("tap_element", """{"index":0,"observation_id":"observed"}""").getString("code"))
            assertTrue(call("observe_screen").getBoolean("ok"))
            assertTrue(coordinator.pauseForUser("gui-test"))
            assertTrue(coordinator.resumeForUser())
            assertEquals("NO_OBSERVATION", call("type_text", """{"text":"旧页面不能输入"}""").getString("code"))
            assertTrue(call("observe_screen").getBoolean("ok"))
            assertEquals("ACTION_REACHED", call("type_text", """{"text":"新观察后到达动作边界"}""").getString("code"))
        }
    }

    @Test
    fun backgroundToolsDoNotAcquireAnotherRunsGuiControl() {
        val coordinator = GuiControlCoordinator()
        val owner = coordinator.openRun("owner", AgentRunController())
        owner.withAction { }
        val background = coordinator.openRun("background", AgentRunController())
        try {
            tools(guiControl = background).use { tools ->
                val result = tools.execute(AgentModelClient.ToolCall("terminal", "terminal", "{}"))
                assertEquals("TERMINAL_TOOLS_DISABLED", JSONObject(result.content).getString("code"))
                assertEquals("owner", coordinator.state.value.ownerRunId)
            }
        } finally {
            owner.close()
        }
    }

    @Test
    fun revokedRootRejectsOldPrivilegedCallsBeforeAnyOperation() {
        val root = AtomicBoolean(true)
        val tools = tools(
            rootAvailable = root::get,
            terminalEnabled = { true },
        )
        root.set(false)
        listOf(
            "search_bills" to "{}",
            "set_setting" to "{}",
            "terminal" to "{\"action\":\"open\",\"identity\":\"root\"}",
            "edit_file" to "{\"path\":\"x\",\"identity\":\"root\",\"old_text\":\"a\",\"new_text\":\"b\"}",
            "press_key" to "{\"button\":\"PASTE\"}",
        ).forEach { (name, args) ->
            val result = tools.execute(AgentModelClient.ToolCall("old-$name", name, args))
            assertEquals("ROOT_REQUIRED", JSONObject(result.content).getString("code"))
        }
        tools.close()
    }

    @Test
    fun personalContextRechecksSensitiveReadPermissionAndRedactsDeniedCalls() {
        val enabled = AtomicBoolean(true)
        val tools = tools(rootAvailable = { true }, sensitiveReadEnabled = enabled::get,
            beforeToolExecution = { error("已关闭个人信息读取时不能进入数据源执行阶段") })
        tools.use {
            enabled.set(false)
            val result = it.execute(AgentModelClient.ToolCall("personal", "search_bills", "{}"))
            assertEquals("DEVICE_SENSITIVE_READ_TOOLS_DISABLED", JSONObject(result.content).getString("code"))
            assertTrue(result.sensitive)
        }
    }

    @Test
    fun terminalPermissionIsRecheckedImmediatelyBeforeExecution() {
        val enabled = AtomicBoolean(true)
        val tools = tools(terminalEnabled = enabled::get)
        enabled.set(false)

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "terminal",
                argumentsJson = "{\"command\":\"id\"}",
            )
        )

        assertEquals("TERMINAL_TOOLS_DISABLED", JSONObject(result.content).getString("code"))
        listOf("terminal_job", "terminal_daemon", "read_file", "edit_file", "glob_files", "grep_files", "stat_file").forEach { name ->
            val fileResult = tools.execute(AgentModelClient.ToolCall("disabled-$name", name, "{}"))
            assertEquals(name, "TERMINAL_TOOLS_DISABLED", JSONObject(fileResult.content).getString("code"))
        }
        tools.close()
    }

    @Test
    fun browserPermissionIsRecheckedImmediatelyBeforeExecution() {
        val enabled = AtomicBoolean(true)
        val tools = tools(browserEnabled = enabled::get)
        enabled.set(false)

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "browser_use",
                argumentsJson = "{\"action\":\"get_page_info\"}",
            )
        )

        assertEquals("BROWSER_TOOLS_DISABLED", JSONObject(result.content).getString("code"))
        listOf("web_search", "fetch_url").forEach { name ->
            val webResult = tools.execute(AgentModelClient.ToolCall("disabled-$name", name, "{}"))
            assertEquals(name, "BROWSER_TOOLS_DISABLED", JSONObject(webResult.content).getString("code"))
        }
        tools.close()
    }

    @Test
    fun memoryPermissionIsRecheckedImmediatelyBeforeExecution() {
        val enabled = AtomicBoolean(true)
        val tools = tools(memoryEnabled = enabled::get)
        enabled.set(false)

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-memory",
                name = "memory_get",
                argumentsJson = "{}",
            ),
        )

        assertEquals("MEMORY_DISABLED", JSONObject(result.content).getString("code"))
        assertEquals(true, result.sensitive)
        tools.close()
    }

    @Test
    fun roleplayCannotWriteRealMemoryEvenWithAStaleToolDeclaration() {
        val tools = tools(memoryEnabled = { true }, memoryWritable = false)
        try {
            val result = tools.execute(AgentModelClient.ToolCall("write", "memory_write", "{}"))
            assertEquals("REAL_MEMORY_READ_ONLY", JSONObject(result.content).getString("code"))
            assertTrue(result.sensitive)
        } finally {
            tools.close()
        }
    }

    @Test
    fun foregroundToolIsRejectedWhenEntrySurfaceIsNotReady() {
        val tools = tools(
            beforeToolExecution = {
                ToolExecutionDecision.Reject(
                    code = "ENTRY_SURFACE_NOT_READY",
                    message = "入口窗口尚未确认关闭",
                )
            },
        )

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "tap",
                argumentsJson = "{\"x\":100,\"y\":200,\"coordinate_space\":\"screen\"}",
            ),
        )

        assertEquals("ENTRY_SURFACE_NOT_READY", JSONObject(result.content).getString("code"))
        tools.close()
    }

    @Test
    fun foregroundToolPropagatesAccessibilityGateFailure() {
        val tools = tools(
            beforeToolExecution = {
                ToolExecutionDecision.Reject(
                    code = "ACCESSIBILITY_PROTECTION_UNAVAILABLE",
                    message = "无障碍保护后端不可用",
                )
            },
        )

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "scroll",
                argumentsJson = "{\"direction\":\"down\"}",
            ),
        )
        val json = JSONObject(result.content)

        assertEquals("ACCESSIBILITY_PROTECTION_UNAVAILABLE", json.getString("code"))
        assertEquals("无障碍保护后端不可用", json.getString("message"))
        tools.close()
    }

    @Test
    fun screenshotCoordinatesRequireACurrentScreenshotCoordinateSpace() {
        val tools = tools()

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "tap",
                argumentsJson = "{\"x\":100,\"y\":200,\"coordinate_space\":\"screenshot\"}",
            ),
        )

        assertEquals("INVALID_ARGUMENT", JSONObject(result.content).getString("code"))
        tools.close()
    }

    @Test
    fun missingActionArgumentsDoNotBecomeZeroCoordinatesOrEmptyText() {
        val tools = tools()
        try {
            listOf(
                "tap" to """{"coordinate_space":"screen","y":10}""",
                "swipe" to """{"coordinate_space":"screen","y1":10,"x2":20,"y2":20}""",
                "type_text" to "{}",
                "set_clipboard" to "{}",
            ).forEach { (name, arguments) ->
                val result = tools.execute(AgentModelClient.ToolCall("missing", name, arguments))
                assertEquals(name, "INVALID_ARGUMENT", JSONObject(result.content).getString("code"))
            }
        } finally { tools.close() }
    }

    @Test
    fun missingAndNonTextInputDoNotChangeClipboardOrReachDeviceActions() {
        val context = RuntimeEnvironment.getApplication() as Context
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "existing text"))
        tools().use { tools ->
            listOf("type_text", "input_text", "replace_text", "set_clipboard", "paste_text", "wait_for_text").forEach { name ->
                listOf("{}", """{"text":null}""", """{"text":{"value":"replacement"}}""").forEach { args ->
                    val result = JSONObject(tools.execute(AgentModelClient.ToolCall("invalid-$name", name, args)).content)
                    assertEquals(result.toString(), "INVALID_ARGUMENT", result.getString("code"))
                    assertEquals("existing text", clipboard.primaryClip!!.getItemAt(0).text.toString())
                }
            }
            val cleared = JSONObject(tools.execute(AgentModelClient.ToolCall("clear", "set_clipboard", """{"text":""}""")).content)
            assertTrue(cleared.toString(), cleared.getBoolean("ok"))
            assertEquals("", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }

    @Test
    fun coordinateToolsRequireExplicitCoordinateSpace() {
        val tools = tools()
        listOf(
            "{\"x\":100,\"y\":200}",
            "{\"x\":100,\"y\":200,\"coordinate_space\":\"pixel\"}",
            "{\"x\":1000,\"y\":200,\"coordinate_space\":\"normalized\"}",
            """{"x":0.52,"y":0.81,"coordinate_space":"normalized"}""",
            """{"x":4294967296,"y":5,"coordinate_space":"screen"}""",
        ).forEach { arguments ->
            val result = tools.execute(AgentModelClient.ToolCall(id = "call-1", name = "tap", argumentsJson = arguments))
            assertEquals(arguments, "INVALID_ARGUMENT", JSONObject(result.content).getString("code"))
        }
        tools.close()
    }

    @Test
    fun typeTextRejectsInvalidModesBeforeTouchingTheScreen() {
        val tools = tools()
        listOf(
            "{\"text\":\"hi\",\"mode\":\"paste\"}",
            "{\"text\":\"\",\"mode\":\"append\"}",
            "{\"text\":\"hi\",\"mode\":\"append\",\"index\":1}",
        ).forEach { arguments ->
            val result = tools.execute(AgentModelClient.ToolCall(id = "call-1", name = "type_text", argumentsJson = arguments))
            assertEquals(arguments, "INVALID_ARGUMENT", JSONObject(result.content).getString("code"))
        }
        // 无障碍未连接时 replace 明确失败，不会退回到盲发按键。
        val replace = tools.execute(AgentModelClient.ToolCall(id = "call-2", name = "type_text", argumentsJson = "{\"text\":\"hi\"}"))
        assertEquals("ACCESSIBILITY_UNAVAILABLE", JSONObject(replace.content).getString("code"))
        tools.close()
    }

    @Test
    fun pasteTextRejectsUnknownMethodsAndNeverTouchesClipboardWithoutAccessibility() {
        val context = RuntimeEnvironment.getApplication() as Context
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "existing text"))
        tools().use { tools ->
            val invalid = JSONObject(
                tools.execute(
                    AgentModelClient.ToolCall("paste-invalid", "paste_text", """{"text":"hi","method":"keyboard"}"""),
                ).content,
            )
            assertEquals(invalid.toString(), "INVALID_ARGUMENT", invalid.getString("code"))
            listOf("auto", "clipboard", "").forEach { method ->
                val result = JSONObject(
                    tools.execute(
                        AgentModelClient.ToolCall("paste-$method", "paste_text", """{"text":"hi","method":"$method"}"""),
                    ).content,
                )
                assertEquals(result.toString(), "ACCESSIBILITY_UNAVAILABLE", result.getString("code"))
                assertFalse(result.optBoolean("clipboard_written"))
            }
            assertEquals("existing text", clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
    }

    @Test
    fun dedicatedTextToolsWithoutAccessibilityFailClosed() {
        tools().use { tools ->
            listOf(
                "input_text" to """{"text":"hello"}""",
                "replace_text" to """{"text":"hello"}""",
                "clear_text" to "{}",
            ).forEach { (name, arguments) ->
                val result = JSONObject(tools.execute(AgentModelClient.ToolCall("call-$name", name, arguments)).content)
                assertEquals(result.toString(), "ACCESSIBILITY_UNAVAILABLE", result.getString("code"))
            }
            val tooLong = JSONObject(
                tools.execute(
                    AgentModelClient.ToolCall("long", "input_text", JSONObject().put("text", "a".repeat(1_001)).toString()),
                ).content,
            )
            assertEquals("TEXT_TOO_LONG", tooLong.getString("code"))
        }
    }

    @Test
    fun textInputWithoutAccessibilityDoesNotSendBlindShellKeys() {
        val tools = tools()

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-1",
                name = "input_text",
                argumentsJson = "{\"text\":\"hello\"}",
            ),
        )

        assertEquals("ACCESSIBILITY_UNAVAILABLE", JSONObject(result.content).getString("code"))
        tools.close()
    }

    @Test
    fun defaultScreenObservationReturnsTreeWithoutImage() {
        var received: AgentScreenObservationContract.Options? = null
        val tools = tools(
            screenObservationProvider = { options ->
                received = options
                observation(
                    observationId = "o-tree",
                    screenshotRequested = false,
                )
            },
        )

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "observe-tree",
                name = "observe_screen",
                argumentsJson = "{}",
            ),
        )
        val content = JSONObject(result.content)

        assertFalse(checkNotNull(received).includeScreenshot)
        assertTrue(checkNotNull(received).includeUiTree)
        assertEquals(60, checkNotNull(received).maxNodes)
        assertEquals("o-tree", content.getString("observation_id"))
        assertFalse(content.getJSONObject("screenshot").getBoolean("requested"))
        assertTrue(result.images.isEmpty())
        tools.close()
    }

    @Test
    fun mapleDiveProjectionKeepsTheOriginalActionSnapshotAndGuiGeneration() {
        val raw = projectionObservation()
        val coordinator = GuiControlCoordinator()
        val control = coordinator.openRun("compact-observation", AgentRunController())
        tools(mapleDive = true, guiControl = control, screenObservationProvider = { raw }).use { tools ->
            // A plan-like ID is still a model request unless its internal flag is set.
            val result = tools.execute(AgentModelClient.ToolCall("plan:observe:1", "observe_screen", "{}"))
            val node = JSONObject(result.content).getJSONArray("ui_nodes").getJSONObject(0)
            assertEquals("TextView", node.getString("class"))
            assertFalse(node.has("enabled"))
            assertFalse(node.has("password"))
            assertSame(raw.elementObservation!!.nodes.single(), PhoneObservationRegistry.node("o-projection", 5))
            assertTrue(JSONObject(raw.content).getJSONArray("ui_nodes").getJSONObject(0).has("password"))
            val action = tools.execute(AgentModelClient.ToolCall(
                "same-generation", "tap_element", """{"index":99,"observation_id":"o-projection"}""",
            ))
            assertEquals("INVALID_NODE_INDEX", JSONObject(action.content).getString("code"))
        }
    }

    @Test
    fun normalChatKeepsItsExactObservationContent() {
        val raw = projectionObservation()
        tools(screenObservationProvider = { raw }).use { tools ->
            assertEquals(raw.content, tools.execute(AgentModelClient.ToolCall("chat", "observe_screen", "{}")).content)
        }
    }

    @Test
    fun mapleDiveUsesTheLocalTargetToSkipUniqueControlsAndSupplementAmbiguousDenseScreensOnlyWhenEnabled() {
        val context = RuntimeEnvironment.getApplication() as Context
        val settings = MapleDiveSettingsStore.current(context)
        val raw = projectionObservation()
        val elements = requireNotNull(raw.elementObservation)
        val dense = raw.copy(elementObservation = elements.copy(nodes = List(10) { elements.nodes.single().copy(index = it) }))
        var current = raw
        try {
            MapleDiveSettingsStore.update(context) { it.copy(artseekEnabled = true) }
            tools(mapleDive = true, screenObservationProvider = { current }).use { tools ->
                fun observed(arguments: String): JSONObject {
                    val result = tools.execute(AgentModelClient.ToolCall("target", "observe_screen", arguments))
                    assertTrue(result.images.isEmpty())
                    return JSONObject(result.content)
                }
                val target = """{"target_label":"Continue"}"""
                assertFalse(observed(target).has("runtime_view"))
                current = dense
                assertFalse(observed("{}").has("runtime_view"))
                // 此夹具没有窗口凭据，增强路径只能报告不可用，不能返回猜测的坐标。
                val supplemented = observed(target)
                assertFalse(supplemented.getJSONObject("runtime_view").getBoolean("available"))
                assertFalse(supplemented.has("target_label"))
                MapleDiveSettingsStore.update(context) { it.copy(artseekEnabled = false) }
                assertFalse(observed(target).has("runtime_view"))
            }
        } finally {
            MapleDiveSettingsStore.update(context) { settings }
        }
    }

    @Test
    fun internalPlanObservationSkipsProjectionAndArtseek() {
        val context = RuntimeEnvironment.getApplication() as Context
        val settings = MapleDiveSettingsStore.current(context)
        MapleDiveSettingsStore.update(context) { it.copy(artseekEnabled = true) }
        try {
            val raw = projectionObservation()
            tools(mapleDive = true, screenObservationProvider = { raw }).use { tools ->
                val call = AgentModelClient.ToolCall("internal", "observe_screen", "{}", planObservation = true)
                val result = tools.execute(call)
                assertEquals(raw.content, result.content)
                assertFalse(result.sensitive)
            }
        } finally {
            MapleDiveSettingsStore.update(context) { settings }
        }
    }

    @Test
    fun planActionsReadTheFullTreeLocallyWhileModelActionsKeepTheirLightweightSummary() {
        val context = RuntimeEnvironment.getApplication() as Context
        val limits = mutableListOf<Int>()
        val raw = projectionObservation()
        RootShellDeviceController(NoOpLogger).use { device ->
            val gui = GuiInteractionTools(context, NoOpLogger, device,
                screenObservationProvider = {
                    assertFalse(it.includeScreenshot)
                    limits += it.maxNodes
                    raw
                },
                requireContext = { context }, activeDisplayId = { 0 }, setActiveDisplayId = {},
                isClosed = { false }, checkCancellation = {}, mapleDive = true)
            fun after(plan: Boolean) = JSONObject(gui.afterAction("""{"ok":true}""", forPlan = plan).content)
                .getJSONObject("after").getJSONArray("ui_nodes").getJSONObject(0)
            assertEquals("example.app", after(true).getString("package"))
            assertFalse(after(false).has("package"))
            assertEquals(listOf(AgentScreenObservationContract.MAX_MAX_NODES, 30), limits)
        }
    }

    @Test
    fun diveReturnsOnlyTheCurrentImageWithTheActionAndNeverDuringInternalSteps() {
        val context = RuntimeEnvironment.getApplication() as Context
        val image = AgentModelClient.ModelImage(
            reference = "data:image/webp;base64,AA==", mimeType = "image/webp",
            bytes = 1, width = 540, height = 1200, source = "screen",
        )
        val reads = mutableListOf<Boolean>()
        var vision = true
        RootShellDeviceController(NoOpLogger).use { device ->
            val gui = GuiInteractionTools(context, NoOpLogger, device,
                screenObservationProvider = { opts ->
                    reads += opts.includeScreenshot
                    observation("o${reads.size}", opts.includeScreenshot, image.takeIf { opts.includeScreenshot })
                },
                requireContext = { context }, activeDisplayId = { 0 }, setActiveDisplayId = {},
                isClosed = { false }, checkCancellation = {}, mapleDive = true, supportsImageInput = { vision })
            val ok = """{"ok":true}"""
            gui.observeScreen(JSONObject(), 7)
            val response = gui.afterAction(ok)
            val after = JSONObject(response.content).getJSONObject("after")
            assertEquals(listOf(image), response.images)
            assertEquals("o2", after.getString("observation_id"))
            assertTrue(after.getJSONObject("screenshot").getBoolean("attached"))
            assertTrue(gui.matchesGeneration(7))
            assertTrue(gui.afterAction(ok, forPlan = true).images.isEmpty())
            vision = false
            assertTrue(gui.afterAction(ok).images.isEmpty())
            assertTrue(gui.afterAction("""{"ok":false}""").images.isEmpty())
            assertEquals(listOf(false, true, false, false), reads)
        }
    }

    @Test
    fun stopReleasesGuiDuringTimedTextAndPackageWaits() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            for ((name, args) in listOf(
                "wait" to """{"duration_ms":30000}""",
                "wait_for_text" to """{"text":"missing","timeout_ms":60000}""",
                "wait_for_package" to """{"package_name":"missing.app","timeout_ms":60000}""",
            )) {
                val controller = AgentRunController()
                val coordinator = GuiControlCoordinator()
                val control = coordinator.openRun(name, controller) {}
                val entered = CountDownLatch(1)
                val tools = tools(mapleDive = true, guiControl = control, beforeToolExecution = {
                    entered.countDown()
                    ToolExecutionDecision.Allow
                })
                val binding = controller.register(tools::close)
                try {
                    val waiting = pool.submit<Throwable?> {
                        runCatching { tools.execute(AgentModelClient.ToolCall("wait", name, args)) }.exceptionOrNull()
                    }
                    assertTrue(name, entered.await(2, TimeUnit.SECONDS))
                    Thread.sleep(80)
                    assertFalse(name, waiting.isDone)
                    controller.cancel()
                    assertTrue(name, waiting.get(1, TimeUnit.SECONDS) is AgentRunCancelledException)
                    assertNull(coordinator.state.value.ownerRunId)
                } finally {
                    binding.close()
                    tools.close()
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun cancelledDiveDoesNotDispatchNodeTapAfterOverlayClearance() {
        val context = RuntimeEnvironment.getApplication() as Context
        val raw = projectionObservation()
        RootShellDeviceController(NoOpLogger, rootAvailable = { error("unexpected dispatch") }).use { device ->
            var cancelled = false
            val gui = GuiInteractionTools(context, NoOpLogger, device, { raw }, { context }, { 0 }, {},
                { false }, { if (cancelled) throw AgentRunCancelledException() }, mapleDive = true)
            gui.observeScreen(JSONObject(), 1)
            cancelled = true
            assertThrows(AgentRunCancelledException::class.java) {
                gui.tapElement(JSONObject().put("observation_id", raw.elementObservation!!.id).put("index", 5))
            }
        }
    }

    @Test
    fun diveRejectsOldClipboardRoutesEvenWithRoot() {
        tools(mapleDive = true, rootAvailable = { true }).use { tools ->
            for ((name, args) in listOf(
                "paste_text" to """{"text":"hello"}""",
                "set_clipboard" to """{"text":"hello"}""",
                "input_text" to """{"mode":"paste","text":"hello"}""",
                "press_key" to """{"button":" paste "}""",
            )) {
                val result = JSONObject(tools.execute(AgentModelClient.ToolCall("legacy", name, args)).content)
                assertEquals(result.toString(), "DIRECT_INPUT_REQUIRED", result.optString("code"))
            }
        }
    }

    @Test
    fun scaledScreenshotMapsPixelCentersNotTopLeftCorners() {
        val space = RootShellDeviceController.CoordinateSpace(1272, 2800, 636, 1400)
        assertEquals(RootShellDeviceController.ScreenPoint(1, 1), space.fromScreenshot(0, 0))
        assertEquals(RootShellDeviceController.ScreenPoint(1271, 2799), space.fromScreenshot(635, 1399))
        val native = space.copy(screenshotWidth = 1272, screenshotHeight = 2800)
        assertEquals(RootShellDeviceController.ScreenPoint(20, 50), native.fromScreenshot(20, 50))
    }

    @Test
    fun normalizedCoordinatesRoundToTheClosestPhysicalPixel() {
        for (extent in listOf(1080, 1272, 2800, 3200)) {
            for (index in 0..999) {
                val mapped = normalizedPixel(index, extent)
                assertTrue(mapped in 0 until extent)
                assertEquals(index * (extent - 1) / 999.0, mapped.toDouble(), 0.5)
            }
        }
    }

    @Test
    fun diveRejectsMismatchedLabelsAndBindsImplicitInputOnlyToASafeEditor() {
        val context = RuntimeEnvironment.getApplication() as Context
        val raw = projectionObservation()
        val snapshot = requireNotNull(raw.elementObservation)
        val node = snapshot.nodes.single()
        val field = node.copy(editable = true, text = "", index = 6)
        fun editor(vararg nodes: RootShellDeviceController.UiNode, truncated: Boolean = false) =
            snapshot.copy(nodes = nodes.toList(), truncated = truncated).diveEditor()
        assertEquals(6, editor(node, field)?.index)
        PhoneObservationRegistry.publish(snapshot.copy(nodes = listOf(node, field)))
        assertEquals(snapshot.id to field.index, PhoneObservationRegistry.diveInputTarget(null))
        assertNull(PhoneObservationRegistry.diveInputTarget("old"))
        assertNull(editor(field, field.copy(index = 7)))
        assertNull(editor(field.copy(password = true)))
        assertNull(editor(field.copy(enabled = false)))
        assertNull(editor(field.copy(packageName = "other")))
        assertNull(editor(field, truncated = true))
        assertNull(editor(field.copy(text = "existing")))
        assertEquals(6, editor(field.copy(focused = true, text = "existing"))?.index)
        RootShellDeviceController(NoOpLogger).use { device ->
            val gui = GuiInteractionTools(context, NoOpLogger, device, { raw },
                { context }, { 0 }, {}, { false }, {}, mapleDive = true)
            gui.observeScreen(JSONObject(), 1)
            val args = JSONObject().put("observation_id", snapshot.id).put("index", node.index)
            assertEquals("TARGET_MISMATCH",
                JSONObject(gui.tapElement(args.put("expected_label", "Cancel"))).getString("code"))
            assertEquals("STALE_OBSERVATION", JSONObject(gui.typeText(
                JSONObject().put("observation_id", "stale").put("text", "hello"))).getString("code"))
        }
    }

    @Test
    fun internalPlanReadsObjectNodesThroughTheExistingToolExecutor() {
        tools(mapleDive = true, screenObservationProvider = { projectionObservation() }).use { tools ->
            val call = AgentModelClient.ToolCall(
                "plan-object-nodes", MapleDivePlan.NAME,
                """{"package_name":"example.app","steps":[{"action":"verify_text","text":"Continue"}]}""",
            )
            val result = JSONObject(MapleDivePlan.execute(call, tools) {}.content)
            assertTrue(result.toString(), result.getBoolean("ok"))
            assertEquals(1, result.getInt("observations"))
            assertEquals(1, result.getInt("verified_steps"))
        }
    }

    @Test
    fun screenNodePaginationUsesOnlyTheCurrentSnapshotAndDoesNotRefreshOrReplaceIt() {
        val text = "正文".repeat(132) + "🍁最后"
        var reads = 0
        tools(screenObservationProvider = { options ->
            reads++
            assertEquals(512, options.textWindow.limit)
            val raw = projectionObservation()
            val snapshot = requireNotNull(raw.elementObservation)
            raw.copy(elementObservation = snapshot.copy(nodes = listOf(snapshot.nodes.single().copy(index = 7, text = text))))
        }).use { tools ->
            fun observe(args: String) = JSONObject(tools.execute(AgentModelClient.ToolCall("read", "observe_screen", args)).content)
            val id = observe("{}").getString("observation_id")
            assertEquals("STALE_OBSERVATION", observe("""{"observation_id":"old","index":7}""").getString("code"))
            assertEquals("OBSERVATION_ID_REQUIRED", observe("""{"index":7}""").getString("code"))
            assertEquals("INVALID_ARGUMENT", observe("""{"observation_id":"$id","index":2}""").getString("code"))
            val args = JSONObject().put("observation_id", id).put("index", 7)
            fun read() = observe(args.toString()).getJSONArray("ui_nodes").getJSONObject(0)
            assertEquals(text, read().getString("text"))
            args.put("max_text_length", 265)
            val first = read()
            assertTrue(first.getBoolean("text_truncated"))
            assertEquals(267, first.getInt("text_length"))
            assertTrue(first.getString("text").endsWith("🍁"))
            args.put("offset", first.getInt("next_offset"))
            val tail = read()
            assertEquals("最后", tail.getString("text"))
            assertFalse(tail.getBoolean("text_truncated"))
            assertFalse(tail.has("next_offset"))
            assertEquals(1, reads)
        }
    }

    @Test
    fun explicitScreenshotRefreshesTreeAndReturnsImage() {
        var received: AgentScreenObservationContract.Options? = null
        val image = AgentModelClient.ModelImage(
            reference = "data:image/webp;base64,AA==",
            mimeType = "image/webp",
            bytes = 1,
            width = 1080,
            height = 2400,
            source = "screen",
        )
        val tools = tools(
            screenObservationProvider = { options ->
                received = options
                observation(
                    observationId = "o-image",
                    screenshotRequested = true,
                    image = image,
                )
            },
        )

        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "observe-image",
                name = "observe_screen",
                argumentsJson = """{"include_screenshot":true}""",
            ),
        )

        assertTrue(checkNotNull(received).includeScreenshot)
        assertTrue(checkNotNull(received).includeUiTree)
        assertEquals("o-image", JSONObject(result.content).getString("observation_id"))
        assertEquals(listOf(image), result.images)
        tools.close()
    }

    @Test
    fun disabledIndividualToolReturnsToolDisabledErrorCode() {
        val tools = AgentLocalTools(
            context = RuntimeEnvironment.getApplication() as Context,
            logger = NoOpLogger,
            browserRunId = "test-run",
            rootAvailable = { true },
            deviceSensitiveReadToolsEnabled = { true },
            isToolEnabled = { it != "read_sms_code" },
        )
        val result = tools.execute(
            AgentModelClient.ToolCall(
                id = "call-disabled",
                name = "read_sms_code",
                argumentsJson = "{}",
            ),
        )
        val json = JSONObject(result.content)
        assertFalse(json.getBoolean("ok"))
        assertEquals("TOOL_DISABLED", json.getString("code"))
        assertTrue(result.sensitive)
        tools.close()
    }

    private fun tools(
        terminalEnabled: () -> Boolean = { false },
        browserEnabled: () -> Boolean = { false },
        memoryEnabled: () -> Boolean = { false },
        memoryWritable: Boolean = true,
        rootAvailable: () -> Boolean = { false },
        phoneEnabled: () -> Boolean = { true },
        deviceDirectEnabled: () -> Boolean = { false },
        sensitiveReadEnabled: () -> Boolean = { false },
        screenObservationProvider: (
            (AgentScreenObservationContract.Options) -> RootShellDeviceController.Observation
        )? = null,
        beforeToolExecution: (String) -> ToolExecutionDecision = {
            ToolExecutionDecision.Allow
        },
        guiControl: GuiControlCoordinator.RunControl? = null,
        mapleDive: Boolean = false,
        hasPendingSteering: () -> Boolean = { false },
    ): AgentLocalTools {
        if (mapleDive) accessibility.value
        return AgentLocalTools(
            context = RuntimeEnvironment.getApplication() as Context,
            logger = NoOpLogger,
            browserRunId = "test-run",
            terminalToolsEnabled = terminalEnabled,
            browserToolsEnabled = browserEnabled,
            memoryToolsEnabled = memoryEnabled,
            memoryWritable = memoryWritable,
            rootAvailable = rootAvailable,
            phoneControlEnabled = phoneEnabled,
            deviceDirectToolsEnabled = deviceDirectEnabled,
            deviceSensitiveReadToolsEnabled = sensitiveReadEnabled,
            screenObservationProvider = screenObservationProvider,
            beforeToolExecution = beforeToolExecution,
            guiControl = guiControl,
            mapleDive = mapleDive,
            hasPendingSteering = hasPendingSteering,
        )
    }

    private fun projectionObservation(): RootShellDeviceController.Observation {
        val raw = observation("o-projection", false)
        val node = RootShellDeviceController.UiNode(
            index = 5, text = "Continue", desc = "", className = "android.widget.TextView", packageName = "example.app",
            viewId = "example.app:id/continue", bounds = Rect(0, 0, 100, 50), clickable = true,
            longClickable = false, scrollable = false, focused = false, editable = false, password = false, enabled = true,
        )
        return raw.copy(
            elementObservation = raw.elementObservation!!.copy(nodes = listOf(node)),
            content = JSONObject(raw.content).put("focus", JSONObject().put("package", "example.app"))
                .put("ui_tree_status", "available").put("ui_tree_truncated", false)
                .put("ui_nodes", JSONArray().put(JSONObject().put("index", node.index).put("text", node.text)
                    .put("class", node.className).put("package", node.packageName).put("view_id", node.viewId)
                    .put("center", JSONObject().put("x", node.centerX).put("y", node.centerY))
                    .put("clickable", true).put("enabled", true).put("password", false)))
                .toString(2),
        )
    }

    private fun observation(
        observationId: String,
        screenshotRequested: Boolean,
        image: AgentModelClient.ModelImage? = null,
    ): RootShellDeviceController.Observation {
        val elementObservation = RootShellDeviceController.ElementObservation(
            id = observationId,
            source = RootShellDeviceController.ElementSource.ACCESSIBILITY,
            packageName = "example.app",
            windowId = 1,
            nodes = emptyList(),
            maxNodes = 60,
            truncated = false,
        )
        val content = JSONObject()
            .put("ok", true)
            .put("tool", "observe_screen")
            .put("observation_id", observationId)
            .put(
                "screenshot",
                JSONObject()
                    .put("requested", screenshotRequested)
                    .put("attached", image != null),
            )
            .toString()
        return RootShellDeviceController.Observation(
            content = content,
            image = image,
            elementObservation = elementObservation,
            coordinateSpace = image?.let {
                RootShellDeviceController.CoordinateSpace(
                    screenWidth = 1080,
                    screenHeight = 2400,
                    screenshotWidth = checkNotNull(it.width),
                    screenshotHeight = checkNotNull(it.height),
                )
            },
        )
    }

    private object NoOpLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
