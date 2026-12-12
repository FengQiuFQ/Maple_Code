package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.model.provider.gemini.GeminiInteractionsStream
import io.github.mangi.eta.agent.model.provider.gemini.VertexGenerateContentStream
import io.github.mangi.eta.agent.model.provider.openai.OpenAiResponsesProvider
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.core.MapleBrand
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleInferenceErrorsTest {
    private val maple = MapleBrand.PROVIDER_ID

    @Test
    fun publicCodesAreLocalizedAfterClassificationForHttpAndStream() {
        val cases = listOf(
            Triple(401, "INVALID_API_KEY", "无效"), Triple(401, "API_KEY_REQUIRED", "缺少"),
            Triple(403, "ACCESS_DENIED", "访问权限"), Triple(403, "INSUFFICIENT_BALANCE", "余额不足"),
            Triple(404, "MODEL_NOT_FOUND", "没有这个模型"), Triple(503, "MODEL_UNAVAILABLE", "当前模型暂时"),
            Triple(400, "INVALID_REQUEST", "请求无效"), Triple(413, "REQUEST_TOO_LARGE", "过大"),
            Triple(400, "CONTENT_BLOCKED", "内容策略"), Triple(429, "RATE_LIMITED", "频率限制"),
            Triple(503, "UPSTREAM_UNAVAILABLE", "服务暂时不可用"), Triple(502, "UPSTREAM_ERROR", "返回错误"),
            Triple(504, "UPSTREAM_TIMEOUT", "响应超时"), Triple(503, "OVERLOADED", "繁忙"),
            Triple(500, "INTERNAL_ERROR", "内部错误"), Triple(401, "token_disabled", "停用"),
            Triple(401, "insufficient_quota", "额度已用完"), Triple(400, "request_rejected", "拒绝"),
            Triple(400, "response_rejected", "回复被"), Triple(500, "request_plugin_failed", "插件"),
            Triple(400, "context_length_exceeded", "上下文"),
        )
        for ((status, code, reason) in cases) {
            val error = JSONObject().put("code", code).put("message", code)
            if (status == 401) error.put("type", "authentication_error")
            val body = JSONObject().put("error", error).toString()
            val pairs = listOf(
                AgentModelFailure.http(status, body, retryAfter = "15") to
                    AgentModelFailure.http(status, body, retryAfter = "15", providerId = maple),
                AgentModelFailure.stream(error, "code=$code") to AgentModelFailure.stream(error, "code=$code", maple),
            )
            for ((original, localized) in pairs) {
                assertEquals(original.code, localized.code)
                assertEquals(original.retryable, localized.retryable)
                assertEquals(original.retryAfterMs, localized.retryAfterMs)
                assertEquals(original.balanceExhausted, localized.balanceExhausted)
                assertEquals(original.keyQuotaExhausted, localized.keyQuotaExhausted)
                assertTrue("$code: ${localized.displayMessage}", localized.displayMessage.contains(reason))
                assertFalse(localized.displayMessage.contains(code))
                assertFalse(localized.displayMessage.contains(localized.code))
            }
            assertTrue(pairs.first().second.displayMessage.contains("HTTP $status"))
            assertFalse(pairs.last().second.displayMessage.contains("HTTP"))
        }
    }

    @Test
    fun nativeApiErrorRetainsTheSpecificGatewayReasonAndRequestId() {
        val message = "The requested model is temporarily unavailable, please retry later (request id: req-native)"
        val error = JSONObject().put("type", "api_error").put("message", message)
        for (failure in listOf(
            AgentModelFailure.http(503, JSONObject().put("error", error).toString(), providerId = maple),
            AgentModelFailure.stream(error, "stream error", maple),
        )) {
            assertTrue(failure.retryable)
            assertTrue(failure.displayMessage.contains("当前模型暂时不可用"))
            assertTrue(failure.displayMessage.contains("req-native"))
            assertFalse(failure.displayMessage.contains("The requested model"))
        }
    }

    @Test
    fun nativeProtocolsKeepQuotaAndPermissionDistinctions() {
        val gemini = JSONObject("""{"code":403,"status":"PERMISSION_DENIED","details":[{
            "@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"INSUFFICIENT_BALANCE","domain":"mapleai.dev"}]}""")
        val claude = JSONObject("""{"code":"INSUFFICIENT_BALANCE","type":"permission_error"}""")
        for (error in listOf(gemini, claude)) {
            val balance = AgentModelFailure.stream(error, "error", maple)
            assertTrue(balance.balanceExhausted)
            assertTrue(balance.displayMessage.contains("余额不足"))
            assertFalse(balance.displayMessage.contains("INSUFFICIENT_BALANCE"))
            error.put("message", "token quota insufficient")
            val quota = AgentModelFailure.http(403, JSONObject().put("error", error).toString(), providerId = maple)
            assertFalse(quota.balanceExhausted)
            assertTrue(quota.keyQuotaExhausted)
            assertTrue(quota.displayMessage.contains("额度已用完"))
            assertFalse(quota.displayMessage.contains("充值"))
        }
        for (error in listOf(gemini.apply { remove("details") }, claude.apply { remove("code") })) {
            val denied = AgentModelFailure.stream(error.put("message", "Insufficient balance"), "error", maple)
            assertFalse(denied.balanceExhausted)
            assertFalse(denied.keyQuotaExhausted)
            assertTrue(denied.displayMessage.contains("访问权限"))
        }
    }

    @Test
    fun requestIdAndFieldDetailsSurviveWithoutLeakingProtocolFieldsOrCredentials() {
        val failure = AgentModelFailure.http(400, """{"error":{"code":400,"status":"INVALID_ARGUMENT",
            "message":"The request is invalid: invalid value for temperature; Bearer TOKEN_FIXTURE (request id: req-42)",
            "details":[{"fieldViolations":[{"field":"generation_config.temperature"}]}]},
            "messages":["private-input"]}""", includeParameterDetails = true, providerId = maple)
        for (text in listOf("HTTP 400", "generation_config.temperature", "invalid value for temperature", "req-42", "[redacted]")) {
            assertTrue("Missing $text in ${failure.displayMessage}", failure.displayMessage.contains(text))
        }
        for (text in listOf("private-input", "INVALID_ARGUMENT", "TOKEN_FIXTURE", "The request is invalid")) {
            assertFalse(failure.displayMessage.contains(text))
        }
    }

    @Test
    fun nativeAndResponsesStreamsRenderTheirOwnWireFormats() {
        val response = """{"type":"error","code":"UPSTREAM_TIMEOUT","message":"UPSTREAM_TIMEOUT"}"""
        val timeout = assertThrows(AgentModelFailure::class.java) {
            OpenAiResponsesProvider.readStreamingResponse(
                "event: error\ndata: $response\n\n".byteInputStream(), AgentRunController(), {}, maple,
            )
        }
        assertTrue(timeout.displayMessage.contains("超时"))
        assertFalse(timeout.displayMessage.contains("UPSTREAM_TIMEOUT"))
        val error = """{"code":429,"status":"RESOURCE_EXHAUSTED"}"""
        val vertex = assertThrows(AgentModelFailure::class.java) {
            VertexGenerateContentStream({}, maple).read("data: {\"error\":$error}\n\n".byteInputStream(), AgentRunController())
        }
        val interactions = assertThrows(AgentModelFailure::class.java) {
            val sse = "event: error\ndata: {\"event_type\":\"error\",\"error\":$error}\n\n"
            GeminiInteractionsStream({}, maple).read(sse.byteInputStream(), AgentRunController())
        }
        for (failure in listOf(vertex, interactions)) {
            assertTrue(failure.retryable)
            assertFalse(failure.balanceExhausted)
            assertTrue(failure.displayMessage.contains("频率限制"))
            assertFalse(failure.displayMessage.contains("RESOURCE_EXHAUSTED"))
        }
    }

    @Test
    fun unrecognizedCodeUsesHttpStatusWithoutChangingThirdPartyDiagnostics() {
        val body = """{"error":{"code":"FUTURE_ERROR","message":"FUTURE_ERROR"},"requestId":"req-99"}"""
        val failure = AgentModelFailure.http(503, body, providerId = maple)
        assertTrue(failure.displayMessage.contains("服务暂时不可用"))
        assertTrue(failure.displayMessage.contains("req-99"))
        assertFalse(failure.displayMessage.contains("FUTURE_ERROR"))
        val thirdParty = AgentModelFailure.http(503, body, providerId = "custom")
        assertTrue(thirdParty.displayMessage.contains("FUTURE_ERROR"))
        assertTrue(thirdParty.displayMessage.contains("HTTP_503"))
        val otherStream = AgentModelFailure.stream(JSONObject("""{"code":"RATE_LIMITED"}"""), "custom provider", "custom")
        assertTrue(otherStream.displayMessage.contains("RATE_LIMITED"))
        assertEquals("custom provider", otherStream.message)
    }

    @Test
    fun retryEventsAndTerminalFailurePreserveLocalizedDetailsAndMaskTheKey() {
        val events = mutableListOf<AgentEvent>()
        val provider = object : AgentProviderClient {
            override val id = "fixture"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
            override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse =
                throw AgentModelFailure.http(503, """{"error":{"code":"OVERLOADED","message":"busy: KEY_FIXTURE"}}""",
                    providerId = request.config.providerId)
        }
        val config = AgentModelClient.ModelConfig(providerId = maple, baseUrl = MapleBrand.OPENAI_BASE_URL,
            apiKey = "KEY_FIXTURE", model = "test", systemPrompt = "")
        val failure = assertThrows(AgentModelFailure::class.java) {
            AgentModelRetry { _, _ -> }.complete(1, ProviderRequest(config, JSONArray(), JSONArray()), provider,
                AgentRunController(), events::add, { _, _ -> }, {})
        }
        val retries = events.filterIsInstance<AgentEvent.ModelRetryScheduled>()
        assertEquals(AgentModelRetry.MAX_RETRIES, retries.size)
        for (display in retries.map { it.displayMessage } + failure.displayMessage) {
            assertTrue(display.contains("繁忙"))
            assertTrue(display.contains("HTTP 503"))
            assertTrue(display.contains("busy: [redacted]"))
            assertFalse(display.contains("KEY_FIXTURE"))
            assertFalse(display.contains("OVERLOADED"))
            assertFalse(display.contains("HTTP_503"))
        }
    }
}
