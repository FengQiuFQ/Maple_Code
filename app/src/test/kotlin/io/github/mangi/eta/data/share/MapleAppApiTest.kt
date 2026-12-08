package io.github.mangi.eta.data.share

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleAppApiTest {
    @Test
    fun conflictPreservesMachineCodeAndTheFullEncryptedRecord() {
        val result = MapleAppApi.interpret(
            MapleAppHttpResponse(409, """{"success":false,"code":"sync_conflict","message":"conflict","data":{"rev":9,"blob":"ciphertext"}}"""),
        ) { it }

        assertTrue(result is MapleAppResult.Failure)
        val failed = result as MapleAppResult.Failure
        assertEquals("sync_conflict", failed.code)
        assertEquals("9", failed.data!!.jsonObject["rev"]!!.jsonPrimitive.content)
        assertEquals("ciphertext", failed.data!!.jsonObject["blob"]!!.jsonPrimitive.content)
    }

    @Test
    fun expiredCursorPreservesTheResetInstruction() {
        val result = MapleAppApi.interpret(
            MapleAppHttpResponse(409, """{"success":false,"code":"sync_cursor_expired","data":{"reset_required":true}}"""),
        ) { it } as MapleAppResult.Failure

        assertEquals("sync_cursor_expired", result.code)
        assertEquals("true", result.data!!.jsonObject["reset_required"]!!.jsonPrimitive.content)
    }
}
