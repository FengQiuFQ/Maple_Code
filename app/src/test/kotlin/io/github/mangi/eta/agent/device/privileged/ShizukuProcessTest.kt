package io.github.mangi.eta.agent.device.privileged

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import rikka.shizuku.ShizukuRemoteProcess

class ShizukuProcessTest {
    @Test
    fun bundledApiHasTheExactProcessEntryPointUsedByTheVirtualScreenAndShell() {
        val method = ShizukuPrivilegedBackend.processMethod()
        assertTrue(Modifier.isStatic(method.modifiers))
        assertEquals(ShizukuRemoteProcess::class.java, method.returnType)
        assertTrue(Process::class.java.isAssignableFrom(method.returnType))
    }
}
