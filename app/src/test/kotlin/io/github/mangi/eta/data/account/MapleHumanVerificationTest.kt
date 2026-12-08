package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapleHumanVerificationTest {
    private val createdAt = 1_000_000L
    private val nonce = "n".repeat(43)
    private val origin = MapleBrand.ACCOUNT_BASE_URL.toHttpUrl().resolve("/")!!.toString().removeSuffix("/")
    private val request = MapleHumanVerification.createRequest(
        MapleServiceStatus.Default.copy(humanVerificationRequired = true, turnstileEnabled = true),
        MapleHumanVerificationScope.Login,
        clock = { createdAt },
        nonceFactory = { nonce },
    )

    @Test
    fun requestUsesFixedBrandOriginAndExactScopeAndNonce() {
        for (scope in MapleHumanVerificationScope.entries) {
            val challenge = request.copy(scope = scope)
            val url = MapleHumanVerification.verificationUrl(challenge).toHttpUrl()
            assertEquals(origin, url.newBuilder().encodedPath("/").query(null).build().toString().removeSuffix("/"))
            assertEquals("/app/human-check", url.encodedPath)
            assertEquals(scope.wireValue, url.queryParameter("scope"))
            assertEquals(nonce, url.queryParameter("nonce"))
            assertEquals(setOf("scope", "nonce"), url.queryParameterNames)
        }
    }

    @Test
    fun requestPreservesEnabledProviderRequirements() {
        for (turnstile in listOf(false, true)) {
            for (cap in listOf(false, true)) {
                val challenge = MapleHumanVerification.createRequest(
                    MapleServiceStatus.Default.copy(
                        humanVerificationRequired = turnstile || cap,
                        turnstileEnabled = turnstile,
                        capEnabled = cap,
                        serverAddress = "https://untrusted.example",
                    ),
                    MapleHumanVerificationScope.Register,
                )
                assertEquals(turnstile, challenge.turnstileRequired)
                assertEquals(cap, challenge.capRequired)
                assertEquals(origin, MapleHumanVerification.verificationUrl(challenge).toHttpUrl().let {
                    it.newBuilder().encodedPath("/").query(null).build().toString().removeSuffix("/")
                })
            }
        }
    }

    @Test
    fun backgroundPresentationIsExplicitAndKeepsTheBoundUrl() {
        val background = request.copy(background = true)
        val url = MapleHumanVerification.verificationUrl(background).toHttpUrl()
        assertEquals(setOf("scope", "nonce", "presentation"), url.queryParameterNames)
        assertEquals("background", url.queryParameter("presentation"))
        assertEquals(nonce, url.queryParameter("nonce"))
        assertEquals("login", url.queryParameter("scope"))
    }

    @Test
    fun interactionIsNonterminalAndUsesTheSameStrictIdentityAndExpiryChecks() {
        val interaction = event("maple.human.interaction")
        assertEquals(MapleHumanVerificationResult.InteractionRequired, parse(message = interaction))
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = interaction, source = "https://example.invalid"))
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = interaction, mainFrame = false))
        assertEquals(MapleHumanVerificationResult.Expired,
            parse(message = interaction, now = createdAt + MapleHumanVerification.MAX_AGE_MILLIS))
        for ((key, value) in listOf("nonce" to JsonPrimitive("x".repeat(43)), "scope" to JsonPrimitive("email"),
            "version" to JsonPrimitive("1"), "turnstile_token" to JsonPrimitive(""), "extra" to JsonPrimitive(true))) {
            val fields = Json.parseToJsonElement(interaction).jsonObject + (key to value)
            assertEquals(key, MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
        }
        assertTrue(parse(message = success()) is MapleHumanVerificationResult.Verified)
    }

    @Test
    fun legacyAggregateRequirementStillRequiresProof() {
        val challenge = MapleHumanVerification.createRequest(
            MapleServiceStatus.Default.copy(humanVerificationRequired = true),
            MapleHumanVerificationScope.Login,
        )
        assertTrue(challenge.turnstileRequired)
        assertFalse(challenge.capRequired)
    }

    @Test
    fun noncesAreFreshUrlSafe32ByteValues() {
        val first = MapleHumanVerification.createRequest(MapleServiceStatus.Default, MapleHumanVerificationScope.Login)
        val second = MapleHumanVerification.createRequest(MapleServiceStatus.Default, MapleHumanVerificationScope.Login)
        assertTrue(Regex("[A-Za-z0-9_-]{43}").matches(first.nonce))
        assertTrue(Regex("[A-Za-z0-9_-]{43}").matches(second.nonce))
        assertNotEquals(first.nonce, second.nonce)
    }

    @Test
    fun malformedNonceIsRejectedAtCreationAndUrlBoundary() {
        for (bad in listOf("", "n".repeat(42), "n".repeat(44), "!".repeat(43))) {
            expectIllegalArgument {
                MapleHumanVerification.createRequest(
                    MapleServiceStatus.Default,
                    MapleHumanVerificationScope.Login,
                    nonceFactory = { bad },
                )
            }
            expectIllegalArgument { MapleHumanVerification.verificationUrl(request.copy(nonce = bad)) }
            assertEquals(MapleHumanVerificationResult.Invalid, parse(request.copy(nonce = bad)))
        }
    }

    @Test
    fun validSuccessReturnsExactTokensForEachRequiredProvider() {
        for (challenge in listOf(
            request,
            request.copy(turnstileRequired = false, capRequired = true),
            request.copy(capRequired = true),
            request.copy(turnstileRequired = false),
        )) {
            assertEquals(
                MapleHumanVerificationResult.Verified(MapleHumanVerificationTokens("turnstile-proof", "cap-proof")),
                parse(challenge, success(challenge, "turnstile-proof", "cap-proof")),
            )
        }
    }

    @Test
    fun missingRequiredProviderTokenIsRejected() {
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = success(turnstile = "")))
        val capRequest = request.copy(turnstileRequired = false, capRequired = true)
        assertEquals(MapleHumanVerificationResult.Invalid, parse(capRequest, success(capRequest, cap = "")))
        val both = request.copy(capRequired = true)
        assertEquals(MapleHumanVerificationResult.Invalid, parse(both, success(both, cap = "")))
        assertEquals(
            MapleHumanVerificationResult.Verified(MapleHumanVerificationTokens()),
            parse(request.copy(turnstileRequired = false), success(turnstile = "", cap = "")),
        )
    }

    @Test
    fun sourceMustBeTheFixedHttpsOriginAndMainFrame() {
        val host = MapleBrand.ACCOUNT_BASE_URL.toHttpUrl().host
        for (bad in listOf(
            "http://$host", "https://$host:444", "https://user@$host", "https://user:pass@$host",
            "https://@$host", "https://:@$host",
            "https://$host/path", "https://$host?query=1", "https://$host#fragment",
            "https://$host.evil.example", "https://evil.example", "not a URL", "",
        )) {
            assertEquals(bad, MapleHumanVerificationResult.Invalid, parse(source = bad))
        }
        assertEquals(MapleHumanVerificationResult.Invalid, parse(mainFrame = false))
        assertTrue(parse(source = "https://$host:443/") is MapleHumanVerificationResult.Verified)
    }

    @Test
    fun messageMustMatchNonceScopeAndNumericVersionExactly() {
        for ((key, value) in listOf(
            "nonce" to JsonPrimitive("x".repeat(43)), "scope" to JsonPrimitive("register"),
            "version" to JsonPrimitive("1"), "version" to JsonPrimitive(2),
            "version" to JsonPrimitive(1.0), "nonce" to JsonPrimitive(123),
            "scope" to JsonPrimitive(false),
        )) {
            val fields = Json.parseToJsonElement(success()).jsonObject.toMutableMap()
            fields[key] = value
            assertEquals("$key=$value", MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
        }
    }

    @Test
    fun malformedUnknownAndExtraFieldsAreRejected() {
        for (message in listOf("", "[1]", "null", "{}", "{", "\"text\"", success().dropLast(1) + ",\"extra\":true}")) {
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = message))
        }
        val fields = Json.parseToJsonElement(success()).jsonObject.toMutableMap()
        fields["type"] = JsonPrimitive("other")
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
        fields["type"] = JsonPrimitive("maple.human.verified")
        fields.remove("cap_token")
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
        fields["cap_token"] = JsonPrimitive(false)
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
    }

    @Test
    fun expiryAndErrorMessagesUseTheSameBoundIdentity() {
        assertEquals(MapleHumanVerificationResult.Expired, parse(message = event("maple.human.expired")))
        assertEquals(
            MapleHumanVerificationResult.Failed("provider_unavailable"),
            parse(message = event("maple.human.error", "provider_unavailable")),
        )
        for (code in listOf("", "Uppercase", "contains space", "a".repeat(65), "error:token")) {
            val minimal = event("maple.human.error", code)
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = minimal))
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = terminalFields(minimal).toString()))
        }
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = event("maple.human.error")))
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = terminalFields(event("maple.human.error")).toString()))
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = event("maple.human.expired", "extra")))
    }

    @Test
    fun terminalMessagesAcceptMinimalAndCanonicalEmptyTokenShapes() {
        for (type in listOf("maple.human.expired", "maple.human.error")) {
            val expected = if (type == "maple.human.expired") MapleHumanVerificationResult.Expired
                else MapleHumanVerificationResult.Failed("provider_unavailable")
            val minimal = event(type, if (type == "maple.human.error") "provider_unavailable" else null)
            val canonical = terminalFields(minimal).toString()
            assertEquals(expected, parse(message = minimal))
            assertEquals(expected, parse(message = canonical))
            assertEquals(
                MapleHumanVerificationResult.Expired,
                parse(message = canonical, now = createdAt + MapleHumanVerification.MAX_AGE_MILLIS),
            )
        }
    }

    @Test
    fun terminalMessagesRejectPartialNonemptyAndNonStringTokenFields() {
        val invalidValues: List<JsonElement> = listOf(
            JsonPrimitive("proof"), JsonPrimitive(" "), JsonPrimitive("\n"),
            JsonPrimitive(0), JsonPrimitive(false), JsonNull, JsonArray(emptyList()), JsonObject(emptyMap()),
        )
        for (type in listOf("maple.human.expired", "maple.human.error")) {
            val minimal = event(type, if (type == "maple.human.error") "provider_unavailable" else null)
            for (key in listOf("turnstile_token", "cap_token")) {
                val partial = Json.parseToJsonElement(minimal).jsonObject.toMutableMap()
                partial[key] = JsonPrimitive("")
                assertEquals("$type partial $key", MapleHumanVerificationResult.Invalid, parse(message = JsonObject(partial).toString()))
                for (value in invalidValues) {
                    val canonical = terminalFields(minimal).toMutableMap()
                    canonical[key] = value
                    assertEquals("$type $key=$value", MapleHumanVerificationResult.Invalid, parse(message = JsonObject(canonical).toString()))
                    assertEquals(
                        "$type expired $key=$value",
                        MapleHumanVerificationResult.Invalid,
                        parse(message = JsonObject(canonical).toString(), now = createdAt + MapleHumanVerification.MAX_AGE_MILLIS),
                    )
                }
            }
            val unknown = terminalFields(minimal).toMutableMap()
            unknown["extra"] = JsonPrimitive("")
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = JsonObject(unknown).toString()))
        }
    }

    @Test
    fun terminalMessagesKeepIdentityOriginAndMainFrameChecksForBothShapes() {
        for (type in listOf("maple.human.expired", "maple.human.error")) {
            val minimal = event(type, if (type == "maple.human.error") "provider_unavailable" else null)
            for (message in listOf(minimal, terminalFields(minimal).toString())) {
                assertEquals(MapleHumanVerificationResult.Invalid, parse(message = message, source = "https://other.example"))
                assertEquals(MapleHumanVerificationResult.Invalid, parse(message = message, mainFrame = false))
                for ((key, value) in listOf(
                    "nonce" to JsonPrimitive("x".repeat(43)),
                    "scope" to JsonPrimitive("register"),
                    "version" to JsonPrimitive("1"),
                )) {
                    val fields = Json.parseToJsonElement(message).jsonObject.toMutableMap()
                    fields[key] = value
                    assertEquals("$type $key", MapleHumanVerificationResult.Invalid, parse(message = JsonObject(fields).toString()))
                }
            }
        }
    }

    @Test
    fun localExpiryHasExactTwoMinuteBoundaryAndRejectsClockRollback() {
        assertFalse(MapleHumanVerification.isExpired(request, createdAt))
        assertFalse(MapleHumanVerification.isExpired(request, createdAt + MapleHumanVerification.MAX_AGE_MILLIS - 1))
        assertTrue(MapleHumanVerification.isExpired(request, createdAt + MapleHumanVerification.MAX_AGE_MILLIS))
        assertTrue(MapleHumanVerification.isExpired(request, createdAt - 1))
        assertEquals(MapleHumanVerificationResult.Expired, parse(now = createdAt + MapleHumanVerification.MAX_AGE_MILLIS))
        assertEquals(MapleHumanVerificationResult.Expired, parse(now = createdAt - 1))
    }

    @Test
    fun tokensAreBoundedPrintableAsciiAndNeverPrinted() {
        val maximal = "x".repeat(8_192)
        assertEquals(
            MapleHumanVerificationResult.Verified(MapleHumanVerificationTokens(maximal)),
            parse(message = success(turnstile = maximal)),
        )
        for (bad in listOf("x".repeat(8_193), "with space", "line\nfeed", "tab\t", "\u0000", "\u007f", "验证码")) {
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = success(turnstile = bad)))
            assertEquals(MapleHumanVerificationResult.Invalid, parse(message = success(cap = bad)))
            expectIllegalArgument { MapleHumanVerificationTokens(turnstileToken = bad) }
            expectIllegalArgument { MapleHumanVerificationTokens(capToken = bad) }
            expectIllegalArgument { MapleHumanVerificationTokens(attestationToken = bad) }
        }
        val tokens = MapleHumanVerificationTokens("secret-turnstile", "secret-cap")
        assertEquals("MapleHumanVerificationTokens(redacted)", tokens.toString())
        assertFalse(MapleHumanVerificationResult.Verified(tokens).toString().contains("secret"))
        val device = MapleHumanVerificationTokens(attestationToken = "secret-device")
        assertFalse(device.toString().contains("secret"))
        expectIllegalArgument { MapleHumanVerificationTokens(turnstileToken = "proof", attestationToken = "device") }
        expectIllegalArgument { MapleHumanVerificationTokens(capToken = "proof", attestationToken = "device") }
    }

    @Test
    fun messageLimitIsMeasuredInUtf8BytesAndCharacters() {
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = " ".repeat(32_769) + success()))
        val message = success().dropLast(1) + ",\"extra\":\"" + "界".repeat(11_000) + "\"}"
        assertTrue(message.length < 32_768)
        assertTrue(message.toByteArray(Charsets.UTF_8).size > 32_768)
        assertEquals(MapleHumanVerificationResult.Invalid, parse(message = message))
    }

    private fun success(
        challenge: MapleHumanVerificationRequest = request,
        turnstile: String = "turnstile-proof",
        cap: String = "",
    ): String = buildJsonObject {
        put("type", "maple.human.verified")
        put("version", 1)
        put("nonce", challenge.nonce)
        put("scope", challenge.scope.wireValue)
        put("turnstile_token", turnstile)
        put("cap_token", cap)
    }.toString()

    private fun event(type: String, code: String? = null): String = buildJsonObject {
        put("type", type)
        put("version", 1)
        put("nonce", nonce)
        put("scope", request.scope.wireValue)
        if (code != null) put("code", code)
    }.toString()

    private fun terminalFields(minimal: String): JsonObject = JsonObject(
        Json.parseToJsonElement(minimal).jsonObject + mapOf(
            "turnstile_token" to JsonPrimitive(""),
            "cap_token" to JsonPrimitive(""),
        ),
    )

    private fun parse(
        challenge: MapleHumanVerificationRequest = request,
        message: String = success(challenge),
        source: String = origin,
        mainFrame: Boolean = true,
        now: Long = createdAt + 1,
    ): MapleHumanVerificationResult = MapleHumanVerification.parseMessage(challenge, source, mainFrame, message, clock = { now })

    private fun expectIllegalArgument(action: () -> Unit) {
        try {
            action()
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Invalid token or nonce rejected before crossing an API boundary.
        }
    }
}
