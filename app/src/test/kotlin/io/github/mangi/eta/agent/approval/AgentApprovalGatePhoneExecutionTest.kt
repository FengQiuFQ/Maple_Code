package io.github.mangi.eta.agent.approval

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import io.github.mangi.eta.agent.device.RootShellDeviceController
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.device.PhoneObservationRegistry
import io.github.mangi.eta.agent.phone.PhoneControlSettings
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.phone.PhoneStepOutcome
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.runtime.AgentRunController
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [33, 34, 36])
class AgentApprovalGatePhoneExecutionTest {
    private lateinit var context: Application
    private val runId = "phone-execution-test-" + java.util.UUID.randomUUID()
    private val controller = AgentRunController()
    private val calls = mutableListOf<AgentModelClient.ToolCall>()
    private var result = AgentModelClient.ToolResult("""{"ok":true}""")

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("maple_phone_control", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("maple_approval", Context.MODE_PRIVATE).edit().clear().commit()
        resetStores()
        PhoneControlSettingsStore.init(context)
        ApprovalSettingsStore.setMode(context, ApprovalMode.NEVER_ASK)
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
    }

    @After
    fun tearDown() {
        controller.cancel()
        ApprovalCenter.cancelRun(runId)
        PhoneTaskMonitor.finish(runId, ok = false, cancelled = true)
        shadowOf(Looper.getMainLooper()).idle()
        PhoneTaskMonitor.clearEnded()
        resetStores()
    }

    @Test
    fun disabledPhoneControlStopsActionsBeforeTheExecutorOrPhoneTaskStarts() {
        val actual = gate().execute(
            AgentModelClient.ToolCall("launch-disabled", "launch_app", """{"package_name":"fixture.target"}"""),
        )

        assertEquals("PHONE_CONTROL_OFF", JSONObject(actual.content).optString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
        assertNull(PhoneTaskMonitor.task(runId))
    }

    @Test
    fun observeScreenIsBlockedWhenPhoneControlIsDisabled() {
        val call = AgentModelClient.ToolCall("observe", "observe_screen", "{}")

        val actual = gate().execute(call)

        assertEquals("PHONE_CONTROL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
        assertNull(PhoneTaskMonitor.task(runId))
        assertEquals(PhoneControlSettings(), PhoneControlSettingsStore.current(context))
        assertFalse(context.getSharedPreferences("maple_phone_control", Context.MODE_PRIVATE).contains("enabled"))
    }

    @Test
    fun launchAppUsesExecutorWhenPhoneControlIsEnabled() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        val call = AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}""")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertEquals("fixture.target", PhoneTaskMonitor.task(runId)?.packageName)
        assertTrue(PhoneControlSettingsStore.current(context).enabled)
    }

    @Test
    fun executorFailureIsReturnedAndRecordedWhenPhoneControlIsEnabled() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        result = AgentModelClient.ToolResult("""{"ok":false,"code":"SERVICE_NOT_CONNECTED"}""")
        val call = AgentModelClient.ToolCall("observe", "observe_screen", "{}")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertEquals(PhoneStepOutcome.FAILED, PhoneTaskMonitor.task(runId)?.recent?.single()?.outcome)
        assertTrue(PhoneControlSettingsStore.current(context).enabled)
    }

    @Test
    fun lockedScreenDoesNotStopPhoneExecution() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val call = AgentModelClient.ToolCall("observe", "observe_screen", "{}")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertFalse(controller.isCancelled)
        assertNull(PhoneTaskMonitor.task(runId)?.ended)
        assertEquals(PhoneStepOutcome.DONE, PhoneTaskMonitor.task(runId)?.recent?.single()?.outcome)
    }

    @Test
    fun runningPhoneTaskContinuesAfterScreenOffAndLock() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        val executor = gate()
        val launch = AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}""")
        val observe = AgentModelClient.ToolCall("observe", "observe_screen", "{}")
        val looper = shadowOf(Looper.getMainLooper())
        assertSame(result, executor.execute(launch))
        looper.idle()

        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        context.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        looper.idle()

