package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.share.MapleAppHttpResponse
import java.io.IOException
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleTokenProofFlowTest {
    @Test
    fun realPendingEnvelopeKeepsWaitingAndPasskeyProofCompletesTheOriginalOperation(): Unit = runBlocking {
        Harness().use { harness ->
            val polls = AtomicInteger()
            harness.route(POLL) {
                if (polls.getAndIncrement() == 0) protocol("authorization_pending", 5) else approved()
            }
            harness.start()
            harness.time.advance(5_000)
            harness.time.awaitPause(5_000)
            assertTrue(harness.state.value!!.value is MapleTokenBrowserState.AwaitingApproval)
            harness.time.resume()
            val completion = harness.awaitCompletion()
            harness.joinJobs()

            assertEquals(2, harness.seen(POLL).size)
            assertEquals("proof-1", completion.proof)
            assertEquals(IDENTITY, completion.attempt.identity)
            assertSame(harness.challenge, completion.attempt.challenge)
            assertTrue(harness.updates.any { it.value == MapleTokenBrowserState.Completing })
            val sent = Json.parseToJsonElement(harness.seen(START).single().body).jsonObject
            assertEquals(harness.challenge.operation, sent["operation"])
            assertEquals(setOf("operation"), sent.keys)
            harness.seen(POLL).forEach { request ->
                assertEquals(IDENTITY, request.identity)
                assertEquals("""{"request_id":"$REQUEST_ID"}""", request.body)
            }
            assertTrue(harness.seen(CANCEL).isEmpty())
        }
    }

    @Test
    fun slowDownAddsFiveSecondsAndLaterPendingDoesNotDecreaseTheInterval(): Unit = runBlocking {
        Harness().use { harness ->
            val polls = AtomicInteger()
            harness.route(POLL) {
                when (polls.getAndIncrement()) {
                    0 -> protocol("slow_down", 5)
                    1 -> protocol("authorization_pending", 5)
                    else -> approved()
                }
            }
            harness.start()
            harness.time.advance(5_000)
            harness.time.awaitPause(10_000)
            assertEquals(10L, (harness.state.value!!.value as MapleTokenBrowserState.AwaitingApproval).intervalSeconds)
            harness.time.resume()
            harness.time.awaitPause(10_000)
            assertEquals(10L, (harness.state.value!!.value as MapleTokenBrowserState.AwaitingApproval).intervalSeconds)
            harness.time.resume()
            harness.awaitCompletion()
            harness.joinJobs()
            assertEquals(3, harness.seen(POLL).size)
        }
    }

    @Test
    fun approvedProofIsUsedWithTheOriginalEnsureBytesAndSecurityProofHeader(): Unit = runBlocking {
        MapleAccountServerFixture().use { server ->
            val credentials = MapleCredentials(7, "app-access", "app-session", 0)
            val api = server.api()
            val tokenClient = MapleAppTokenClient(api)
            server.ok("POST", "/api/token/prepare-create", """{"operation":$OPERATION}""")
            server.ok("GET", "/api/verify/methods", """{"methods":[{"method":"passkey","available":true}]}""")
            server.ok("POST", START, grant())
            server.ok("POST", POLL, proof())
            server.ok("POST", "/api/app/token/ensure", """{"id":42,"name":"Maple_Code / Device","group":"default","status":1,"key":"sk-abcdefghijklmnopqrstuvwxyz"}""")
            val prepared = tokenClient.prepare(credentials, REQUEST_BODY)
            var ready: MapleTokenEnsureResult.Ready? = null
            Harness(
                challenge = prepared,
                transport = { request -> api.appRequest(credentials, "POST", request.path, request.body) },
                onComplete = { completion ->
                    ready = tokenClient.ensure(credentials, completion.attempt.challenge.requestBody, completion.proof) as MapleTokenEnsureResult.Ready
                },
            ).use { harness ->
                harness.start()
                harness.time.advance(5_000)
                harness.awaitCompletion()
                harness.joinJobs()

                assertEquals(listOf("passkey"), prepared.methods)
                assertEquals(42L, ready!!.token.id)
                assertEquals(REQUEST_BODY, server.seen("POST", "/api/token/prepare-create").single().body)
                val ensured = server.seen("POST", "/api/app/token/ensure").single()
                assertEquals(REQUEST_BODY, ensured.body)
                assertEquals("proof-1", ensured.securityProof)
                assertEquals("Bearer app-access", ensured.authorization)
                assertEquals("app-session", ensured.sessionId)
                assertEquals(prepared.operation, Json.parseToJsonElement(server.seen("POST", START).single().body).jsonObject["operation"])
                assertTrue(server.seen("POST", "/api/verify").isEmpty())
                assertTrue(server.seen("POST", "/api/app/device/token").isEmpty())
            }
        }
    }

    @Test
    fun browserUrlIsOnlyConsumedOnceForTheCurrentIdentityAndNotOnPollUpdates(): Unit = runBlocking {
        Harness().use { harness ->
            harness.route(POLL) { protocol("authorization_pending", 5) }
            harness.start()
            harness.time.awaitPause(5_000)
            assertNull(harness.flow.takeBrowserUrl(IDENTITY.copy(generation = 2)))
            assertEquals(VERIFICATION_URL, harness.flow.takeBrowserUrl(IDENTITY))
            assertNull(harness.flow.takeBrowserUrl(IDENTITY))
            harness.time.resume()
            harness.time.awaitPause(5_000)
            assertNull(harness.flow.takeBrowserUrl(IDENTITY))
            harness.flow.cancel()
            harness.joinJobs()
            assertNull(harness.flow.takeBrowserUrl(IDENTITY))

            harness.start()
            harness.time.awaitPause(5_000)
            assertEquals(VERIFICATION_URL, harness.flow.takeBrowserUrl(IDENTITY))
            harness.flow.cancel()
            harness.joinJobs()
        }
    }

    @Test
    fun duplicateStartUsesOneRequestAndCancelKeepsTheOriginalIdentity(): Unit = runBlocking {
        Harness().use { harness ->
            harness.start()
            harness.time.awaitPause(5_000)
            harness.start()
            assertEquals(1, harness.seen(START).size)
            harness.flow.cancel()
            harness.joinJobs()

            assertTrue(harness.completed.isEmpty())
            assertTrue(harness.seen(POLL).isEmpty())
            assertEquals(IDENTITY, harness.seen(CANCEL).single().identity)
            assertEquals("""{"request_id":"$REQUEST_ID"}""", harness.seen(CANCEL).single().body)
        }
    }

    @Test
    fun browserDenialStopsPollingAndRetainsAnActionableError(): Unit = runBlocking {
        assertProtocolFailure("access_denied", R.string.maple_account_proof_denied, "本次模型接入验证已被拒绝，请重新发起验证")
    }

    @Test
    fun expiredTokenRequiresFreshApprovalInsteadOfAnotherPoll(): Unit = runBlocking {
        assertProtocolFailure("expired_token", R.string.maple_account_proof_expired, "本次模型接入验证已过期，请重新发起验证")
    }

    @Test
    fun serverCancellationIsNotReportedAsApproval(): Unit = runBlocking {
        assertProtocolFailure("cancelled", R.string.maple_account_proof_cancelled, "本次模型接入验证已取消，可重新发起验证")
    }

    @Test
    fun localDeadlineExpiresBeforeSendingAPoll(): Unit = runBlocking {
        Harness().use { harness ->
            harness.route(START) { success(grant(expires = NOW_SECONDS + 5)) }
            harness.start()
            harness.time.advance(5_000)
            val failure = harness.awaitFailure()
            harness.joinJobs()
            assertEquals(expiredMessage(), failure.error)
            assertTrue(harness.seen(POLL).isEmpty())
            assertTrue(harness.completed.isEmpty())
        }
    }

    @Test
    fun serviceErrorCarryingPendingDataRemainsARealFailure(): Unit = runBlocking {
        Harness().use { harness ->
            harness.route(POLL) {
                MapleAppHttpResponse(503, """{"success":false,"message":"Database unavailable","code":"APP_TOKEN_PROOF_AUTHORIZATION_PENDING","data":{"error":"authorization_pending","interval":5}}""")
            }
            harness.start()
            harness.time.advance(5_000)
            assertEquals("Database unavailable", harness.awaitFailure().error)
            harness.joinJobs()
            assertEquals(1, harness.seen(POLL).size)
            assertTrue(harness.completed.isEmpty())
        }
    }

    @Test
    fun lostPollReplyIsNotBlindlyRetried(): Unit = runBlocking {
        Harness().use { harness ->
            harness.route(POLL) { throw IOException("response lost after the server consumed the proof") }
            harness.start()
            harness.time.advance(5_000)
            harness.awaitFailure()
            harness.joinJobs()
            assertEquals(1, harness.seen(POLL).size)
            assertTrue(harness.completed.isEmpty())
            assertEquals(1, harness.seen(CANCEL).size)
        }
    }

    @Test
    fun browserGrantMustMatchTheExactHttpsAccountOriginPathAndRequestId(): Unit = runBlocking {
        val invalidUrls = listOf(
            "http://account.example/app-token-proof?request_id=$REQUEST_ID",
            "https://elsewhere.example/app-token-proof?request_id=$REQUEST_ID",
            "https://account.example.evil/app-token-proof?request_id=$REQUEST_ID",
            "https://account.example:444/app-token-proof?request_id=$REQUEST_ID",
            "https://user@account.example/app-token-proof?request_id=$REQUEST_ID",
            "https://user:password@account.example/app-token-proof?request_id=$REQUEST_ID",
            "https://account.example/device?request_id=$REQUEST_ID",
            "https://account.example/app-token-proof/?request_id=$REQUEST_ID",
            "https://account.example/app-token-proof?request_id=$SECOND_ID",
            "https://account.example/app-token-proof?request_id=$REQUEST_ID&request_id=$REQUEST_ID",
            "https://account.example/app-token-proof?request_id=$REQUEST_ID&key=unexpected",
            "https://account.example/app-token-proof?request_id=$REQUEST_ID#fragment",
            "javascript:alert(1)",
            "not a URL",
        )
        invalidUrls.forEach { uri ->
            Harness().use { harness ->
                harness.route(START) { success(grant(uri = uri)) }
                harness.start()
                assertEquals("uri=$uri", invalidMessage(), harness.awaitFailure().error)
                harness.joinJobs()
                assertNull(harness.flow.takeBrowserUrl(IDENTITY))
                assertTrue(harness.seen(POLL).isEmpty())
                assertTrue(harness.completed.isEmpty())
            }
        }
    }

    @Test
    fun grantRejectsAnUntrustedPollRouteMalformedIdExpiryAndInterval(): Unit = runBlocking {
        val invalidGrants = listOf(
            grant(pollUri = "https://elsewhere.example/poll"),
            grant(pollUri = "/api/app/token/proof/poll?redirect=elsewhere"),
            grant(id = "short"),
            grant(expires = NOW_SECONDS),
            grant(expires = NOW_SECONDS + 601),
            grant(interval = 0),
            grant(interval = 4),
            grant(interval = 601),
        )
        invalidGrants.forEach { data ->
            Harness().use { harness ->
                harness.route(START) { success(data) }
                harness.start()
                assertEquals(invalidMessage(), harness.awaitFailure().error)
                harness.joinJobs()
                assertTrue(harness.seen(POLL).isEmpty())
                assertTrue(harness.completed.isEmpty())
            }
        }
    }

    @Test
    fun malformedProofScopeMethodExpiryAndTokenAreNotConsumed(): Unit = runBlocking {
        val invalidProofs = listOf(
            proof(scope = "app.device.authorize"),
            proof(scope = "app.token.create.approve"),
            proof(method = "password"),
            proof(method = "oauth"),
            proof(expires = NOW_SECONDS + 5),
            proof(expires = NOW_SECONDS + 601),
            proof(token = ""),
            proof(token = "proof with spaces"),
            proof(token = "x".repeat(16_385)),
        )
        invalidProofs.forEach { data ->
            Harness().use { harness ->
                harness.route(POLL) { success(data) }
                harness.start()
                harness.time.advance(5_000)
                assertEquals(invalidMessage(), harness.awaitFailure().error)
                harness.joinJobs()
                assertEquals(1, harness.seen(POLL).size)
                assertTrue(harness.completed.isEmpty())
            }
        }
    }

    @Test
    fun cancelledLatePollCannotCompleteOrReplaceTheNextAccountAttempt(): Unit = runBlocking {
        Harness().use { harness ->
            val firstEntered = CompletableDeferred<Unit>()
            val releaseFirst = CompletableDeferred<Unit>()
            val startCount = AtomicInteger()
            harness.route(START) {
                success(grant(id = if (startCount.getAndIncrement() == 0) REQUEST_ID else SECOND_ID))
            }
            harness.route(POLL) { seen ->
                if (seen.body.contains(REQUEST_ID)) {
                    withContext(NonCancellable) {
                        firstEntered.complete(Unit)
                        releaseFirst.await()
                    }
                    approved(token = "old-proof")
                } else approved(token = "new-proof")
            }
            try {
                harness.start()
                harness.time.advance(5_000)
                withTimeout(TIMEOUT) { firstEntered.await() }
                harness.flow.cancel()
                val secondIdentity = MapleSessionIdentity(8, 2)
                harness.flow.start(secondIdentity, harness.challenge)
                harness.time.awaitPause(5_000)
                val waiting = harness.state.value!!.value as MapleTokenBrowserState.AwaitingApproval
                assertTrue(waiting.verificationUrl.contains(SECOND_ID))
                releaseFirst.complete(Unit)
                harness.time.resume()
                val completion = harness.awaitCompletion()
                harness.joinJobs()

                assertEquals("new-proof", completion.proof)
                assertEquals(secondIdentity, completion.attempt.identity)
                assertEquals(1, harness.completed.size)
                assertFalse(harness.updates.any { it.value == MapleTokenBrowserState.Completing && it.identity == IDENTITY })
                assertTrue(harness.seen(POLL).first().identity == IDENTITY)
                assertTrue(harness.seen(POLL).last().identity == secondIdentity)
            } finally {
                releaseFirst.complete(Unit)
            }
        }
    }

    @Test
    fun aDifferentOperationScopeOrNoAvailableFactorStopsBeforeStartingTheBridge(): Unit = runBlocking {
        listOf(
            challenge(operation = """{"scope":"app.device.authorize","context":{}}"""),
            challenge(methods = emptyList()),
            challenge(methods = listOf("oauth")),
        ).forEach { challenge ->
            Harness(challenge = challenge).use { harness ->
                harness.start()
                harness.awaitFailure()
                harness.joinJobs()
                assertTrue(harness.seen(START).isEmpty())
                assertTrue(harness.completed.isEmpty())
            }
        }
    }

    private suspend fun assertProtocolFailure(error: String, resource: Int, fallback: String) {
        Harness().use { harness ->
            harness.route(POLL) { protocol(error, 5) }
            harness.start()
            harness.time.advance(5_000)
            assertEquals(AppStrings.get(resource, fallback), harness.awaitFailure().error)
            harness.joinJobs()
            assertEquals(1, harness.seen(POLL).size)
            assertTrue(harness.completed.isEmpty())
            assertEquals(IDENTITY, harness.seen(CANCEL).single().identity)
        }
    }

    private data class Seen(val identity: MapleSessionIdentity, val path: String, val body: String)
    private data class Update(val identity: MapleSessionIdentity, val value: MapleTokenBrowserState, val error: String?)
    private data class Completion(val attempt: MapleTokenProofAttempt, val proof: String)

    private class Harness(
        val challenge: MapleTokenChallenge = challenge(),
        transport: (suspend (Seen) -> MapleAppHttpResponse)? = null,
        onComplete: suspend (Completion) -> Unit = {},
    ) : AutoCloseable {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val time = PollClock()
        val state = MutableStateFlow<Update?>(null)
        val updates: MutableList<Update> = Collections.synchronizedList(mutableListOf())
        val completed: MutableList<Completion> = Collections.synchronizedList(mutableListOf())
        private val completions = Channel<Completion>(Channel.UNLIMITED)
        private val requests: MutableList<Seen> = Collections.synchronizedList(mutableListOf())
        private val routes = ConcurrentHashMap<String, suspend (Seen) -> MapleAppHttpResponse>()
        val flow = MapleTokenProofFlow(
            scope = scope,
            accountUrl = "https://account.example/".toHttpUrl(),
            request = { identity, path, body ->
                val seen = Seen(identity, path, body)
                requests += seen
                transport?.invoke(seen) ?: requireNotNull(routes[path]) { "no route $path" }.invoke(seen)
            },
            update = { attempt, value, error ->
                if (attempt.isCurrent()) {
                    val update = Update(attempt.identity, value, error)
                    updates += update
                    state.value = update
                }
            },
            complete = { attempt, proof ->
                if (attempt.isCurrent()) {
                    val completion = Completion(attempt, proof)
                    onComplete(completion)
                    completed += completion
                    completions.send(completion)
                }
            },
            clock = { time.now },
            pause = time::pause,
        )

        init {
            route(START) { success(grant()) }
            route(CANCEL) { success("{}") }
            route(POLL) { approved() }
        }

        fun route(path: String, handler: suspend (Seen) -> MapleAppHttpResponse) {
            routes[path] = handler
        }

        fun start() = flow.start(IDENTITY, challenge)
        fun seen(path: String): List<Seen> = synchronized(requests) { requests.filter { it.path == path } }
        suspend fun awaitCompletion(): Completion = withTimeout(TIMEOUT) { completions.receive() }
        suspend fun awaitFailure(): Update = withTimeout(TIMEOUT) {
            requireNotNull(state.first { it != null && it.value == MapleTokenBrowserState.Idle && it.error != null })
        }
        suspend fun joinJobs() {
            withTimeout(TIMEOUT) { scope.coroutineContext[Job]!!.children.toList().forEach { it.join() } }
        }
        override fun close() {
            flow.cancel()
            scope.cancel()
        }
    }

    /** 每次等待由测试显式推进，既能断言轮询间隔也能阻止不受控循环。 */
    private class PollClock {
        @Volatile var now = NOW_SECONDS * 1_000
        private val waits = Channel<Long>(Channel.UNLIMITED)
        private val releases = Channel<Unit>(Channel.UNLIMITED)

        suspend fun pause(millis: Long) {
            waits.send(millis)
            releases.receive()
            now += millis
        }

        suspend fun awaitPause(expected: Long) {
            assertEquals(expected, withTimeout(TIMEOUT) { waits.receive() })
        }

        fun resume() {
            check(releases.trySend(Unit).isSuccess)
        }

        suspend fun advance(expected: Long) {
            awaitPause(expected)
            resume()
        }
    }

    private companion object {
        const val TIMEOUT = 10_000L
        const val START = "/api/app/token/proof/start"
        const val POLL = "/api/app/token/proof/poll"
        const val CANCEL = "/api/app/token/proof/cancel"
        const val NOW_SECONDS = 1_800_000_000L
        val IDENTITY = MapleSessionIdentity(7, 1)
        val REQUEST_ID = "a".repeat(43)
        val SECOND_ID = "b".repeat(43)
        val VERIFICATION_URL = "https://account.example/app-token-proof?request_id=$REQUEST_ID"
        const val REQUEST_BODY = """{ "device_id" : "device-1", "name": "Maple_Code / Device", "group" : "default" }"""
        const val OPERATION = """{"scope":"token.create","context":{"action":"create","digest":"digest-1","preference_version":1,"token_ids":[],"credential_versions":[]}}"""

        fun challenge(methods: List<String> = listOf("passkey"), operation: String = OPERATION) = MapleTokenChallenge(
            REQUEST_BODY, Json.parseToJsonElement(operation).jsonObject, methods, false,
        )

        fun grant(
            id: String = REQUEST_ID,
            uri: String = "https://account.example/app-token-proof?request_id=$id",
            pollUri: String = POLL,
            expires: Long = NOW_SECONDS + 600,
            interval: Long = 5,
        ): String = buildJsonObject {
            put("request_id", id)
            put("verification_uri", uri)
            put("poll_uri", pollUri)
            put("expires_at", expires)
            put("interval", interval)
        }.toString()

        fun proof(
            token: String = "proof-1",
            scope: String = "token.create",
            method: String = "passkey",
            expires: Long = NOW_SECONDS + 60,
        ): String = buildJsonObject {
            put("proof_token", token)
            put("scope", scope)
            put("method", method)
            put("expires_at", expires)
        }.toString()

        fun approved(token: String = "proof-1") = success(proof(token = token))
        fun success(data: String) = MapleAppHttpResponse(200, """{"success":true,"message":"","data":$data}""")
        fun protocol(error: String, interval: Long) = MapleAppHttpResponse(
            200, """{"success":false,"message":"","code":"APP_TOKEN_PROOF_${error.uppercase()}","data":{"error":"$error","interval":$interval}}""",
        )
        fun expiredMessage() = AppStrings.get(R.string.maple_account_proof_expired, "本次模型接入验证已过期，请重新发起验证")
        fun invalidMessage() = AppStrings.get(R.string.maple_account_proof_invalid, "%s 返回的模型接入验证信息不完整", MapleBrand.SERVICE_NAME)
    }
}
