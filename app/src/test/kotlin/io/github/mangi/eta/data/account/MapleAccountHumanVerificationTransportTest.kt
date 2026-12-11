package io.github.mangi.eta.data.account

import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapleAccountHumanVerificationTransportTest {
    private val tokens = MapleHumanVerificationTokens("turnstile-proof", "cap-proof")
    private val credentials = MapleCredentials(userId = 7, accessToken = "at-1", sessionId = "sid-1", accessExpiresAt = 0)
    private val registration = MapleRegisterRequest("maple", "secret", "m@example.com", "123456")

    @Test
    fun checkInSendsItsProofWithTheAccountSessionOnlyOnTheFinalPost() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/checkin", """{"quota_awarded":50}""")
            server.ok("GET", "/api/user/checkin", """{"stats":{"checked_in_today":true}}""")
            val api = server.api()
            assertEquals(50L, api.checkIn(credentials, tokens))
            val seen = server.seen("POST", "/api/user/checkin").single()
            assertProofHeaders(seen)
            assertEquals("Bearer at-1", seen.authorization)
            assertEquals("sid-1", seen.sessionId)
            assertEquals("7", seen.userId)
            api.checkInStatus(credentials, "2026-12")
            assertNoProof(server.seen("GET", "/api/user/checkin").single())
        }
    }

    @Test
    fun checkInDeviceProofIsExclusiveAndNeverAutomaticallyReplayed() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/checkin") {
                MapleAccountServerFixture.Reply(503, """{"success":false,"code":"HUMAN_CHECK_UNAVAILABLE"}""")
            }
            expectApiFailure {
                server.api().checkIn(credentials, MapleHumanVerificationTokens(attestationToken = "device-checkin"))
            }
            val seen = server.requests.single()
            assertEquals("device-checkin", seen.attestationToken)
            assertNull(seen.turnstileToken)
            assertNull(seen.capToken)
            assertTrue(seen.query.isEmpty())
            assertFalse(seen.body.contains("device-checkin"))
        }
    }

    @Test
    fun loginSendsProofOnlyInDedicatedHeadersAndDoesNotRetainIt() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", MapleAccountServerFixture.signed("at-1"))
            server.ok("GET", "/api/status", MapleAccountServerFixture.STATUS)
            server.ok("GET", "/api/user/self", MapleAccountServerFixture.USER)
            val api = server.api()

            api.login("maple", "secret", encryptPassword = false, humanVerification = tokens)
            assertProofHeaders(server.seen("POST", "/api/user/login").single())
            api.status()
            api.self(credentials)

            assertNoProof(server.seen("GET", "/api/status").single())
            assertNoProof(server.seen("GET", "/api/user/self").single())
        }
    }

    @Test
    fun registrationSendsProofOnlyInDedicatedHeaders() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/register", "null")
            server.api().register(registration, tokens)

            assertProofHeaders(server.seen("POST", "/api/user/register").single())
        }
    }

    @Test
    fun verificationCodeSendsProofOnlyInDedicatedHeadersAndPreservesEmailQuery() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/verification", "null")
            server.api().sendVerificationCode("m@example.com", tokens)

            val seen = server.seen("GET", "/api/verification").single()
            assertProofHeaders(seen)
            assertEquals(mapOf("email" to "m@example.com"), seen.query)
        }
    }

    @Test
    fun oauthStateSendsProofOnceAndCallbackExchangeNeverReceivesIt() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
            server.ok("GET", "/api/oauth/github", MapleAccountServerFixture.signed("at-1"))
            val api = server.api()

            assertEquals("flow-1" to 4_102_444_800L, api.oauthState("github", tokens))
            val state = server.seen("POST", "/api/oauth/state").single()
            assertProofHeaders(state)
            val body = Json.parseToJsonElement(state.body).jsonObject
            assertEquals(setOf("provider", "intent"), body.keys)
            assertEquals("github", body["provider"]!!.jsonPrimitive.content)
            assertEquals("login", body["intent"]!!.jsonPrimitive.content)
            assertNull(state.authorization)
            assertNull(state.sessionId)

            api.oauthLogin("github", mapOf("code" to "code-1", "state" to "flow-1"))

            val exchange = server.seen("GET", "/api/oauth/github").single()
            assertNoProof(exchange)
            assertEquals(mapOf("code" to "code-1", "state" to "flow-1"), exchange.query)
            assertEquals(1, server.seen("POST", "/api/oauth/state").size)
        }
    }

    @Test
    fun existingCallsWithoutProofAndEmptyOptionalTokensDoNotSendHeaders() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", MapleAccountServerFixture.signed("at-1"))
            server.ok("POST", "/api/user/register", "null")
            server.ok("GET", "/api/verification", "null")
            server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
            val api = server.api()

            api.login("maple", "secret", encryptPassword = false)
            api.register(registration)
            api.sendVerificationCode("m@example.com")
            api.login("maple", "secret", encryptPassword = false, humanVerification = MapleHumanVerificationTokens())
            api.oauthState("github")

            assertEquals(5, server.requests.size)
            server.requests.forEach(::assertNoProof)
        }
    }

    @Test
    fun singleEnabledProviderSendsOnlyItsOwnHeader() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/verification", "null")
            val api = server.api()
            api.sendVerificationCode("m@example.com", MapleHumanVerificationTokens(turnstileToken = "turnstile-proof"))
            api.sendVerificationCode("m@example.com", MapleHumanVerificationTokens(capToken = "cap-proof"))

            val seen = server.seen("GET", "/api/verification")
            assertEquals("turnstile-proof", seen[0].turnstileToken)
            assertNull(seen[0].capToken)
            assertNull(seen[1].turnstileToken)
            assertEquals("cap-proof", seen[1].capToken)
        }
    }

    @Test
    fun encryptedLoginKeyFetchNeverReceivesHumanProof() = runBlocking {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder().encodeToString(keyPair.public.encoded) + "\n-----END PUBLIC KEY-----"
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/user/login/encryption-key", """{"enabled":true,"kid":"k1","public_key":${JsonPrimitive(pem)}}""")
            server.ok("POST", "/api/user/login", MapleAccountServerFixture.signed("at-1"))

            server.api().login("maple", "secret", encryptPassword = true, humanVerification = tokens)

            assertNoProof(server.seen("GET", "/api/user/login/encryption-key").single())
            val login = server.seen("POST", "/api/user/login").single()
            assertProofHeaders(login)
            assertFalse(login.body.contains("\"password\""))
            assertFalse(login.body.contains("secret"))
        }
    }

    @Test
    fun rejectedOperationsDoNotReplayConsumedProof() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/login") { MapleAccountServerFixture.rejected("check failed") }
            server.on("POST", "/api/user/register") { MapleAccountServerFixture.rejected("check failed") }
            server.on("GET", "/api/verification") { MapleAccountServerFixture.rejected("check failed") }
            server.on("POST", "/api/oauth/state") { MapleAccountServerFixture.rejected("check failed") }
            val api = server.api()

            expectApiFailure { api.login("maple", "secret", encryptPassword = false, humanVerification = tokens) }
            expectApiFailure { api.register(registration, tokens) }
            expectApiFailure { api.sendVerificationCode("m@example.com", tokens) }
            expectApiFailure { api.oauthState("github", tokens) }

            assertEquals(1, server.seen("POST", "/api/user/login").size)
            assertEquals(1, server.seen("POST", "/api/user/register").size)
            assertEquals(1, server.seen("GET", "/api/verification").size)
            assertEquals(1, server.seen("POST", "/api/oauth/state").size)
            server.requests.forEach(::assertProofHeaders)
        }
    }

    @Test
    fun unavailableOAuthStateDoesNotRetryTheOneUseProof() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/oauth/state") {
                MapleAccountServerFixture.Reply(503, """{"success":false,"message":"Verification service unavailable"}""")
            }

            expectApiFailure { server.api().oauthState("github", tokens) }

            assertProofHeaders(server.seen("POST", "/api/oauth/state").single())
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun deviceProofUsesOnlyItsDedicatedHeaderOnTheFourGatedActions() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", MapleAccountServerFixture.signed("at-1"))
            server.ok("POST", "/api/user/register", "null")
            server.ok("GET", "/api/verification", "null")
            server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
            server.ok("GET", "/api/oauth/github", MapleAccountServerFixture.signed("at-1"))
            server.ok("GET", "/api/status", MapleAccountServerFixture.STATUS)
            server.ok("GET", "/api/user/self", MapleAccountServerFixture.USER)
            val api = server.api()
            val device = MapleHumanVerificationTokens(attestationToken = "single-device-proof")
            api.login("maple", "secret", encryptPassword = false, humanVerification = device)
            api.register(registration, device)
            api.sendVerificationCode("m@example.com", device)
            api.oauthState("github", device)
            api.oauthLogin("github", mapOf("code" to "code-1", "state" to "flow-1"))
            api.status()
            api.self(credentials)

            server.requests.take(4).forEach { seen ->
                assertEquals(device.attestationToken, seen.attestationToken)
                assertNull(seen.turnstileToken)
                assertNull(seen.capToken)
                assertFalse(seen.body.contains(device.attestationToken))
                assertFalse(seen.query.toString().contains(device.attestationToken))
            }
            server.requests.drop(4).forEach(::assertNoProof)
        }
    }

    @Test
    fun rejectedDeviceProofIsNeverAutomaticallyReplayed() = runBlocking {
        MapleAccountServerFixture().use { server ->
            val paths = listOf("POST" to "/api/user/login", "POST" to "/api/user/register",
                "GET" to "/api/verification", "POST" to "/api/oauth/state")
            paths.forEach { (method, path) -> server.on(method, path) {
                MapleAccountServerFixture.Reply(503, """{"success":false,"message":"Verification unavailable"}""")
            } }
            val api = server.api()
            val device = MapleHumanVerificationTokens(attestationToken = "one-use-proof")
            expectApiFailure { api.login("maple", "secret", encryptPassword = false, humanVerification = device) }
            expectApiFailure { api.register(registration, device) }
            expectApiFailure { api.sendVerificationCode("m@example.com", device) }
            expectApiFailure { api.oauthState("github", device) }
            paths.forEach { (method, path) ->
                assertEquals(device.attestationToken, server.seen(method, path).single().attestationToken)
            }
            assertEquals(4, server.requests.size)
        }
    }

    private fun assertProofHeaders(seen: MapleAccountServerFixture.Seen) {
        assertEquals(tokens.turnstileToken, seen.turnstileToken)
        assertEquals(tokens.capToken, seen.capToken)
        assertNull(seen.attestationToken)
        assertFalse(seen.body.contains(tokens.turnstileToken))
        assertFalse(seen.body.contains(tokens.capToken))
        assertFalse(seen.query.toString().contains(tokens.turnstileToken))
        assertFalse(seen.query.toString().contains(tokens.capToken))
    }

    private fun assertNoProof(seen: MapleAccountServerFixture.Seen) {
        assertNull(seen.turnstileToken)
        assertNull(seen.capToken)
        assertNull(seen.attestationToken)
    }

    private suspend fun expectApiFailure(action: suspend () -> Unit) {
        try {
            action()
            fail("expected MapleApiException")
        } catch (_: MapleApiException) {
            // A failed operation consumes its proof; the transport sends it once.
        }
    }
}
