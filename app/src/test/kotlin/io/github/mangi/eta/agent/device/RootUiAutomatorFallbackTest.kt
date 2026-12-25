package io.github.mangi.eta.agent.device

import android.app.Application
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.accessibility.UiSettleGate
import io.github.mangi.eta.core.AgentLogger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RootUiAutomatorFallbackTest {
    @Test
    fun reconnectedAccessibilityStopsRootDumpAtExecutionBoundary() {
        val serviceController = Robolectric.buildService(AgentAccessibilityService::class.java).create()
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(serviceController.get(), "onServiceConnected")
            RootShellDeviceController(
                logger = NoOpLogger,
                rootAvailable = { error("无障碍已重连，不应再改用 Root 读取") },
            ).use { device ->
                val result = ReflectionHelpers.callInstanceMethod<Any>(
                    device,
                    "readUiNodeDump",
                    ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, 30),
                )

                assertTrue(ReflectionHelpers.getField<List<*>>(result, "nodes").isEmpty())
                assertEquals(
                    ShellActionOutcomePolicy.Outcome.FAILED,
                    ReflectionHelpers.getField<ShellActionOutcomePolicy.Outcome>(result, "outcome"),
                )
            }
        } finally {
            serviceController.destroy()
        }
    }

    @Test
    fun connectedAccessibilityWaitForTextNeverInvokesRootDump() {
        val serviceController = Robolectric.buildService(AgentAccessibilityService::class.java).create()
        try {
            ReflectionHelpers.callInstanceMethod<Unit>(serviceController.get(), "onServiceConnected")
            RootShellDeviceController(
                logger = NoOpLogger,
                rootAvailable = { error("无障碍在线时 waitForText 不应回退 Root dump") },
            ).use { device ->
                val result = JSONObject(device.waitForText("不存在", 500, true, "contains"))
                assertFalse(result.getBoolean("ok"))
                assertEquals("TIMEOUT", result.getString("code"))
            }
        } finally {
            serviceController.destroy()
        }
    }

    @Test
    fun virtualDisplayWithoutAccessibilityNeverInvokesRootDump() {
        RootShellDeviceController(
            logger = NoOpLogger,
            rootAvailable = { error("虚拟屏无障碍缺失时不应调用 Root uiautomator") },
        ).use { device ->
            val scrollResult = JSONObject(device.scroll("down", displayId = 3))
            assertFalse(scrollResult.getBoolean("ok"))
            assertEquals("ACCESSIBILITY_UNAVAILABLE", scrollResult.getString("code"))

            val waitResult = JSONObject(device.waitForText("目标", 500, true, "contains", displayId = 3))
            assertFalse(waitResult.getBoolean("ok"))
            assertEquals("ACCESSIBILITY_UNAVAILABLE", waitResult.getString("code"))
        }
    }

    @Test
    fun packageWaitRechecksTargetDisplayAfterActivityWithoutRoot() {
        val serviceController = Robolectric.buildService(AgentAccessibilityService::class.java).create()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val service = serviceController.get()
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            val waiting = CountDownLatch(2)
            val gate = UiSettleGate {
                waiting.countDown()
                System.nanoTime() / 1_000_000L
            }
            ReflectionHelpers.setField(service, "uiSettleGate", gate)
            val window = AccessibilityWindowInfo.obtain().also { info ->
                shadowOf(info).apply {
                    setId(31)
                    setDisplayId(3)
                    setType(AccessibilityWindowInfo.TYPE_APPLICATION)
                    setRoot(AccessibilityNodeInfo().apply { packageName = "before.app" })
                }
            }
            shadowOf(service).setWindowsOnDisplay(3, listOf(window))
            RootShellDeviceController(NoOpLogger, rootAvailable = { error("虚拟屏查询不应调用 Root") }).use { device ->
                val result = executor.submit<String> { device.waitForPackage("target.app", 5_000, displayId = 3) }
                assertTrue(waiting.await(2L, TimeUnit.SECONDS))

                shadowOf(window).setRoot(AccessibilityNodeInfo().apply { packageName = "target.app" })
                shadowOf(service).setWindowsOnDisplay(3, listOf(window))
                gate.recordActivity(displayId = 3)

                val json = JSONObject(result.get(2L, TimeUnit.SECONDS))
                assertTrue(json.getBoolean("ok"))
                assertEquals("target.app", json.getString("package_name"))
                assertEquals(2, json.getInt("attempts"))
            }
        } finally {
            executor.shutdownNow()
            serviceController.destroy()
        }
    }

    @Test
    fun interruptedTextWaitStopsWithoutRetrying() {
        val serviceController = Robolectric.buildService(AgentAccessibilityService::class.java).create()
        var caller: Thread? = null
        try {
            val service = serviceController.get()
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            val waiting = CountDownLatch(2)
            ReflectionHelpers.setField(service, "uiSettleGate", UiSettleGate {
                waiting.countDown()
                System.nanoTime() / 1_000_000L
            })
            RootShellDeviceController(NoOpLogger, rootAvailable = { error("无障碍在线时不应读取 Root") }).use { device ->
                val failure = AtomicReference<Throwable?>()
                caller = Thread {
                    try {
                        device.waitForText("missing", 60_000, true, "contains")
                    } catch (error: Throwable) {
                        failure.set(error)
                    }
                }.apply { start() }
                assertTrue(waiting.await(2L, TimeUnit.SECONDS))

                caller?.interrupt()
                caller?.join(2_000L)

                assertFalse(caller?.isAlive == true)
                assertTrue(failure.get() is InterruptedException)
            }
        } finally {
            caller?.interrupt()
            serviceController.destroy()
        }
    }

    private object NoOpLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit
        override fun info(message: String) = Unit
        override fun warn(message: String) = Unit
        override fun error(message: String, throwable: Throwable?) = Unit
    }
}