        assertFalse(controller.isCancelled)
        assertSame(result, executor.execute(observe))
        assertEquals(listOf(launch, observe), calls)
        assertNull(PhoneTaskMonitor.task(runId)?.ended)
        assertEquals(2, PhoneTaskMonitor.task(runId)?.recent?.size)
    }

    @Test
    fun androidShellKeepsItsSeparateEnableSetting() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        val actual = gate().execute(
            AgentModelClient.ToolCall("shell", "android_shell", """{"command":"id"}"""),
        )

        assertEquals("ANDROID_SHELL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
    }

    @Test
    fun androidShellAlsoRequiresTheMainPhoneControlSwitch() {
        PhoneControlSettingsStore.update(context) { it.copy(androidShellEnabled = true) }

        val actual = gate().execute(AgentModelClient.ToolCall("shell", "android_shell", """{"command":"id"}"""))

        assertEquals("PHONE_CONTROL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
    }

    @Test
    fun disabledPhoneControlDoesNotPublishAndroidShellOrRequestAConnection() {
        PhoneControlSettingsStore.update(context) { it.copy(androidShellEnabled = true) }
        val tools = JSONArray()

        assertSame(tools, AgentApprovalGate.extendTools(context, tools))
        assertEquals(0, tools.length())
    }

    @Test
    fun fullAccessAndScheduledTasksStillRequirePhoneControl() {
        ApprovalSettingsStore.setFullAccess(context, true)

        val actual = gate(scheduled = true).execute(AgentModelClient.ToolCall("tap", "tap", """{"x":1,"y":1}"""))

        assertEquals("PHONE_CONTROL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
        assertNull(PhoneTaskMonitor.task(runId))
    }

    @Test
    fun closingTheSwitchWhileWaitingForApprovalPreventsExecution() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        ApprovalSettingsStore.setMode(context, ApprovalMode.ASK_EACH_TIME)
        var asked = false
        val listener: (ApprovalCenter.State) -> Unit = { state ->
            state.approvals.firstOrNull { it.runId == runId }?.let { approval ->
                if (!asked) {
                    asked = true
                    PhoneControlSettingsStore.update(context) { it.copy(enabled = false) }
                    ApprovalCenter.resolve(approval.id, ApprovalChoice.ALLOW_ONCE)
                }
            }
        }
        ApprovalCenter.addListener(listener)
        val actual = try {
            gate().execute(AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}"""))
        } finally {
            ApprovalCenter.removeListener(listener)
        }

        assertTrue(asked)
        assertEquals("PHONE_CONTROL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
        assertTrue(controller.isCancelled)
        assertFalse(ApprovalCenter.hasPendingFor(runId))
    }

    @Test
    fun diveIgnoresTheOtherSwitchButRequiresLiveAccessibilityAndSeparateShellConsent() {
        val call = AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}""")
        val dive = gate(mapleDive = true)
        assertEquals("ACCESSIBILITY_UNAVAILABLE", JSONObject(dive.execute(call).content).getString("code"))
        val service = connectMapleDiveAccessibility()
        try {
            assertEquals("PHONE_CONTROL_OFF", AgentToolCapabilities.capture(context).unavailableCode(call.name))
            assertNull(AgentToolCapabilities.capture(context, mapleDive = true).unavailableCode(call.name))
            assertSame(result, dive.execute(call))
            assertFalse(PhoneControlSettingsStore.current(context).enabled)
            val shell = AgentModelClient.ToolCall("shell", "android_shell", """{"command":"id"}""")
            assertEquals("ANDROID_SHELL_OFF", JSONObject(dive.execute(shell).content).getString("code"))
            PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
            PhoneControlSettingsStore.update(context) { it.copy(enabled = false) }
            assertFalse(controller.isCancelled)
            assertNull(PhoneTaskMonitor.pendingEnd(runId))
        } finally {
            service.destroy()
        }
        assertEquals("ACCESSIBILITY_UNAVAILABLE", JSONObject(dive.execute(call).content).getString("code"))
        assertEquals(listOf(call), calls)
    }

    @Test
    fun diveBindsTheOnlyEmptyEditorBeforeEvaluatingTheInput() {
        val service = connectMapleDiveAccessibility()
        try {
            val editor = RootShellDeviceController.UiNode(
                4, "", "", "EditText", "example.app", "search", android.graphics.Rect(5, 5, 100, 50),
                clickable = true, longClickable = false, scrollable = false, focused = false, editable = true,
                password = false, enabled = true,
            )
            PhoneObservationRegistry.publish(RootShellDeviceController.ElementObservation(
                "o3", RootShellDeviceController.ElementSource.ACCESSIBILITY, "example.app", 1, listOf(editor), 60, false,
            ))
            val call = AgentModelClient.ToolCall("input", "type_text", """{"text":"北京🍁"}""")
            assertSame(result, gate(mapleDive = true).execute(call))
            val args = JSONObject(calls.single().argumentsJson)
            assertEquals("o3", args.getString("observation_id"))
            assertEquals(4, args.getInt("index"))
            assertEquals("北京🍁", args.getString("text"))
            assertFalse(args.optBoolean("submit"))
        } finally {
            PhoneObservationRegistry.publish(null)
            service.destroy()
        }
    }

    @Test
    fun mapleDiveNewInstructionsSupersedeEvenAnApprovalAlreadyBeingAnswered() {
        val service = connectMapleDiveAccessibility()
        ApprovalSettingsStore.setMode(context, ApprovalMode.ASK_EACH_TIME)
        val listener: (ApprovalCenter.State) -> Unit = { state ->
            state.approvals.firstOrNull { it.runId == runId }?.let { approval ->
                controller.steer("stop this step")
                ApprovalCenter.resolve(approval.id, ApprovalChoice.ALLOW_ONCE)
            }
        }
        ApprovalCenter.addListener(listener)
        val actual = try {
            gate(mapleDive = true).execute(AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}"""))
        } finally {
            service.destroy()
            ApprovalCenter.removeListener(listener)
        }
        assertEquals("PLAN_INTERRUPTED", JSONObject(actual.content).getString("code"))
        assertTrue(calls.isEmpty())
        assertFalse(controller.isCancelled)
        assertFalse(ApprovalCenter.hasPendingFor(runId))
        assertEquals(AgentRunController.SteeringMessage("stop this step"), controller.pollSteeringMessage())
    }

    @Test
    fun closingTheSwitchStopsEveryExistingPhoneTask() {
        PhoneControlSettingsStore.update(context) { it.copy(enabled = true) }
        val otherRun = "$runId-other"
        val otherController = AgentRunController()
        PhoneTaskMonitor.ensureStarted(runId, controller)
        PhoneTaskMonitor.ensureStarted(otherRun, otherController)
        try {
            PhoneControlSettingsStore.update(context) { it.copy(enabled = false) }

            assertTrue(controller.isCancelled)
            assertTrue(otherController.isCancelled)
            assertEquals(PhoneTaskEnd.USER_STOPPED, PhoneTaskMonitor.pendingEnd(runId))
            assertEquals(PhoneTaskEnd.USER_STOPPED, PhoneTaskMonitor.pendingEnd(otherRun))
        } finally {
            PhoneTaskMonitor.finish(otherRun, ok = false, cancelled = true)
        }
    }

    @Test
    fun releaseGuiStillRunsWhileControlIsOffAndScreenIsLocked() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val call = AgentModelClient.ToolCall("release", "release_gui", "{}")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertNull(PhoneTaskMonitor.task(runId))
    }

    private fun gate(scheduled: Boolean = false, mapleDive: Boolean = false) = AgentApprovalGate(
        context = context,
        mapleDive = mapleDive,
        runId = runId,
        controller = controller,
        scheduled = scheduled,
        modelConfig = null,
        conversationId = null,
        taskPrompt = "",
        delegate = AgentModelClient.ToolExecutor { call ->
            calls += call
            result
        },
    )

    @Suppress("UNCHECKED_CAST")
    private fun resetStores() {
        PhoneControlSettingsStore::class.java.getDeclaredField("preferences").apply {
            isAccessible = true
        }.set(PhoneControlSettingsStore, null)
        (PhoneControlSettingsStore::class.java.getDeclaredField("state").apply {
            isAccessible = true
        }.get(PhoneControlSettingsStore) as MutableStateFlow<PhoneControlSettings>).value = PhoneControlSettings()
        ApprovalSettingsStore::class.java.getDeclaredField("preferences").apply {
            isAccessible = true
        }.set(ApprovalSettingsStore, null)
        (ApprovalSettingsStore::class.java.getDeclaredField("state").apply {
            isAccessible = true
        }.get(ApprovalSettingsStore) as MutableStateFlow<ApprovalSettings>).value = ApprovalSettings()
    }
}
