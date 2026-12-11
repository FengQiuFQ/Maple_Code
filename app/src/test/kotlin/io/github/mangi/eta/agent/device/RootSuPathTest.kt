package io.github.mangi.eta.agent.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootSuPathTest {
    @Test
    fun acceptsAbsolutePathsWithoutShellMetacharacters() {
        assertTrue(isValidSuPath("/system/xbin/su"))
        assertTrue(isValidSuPath("/data/adb/ksu/bin/su"))
        assertEquals("/sbin/su", normalizeSuPath("  /sbin/su  "))
    }

    @Test
    fun rejectsRelativeEmptyAndInjectablePaths() {
        assertFalse(isValidSuPath("su"))
        assertFalse(isValidSuPath("/"))
        assertFalse(isValidSuPath("/system/bin/su -c id"))
        assertFalse(isValidSuPath("/system/bin/su'"))
        assertFalse(isValidSuPath("/system/bin/\$SU"))
        assertFalse(isValidSuPath("/system/bin/`su`"))
        assertNull(normalizeSuPath(""))
        assertNull(normalizeSuPath(null))
        assertNull(normalizeSuPath("relative/su"))
    }
}
