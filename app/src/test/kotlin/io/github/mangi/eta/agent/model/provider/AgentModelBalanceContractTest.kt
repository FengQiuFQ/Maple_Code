package io.github.mangi.eta.agent.model.provider

import com.sun.net.httpserver.HttpServer
import io.github.mangi.eta.agent.model.provider.gemini.GeminiInteractionsStream
import io.github.mangi.eta.agent.model.provider.gemini.VertexGenerateContentStream
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.data.model.ProviderTypes
import java.net.InetSocketAddress
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentModelBalanceContractTest {
    @Test
    fun geminiBalanceMarkerWorksForHttpAndStreamErrors() {
        val error = geminiError("private-fixture-message")
        for (failure in failures(403, error)) {
            assertTrue(failure.balanceExhausted)
            assertFalse(failure.keyQuotaExhausted)
            assertFalse(failure.retryable)
            assertFalse(failure.message.orEmpty().contains("private-fixture"))
            assertFalse(failure.message.orEmpty().contains("INSUFFICIENT_BALANCE"))
        }
        assertEquals("HTTP_403", failures(403, error).first().code)
        assertEquals("PROVIDER_STREAM_ERROR", failures(403, error).last().code)
    }

    @Test
    fun geminiKeyPreconsumeFailureRemainsAKeyQuotaFailure() {
        for (failure in failures(403, geminiError("token quota insufficient"))) {
            assertFalse(failure.balanceExhausted)
            assertTrue(failure.keyQuotaExhausted)
            assertFalse(failure.retryable)
        }
    }

    @Test
    fun geminiMarkerCanFollowOtherDetailsAndMalformedEntries() {
        val error = geminiError()
        val marker = error.getJSONArray("details").getJSONObject(0)
        error.put("details", JSONArray().put(JSONObject.NULL).put("ignored")
            .put(JSONObject().put("@type", "type.googleapis.com/google.rpc.RetryInfo"))
            .put(marker))
        failures(403, error).forEach { assertTrue(it.balanceExhausted) }
    }

    @Test
    fun otherErrorInfoTypesDomainsAndReasonsAreNotBalance() {
        val details = listOf(
            errorInfo().put("@type", "type.googleapis.com/google.rpc.QuotaFailure"),
            errorInfo().put("domain", "other.example"),
            errorInfo().put("reason", "ACCESS_DENIED"),
            errorInfo().apply { remove("@type") },
            errorInfo().apply { remove("domain") },
            errorInfo().apply { remove("reason") },
        )
        for (detail in details) {
            val error = geminiError().put("details", JSONArray().put(detail))
            failures(403, error).forEach(::assertNotQuota)
        }
    }

    @Test
    fun missingOrMalformedDetailsDoNotTriggerBalance() {
        for (details in listOf(JSONObject.NULL, "invalid", JSONObject(), JSONArray().put("INSUFFICIENT_BALANCE"))) {
            failures(403, geminiError().put("details", details)).forEach(::assertNotQuota)
        }
        failures(403, geminiError().apply { remove("details") }).forEach(::assertNotQuota)
    }

    @Test
    fun ordinaryPermissionsResourceExhaustionAndServiceFaultsAreNotBalance() {
        val cases = listOf(
            403 to geminiError().apply { remove("details") },
            429 to geminiError().put("code", 429).put("status", "RESOURCE_EXHAUSTED").apply { remove("details") },
            503 to geminiError().put("code", 503).put("status", "UNAVAILABLE").apply { remove("details") },
        )
        for ((status, error) in cases) {
            for (failure in failures(status, error)) {
                assertNotQuota(failure)
                assertEquals(status != 403, failure.retryable)
            }
        }
    }

    @Test
    fun markerDoesNotOverrideOtherRpcCodesOrHttpServiceErrors() {
        failures(429, geminiError().put("code", 429).put("status", "RESOURCE_EXHAUSTED"))
            .forEach(::assertNotQuota)
        failures(403, geminiError().put("status", "UNAUTHENTICATED")).forEach(::assertNotQuota)
        assertNotQuota(AgentModelFailure.http(503, JSONObject().put("error", geminiError()).toString()))
    }

    @Test
    fun claudeBalanceCodeIsRecognizedWithPermissionErrorAndPreservesKeyQuota() {
        for (code in listOf("INSUFFICIENT_BALANCE", "insufficient_balance")) {
            for ((message, keyQuota) in listOf("Insufficient balance" to false, "token quota insufficient" to true)) {
                val error = JSONObject().put("type", "permission_error").put("code", code).put("message", message)
                for (failure in failures(403, error)) {
                    assertEquals(!keyQuota, failure.balanceExhausted)
                    assertEquals(keyQuota, failure.keyQuotaExhausted)
                    assertFalse(failure.retryable)
                }
            }
        }
    }

    @Test
    fun claudePermissionsWithoutMachineMarkerRemainOrdinaryErrors() {
        val error = JSONObject().put("type", "permission_error").put("message", "Insufficient balance")
        failures(403, error).forEach(::assertNotQuota)
        failures(503, JSONObject().put("type", "api_error")).forEach { failure ->
            assertNotQuota(failure)
            assertTrue(failure.retryable)
        }
    }

    @Test
    fun geminiStreamAdaptersKeepBalanceClassificationWithoutCompleting() {
        val error = geminiError()
        val events = mutableListOf<ProviderEvent>()
        val vertex = "data: ${JSONObject().put("error", error)}\n\n"
        val vertexFailure = assertThrows(AgentModelFailure::class.java) {
            VertexGenerateContentStream(events::add).read(vertex.byteInputStream(), AgentRunController())
        }
        assertTrue(vertexFailure.balanceExhausted)
        val interactions = "event: error\ndata: ${JSONObject().put("event_type", "error").put("error", error)}\n\n"
        val interactionFailure = assertThrows(AgentModelFailure::class.java) {
            GeminiInteractionsStream(events::add).read(interactions.byteInputStream(), AgentRunController())
        }
        assertTrue(interactionFailure.balanceExhausted)
        assertFalse(events.any { it is ProviderEvent.Completed })
    }

    @Test
    fun claudeProviderKeepsBalanceClassificationForHttp403AndSseError() {
        val error = JSONObject().put("type", "error").put("error", JSONObject()
            .put("type", "permission_error").put("code", "INSUFFICIENT_BALANCE")
            .put("message", "Insufficient balance"))
        for (streaming in listOf(false, true)) {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.createContext("/") { exchange ->
                exchange.requestBody.use { it.readBytes() }
                val payload = if (streaming) "event: error\ndata: $error\n\n" else error.toString()
                exchange.responseHeaders.set("Content-Type", if (streaming) "text/event-stream" else "application/json")
                val bytes = payload.toByteArray()
                exchange.sendResponseHeaders(if (streaming) 200 else 403, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.start()
            try {
                val request = ProviderRequest(
                    AgentModelClient.ModelConfig(
                        providerType = ProviderTypes.ANTHROPIC,
                        baseUrl = "http://127.0.0.1:${server.address.port}",
                        apiKey = "test-key", model = "claude-test", systemPrompt = "",
                    ),
                    JSONArray().put(JSONObject().put("role", "user").put("content", "hello")),
                    JSONArray(),
                )
                val events = mutableListOf<ProviderEvent>()
                val failure = assertThrows(AgentModelFailure::class.java) {
                    AnthropicMessagesProvider.complete(request, AgentRunController(), events::add)
                }
                assertTrue(failure.balanceExhausted)
                assertFalse(failure.retryable)
                assertFalse(events.any { it is ProviderEvent.Completed })
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun balanceDiagnosticsSurviveModelLoopAndNeverEnterRetryBackoff() {
        val errors = listOf(
            JSONObject().put("code", "INSUFFICIENT_BALANCE").put("type", "insufficient_quota").put("message", "Insufficient balance"),
            JSONObject().put("code", "INSUFFICIENT_BALANCE").put("type", "permission_error").put("message", "Insufficient balance"),
            geminiError(),
        )
        for (error in errors) {
            for (streaming in listOf(false, true)) {
                val events = mutableListOf<AgentEvent>()
                val provider = object : AgentProviderClient {
                    override val id = "balance-contract"
                    override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
                    override fun complete(
                        request: ProviderRequest,
                        runController: AgentRunController,
                        onEvent: (ProviderEvent) -> Unit,
                    ): ProviderResponse = throw if (streaming) {
                        AgentModelFailure.stream(error, "Stream failed")
                    } else {
                        AgentModelFailure.http(403, JSONObject().put("error", error).toString())
                    }
                }
                val failure = assertThrows(AgentModelExecutionException::class.java) {
                    AgentModelClient.complete(
                        config = AgentModelClient.ModelConfig(baseUrl = "https://example.invalid", apiKey = "key", model = "test", systemPrompt = ""),
                        prompt = "hello",
                        toolExecutor = AgentModelClient.ToolExecutor { error("Balance failure must not execute tools") },
                        provider = provider,
                        onEvent = events::add,
                    )
                }
                val classified = failure.cause as AgentModelFailure
                assertTrue(classified.balanceExhausted)
                assertFalse(classified.keyQuotaExhausted)
                assertTrue(failure.message.orEmpty().contains("INSUFFICIENT_BALANCE"))
                assertTrue(failure.message.orEmpty().contains("Insufficient balance"))
                assertTrue(events.none { it is AgentEvent.ModelRetryScheduled })
            }
        }
    }

    private fun geminiError(message: String = "Insufficient balance"): JSONObject = JSONObject()
        .put("code", 403).put("status", "PERMISSION_DENIED").put("message", message)
        .put("details", JSONArray().put(errorInfo()))

    private fun errorInfo(): JSONObject = JSONObject()
        .put("@type", "type.googleapis.com/google.rpc.ErrorInfo")
        .put("reason", "INSUFFICIENT_BALANCE").put("domain", "mapleai.dev")

    private fun failures(status: Int, error: JSONObject): List<AgentModelFailure> = listOf(
        AgentModelFailure.http(status, JSONObject().put("error", error).toString()),
        AgentModelFailure.stream(error, "stream error"),
    )

    private fun assertNotQuota(failure: AgentModelFailure) {
        assertFalse(failure.balanceExhausted)
        assertFalse(failure.keyQuotaExhausted)
    }
}
