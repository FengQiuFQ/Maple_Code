package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class AgentModelRetryTest {
    @Test
    fun mapleBalanceAndKeyQuotaFailuresAreToldApart() {
        fun maple(message: String) =
            """{"error":{"message":"$message","type":"insufficient_quota","param":null,"code":"INSUFFICIENT_BALANCE"}}"""
        // 账户余额不足（含余额低于本次请求所需）：提示充值；服务端原文不进入文案。
        AgentModelFailure.http(403, maple("用户额度不足, 剩余额度: 0.01")).let {
            assertTrue(it.balanceExhausted)
            assertFalse(it.keyQuotaExhausted)
            assertFalse(it.retryable)
            assertEquals("HTTP_403", it.code)
            assertFalse(it.message.orEmpty().contains("剩余额度"))
            assertFalse(it.message.orEmpty().contains("INSUFFICIENT"))
        }
        assertTrue(AgentModelFailure.http(403, maple("Insufficient balance")).balanceExhausted)
        // API Key 预扣额度不足：同一个错误码，按说明文字区分，不提示充值。
        AgentModelFailure.http(403, maple("token quota insufficient")).let {
            assertFalse(it.balanceExhausted)
            assertTrue(it.keyQuotaExhausted)
            assertFalse(it.retryable)
        }
        assertTrue(AgentModelFailure.http(403, maple("subscription token quota insufficient")).keyQuotaExhausted)
        // API Key 已耗尽、在鉴权阶段被拦下。
        AgentModelFailure.http(
            401,
            """{"error":{"message":"invalid token","type":"authentication_error","code":"insufficient_quota"}}""",
        ).let {
            assertFalse(it.balanceExhausted)
            assertTrue(it.keyQuotaExhausted)
            assertEquals("HTTP_401", it.code)
        }
    }

    @Test
    fun compatibleQuotaCodesAndStreamErrorsAreClassified() {
        assertTrue(AgentModelFailure.http(403, """{"error":{"code":"insufficient_user_quota"}}""").balanceExhausted)
        assertTrue(AgentModelFailure.http(403, """{"error":{"code":"pre_consume_token_quota_failed"}}""").keyQuotaExhausted)
        assertTrue(AgentModelFailure.http(429, """{"error":{"code":"insufficient_quota","type":"insufficient_quota"}}""").balanceExhausted)
        assertTrue(AgentModelFailure.http(402, "").balanceExhausted)
        // Chat Completions 流：错误在 error 对象里，HTTP 仍是 200。
        assertTrue(
            AgentModelFailure.stream(
                JSONObject("""{"message":"Insufficient balance","type":"insufficient_quota","code":"INSUFFICIENT_BALANCE"}"""),
                "sse",
            ).balanceExhausted,
        )
        // Responses 流：error 事件的 code 在顶层。
        assertTrue(
            AgentModelFailure.stream(
                JSONObject("""{"type":"error","code":"INSUFFICIENT_BALANCE","message":"Insufficient balance","param":null}"""),
                "sse",
            ).balanceExhausted,
        )
        assertTrue(
            AgentModelFailure.stream(
                JSONObject("""{"type":"error","code":"INSUFFICIENT_BALANCE","message":"token quota insufficient","param":null}"""),
                "sse",
            ).keyQuotaExhausted,
        )
    }

    @Test
    fun otherDenialsAndLimitsAreNotTreatedAsBalance() {
        val notQuota = listOf(
            AgentModelFailure.http(401, ""),
            AgentModelFailure.http(429, ""),
            AgentModelFailure.http(403, """{"error":{"message":"Access denied","type":"permission_error","code":"ACCESS_DENIED"}}"""),
            // Claude 原生协议只有 permission_error，没有可区分的错误码。
            AgentModelFailure.http(403, """{"type":"error","error":{"type":"permission_error","message":"Insufficient balance"}}"""),
            AgentModelFailure.http(429, """{"error":{"code":429,"message":"Quota exceeded for metric","status":"RESOURCE_EXHAUSTED"}}"""),
            AgentModelFailure.http(429, """{"error":{"code":"usage_limit_reached"}}"""),
            AgentModelFailure.http(500, """{"error":{"code":"do_request_failed"}}"""),
            AgentModelFailure.stream(JSONObject("""{"type":"permission_error","message":"Insufficient balance"}"""), "sse"),
        )
        for (failure in notQuota) {
            assertFalse(failure.balanceExhausted)
            assertFalse(failure.keyQuotaExhausted)
        }
    }

    @Test
    fun retriesAreBoundedAndBackoffIsPerModelRound() {
        val delays = mutableListOf<Long>()
        val retry = AgentModelRetry { _, delay -> delays += delay }
        var calls = 0
        val failure = assertThrows(AgentModelFailure::class.java) {
            complete(retry, provider { _, _ -> calls++; throw SocketTimeoutException("timeout") })
        }
        assertEquals(5, calls)
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L), delays)
        assertTrue(failure.message.orEmpty().contains("已重试 4 次"))
        delays.clear()
        calls = 0
        val result = complete(retry, provider { _, _ ->
            if (calls++ == 0) throw IOException("connection reset")
            response()
        })
        assertEquals(2, result.round)
        assertEquals(listOf(2_000L), delays)
    }

    @Test
    fun cancellationDuringBackoffStopsBeforeAnotherRequest() {
        val controller = AgentRunController()
        var calls = 0
        assertThrows(AgentRunCancelledException::class.java) {
            complete(
                AgentModelRetry { control, _ -> control.cancel() },
                provider { _, _ -> calls++; throw SocketTimeoutException() },
                controller,
            )
        }
        assertEquals(1, calls)
    }

    @Test
    fun callbackFailuresAndHostedToolFailuresDoNotReplayProvider() {
        val noRetry = AgentModelRetry { _, _ -> fail("不应重试") }
        val callbackFailure = IOException("checkpoint write failed")
        val thrown = assertThrows(IOException::class.java) {
            complete(noRetry, provider { _, emit ->
                emit(ProviderEvent.RequestStarted)
                response()
            }, onProviderEvent = { _, _ -> throw callbackFailure })
        }
        assertSame(callbackFailure, thrown)
        assertThrows(AgentModelFailure::class.java) {
            complete(noRetry, provider { _, emit ->
                emit(ProviderEvent.HostedToolStarted("search-1", "web_search"))
                throw SocketTimeoutException()
            })
        }
    }

    @Test
    fun classifiesTransientFailuresWithoutRetryingPermanentFailures() {
        for (status in listOf(408, 429, 500, 502, 503, 504, 529)) {
            assertTrue(AgentModelFailure.http(status, "").retryable)
        }
        for (status in listOf(400, 401, 403, 404)) {
            assertFalse(AgentModelFailure.http(status, "").retryable)
        }
        assertFalse(AgentModelFailure.http(429, """{"error":{"code":"insufficient_quota"}}""").retryable)
        assertNull(AgentModelFailure.transport(SSLHandshakeException("certificate")))
        assertNull(AgentModelFailure.transport(org.json.JSONException("invalid JSON")))
        assertTrue(AgentModelFailure.stream(JSONObject().put("type", "overloaded_error"), "过载").retryable)
        assertFalse(AgentModelFailure.stream(JSONObject().put("type", "authentication_error"), "认证失败").retryable)
        assertFalse(AgentModelFailure.http(503, "secret request text").message.orEmpty().contains("secret"))
    }

    @Test
    fun retryAfterStretchesTheBackoffUpToTheCap() {
        val delays = mutableListOf<Long>()
        val retry = AgentModelRetry { _, delay -> delays += delay }
        var calls = 0
        val result = complete(retry, provider { _, _ ->
            when (calls++) {
                0 -> throw AgentModelFailure.http(429, "", retryAfter = "7")
                1 -> throw AgentModelFailure.http(503, "", retryAfter = "3600")
                else -> response()
            }
        })
        assertEquals(3, result.round)
        assertEquals(listOf(7_000L, AgentModelFailure.MAX_RETRY_AFTER_MS), delays)

        assertEquals(30_000L, AgentModelFailure.parseRetryAfter("Mon, 07 Dec 2026 00:00:30 GMT", nowMs = DEC_7_2026_UTC))
        assertNull(AgentModelFailure.parseRetryAfter("Mon, 07 Dec 2026 00:00:00 GMT", nowMs = DEC_7_2026_UTC + 1))
        assertNull(AgentModelFailure.parseRetryAfter("soon"))
        assertNull(AgentModelFailure.parseRetryAfter("0"))
    }

    @Test
    fun serviceErrorCodesBecomeSpecificReasonsWithoutEchoingServerText() {
        fun service(status: Int, code: String) = AgentModelFailure.http(
            status,
            JSONObject().put("error", JSONObject().put("code", code).put("message", "private-prompt-fixture")).toString(),
        )
        service(503, "get_channel_failed").let {
            assertEquals("MODEL_SERVICE_BUSY", it.code)
            assertTrue(it.retryable)
            assertFalse(it.message.orEmpty().contains("channel"))
        }
        service(502, "do_request_failed").let {
            assertEquals("MODEL_SERVICE_FAILED", it.code)
            assertTrue(it.retryable)
        }
        service(503, "model_not_found").let {
            assertEquals("MODEL_NOT_AVAILABLE", it.code)
            assertFalse(it.retryable)
        }
        service(403, "insufficient_user_quota").let {
            assertEquals("HTTP_403", it.code)
            assertFalse(it.retryable)
            assertTrue(it.balanceExhausted)
            assertTrue(it.message.orEmpty().contains("余额不足"))
        }
        service(400, "sensitive_words_detected").let {
            assertEquals("MODEL_REQUEST_REJECTED", it.code)
            assertFalse(it.retryable)
        }
        for (code in listOf("get_channel_failed", "do_request_failed", "model_not_found", "insufficient_user_quota")) {
            service(503, code).message.orEmpty().let { message ->
                assertFalse(message.contains("private"))
                assertFalse(message.contains(code))
            }
        }
        assertTrue(AgentModelFailure.stream(JSONObject().put("code", "empty_response"), "空响应").retryable)
    }

    @Test
    fun cyberPolicyBlocksAreNamedAndNeverRetried() {
        val expected = "提示词触发服务商 Cyber，当前对话或已被封禁。"
        val bodies = listOf(
            """{"error":{"message":"private-prompt-fixture","type":"invalid_request_error","code":"cyber_policy_violation"}}""",
            """{"error":{"message":"This request has been flagged for potentially high-risk cyber activity.","type":"invalid_request_error"}}""",
        )
        for (status in listOf(400, 403, 503)) {
            for (body in bodies) {
                val failure = AgentModelFailure.http(status, body)
                assertEquals(AgentModelFailure.CYBER_BLOCKED, failure.code)
                assertFalse(failure.retryable)
                assertEquals(expected, failure.message)
            }
        }
        val streamed = AgentModelFailure.stream(JSONObject().put("code", "cyber_policy_violation"), "请求失败")
        assertEquals(AgentModelFailure.CYBER_BLOCKED, streamed.code)
        assertFalse(streamed.retryable)
        assertEquals(expected, streamed.message)

        var calls = 0
        assertThrows(AgentModelFailure::class.java) {
            complete(AgentModelRetry { _, _ -> fail("不应重试") }, provider { _, _ ->
                calls++
                throw AgentModelFailure.http(400, bodies.first())
            })
        }
        assertEquals(1, calls)

        assertFalse(AgentModelFailure.isCyberBlock(JSONObject().put("message", "Rate limit reached for requests").put("code", "rate_limit_exceeded")))
        assertFalse(AgentModelFailure.isCyberBlock(JSONObject().put("message", "Invalid value for 'cyber_mode'.")))
    }

    @Test
    fun midStreamDisconnectsAreRetriedButCertificateFailuresAreNot() {
        assertEquals("MODEL_CONNECTION_FAILED", AgentModelFailure.transport(ProtocolException("unexpected end of stream"))?.code)
        assertNull(AgentModelFailure.transport(ProtocolException("Too many follow-up requests: 21")))
        assertTrue(AgentModelFailure.transport(SSLException("Read error: ssl=0x7b: I/O error during system call, Connection reset by peer"))!!.retryable)
        assertTrue(AgentModelFailure.transport(SSLHandshakeException("handshake").apply { initCause(SocketException("Connection reset")) })!!.retryable)
        assertNull(AgentModelFailure.transport(SSLHandshakeException("bad cert").apply { initCause(CertificateException("expired")) }))
        assertNull(AgentModelFailure.transport(SSLException("trust anchor").apply { initCause(CertificateException("untrusted")) }))
        val dns = AgentModelFailure.transport(UnknownHostException("api.example.invalid"))!!
        assertTrue(dns.retryable)
        assertTrue(dns.message.orEmpty().contains("域名解析失败"))
        assertFalse(dns.message.orEmpty().contains("example.invalid"))
    }

    @Test
    fun retryEventsAndExhaustedFailureKeepTheLastResponseDetails() {
        val events = mutableListOf<AgentEvent>()
        var calls = 0
        val failure = assertThrows(AgentModelFailure::class.java) {
            complete(AgentModelRetry { _, _ -> }, provider { _, _ ->
                calls++
                throw AgentModelFailure.http(503, JSONObject().put("error", JSONObject()
                    .put("code", "get_channel_failed").put("message", "upstream failed on attempt $calls")).toString())
            }, onEvent = events::add)
        }
        val retries = events.filterIsInstance<AgentEvent.ModelRetryScheduled>()
        assertEquals(4, retries.size)
        retries.forEachIndexed { index, event ->
            assertTrue(event.displayMessage.contains("HTTP 503"))
            assertTrue(event.displayMessage.contains("get_channel_failed"))
            assertTrue(event.displayMessage.contains("upstream failed on attempt ${index + 1}"))
            assertFalse(event.toLogLine().contains("upstream failed"))
        }
        assertTrue(failure.displayMessage.contains("upstream failed on attempt 5"))
        assertTrue(failure.displayMessage.contains("已重试 4 次"))
    }

    @Test
    fun balanceAndKeyQuotaFailuresKeepDetailsWithoutSchedulingRetries() {
        val events = mutableListOf<AgentEvent>()
        for ((message, keyQuota) in listOf("Insufficient balance" to false, "token quota insufficient" to true)) {
            val failure = assertThrows(AgentModelFailure::class.java) {
                complete(AgentModelRetry { _, _ -> fail("Quota failure must stop immediately") }, provider { _, _ ->
                    throw AgentModelFailure.http(403, JSONObject().put("error", JSONObject()
                        .put("code", "INSUFFICIENT_BALANCE").put("message", message)).toString())
                }, onEvent = events::add)
            }
            assertEquals(!keyQuota, failure.balanceExhausted)
            assertEquals(keyQuota, failure.keyQuotaExhausted)
            assertTrue(failure.displayMessage.contains(message))
            assertTrue(failure.displayMessage.contains("INSUFFICIENT_BALANCE"))
        }
        assertTrue(events.none { it is AgentEvent.ModelRetryScheduled })
    }

    @Test
    fun hostedToolFailuresKeepDetailsAndBalanceState() {
        val failure = assertThrows(AgentModelFailure::class.java) {
            complete(AgentModelRetry { _, _ -> fail("Hosted tool must not replay") }, provider { _, emit ->
                emit(ProviderEvent.HostedToolStarted("search", "web_search"))
                throw AgentModelFailure.http(403,
                    """{"error":{"code":"INSUFFICIENT_BALANCE","message":"Insufficient balance"}}""")
            })
        }
        assertTrue(failure.balanceExhausted)
        assertFalse(failure.retryable)
        assertTrue(failure.displayMessage.contains("HTTP 403"))
        assertTrue(failure.displayMessage.contains("INSUFFICIENT_BALANCE"))
    }

    @Test
    fun configuredKeyIsRedactedFromRetryAndTerminalDetails() {
        val events = mutableListOf<AgentEvent>()
        val failure = assertThrows(AgentModelFailure::class.java) {
            complete(AgentModelRetry { _, _ -> }, provider { request, _ ->
                throw AgentModelFailure.http(503, JSONObject().put("error", JSONObject()
                    .put("message", "upstream rejected ${request.config.apiKey}")).toString())
            }, onEvent = events::add)
        }
        assertFalse(failure.displayMessage.contains("test-key"))
        events.filterIsInstance<AgentEvent.ModelRetryScheduled>().forEach {
            assertFalse(it.displayMessage.contains("test-key"))
            assertTrue(it.displayMessage.contains("upstream rejected [redacted]"))
        }
    }

    private fun complete(
        retry: AgentModelRetry,
        provider: AgentProviderClient,
        controller: AgentRunController = AgentRunController(),
        onProviderEvent: (Int, ProviderEvent) -> Unit = { _, _ -> },
        onEvent: (AgentEvent) -> Unit = {},
    ) = retry.complete(
        initialRound = 1,
        request = ProviderRequest(
            AgentModelClient.ModelConfig(baseUrl = "https://example.invalid", apiKey = "test-key", model = "test-model", systemPrompt = ""),
            JSONArray(), JSONArray(),
        ),
        provider = provider,
        controller = controller,
        onEvent = onEvent,
        onProviderEvent = onProviderEvent,
        discardAttemptReasoning = {},
    )

    private fun response() = ProviderResponse(JSONObject().put("content", "完成").put("finish_reason", "stop"))

    private companion object {
        /** 2026-12-07T00:00:00Z */
        const val DEC_7_2026_UTC = 1_796_601_600_000L
    }

    private fun provider(action: (ProviderRequest, (ProviderEvent) -> Unit) -> ProviderResponse) =
        object : AgentProviderClient {
            override val id = "test"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
            override fun complete(
                request: ProviderRequest,
                runController: AgentRunController,
                onEvent: (ProviderEvent) -> Unit,
            ) = action(request, onEvent)
        }
}
