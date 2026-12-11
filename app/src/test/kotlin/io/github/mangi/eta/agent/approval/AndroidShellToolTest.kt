package io.github.mangi.eta.agent.approval

import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import io.github.mangi.eta.agent.device.privileged.PrivilegedBackend
import io.github.mangi.eta.agent.device.privileged.PrivilegedIdentity
import io.github.mangi.eta.agent.device.privileged.PrivilegedKind
import io.github.mangi.eta.agent.device.privileged.PrivilegedShellResult
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test

class AndroidShellToolTest {
    @Test
    fun defaultsAndClampsTimeout() {
        val defaults = AndroidShellTool.parse("""{"command":"id"}""") as AndroidShellTool.Parsed.Ok
        assertEquals(30, defaults.request.timeoutSeconds)
        val clamped = AndroidShellTool.parse("""{"command":"id","timeout_seconds":600}""") as AndroidShellTool.Parsed.Ok
        assertEquals(60, clamped.request.timeoutSeconds)
    }

    @Test
    fun rejectsLongOrEmptyCommands() {
        val long = "x".repeat(AndroidShellTool.MAX_COMMAND_BYTES + 1)
        val parsed = AndroidShellTool.parse("""{"command":"$long"}""")
        assertTrue(parsed is AndroidShellTool.Parsed.Invalid)
        assertEquals("COMMAND_TOO_LONG", (parsed as AndroidShellTool.Parsed.Invalid).code)
        assertTrue(AndroidShellTool.parse("""{"command":"  "}""") is AndroidShellTool.Parsed.Invalid)
    }

    @Test
    fun forwardsTheRunAndFullTimeoutToTheBackend() {
        val controller = AgentRunController()
        val identity = PrivilegedIdentity(PrivilegedKind.ROOT, 0)
        var seenController: AgentRunController? = null
        var seenTimeout = 0L
        val backend = object : PrivilegedBackend {
            override val kind = identity.kind
            override fun isReady() = true
            override fun identity() = identity
            override fun exec(command: String, timeoutMs: Long, maxOutputBytes: Int, controller: AgentRunController?): PrivilegedShellResult {
                seenController = controller
                seenTimeout = timeoutMs
                return PrivilegedShellResult(0, "done", "", false, false)
            }
        }

        val result = AndroidShellTool.execute(backend, identity, AndroidShellTool.Request("id", 60), controller)

        assertSame(controller, seenController)
        assertEquals(60_000L, seenTimeout)
        assertTrue(result.getBoolean("ok"))
        controller.cancel()
        try {
            AndroidShellTool.execute(backend, identity, AndroidShellTool.Request("id", 60), controller)
            fail("cancelled run must stop before executing a command")
        } catch (_: AgentRunCancelledException) {
            // Existing task cancellation propagates to the agent loop.
        }
    }
}
