package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.STATUS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.signed
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import java.net.ServerSocket
import java.security.KeyPairGenerator
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MapleAccountApiTest {
    private val credentials = MapleCredentials(userId = 7, accessToken = "at-1", sessionId = "sid-1", accessExpiresAt = 0)

    @Test
    fun accountRequestsCarrySessionHeadersAndBrandUserAgent() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/user/self", MapleAccountServerFixture.USER)
            val user = server.api().self(credentials)

            assertEquals(7L, user.id)
            assertEquals("Maple", user.displayName)
            val seen = server.seen("GET", "/api/user/self").single()
            assertEquals("Bearer at-1", seen.authorization)
            assertEquals("7", seen.userId)
            assertEquals("sid-1", seen.sessionId)
            assertEquals(MapleBrand.USER_AGENT, seen.userAgent)
            assertEquals(server.url.toString().removeSuffix("/"), seen.origin)
        }
    }

    @Test
    fun publicRequestsCarryNoSessionHeaders() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/status", STATUS)
            val status = server.api().status()

            assertTrue(status.defaultUseAutoGroup)
            val seen = server.seen("GET", "/api/status").single()
            assertNull(seen.authorization)
            assertNull(seen.userId)
            assertNull(seen.sessionId)
        }
    }

    @Test
    fun unauthorizedMapsToUnauthorizedWithServerMessage() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("GET", "/api/user/self") { Reply(401, """{"success":false,"message":"未登录且未提供 access token"}""") }
            val failure = expectFailure { server.api().self(credentials) }

            assertEquals(MapleFailureKind.Unauthorized, failure.kind)
            assertEquals("未登录且未提供 access token", failure.message)
            assertEquals(401, failure.httpStatus)
        }
    }

    @Test
    fun clientErrorsAreRejectionsAndKeepTheServerMessageVerbatim() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/topup") { Reply(400, """{"success":false,"message":"兑换码无效或已被使用"}""") }
            val failure = expectFailure { server.api().redeem(credentials, "CODE") }

            assertEquals(MapleFailureKind.Rejected, failure.kind)
            assertEquals("兑换码无效或已被使用", failure.message)
        }
    }

    @Test
    fun rateLimitWithoutMessageUsesClientReason() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("GET", "/api/status") { Reply(429, "") }
            val failure = expectFailure { server.api().status() }

            assertEquals(MapleFailureKind.Rejected, failure.kind)
            assertEquals(MapleAccountMessages.rateLimited(), failure.message)
        }
    }

    @Test
    fun serverErrorsMapToServer() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("GET", "/api/status") { Reply(502, "<html>bad gateway</html>") }
            val failure = expectFailure { server.api().status() }

            assertEquals(MapleFailureKind.Server, failure.kind)
            assertEquals(MapleAccountMessages.http(502), failure.message)
        }
    }

    @Test
    fun successStatusWithUnreadableBodyMapsToServer() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("GET", "/api/status") { Reply(200, "<html>maintenance</html>") }
            val failure = expectFailure { server.api().status() }

            assertEquals(MapleFailureKind.Server, failure.kind)
            assertEquals(MapleAccountMessages.invalidResponse(200), failure.message)
        }
    }

    @Test
    fun successFalseIsRejectedWithServerMessage() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/login") { MapleAccountServerFixture.rejected("用户名或密码错误，或用户已被封禁") }
            val failure = expectFailure { server.api().login("maple", "secret", encryptPassword = false) }

            assertEquals(MapleFailureKind.Rejected, failure.kind)
            assertEquals("用户名或密码错误，或用户已被封禁", failure.message)
        }
    }

    @Test
    fun successFalseWithoutMessageUsesClientReason() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/checkin") { Reply(200, """{"success":false,"message":""}""") }
            val failure = expectFailure { server.api().checkIn(credentials) }

            assertEquals(MapleFailureKind.Rejected, failure.kind)
            assertEquals(MapleAccountMessages.requestFailed(), failure.message)
        }
    }

    @Test
    fun checkInMissingVerificationShowsAnActionableMessageInsteadOfProviderInternals() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/checkin") {
                Reply(200, """{"success":false,"code":"HUMAN_CHECK_REQUIRED","verifier":"turnstile","message":"Turnstile token is empty"}""")
            }
            val failure = expectFailure { server.api().checkIn(credentials) }

            assertEquals(MapleFailureKind.Rejected, failure.kind)
            assertEquals("请完成验证后重试本次操作。", failure.message)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun unreachableServerMapsToNetwork() = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val api = MapleAccountApi(baseUrl = "http://127.0.0.1:$port/".toHttpUrl(), baseClient = OkHttpClient())
        val failure = expectFailure { api.status() }

        assertEquals(MapleFailureKind.Network, failure.kind)
        assertEquals(0, failure.httpStatus)
    }

    @Test
    fun plainLoginSendsPasswordAndParsesSession() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", signed("at-9", "sid-9"))
            val outcome = server.api().login("maple", "secret", encryptPassword = false)

            val signedIn = outcome as MapleLoginOutcome.Signed
            assertEquals(7L, signedIn.credentials.userId)
            assertEquals("at-9", signedIn.credentials.accessToken)
            assertEquals("sid-9", signedIn.credentials.sessionId)
            val body = Json.parseToJsonElement(server.seen("POST", "/api/user/login").single().body).jsonObject
            assertEquals("maple", body["username"]!!.jsonPrimitive.content)
            assertEquals("secret", body["password"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun encryptedLoginNeverSendsThePlainPassword() = runBlocking {
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
        val pem = "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder().encodeToString(keyPair.public.encoded) + "\n-----END PUBLIC KEY-----"
        MapleAccountServerFixture().use { server ->
            server.ok(
                "GET",
                "/api/user/login/encryption-key",
                """{"enabled":true,"kid":"k1","public_key":${JsonPrimitive(pem)}}""",
            )
            server.ok("POST", "/api/user/login", signed("at-1"))
            server.api().login("maple", "secret", encryptPassword = true)

            val body = Json.parseToJsonElement(server.seen("POST", "/api/user/login").single().body).jsonObject
            assertFalse(body.containsKey("password"))
            assertEquals("k1", body["encryption_key_id"]!!.jsonPrimitive.content)
            assertTrue(body["password_encrypted"]!!.jsonPrimitive.content.startsWith("v2."))
            assertFalse(server.seen("POST", "/api/user/login").single().body.contains("secret"))
        }
    }

    @Test
    fun encryptedLoginFallsBackToPlainWhenTheServerHasNoKeyEndpoint() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", signed("at-1"))
            server.api().login("maple", "secret", encryptPassword = true)

            val body = Json.parseToJsonElement(server.seen("POST", "/api/user/login").single().body).jsonObject
            assertEquals("secret", body["password"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun cookieOnlySessionIsAcceptedAndCookiesFollowLaterRequests() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/login") {
                Reply(
                    200,
                    """{"success":true,"message":"","data":{"id":7,"username":"maple"}}""",
                    listOf("Set-Cookie" to "session=abc; Path=/; HttpOnly"),
                )
            }
            server.ok("GET", "/api/user/self", MapleAccountServerFixture.USER)
            val jar = MapleCookieJar()
            val api = server.api(jar)
            val outcome = api.login("maple", "secret", encryptPassword = false) as MapleLoginOutcome.Signed

            assertEquals("", outcome.credentials.accessToken)
            assertTrue(jar.hasCookies())
            api.self(outcome.credentials)
            assertEquals("session=abc", server.seen("GET", "/api/user/self").single().cookie)
            assertNull(server.seen("GET", "/api/user/self").single().authorization)
        }
    }

    @Test
    fun signedLoginWithoutTokenOrCookieIsAServerFailure() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", """{"id":7,"username":"maple"}""")
            val failure = expectFailure { server.api().login("maple", "secret", encryptPassword = false) }

            assertEquals(MapleFailureKind.Server, failure.kind)
            assertEquals(MapleAccountMessages.noSession(), failure.message)
        }
    }

    @Test
    fun twoFactorVerificationPostsFlowTokenAndCode() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok(
                "POST",
                "/api/user/login",
                """{"require_verification":true,"methods":[{"method":"2fa","available":true}],
                "flow_token":"flow-1","expires_at":4102444800}""",
            )
            server.ok("POST", "/api/user/login/verify", signed("at-2"))
            val api = server.api()
            val challenge = (api.login("maple", "secret", encryptPassword = false) as MapleLoginOutcome.TwoFactor).challenge
            val outcome = api.verifyTwoFactor(challenge, "123456") as MapleLoginOutcome.Signed

            assertEquals("at-2", outcome.credentials.accessToken)
            val body = Json.parseToJsonElement(server.seen("POST", "/api/user/login/verify").single().body).jsonObject
            assertEquals("flow-1", body["flow_token"]!!.jsonPrimitive.content)
            assertEquals("2fa", body["method"]!!.jsonPrimitive.content)
            assertEquals("123456", body["code"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun legacyTwoFactorUsesTheLegacyEndpoint() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/login", """{"require_2fa":true}""")
            server.ok("POST", "/api/user/login/2fa", signed("at-3"))
            val api = server.api()
            val challenge = (api.login("maple", "secret", encryptPassword = false) as MapleLoginOutcome.TwoFactor).challenge

            assertTrue(challenge.legacy)
            api.verifyTwoFactor(challenge, "654321")
            assertEquals(1, server.seen("POST", "/api/user/login/2fa").size)
        }
    }

    @Test
    fun refreshSendsOnlyTheSessionIdAndKeepsItWhenOmitted() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/user/auth/refresh", """{"access_token":"at-new","access_expires_at":4102444800}""")
            val outcome = server.api().refreshSession(credentials) as MapleLoginOutcome.Signed

            assertEquals(7L, outcome.credentials.userId)
            assertEquals("at-new", outcome.credentials.accessToken)
            assertEquals("sid-1", outcome.credentials.sessionId)
            val seen = server.seen("POST", "/api/user/auth/refresh").single()
            assertNull(seen.authorization)
            assertEquals("sid-1", seen.sessionId)
        }
    }

    @Test
    fun logoutFallsBackToLegacyEndpoint() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/user/logout", "null")
            server.api().logout(credentials)

            assertEquals(1, server.seen("POST", "/api/user/auth/logout").size)
            assertEquals(1, server.seen("GET", "/api/user/logout").size)
        }
    }

    @Test
    fun tokenCreationSendsAnUnlimitedNeverExpiringKeyForTheGroup() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/token/") { Reply(200, """{"success":true,"message":""}""") }
            val created = server.api().createToken(credentials, "Maple_Code / Pixel", "auto")

            assertNull(created)
            val body = Json.parseToJsonElement(server.seen("POST", "/api/token/").single().body).jsonObject
            assertEquals("Maple_Code / Pixel", body["name"]!!.jsonPrimitive.content)
            assertEquals("auto", body["group"]!!.jsonPrimitive.content)
            assertEquals("-1", body["expired_time"]!!.jsonPrimitive.content)
            assertEquals("true", body["unlimited_quota"]!!.jsonPrimitive.content)
            assertEquals("false", body["model_limits_enabled"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun tokenSearchAndKeyRevealUseTheDocumentedPaths() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok(
                "GET",
                "/api/token/search",
                """{"items":[{"id":42,"name":"Maple_Code / Pixel","group":"auto","status":1,"expired_time":-1,
                "key":"abcd**********wxyz"}],"total":1}""",
            )
            server.ok("POST", "/api/token/42/key", """{"key":"abcdefghijklmnopqrstuvwxyz"}""")
            val api = server.api()
            val token = api.searchTokens(credentials, "Maple_Code / Pixel").single()

            assertNull(token.plainKey)
            assertEquals("sk-abcdefghijklmnopqrstuvwxyz", api.revealTokenKey(credentials, token.id))
            val search = server.seen("GET", "/api/token/search").single()
            assertEquals("Maple_Code / Pixel", search.query["keyword"])
            assertEquals("1", search.query["p"])
        }
    }

    @Test
    fun maskedRevealIsRejected() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("POST", "/api/token/42/key", """{"key":"abcd****wxyz"}""")
            val failure = expectFailure { server.api().revealTokenKey(credentials, 42) }

            assertEquals(MapleFailureKind.Server, failure.kind)
            assertEquals(MapleAccountMessages.keyUnusable(), failure.message)
        }
    }

    @Test
    fun usageLogsRequestAllTypesForThePage() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/log/self", """{"items":[],"total":0,"page":2,"page_size":20}""")
            val page = server.api().usageLogs(credentials, page = 2, pageSize = 20)

            assertEquals(2, page.page)
            val seen = server.seen("GET", "/api/log/self").single()
            assertEquals(mapOf("p" to "2", "page_size" to "20", "type" to "0"), seen.query)
        }
    }

    @Test
    fun registerSendsInviteCodeOnlyWhenPresent() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.on("POST", "/api/user/register") { Reply(200, """{"success":true,"message":""}""") }
            val api = server.api()
            api.register(MapleRegisterRequest("maple", "secret", "m@example.com", "123456"))
            api.register(MapleRegisterRequest("maple", "secret", "m@example.com", "123456", inviteCode = "AFF1"))

            val bodies = server.seen("POST", "/api/user/register").map { Json.parseToJsonElement(it.body).jsonObject }
            assertFalse(bodies[0].containsKey("aff_code"))
            assertEquals("AFF1", bodies[1]["aff_code"]!!.jsonPrimitive.content)
            assertEquals("123456", bodies[0]["verification_code"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun syncResponsesUseEightMiBLimitWhileOtherAppRequestsKeepTwoMiB() = runBlocking {
        MapleAccountServerFixture().use { server ->
            val large = "x".repeat(3 * 1024 * 1024)
            server.ok("GET", "/api/app/sync/state", """{"blob":"$large"}""")
            server.ok("GET", "/api/app/share", """{"text":"$large"}""")
            val api = server.api()

            assertEquals(200, api.appRequest(credentials, "GET", "/api/app/sync/state", null).status)
            val failure = expectFailure { api.appRequest(credentials, "GET", "/api/app/share", null) }
            assertEquals(MapleAccountMessages.responseTooLarge(), failure.message)
        }
    }

    @Test
    fun appModelsUseTheSelectedGroupAndKeepMissingCapabilitiesUnknown() = runBlocking {
        MapleAccountServerFixture().use { server ->
            server.ok("GET", "/api/app/models", """[{"id":"claude-opus-5-5","vendor":"Anthropic","pricing":{"dynamic":true}}]""")
            val model = server.api().appModels(credentials, "auto").single()

            assertEquals("auto", server.seen("GET", "/api/app/models").single().query["group"])
            assertNull(model.contextWindow)
            assertNull(model.attachment)
            assertNull(model.toolCall)
            assertNull(model.reasoning)
            assertTrue(model.inputModalities.isEmpty())
            assertTrue(model.outputModalities.isEmpty())
        }
    }

    @Test
    fun appRequestRejectsPathsOutsideItsFixedNamespace() = runBlocking {
        MapleAccountServerFixture().use { server ->
            listOf("https://example.com/api/app/share", "/api/app/../../user/self").forEach { path ->
                try {
                    server.api().appRequest(credentials, "GET", path, null)
                    fail("expected rejected app path")
                } catch (_: IllegalArgumentException) {
                    // Rejected before a request can leave the account API namespace.
                }
            }
            assertTrue(server.requests.isEmpty())
        }
    }

    private suspend fun expectFailure(block: suspend () -> Unit): MapleApiException {
        try {
            block()
        } catch (failure: MapleApiException) {
            return failure
        }
        fail("expected MapleApiException")
        throw AssertionError()
    }
}
