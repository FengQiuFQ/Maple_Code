package io.github.mangi.eta.agent.localserver

import java.io.ByteArrayInputStream
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class LocalHttpParserTest {
    private fun parse(raw: String) = LocalHttpParser.read(ByteArrayInputStream(raw.toByteArray()))

    @Test
    fun parsesRequestWithBodyAndBearer() {
        val body = """{"model":"m"}"""
        val request = parse(
            "POST /v1/chat/completions?x=1 HTTP/1.1\r\nHost: localhost\r\nAuthorization: Bearer mc-abc\r\n" +
                "Content-Length: ${body.length}\r\n\r\n$body",
        )!!
        assertEquals("POST", request.method)
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("mc-abc", request.bearerToken)
        assertEquals(body, request.body)
    }

    @Test
    fun emptyStreamReturnsNullAndChunkedIsRejected() {
        assertNull(parse(""))
        try {
            parse("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n")
            fail("expected 411")
        } catch (failure: LocalHttpException) {
            assertEquals(411, failure.status)
        }
    }

    @Test
    fun messagesKeepOnlyTextRoles() {
        val source = JSONArray(
            """[{"role":"system","content":"s"},{"role":"tool","content":"t"},
               {"role":"user","content":[{"type":"text","text":"a"},{"type":"image_url"},{"type":"text","text":"b"}]},
               {"role":"assistant","content":""}]""",
        )
        val result = LocalChatMessages.toProviderMessages(source)
        assertEquals(2, result.length())
        assertEquals("a\nb", result.getJSONObject(1).getString("content"))
    }
}
