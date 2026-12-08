package io.github.mangi.eta.agent.approval

import io.github.mangi.eta.agent.tool.device.AndroidShellTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
}
