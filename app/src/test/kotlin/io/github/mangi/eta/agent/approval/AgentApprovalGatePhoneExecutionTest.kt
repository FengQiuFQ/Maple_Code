package io.github.mangi.eta.agent.approval

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.phone.PhoneControlSettings
import io.github.mangi.eta.agent.phone.PhoneControlSettingsStore
import io.github.mangi.eta.agent.phone.PhoneStepOutcome
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.agent.runtime.AgentRunController
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class AgentApprovalGatePhoneExecutionTest {
    private lateinit var context: Application
    private val runId = "phone-execution-test"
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
    fun observeScreenUsesExecutorEvenWhenPhoneControlIsDisabled() {
        val call = AgentModelClient.ToolCall("observe", "observe_screen", "{}")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertEquals(PhoneStepOutcome.DONE, PhoneTaskMonitor.task(runId)?.recent?.single()?.outcome)
        assertEquals(PhoneControlSettings(), PhoneControlSettingsStore.current(context))
        assertFalse(context.getSharedPreferences("maple_phone_control", Context.MODE_PRIVATE).contains("enabled"))
    }

    @Test
    fun launchAppUsesExecutorEvenWhenPhoneControlIsDisabled() {
        val call = AgentModelClient.ToolCall("launch", "launch_app", """{"package_name":"fixture.target"}""")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertEquals("fixture.target", PhoneTaskMonitor.task(runId)?.packageName)
        assertFalse(PhoneControlSettingsStore.current(context).enabled)
    }

    @Test
    fun executorFailureIsReturnedAndRecordedWithoutEnablingPhoneControl() {
        result = AgentModelClient.ToolResult("""{"ok":false,"code":"SERVICE_NOT_CONNECTED"}""")
        val call = AgentModelClient.ToolCall("observe", "observe_screen", "{}")

        assertSame(result, gate().execute(call))

        assertEquals(listOf(call), calls)
        assertEquals(PhoneStepOutcome.FAILED, PhoneTaskMonitor.task(runId)?.recent?.single()?.outcome)
        assertFalse(PhoneControlSettingsStore.current(context).enabled)
    }

    @Test
    fun lockedScreenStillStopsPhoneExecution() {
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)

        val actual = gate().execute(AgentModelClient.ToolCall("observe", "observe_screen", "{}"))

        assertEquals("SCREEN_LOCKED", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
        assertEquals(PhoneTaskEnd.LOCKED, PhoneTaskMonitor.pendingEnd(runId))
    }

    @Test
    fun androidShellKeepsItsSeparateEnableSetting() {
        val actual = gate().execute(
            AgentModelClient.ToolCall("shell", "android_shell", """{"command":"id"}"""),
        )

        assertEquals("ANDROID_SHELL_OFF", JSONObject(actual.content).getString("code"))
        assertEquals(emptyList<AgentModelClient.ToolCall>(), calls)
    }

    private fun gate() = AgentApprovalGate(
        context = context,
        runId = runId,
        controller = controller,
        scheduled = false,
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
