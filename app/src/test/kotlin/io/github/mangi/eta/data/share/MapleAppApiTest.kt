package io.github.mangi.eta.data.share

import io.github.mangi.eta.data.account.MapleAccountMessages
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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
        assertTrue(failed.message.contains("云端数据已更新"))
        assertEquals("9", failed.data!!.jsonObject["rev"]!!.jsonPrimitive.content)
        assertEquals("ciphertext", failed.data!!.jsonObject["blob"]!!.jsonPrimitive.content)
    }

    @Test
    fun expiredCursorPreservesTheResetInstruction() {
        val result = MapleAppApi.interpret(
            MapleAppHttpResponse(409, """{"success":false,"code":"sync_cursor_expired","data":{"reset_required":true}}"""),
        ) { it } as MapleAppResult.Failure

        assertEquals("sync_cursor_expired", result.code)
        assertTrue(result.message.contains("同步进度已重置"))
        assertEquals("true", result.data!!.jsonObject["reset_required"]!!.jsonPrimitive.content)
    }

    @Test
    fun shareErrorsUseTheSpecificLocalReasonAndKeepTheOriginalCode() {
        listOf(
            Triple(400, "invalid_request", "会话格式"),
            Triple(413, "request_too_large", "1 MiB"),
            Triple(429, "share_limit_reached", "1 分钟"),
            Triple(409, "share_count_limit", "撤回"),
            Triple(500, "app_content_failed", "分享服务"),
        ).forEach { (status, code, reason) ->
            val result = MapleAppApi.interpret(
                MapleAppHttpResponse(status, """{"success":false,"code":"$code","message":"remote error"}"""),
                path = "/api/app/share",
            ) { it } as MapleAppResult.Failure

            assertEquals(code, result.code)
            assertEquals(status, result.status)
            assertTrue(result.message, result.message.contains(reason))
        }
    }

    @Test
    fun genericErrorsDoNotShowShareAdviceOnSyncRequests() {
        val response = MapleAppHttpResponse(400, """{"success":false,"code":"invalid_request"}""")
        val sync = MapleAppApi.interpret(response, "/api/app/sync/state") { it } as MapleAppResult.Failure
        val share = MapleAppApi.interpret(response, "/api/app/share") { it } as MapleAppResult.Failure
        assertTrue(sync.message.contains("请求参数"))
        assertNotEquals(share.message, sync.message)
    }

    @Test
    fun legacyMessageOnlyErrorsUseTheSameLocalReasonAsMachineCodes() {
        fun failure(path: String, body: String) = MapleAppApi.interpret(MapleAppHttpResponse(409, body), path) { it } as MapleAppResult.Failure
        assertEquals(
            failure("/api/app/share", """{"code":"share_count_limit"}""").message,
            failure("/api/app/share", """{"message":"Remove an existing conversation share before creating another"}""").message,
        )
        assertEquals(
            failure("/api/app/sync/items", """{"code":"sync_conflict"}""").message,
            failure("/api/app/sync/items", """{"message":"cloud sync revision conflict"}""").message,
        )
    }

    @Test
    fun revokedLinkRemainsUnavailableWithALocalReason() {
        val response = MapleAppHttpResponse(404, """{"success":false,"code":"share_unavailable"}""")
        val result = MapleAppApi.interpret(response, "/api/app/share/s_1") { it } as MapleAppResult.Unavailable
        assertTrue(result.reason.orEmpty().contains("链接已失效"))
    }

    @Test
    fun missingEndpointsRemainUnavailable() {
        listOf(404, 405, 501).forEach { status ->
            val result = MapleAppApi.interpret(MapleAppHttpResponse(status, "")) { it }
            assertEquals(MapleAppResult.Unavailable(null), result)
        }
    }

    @Test
    fun codeOnlyMessagesAreLocalizedEvenOnHttpSuccess() {
        val failure = MapleAppApi.interpret(
            MapleAppHttpResponse(200, """{"success":false,"message":"SHARE_COUNT_LIMIT"}"""),
            path = "/api/app/share",
        ) { it } as MapleAppResult.Failure
        assertTrue(failure.message.contains("撤回"))
        assertEquals(null, failure.code)
    }

    @Test
    fun unknownMachineMessagesAreHiddenButReadableReasonsArePreserved() {
        fun failure(message: String) = MapleAppApi.interpret(
            MapleAppHttpResponse(502, """{"success":false,"code":"future_error","message":"$message"}"""),
        ) { it } as MapleAppResult.Failure

        assertNotEquals("future_error", failure("future_error").message)
        assertEquals("The connection was interrupted", failure("The connection was interrupted").message)
    }

    @Test
    fun malformedSuccessfulResponseDoesNotExposeDecoderDiagnostics() {
        val result = MapleAppApi.interpret(MapleAppHttpResponse(200, """{"success":true}""")) {
            requireNotNull(it) { "data=null" }
        } as MapleAppResult.Failure
        assertEquals(MapleAccountMessages.invalidResponse(200), result.message)
    }
}
