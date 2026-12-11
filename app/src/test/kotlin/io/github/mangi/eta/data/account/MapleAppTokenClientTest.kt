package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapleAppTokenClientTest {
    private val credentials = MapleCredentials(7, "at-1", "sid-1", 0)

    @Test
    fun ensureUsesTheAppBindingAndReturnsItsUsableKey() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", ENSURE, TOKEN)
            val result = MapleAppTokenClient(server.api()).ensure(credentials, REQUEST_BODY) as MapleTokenEnsureResult.Ready

            assertEquals(42L, result.token.id)
            assertEquals("sk-abcdefghijklmnopqrstuvwxyz", result.token.plainKey)
            assertEquals(REQUEST_BODY, server.seen("POST", ENSURE).single().body)
            assertTrue(server.seen("GET", "/api/token/search").isEmpty())
            assertTrue(server.seen("POST", "/api/token/42/key").isEmpty())
        }
    }

    @Test
    fun proofChallengePreservesTheExactEnsureBytesAndAvailableFactors() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", ENSURE) { Reply(403, """{"success":false,"code":"SECURITY_PROOF_REQUIRED"}""") }
            prepareRoutes(server)
            val client = MapleAppTokenClient(server.api())

            assertEquals(MapleTokenEnsureResult.ProofRequired, client.ensure(credentials, REQUEST_BODY))
            val challenge = client.prepare(credentials, REQUEST_BODY)

            assertEquals(REQUEST_BODY, challenge.requestBody)
            assertEquals(REQUEST_BODY, server.seen("POST", PREPARE).single().body)
            assertEquals(listOf("password", "2fa", "passkey"), challenge.methods)
            assertEquals("token.create", challenge.operation["scope"]!!.jsonPrimitive.content)
            assertEquals("token.create", server.seen("GET", METHODS).single().query["scope"])
        }
    }

    @Test
    fun twoFactorProofBindsThePreparedContextAndIsSentToEnsure() = runBlocking {
        MapleAccountServerFixture().use { server ->
            prepareRoutes(server)
            server.ok("POST", "/api/verify", """{"proof_token":"proof-1","expires_at":4102444800,"scope":"token.create"}""")
            server.ok("POST", ENSURE, TOKEN)
            val client = MapleAppTokenClient(server.api())
            val challenge = client.prepare(credentials, REQUEST_BODY)
            val proof = client.verify(credentials, challenge, "2fa", "123456")
            client.ensure(credentials, challenge.requestBody, proof)

            val body = Json.parseToJsonElement(server.seen("POST", "/api/verify").single().body).jsonObject
            assertEquals("2fa", body["method"]!!.jsonPrimitive.content)
            assertEquals("123456", body["code"]!!.jsonPrimitive.content)
            assertEquals(challenge.operation["scope"], body["scope"])
            assertEquals(challenge.operation["context"], body["context"])
            assertEquals("proof-1", server.seen("POST", ENSURE).single().securityProof)
            assertEquals(REQUEST_BODY, server.seen("POST", ENSURE).single().body)
        }
    }

    @Test
    fun encryptedPasswordVerificationNeverSendsThePlainPassword() = runBlocking {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n${Base64.getEncoder().encodeToString(pair.public.encoded)}\n-----END PUBLIC KEY-----"
        MapleAccountServerFixture().use { server ->
            prepareRoutes(server, encrypted = true)
            server.ok("GET", "/api/user/login/encryption-key", """{"enabled":true,"kid":"k1","public_key":${JsonPrimitive(pem)}}""")
            server.ok("POST", "/api/verify", """{"proof_token":"proof-1","expires_at":4102444800,"scope":"token.create"}""")
            val client = MapleAppTokenClient(server.api())

            assertEquals("proof-1", client.verify(credentials, client.prepare(credentials, REQUEST_BODY), "password", "secret-value"))

            val sent = server.seen("POST", "/api/verify").single().body
            val body = Json.parseToJsonElement(sent).jsonObject
            assertFalse(body.containsKey("password"))
            assertEquals("k1", body["encryption_key_id"]!!.jsonPrimitive.content)
            assertTrue(body["password_encrypted"]!!.jsonPrimitive.content.startsWith("v2."))
            assertFalse(sent.contains("secret-value"))
        }
    }

    @Test
    fun missingEncryptionKeyStopsBeforePostingThePassword() = runBlocking {
        MapleAccountServerFixture().use { server ->
            prepareRoutes(server, encrypted = true)
            val client = MapleAppTokenClient(server.api())
            val failure = failure { client.verify(credentials, client.prepare(credentials, REQUEST_BODY), "password", "secret") }

            assertEquals(MapleAccountMessages.loginEncryption(), failure.message)
            assertTrue(server.seen("POST", "/api/verify").isEmpty())
        }
    }

    @Test
    fun verificationRejectsFactorsOutsideThePreparedScopeAndAvailability() = runBlocking {
        MapleAccountServerFixture().use { server ->
            prepareRoutes(server)
            val client = MapleAppTokenClient(server.api())
            val challenge = client.prepare(credentials, REQUEST_BODY)

            failure { client.verify(credentials, challenge, "passkey", "value") }
            assertTrue(server.seen("POST", "/api/verify").isEmpty())
        }
    }

    @Test
    fun passkeyOnlyAccountCanPrepareForBrowserVerificationWithoutAPassword() = runBlocking {
        MapleAccountServerFixture().use { server ->
            prepareRoutes(server)
            server.ok("GET", METHODS, """{"methods":[{"method":"password","available":false},{"method":"2fa","available":false},{"method":"passkey","available":true}]}""")
            val client = MapleAppTokenClient(server.api())
            val challenge = client.prepare(credentials, REQUEST_BODY)

            assertEquals(listOf("passkey"), challenge.methods)
            assertEquals(REQUEST_BODY, challenge.requestBody)
            failure { client.verify(credentials, challenge, "password", "value") }
            failure { client.verify(credentials, challenge, "passkey", "value") }
            assertTrue(server.seen("POST", "/api/verify").isEmpty())
        }
    }

    @Test
    fun prepareRejectsADifferentOperationScope() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", PREPARE, """{"operation":{"scope":"app.device.authorize","context":{}}}""")

            val failure = failure { MapleAppTokenClient(server.api()).prepare(credentials, REQUEST_BODY) }

            assertEquals(MapleFailureKind.Server, failure.kind)
            assertTrue(server.seen("GET", METHODS).isEmpty())
        }
    }

    @Test
    fun maskedEnsureKeyAndFailedProofAreNotAcceptedAsSuccess() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", ENSURE, TOKEN.replace("abcdefghijklmnopqrstuvwxyz", "abcd****wxyz"))
            prepareRoutes(server)
            server.on("POST", "/api/verify") { MapleAccountServerFixture.rejected("Incorrect verification code") }
            val client = MapleAppTokenClient(server.api())

            assertEquals(MapleAccountMessages.keyUnusable(), failure { client.ensure(credentials, REQUEST_BODY) }.message)
            assertEquals("Incorrect verification code", failure { client.verify(credentials, client.prepare(credentials, REQUEST_BODY), "2fa", "000000") }.message)
        }
    }

    private fun prepareRoutes(server: MapleAccountServerFixture, encrypted: Boolean = false) {
        server.ok("POST", PREPARE, """{"state":{"required":true},"operation":{"scope":"token.create","context":{"action":"create","digest":"digest-1","preference_version":1,"token_ids":[],"credential_versions":[]}}}""")
        server.ok("GET", METHODS, """{"scope":"token.create","methods":[{"method":"password","available":true},{"method":"2fa","available":true},{"method":"passkey","available":true},{"method":"oauth","available":false}],"password_encryption_enabled":$encrypted}""")
    }

    private suspend fun failure(block: suspend () -> Unit): MapleApiException {
        try {
            block()
        } catch (failure: MapleApiException) {
            return failure
        }
        fail("expected MapleApiException")
        throw AssertionError()
    }

    private companion object {
        const val ENSURE = "/api/app/token/ensure"
        const val PREPARE = "/api/token/prepare-create"
        const val METHODS = "/api/verify/methods"
        const val REQUEST_BODY = """{ "device_id":"device-1", "name":"Maple_Code / Pixel", "group":"auto" }"""
        const val TOKEN = """{"id":42,"name":"Maple_Code / Pixel","group":"auto","status":1,"expired_time":-1,"key":"sk-abcdefghijklmnopqrstuvwxyz","created":false}"""
    }
}
