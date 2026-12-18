package io.github.mangi.eta.agent.virtualdisplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualDisplayStartupPolicyTest {
    @Test fun automaticKeepsExistingRootFirstAndAddsShellTransports() {
        assertEquals(
            listOf(VirtualDisplayStartup.ROOT, VirtualDisplayStartup.SHIZUKU, VirtualDisplayStartup.WIRELESS, VirtualDisplayStartup.FRAMEWORK),
            VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.AUTO, 34, true, true, true, true),
        )
    }

    @Test fun explicitStartupDoesNotFallBackToAnotherIdentity() {
        assertEquals(
            listOf(VirtualDisplayStartup.SHIZUKU),
            VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.SHIZUKU, 37, true, true, true, true),
        )
        assertTrue(VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.SHIZUKU, 34, true, false, true, true).isEmpty())
    }

    @Test fun android13ShellAndRootAloneDoNotClaimIndependentFocus() {
        assertTrue(VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.AUTO, 33, true, true, true, false).isEmpty())
        assertEquals(
            listOf(VirtualDisplayStartup.FRAMEWORK),
            VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.AUTO, 33, true, true, true, true),
        )
    }

    @Test fun shellOnlyPhoneCanUseEitherShellTransportOnAndroid14AndLater() {
        for (sdk in listOf(34, 35, 36, 37)) {
            assertEquals(
                listOf(VirtualDisplayStartup.SHIZUKU),
                VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.AUTO, sdk, false, true, false, false),
            )
            assertEquals(
                listOf(VirtualDisplayStartup.WIRELESS),
                VirtualDisplayStartupPolicy.candidates(VirtualDisplayStartup.AUTO, sdk, false, false, true, false),
            )
        }
    }
}
