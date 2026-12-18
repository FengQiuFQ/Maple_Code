package io.github.mangi.eta.ui.components.chat

import io.github.mangi.eta.agent.phone.PhoneScreenMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PhoneScreenModePromptTest {
    @Test fun screenChoiceRoundTripsWithTheMessageRatherThanLiveSettings() {
        for (mode in PhoneScreenMode.entries) {
            val wire = AppContextPromptCodec.append("Open notes", emptyList(), true, mode)
            val restored = AppContextPromptCodec.parse(wire)
            assertEquals("Open notes", restored.request)
            assertEquals(mode, restored.screenMode)
            assertEquals(mode, PhoneScreenMode.fromPrompt(wire))
        }
    }

    @Test fun legacyMessagesKeepAutomaticRoutingAndOrdinaryMessagesStayUnarmed() {
        assertEquals(PhoneScreenMode.AUTO, PhoneScreenMode.fromPrompt("<phone_control>legacy instruction</phone_control>"))
        val ordinary = AppContextPromptCodec.append("Use virtual in this sentence", emptyList(), false, PhoneScreenMode.VIRTUAL)
        assertEquals("Use virtual in this sentence", ordinary)
        assertFalse(AppContextPromptCodec.parse(ordinary).phoneControl)
    }

    @Test fun attachedAppsRemainReadableWhenUsingTheVirtualScreen() {
        val app = AttachedApp("Notes", "fixture.notes", "1.0", 1)
        val parsed = AppContextPromptCodec.parse(AppContextPromptCodec.append("Read notes", listOf(app), true, PhoneScreenMode.VIRTUAL))
        assertEquals(listOf(app), parsed.apps)
        assertEquals(PhoneScreenMode.VIRTUAL, parsed.screenMode)
    }
}
