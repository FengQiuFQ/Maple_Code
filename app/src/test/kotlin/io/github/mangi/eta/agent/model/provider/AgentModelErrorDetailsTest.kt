package io.github.mangi.eta.agent.model.provider

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketException
import java.net.SocketTimeoutException

class AgentModelErrorDetailsTest {
    @Test
    fun httpClassificationKeepsStatusRemoteCodeMessageAndRequestId() {
        val failure = AgentModelFailure.http(502, """{
            "error":{"code":"do_request_failed","type":"upstream_error","message":"upstream connection closed"},
            "request_id":"request-502"
        }""")

        assertEquals("MODEL_SERVICE_FAILED", failure.code)
        assertTrue(failure.retryable)
        val display = failure.displayMessage
        for (expected in listOf("HTTP 502", "MODEL_SERVICE_FAILED", "do_request_failed", "upstream_error",
            "upstream connection closed", "request-502")) {
            assertTrue("Missing $expected in $display", display.contains(expected))
        }
    }

    @Test
    fun streamErrorsIncludeStructuredDetailsAndKeepTheirClassification() {
        val error = JSONObject("""{"code":503,"status":"UNAVAILABLE","message":"provider is restarting",
            "details":[{"reason":"BACKEND_RESTART","retryDelay":"3s"}]}""")
        val failure = AgentModelFailure.stream(error, "Stream failed")

        assertTrue(failure.retryable)
        assertTrue(failure.displayMessage.contains("PROVIDER_STREAM_ERROR"))
        assertTrue(failure.displayMessage.contains("UNAVAILABLE"))
        assertTrue(failure.displayMessage.contains("provider is restarting"))
        assertTrue(failure.displayMessage.contains("BACKEND_RESTART"))
        assertFalse(failure.displayMessage.contains("HTTP 200"))
    }

    @Test
    fun textErrorsAndFlatJsonErrorsAreVisibleAndEmptyErrorsKeepHttpStatus() {
        assertTrue(AgentModelFailure.http(503, "upstream unavailable").displayMessage.contains("upstream unavailable"))
        assertTrue(AgentModelFailure.http(429, """{"message":"requests per minute exceeded","code":"rate_limit_exceeded"}""")
            .displayMessage.contains("requests per minute exceeded"))
        assertTrue(AgentModelFailure.http(502, "").displayMessage.contains("HTTP 502"))
        assertTrue(AgentModelFailure.http(500, """{"error":"upstream timeout"}""").displayMessage.contains("upstream timeout"))
    }

    @Test
    fun networkErrorsKeepExceptionTypeAndUnderlyingReason() {
        val timeout = AgentModelFailure.transport(SocketTimeoutException("timeout waiting for response"))!!
        assertTrue(timeout.displayMessage.contains("MODEL_TIMEOUT"))
        assertTrue(timeout.displayMessage.contains("SocketTimeoutException: timeout waiting for response"))

        val reset = AgentModelFailure.transport(SocketException("Connection reset by peer"))!!
        assertTrue(reset.displayMessage.contains("SocketException: Connection reset by peer"))
    }

    @Test
    fun errorDetailsExcludeUnrelatedResponseFieldsAndMaskCredentials() {
        val failure = AgentModelFailure.http(503, """{
            "messages":[{"content":"not-an-error-field"}],
            "error":{"code":"upstream_error","message":"Authorization: Bearer TOKEN_FIXTURE; api_key=KEY_FIXTURE",
            "details":{"access_token":"ACCESS_FIXTURE","reason":"upstream timeout"}}
        }""")
        val display = failure.displayMessage
        assertFalse(display.contains("not-an-error-field"))
        for (secret in listOf("TOKEN_FIXTURE", "KEY_FIXTURE", "ACCESS_FIXTURE")) assertFalse(display.contains(secret))
        assertTrue(display.contains("upstream timeout"))
        assertTrue(display.contains("[redacted]"))
    }

    @Test
    fun oversizedErrorDetailsAreBoundedBeforeIpc() {
        val failure = AgentModelFailure.http(503, JSONObject().put("error", JSONObject()
            .put("message", "x".repeat(100_000))).toString())
        assertTrue(failure.displayMessage.length < 20_000)
        assertTrue(failure.displayMessage.contains("HTTP 503"))
    }

    @Test
    fun nonCredentialHeaderValuesRemainReadableInErrorMessages() {
        val failure = AgentModelFailure.http(503, """{"error":{"message":"Expected application/json; token HEADER_FIXTURE"}}""")
            .withoutSecrets(AgentModelClient.ModelConfig(
                baseUrl = "https://example.invalid", apiKey = "KEY_FIXTURE", model = "test", systemPrompt = "",
                customHeaders = listOf(
                    io.github.mangi.eta.data.model.CustomHeader("Content-Type", "application/json"),
                    io.github.mangi.eta.data.model.CustomHeader("X-Access-Token", "HEADER_FIXTURE"),
                ),
            ))
        assertTrue(failure.displayMessage.contains("Expected application/json"))
        assertFalse(failure.displayMessage.contains("HEADER_FIXTURE"))
    }
}
