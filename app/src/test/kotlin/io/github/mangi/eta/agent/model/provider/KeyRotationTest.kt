package io.github.mangi.eta.agent.model.provider

import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.data.model.ProviderKeyHealth
import io.github.mangi.eta.data.model.ProviderKeyStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KeyRotationTest {
    private fun failure(code: String, retryable: Boolean) = AgentModelFailure(code, retryable, "reason $code")

    @Test
    fun authQuotaAndRateLimitRotate() {
        assertEquals(
            KeyRotationPolicy.Decision.Rotate(ProviderKeyStatus.FAILING, "reason HTTP_401"),
            KeyRotationPolicy.classify(failure("HTTP_401", false)),
        )
        assertEquals(
            ProviderKeyStatus.FAILING,
            (KeyRotationPolicy.classify(failure("PROVIDER_AUTH_FAILED", false)) as KeyRotationPolicy.Decision.Rotate).status,
        )
        assertEquals(
            ProviderKeyStatus.FAILING,
            (KeyRotationPolicy.classify(failure("HTTP_429", true)) as KeyRotationPolicy.Decision.Rotate).status,
        )
        assertEquals(
            ProviderKeyStatus.EXHAUSTED,
            (KeyRotationPolicy.classify(failure("HTTP_429", false)) as KeyRotationPolicy.Decision.Rotate).status,
        )
        assertEquals(
            ProviderKeyStatus.EXHAUSTED,
            (KeyRotationPolicy.classify(failure("HTTP_402", false)) as KeyRotationPolicy.Decision.Rotate).status,
        )
    }

    @Test
    fun quotaExhaustedKeysCoolDownAsExhausted() {
        val keyQuota = AgentModelFailure.http(
            403,
            """{"error":{"message":"token quota insufficient","type":"insufficient_quota","code":"INSUFFICIENT_BALANCE"}}""",
        )
        assertEquals(
            ProviderKeyStatus.EXHAUSTED,
            (KeyRotationPolicy.classify(keyQuota) as KeyRotationPolicy.Decision.Rotate).status,
        )
        val accessDenied = AgentModelFailure.http(403, """{"error":{"code":"ACCESS_DENIED","type":"permission_error"}}""")
        assertEquals(
            ProviderKeyStatus.FAILING,
            (KeyRotationPolicy.classify(accessDenied) as KeyRotationPolicy.Decision.Rotate).status,
        )
    }

    @Test
    fun cyberAndUnrelatedFailuresStop() {
        assertEquals(KeyRotationPolicy.Decision.Stop, KeyRotationPolicy.classify(failure(AgentModelFailure.CYBER_BLOCKED, false)))
        assertEquals(KeyRotationPolicy.Decision.Stop, KeyRotationPolicy.classify(failure("CONTEXT_OVERFLOW", false)))
        assertEquals(KeyRotationPolicy.Decision.Stop, KeyRotationPolicy.classify(failure("HTTP_500", true)))
    }

    @Test
    fun orderPutsCoolingKeysLastAndDropsDuplicates() {
        val now = 10_000_000L
        val health = mapOf(
            "a" to ProviderKeyHealth(ProviderKeyStatus.EXHAUSTED, "", now - 1_000),
            "c" to ProviderKeyHealth(ProviderKeyStatus.FAILING, "", now - KeyRotationPolicy.FAILING_COOLDOWN_MS - 1),
        )
        val order = KeyRotationPolicy.order("a", listOf("b", " a ", "c", ""), health::get, now)
        assertEquals(listOf("b", "c", "a"), order)
    }

    @Test
    fun rotatesToNextKeyOnAuthFailure() {
        val used = mutableListOf<String>()
        val failures = mutableListOf<Pair<String, ProviderKeyStatus>>()
        val successes = mutableListOf<String>()
        val client = KeyRotatingProviderClient(
            delegate = FakeProvider { key ->
                used += key
                if (key == "bad") throw failure("HTTP_401", false)
            },
            keys = listOf("bad", "good"),
            onSuccess = { successes += it },
            onFailure = { key, status, _ -> failures += key to status },
        )
        client.complete(request(), AgentRunController())
        assertEquals(listOf("bad", "good"), used)
        assertEquals(listOf("bad" to ProviderKeyStatus.FAILING), failures)
        assertEquals(listOf("good"), successes)
    }

    @Test
    fun cyberBlockIsNeverRotatedOrRetried() {
        val used = mutableListOf<String>()
        val blocked = failure(AgentModelFailure.CYBER_BLOCKED, false)
        val client = KeyRotatingProviderClient(
            delegate = FakeProvider { key ->
                used += key
                throw blocked
            },
            keys = listOf("k1", "k2"),
            onSuccess = {},
            onFailure = { _, _, _ -> fail("cyber must not mark keys") },
        )
        try {
            client.complete(request(), AgentRunController())
            fail("expected failure")
        } catch (thrown: AgentModelFailure) {
            assertSame(blocked, thrown)
        }
        assertEquals(listOf("k1"), used)
    }

    @Test
    fun lastKeyFailureIsRethrown() {
        val client = KeyRotatingProviderClient(
            delegate = FakeProvider { throw failure("HTTP_429", true) },
            keys = listOf("k1", "k2"),
            onSuccess = {},
            onFailure = { _, _, _ -> },
        )
        try {
            client.complete(request(), AgentRunController())
            fail("expected failure")
        } catch (thrown: AgentModelFailure) {
            assertEquals("HTTP_429", thrown.code)
            assertTrue(thrown.retryable)
        }
    }

    @Test
    fun alternateKeyIsRemovedFromTheReturnedErrorDetails() {
        val client = KeyRotatingProviderClient(
            delegate = FakeProvider { key ->
                throw AgentModelFailure.http(401, JSONObject().put("error", JSONObject()
                    .put("code", "invalid_api_key").put("message", "credential rejected: $key")).toString())
            },
            keys = listOf("PRIMARY_FIXTURE", "ALTERNATE_FIXTURE"),
            onSuccess = {},
            onFailure = { _, _, _ -> },
        )
        try {
            client.complete(request(), AgentRunController())
            fail("expected failure")
        } catch (failure: AgentModelFailure) {
            assertTrue(failure.displayMessage.contains("credential rejected: [redacted]"))
            assertFalse(failure.displayMessage.contains("ALTERNATE_FIXTURE"))
            assertTrue(failure.displayMessage.contains("invalid_api_key"))
        }
    }

    private fun request() = ProviderRequest(
        config = AgentModelClient.ModelConfig(providerId = "p", baseUrl = "https://example.invalid", apiKey = "", model = "m", systemPrompt = ""),
        messages = JSONArray(),
        tools = JSONArray(),
    )

    private class FakeProvider(private val onKey: (String) -> Unit) : AgentProviderClient {
        override val id: String = "fake"
        override val capabilities = ProviderCapabilities(
            endpoint = EndpointKind.CHAT_COMPLETIONS,
            streamingText = true,
            streamingToolCalls = true,
            imageInput = false,
            toolResultImages = false,
            strictTools = false,
            parallelToolCalls = false,
        )

        override fun complete(
            request: ProviderRequest,
            runController: AgentRunController,
            onEvent: (ProviderEvent) -> Unit,
        ): ProviderResponse {
            onKey(request.config.apiKey)
            return ProviderResponse(JSONObject().put("role", "assistant").put("content", "ok"))
        }
    }
}
