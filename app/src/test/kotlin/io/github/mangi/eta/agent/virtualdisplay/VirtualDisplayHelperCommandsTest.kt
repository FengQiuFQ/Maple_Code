package io.github.mangi.eta.agent.virtualdisplay

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VirtualDisplayHelperCommandsTest {
    @Test fun rejectsMainScreenAndAnotherScreensCommandsBeforeDispatch() {
        for (target in listOf(0, 9)) {
            val reply = VirtualDisplayHelperCommands.execute(
                JSONObject().put("action", "move_to_main").put("display_id", target), 7, 0,
            ) { throw AssertionError("A mismatched display must never dispatch") }
            assertFalse(reply.getBoolean("ok"))
            assertEquals("DISPLAY_MISMATCH", reply.getString("code"))
        }
    }

    @Test fun aMatchingHandoffDispatchesExactlyOnce() {
        var calls = 0
        val result = VirtualDisplayHelperCommands.execute(
            JSONObject().put("action", "move_to_main").put("display_id", 7), 7, 0,
        ) { calls++; JSONObject().put("ok", true) }
        assertEquals(1, calls)
        assertEquals(true, result.getBoolean("ok"))
    }

    @Test fun globalKeysDoNotLeakOntoTheMainScreen() {
        for (code in listOf(3, 26, 187)) {
            val reply = VirtualDisplayHelperCommands.execute(
                JSONObject().put("action", "key").put("display_id", 7).put("key_code", code), 7, 0,
            ) { throw AssertionError("Unexpected handoff") }
            assertEquals("SYSTEM_ACTION_REQUIRES_MAIN", reply.getString("code"))
        }
    }
}
