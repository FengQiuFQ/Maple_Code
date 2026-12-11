package io.github.mangi.eta.data.account

import java.util.Base64
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class MapleDeviceAttestationTest {
    @Test fun exchangesOneFreshChallengeAndSignsTheExactTranscript() = runBlocking {
        MapleAccountServerFixture().use { server ->
            replies(server)
            var signingCalls = 0
            val client = MapleDeviceAttestation(server.api(), signer = { bytes, message ->
                signingCalls++
                assertArrayEquals(ByteArray(32) { 7 }, bytes)
                assertEquals("maple-code-attestation-v1\n$ID\nlogin\n$NONCE\n$CHALLENGE", message.toString(Charsets.UTF_8))
                material
            }, clock = { NOW }, nonceFactory = { NONCE })

            assertEquals(MapleHumanVerificationTokens(attestationToken = TOKEN), client.verify(MapleHumanVerificationScope.Login))
            assertEquals(1, signingCalls)
            val challenge = server.seen("POST", CHALLENGE_PATH).single()
            assertEquals(setOf("version", "scope", "client_nonce"), Json.parseToJsonElement(challenge.body).jsonObject.keys)
            val verify = server.seen("POST", VERIFY_PATH).single()
            val body = Json.parseToJsonElement(verify.body).jsonObject
            assertEquals(setOf("version", "challenge_id", "scope", "client_nonce", "certificate_chain", "signature"), body.keys)
            assertEquals(ID, body["challenge_id"]!!.jsonPrimitive.content)
            assertNull(challenge.authorization)
            assertNull(verify.authorization)
            assertNull(challenge.cookie)
            assertNull(verify.cookie)
        }
    }

    @Test fun rejectedEvidenceReturnsNoProofAndIsNotRetried() = runBlocking {
        MapleAccountServerFixture().use { server ->
            replies(server)
            server.on("POST", VERIFY_PATH) { MapleAccountServerFixture.rejected("attestation rejected") }
            assertNull(client(server).verify(MapleHumanVerificationScope.Login))
            assertEquals(1, server.seen("POST", VERIFY_PATH).size)
        }
    }

    @Test fun unavailableHardwareReturnsNoProofWithoutSendingEvidence() = runBlocking {
        MapleAccountServerFixture().use { server ->
            replies(server)
            assertNull(MapleDeviceAttestation(server.api(), signer = { _, _ -> null }, clock = { NOW }, nonceFactory = { NONCE })
                .verify(MapleHumanVerificationScope.Login))
            assertTrue(server.seen("POST", VERIFY_PATH).isEmpty())
        }
    }

    @Test fun malformedExpiredOrMismatchedChallengeNeverReachesKeystore() = runBlocking {
        for (bad in listOf(
            challenge().replace(NONCE, OTHER_NONCE), challenge().replace("\"login\"", "\"register\""),
            challenge().replace(CHALLENGE, "broken"), challenge().replace("\"version\":1", "\"version\":2"),
            challenge().replace(ID, "short-challenge-id"), challenge().replace(ID, "A".repeat(42) + "B"),
            challenge().replace(EXPIRES.toString(), (NOW / 1000).toString()),
        )) {
            MapleAccountServerFixture().use { server ->
                replies(server)
                server.ok("POST", CHALLENGE_PATH, bad)
                var signingCalls = 0
                val client = MapleDeviceAttestation(server.api(), signer = { _, _ -> signingCalls++; material },
                    clock = { NOW }, nonceFactory = { NONCE })
                assertNull(bad, client.verify(MapleHumanVerificationScope.Login))
                assertEquals(0, signingCalls)
                assertTrue(server.seen("POST", VERIFY_PATH).isEmpty())
            }
        }
    }

    @Test fun mismatchedOrExpiredRedemptionNeverBecomesAnAccountProof() = runBlocking {
        for (bad in listOf(
            proof().replace(NONCE, OTHER_NONCE), proof().replace("\"login\"", "\"email\""),
            proof().replace("\"version\":1", "\"version\":2"), proof().replace(TOKEN, ""),
            proof().replace(TOKEN, "short-token"), proof().replace(TOKEN, "A".repeat(42) + "B"),
            proof().replace(EXPIRES.toString(), (NOW / 1000).toString()),
        )) {
            MapleAccountServerFixture().use { server ->
                replies(server)
                server.ok("POST", VERIFY_PATH, bad)
                assertNull(bad, client(server).verify(MapleHumanVerificationScope.Login))
            }
        }
    }

    @Test fun malformedOrOversizedEvidenceIsNotSubmitted() = runBlocking {
        val base64 = Base64.getEncoder()
        for (bad in listOf(
            material.copy(certificateChain = listOf("Y2VydDE=")),
            material.copy(certificateChain = List(9) { "Y2VydDE=" }),
            material.copy(certificateChain = listOf("Y2VydDE", "Y2VydDI=")),
            material.copy(certificateChain = listOf(base64.encodeToString(ByteArray(8_193)), "Y2VydDI=")),
            material.copy(certificateChain = List(8) { base64.encodeToString(ByteArray(8_192)) }),
            material.copy(signature = base64.encodeToString(ByteArray(81))),
            material.copy(signature = "not-base64!"),
        )) {
            MapleAccountServerFixture().use { server ->
                replies(server)
                val client = MapleDeviceAttestation(server.api(), signer = { _, _ -> bad },
                    clock = { NOW }, nonceFactory = { NONCE })
                assertNull(client.verify(MapleHumanVerificationScope.Login))
                assertTrue(server.seen("POST", VERIFY_PATH).isEmpty())
            }
        }
    }

    @Test fun hardwareTimeoutReturnsPromptlyAndLateResultIsDiscarded() = runBlocking {
        MapleAccountServerFixture().use { server ->
            replies(server)
            val never = CompletableDeferred<MapleAttestationMaterial?>()
            var entered = false
            val client = MapleDeviceAttestation(server.api(), signer = { _, _ -> entered = true; never.await() },
                clock = { NOW }, nonceFactory = { NONCE }, timeoutMillis = 1_000)
            assertNull(client.verify(MapleHumanVerificationScope.Login))
            assertTrue("Timeout must exercise the hardware wait, not only HTTP", entered)
            never.complete(material)
            assertTrue(server.seen("POST", VERIFY_PATH).isEmpty())
        }
    }

    @Test fun userCancellationDoesNotMintAProofOrStartFallbackNetworkRequests() = runBlocking {
        MapleAccountServerFixture().use { server ->
            replies(server)
            val entered = CompletableDeferred<Unit>()
            val client = MapleDeviceAttestation(server.api(), signer = { _, _ ->
                entered.complete(Unit)
                CompletableDeferred<MapleAttestationMaterial?>().await()
            }, clock = { NOW }, nonceFactory = { NONCE })
            val operation = async { client.verify(MapleHumanVerificationScope.Login) }
            entered.await()
            operation.cancelAndJoin()
            assertTrue(server.seen("POST", VERIFY_PATH).isEmpty())
        }
    }

    @Test fun allActionScopesUseIndependentChallenges() = runBlocking {
        MapleAccountServerFixture().use { server ->
            for (scope in MapleHumanVerificationScope.entries) {
                replies(server, scope.wireValue)
                assertNotNull(client(server).verify(scope))
            }
            assertEquals(MapleHumanVerificationScope.entries.size, server.seen("POST", CHALLENGE_PATH).size)
            assertEquals(MapleHumanVerificationScope.entries.size, server.seen("POST", VERIFY_PATH).size)
        }
    }

    private fun client(server: MapleAccountServerFixture) = MapleDeviceAttestation(server.api(),
        signer = { _, _ -> material }, clock = { NOW }, nonceFactory = { NONCE })

    private fun replies(server: MapleAccountServerFixture, scope: String = "login") {
        server.ok("POST", CHALLENGE_PATH, challenge(scope))
        server.ok("POST", VERIFY_PATH, proof(scope))
    }

    private fun challenge(scope: String = "login") = """{"version":1,"challenge_id":"$ID","scope":"$scope","client_nonce":"$NONCE","challenge":"$CHALLENGE","expires_at":$EXPIRES}"""
    private fun proof(scope: String = "login") = """{"version":1,"scope":"$scope","client_nonce":"$NONCE","token":"$TOKEN","expires_at":$EXPIRES}"""

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val EXPIRES = NOW / 1000 + 60
        val ID = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 3 })
        val TOKEN = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 9 })
        const val CHALLENGE_PATH = "/api/app/attestation/challenge"
        const val VERIFY_PATH = "/api/app/attestation/verify"
        val NONCE = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 5 })
        val OTHER_NONCE = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 6 })
        val CHALLENGE = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
        val material = MapleAttestationMaterial(listOf("Y2VydDE=", "Y2VydDI="), "c2lnbmF0dXJl")
    }
}
