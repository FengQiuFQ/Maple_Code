package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.GROUPS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.STATUS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.USER
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.rejected
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.signed
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.success
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Seen
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderSetting
import java.io.IOException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

class MapleAccountControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MapleAccountServerFixture()
    private val account = AccountRoutes(server)
    private val store = MemorySessionStore()
    private val link = FakeProviderLink()
    private val images = FakeImageConnection()
    private val state = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)
    private val identity = MutableStateFlow<MapleSessionIdentity?>(null)
    private val controller = MapleAccountController(
        state = state,
        api = server.api(),
        sessions = store,
        provider = link,
        scope = scope,
        logger = SilentLogger,
        deviceName = { "Pixel 9" },
        clock = { NOW_MILLIS },
        identity = identity,
        deviceId = { "device-1" },
        // 这些用例覆盖接入流程本身：登录后直接接入。等用户选择的流程见 MapleAccountModelChoiceTest。
        awaitChoiceAfterSignIn = false,
        imageConnection = images,
    )

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun startWithoutSavedSessionGoesFromRestoringToSignedOut() = runBlocking {
        assertEquals(MapleAccountState.Restoring, state.value)
        controller.start().join()

        assertEquals(MapleAccountState.SignedOut, state.value)
        assertEquals(1, link.registered)
    }

    @Test
    fun overlappingServiceStatusReadsShareRequestAndForcedRefreshRemainsFresh() = runBlocking {
        val started = CountDownLatch(1)
        val respond = CountDownLatch(1)
        server.on("GET", "/api/status") {
            started.countDown()
            check(respond.await(10, TimeUnit.SECONDS))
            success(STATUS)
        }
        try {
            val requests = List(8) {
                async(start = CoroutineStart.UNDISPATCHED) { controller.serviceStatus(forceRefresh = true) }
            }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            respond.countDown()
            withTimeout(10_000) { requests.awaitAll() }.forEach { assertTrue(it is MapleResult.Success) }
            assertEquals(1, server.seen("GET", "/api/status").size)

            assertTrue(controller.serviceStatus(forceRefresh = false) is MapleResult.Success)
            assertEquals(1, server.seen("GET", "/api/status").size)

            server.ok("GET", "/api/status", STATUS.replace("\"register_enabled\":true", "\"register_enabled\":false"))
            val fresh = controller.serviceStatus(forceRefresh = true) as MapleResult.Success
            assertFalse(fresh.value.registerEnabled)
            assertEquals(2, server.seen("GET", "/api/status").size)
        } finally {
            respond.countDown()
        }
    }

    @Test
    fun cancellingOneStatusReaderDoesNotCancelOtherReaders() = runBlocking {
        val started = CountDownLatch(1)
        val respond = CountDownLatch(1)
        server.on("GET", "/api/status") {
            started.countDown()
            check(respond.await(10, TimeUnit.SECONDS))
            success(STATUS)
        }
        try {
            val cancelled = async(start = CoroutineStart.UNDISPATCHED) { controller.serviceStatus(forceRefresh = true) }
            val remaining = async(start = CoroutineStart.UNDISPATCHED) { controller.serviceStatus(forceRefresh = true) }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            cancelled.cancelAndJoin()
            respond.countDown()

            assertTrue(withTimeout(10_000) { remaining.await() } is MapleResult.Success)
            assertEquals(1, server.seen("GET", "/api/status").size)
        } finally {
            respond.countDown()
        }
    }

    @Test
    fun failedStatusReadDoesNotPoisonLaterRequest() = runBlocking {
        server.on("GET", "/api/status") { Reply(503, "") }
        assertTrue(controller.serviceStatus(forceRefresh = true) is MapleResult.Failure)
        // 503 沿用账户接口对幂等 GET 的一次重试；后续读取仍应发起独立的新请求。
        assertEquals(2, server.seen("GET", "/api/status").size)

        server.ok("GET", "/api/status", STATUS)
        assertTrue(controller.serviceStatus(forceRefresh = true) is MapleResult.Success)
        assertEquals(3, server.seen("GET", "/api/status").size)
    }

    @Test
    fun signInConnectsModelsAndSelectsADefaultWhenNothingUsableIsSelected() = runBlocking {
        controller.start().join()
        val result = controller.signIn("  maple ", "secret")

        assertEquals(MapleSignInResult.Success, result)
        assertTrue(state.value is MapleAccountState.SignedIn)
        controller.connectJob!!.join()

        val signedIn = state.value as MapleAccountState.SignedIn
        assertEquals("maple", signedIn.user.username)
        assertEquals("auto", signedIn.selectedGroup)
        assertFalse(signedIn.refreshing)
        assertNull(signedIn.connectionError)
        val connection = signedIn.connection!!
        assertEquals(MapleBrand.PROVIDER_ID, connection.providerId)
        assertEquals("auto", connection.group)
        assertEquals(TOKEN_NAME, connection.tokenName)
        assertEquals("sk-abcd****wxyz", connection.maskedKey)
        assertEquals(2, connection.modelCount)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        assertEquals(listOf("claude-opus-5-5", "house-model"), link.applied.map { it.modelId })
        assertEquals(1, link.selectedDefault)
        assertEquals("claude-opus-5-5", link.selectedModelId)

        val login = Json.parseToJsonElement(server.seen("POST", "/api/user/login").single().body).jsonObject
        assertEquals("maple", login["username"]!!.jsonPrimitive.content)
        val created = Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").single().body).jsonObject
        assertEquals(TOKEN_NAME, created["name"]!!.jsonPrimitive.content)
        assertEquals("auto", created["group"]!!.jsonPrimitive.content)
        assertEquals("device-1", created["device_id"]!!.jsonPrimitive.content)
        assertTrue(server.seen("GET", "/api/token/search").isEmpty())

        // 本机只保存会话：没有口令，也没有推理密钥。
        val saved = Json.encodeToString(MapleStoredSession.serializer(), store.stored!!)
        assertEquals("at-1", store.stored!!.accessToken)
        assertFalse(saved.contains("secret"))
        assertFalse(saved.contains(PLAIN_KEY))
        assertEquals(connection, store.stored!!.connection!!.toModel())
    }

    @Test
    fun firstAutoConnectionSelectsTheNewestAvailableGptVersion() = runBlocking {
        account.models = """[{"id":"gpt-6.1","tool_call":true,"context_window":1000000},{"id":"gpt-6.2-sol","tool_call":true,"context_window":500000},{"id":"gpt-6.3-astra","tool_call":true,"context_window":128000}]"""
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob!!.join()

        assertEquals("auto", (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertEquals("gpt-6.3-astra", link.selectedModelId)
        assertEquals(1, link.selectedDefault)
        assertNull(link.familySelected)
        assertEquals(1, server.seen("GET", "/api/app/models").size)
        assertEquals("auto", server.seen("GET", "/api/app/models").single().query["group"])
    }

    @Test
    fun manualModelSelectionSurvivesFirstConnectionSilentRefreshAndOrdinarySync() = runBlocking {
        account.models = """[{"id":"gpt-6.1"},{"id":"gpt-6.2-sol"},{"id":"gpt-6.3-astra"}]"""
        link.usableSelection = true
        link.selectedModelId = "gpt-6.1"
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob!!.join()
        assertEquals("gpt-6.1", link.selectedModelId)
        assertEquals(0, link.selectedDefault)
        val modelReads = server.seen("GET", "/api/app/models").size
        val keyEnsures = server.seen("POST", "/api/app/token/ensure").size

        server.ok("GET", "/api/user/self/groups", """{"auto":{"label":"智能选择","ratio":"auto"},"default":{"ratio":1}}""")
        assertTrue(controller.refreshGroups() is MapleResult.Success)

        assertEquals("gpt-6.1", link.selectedModelId)
        assertEquals(modelReads, server.seen("GET", "/api/app/models").size)
        assertEquals(keyEnsures, server.seen("POST", "/api/app/token/ensure").size)
        assertTrue(controller.syncModelConnection(interactive = false) is MapleResult.Success)
        assertEquals("gpt-6.1", link.selectedModelId)
        assertEquals(0, link.selectedDefault)
        assertNull(link.familySelected)
        assertEquals("auto", (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertEquals(listOf("gpt-6.1", "gpt-6.2-sol", "gpt-6.3-astra"), link.applied.map { it.modelId })
    }

    @Test
    fun existingUsableKeyIsReusedAndTheCurrentSelectionIsKept() = runBlocking {
        account.tokens += token(id = 42, name = TOKEN_NAME, group = "auto")
        account.tokens += token(id = 43, name = TOKEN_NAME, group = "default")
        account.tokens += token(id = 44, name = "$TOKEN_NAME Pro", group = "auto")
        link.usableSelection = true
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        assertTrue(server.seen("POST", "/api/token/").isEmpty())
        assertEquals(1, server.seen("POST", "/api/app/token/ensure").size)
        assertTrue(server.seen("POST", "/api/token/42/key").isEmpty())
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        assertEquals(0, link.selectedDefault)
        assertNotNull((state.value as MapleAccountState.SignedIn).connection)
    }

    @Test
    fun signInProofReachesOnlyLoginAndIsNotSavedWithTheSession() = runBlocking {
        controller.start().join()
        val proof = MapleHumanVerificationTokens("turnstile-once", "cap-once")

        assertEquals(MapleSignInResult.Success, controller.signIn("  maple ", "secret", proof))
        controller.connectJob!!.join()

        val login = server.seen("POST", "/api/user/login").single()
        assertEquals(proof.turnstileToken, login.turnstileToken)
        assertEquals(proof.capToken, login.capToken)
        server.requests.filter { it.path != "/api/user/login" }.forEach {
            assertNull(it.turnstileToken)
            assertNull(it.capToken)
        }
        val saved = Json.encodeToString(MapleStoredSession.serializer(), store.stored!!)
        assertFalse(saved.contains(proof.turnstileToken))
        assertFalse(saved.contains(proof.capToken))
        assertFalse(saved.contains("secret"))
    }

    @Test
    fun invalidRegistrationIsRejectedBeforeTransport() = runBlocking {
        val request = MapleRegisterRequest("maple", "1234567", "", "")
        assertEquals(MapleResult.Failure(MapleFailureKind.Rejected, "密码至少需要 8 个字符"), controller.register(request))
        assertEquals(
            MapleResult.Failure(MapleFailureKind.Rejected, "用户名最多 20 个字符"),
            controller.register(request.copy(username = "x".repeat(21), password = "12345678")),
        )
        assertTrue(server.seen("POST", "/api/user/register").isEmpty())
    }

    @Test
    fun codeAndRegistrationProofPreserveExistingInputNormalization() = runBlocking {
        server.ok("GET", "/api/verification", "null")
        server.ok("POST", "/api/user/register", "null")
        val proof = MapleHumanVerificationTokens("turnstile-once", "cap-once")

        assertEquals(MapleResult.Success(Unit), controller.sendVerificationCode(" m@example.com ", proof))
        assertEquals(
            MapleResult.Success(Unit),
            controller.register(MapleRegisterRequest(" maple ", " secret ", " m@example.com ", " 123456 ", " AFF1 "), proof),
        )

        val code = server.seen("GET", "/api/verification").single()
        assertEquals(mapOf("email" to "m@example.com"), code.query)
        val registration = server.seen("POST", "/api/user/register").single()
        val body = Json.parseToJsonElement(registration.body).jsonObject
        assertEquals("maple", body["username"]!!.jsonPrimitive.content)
        assertEquals(" secret ", body["password"]!!.jsonPrimitive.content)
        assertEquals("m@example.com", body["email"]!!.jsonPrimitive.content)
        assertEquals("123456", body["verification_code"]!!.jsonPrimitive.content)
        assertEquals("AFF1", body["aff_code"]!!.jsonPrimitive.content)
        for (seen in listOf(code, registration)) {
            assertEquals(proof.turnstileToken, seen.turnstileToken)
            assertEquals(proof.capToken, seen.capToken)
        }
        assertNull(store.stored)
    }

    @Test
    fun oauthProofReachesOnlyStateAndExchangeKeepsTheExistingSessionAndModelPath() = runBlocking {
        server.ok(
            "GET", "/api/status",
            """{"github_oauth":true,"github_client_id":"Iv1.client","turnstile_check":true}""",
        )
        server.ok("POST", "/api/oauth/state", """{"flow_token":"flow-1","expires_at":4102444800}""")
        server.ok("GET", "/api/oauth/github", signed("at-1"))
        controller.start().join()
        val proof = MapleHumanVerificationTokens("turnstile-once", "cap-once")

        val request = (controller.startOAuthSignIn("github", proof) as MapleResult.Success).value

        val stateRequest = server.seen("POST", "/api/oauth/state").single()
        assertEquals(proof.turnstileToken, stateRequest.turnstileToken)
        assertEquals(proof.capToken, stateRequest.capToken)
        assertEquals(MapleAccountState.SignedOut, state.value)
        assertNull(store.stored)
        assertEquals(
            MapleSignInResult.Success,
            controller.completeOAuthSignIn(request, "https://mapleai.dev/oauth/github?code=code-1&state=flow-1"),
        )
        controller.connectJob!!.join()

        assertEquals(1, server.seen("POST", "/api/oauth/state").size)
        assertEquals(1, server.seen("GET", "/api/oauth/github").size)
        server.requests.filter { it.path != "/api/oauth/state" }.forEach {
            assertNull(it.turnstileToken)
            assertNull(it.capToken)
        }
        val signedIn = state.value as MapleAccountState.SignedIn
        assertEquals("maple", signedIn.user.username)
        assertEquals(2, signedIn.connection!!.modelCount)
        val saved = Json.encodeToString(MapleStoredSession.serializer(), store.stored!!)
        assertFalse(saved.contains(proof.turnstileToken))
        assertFalse(saved.contains(proof.capToken))
    }

    @Test
    fun disabledKeyIsReportedInsteadOfCreatingAnother() = runBlocking {
        account.tokens += token(id = 42, name = TOKEN_NAME, group = "auto", status = 2)
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        val signedIn = state.value as MapleAccountState.SignedIn
        assertNull(signedIn.connection)
        assertEquals(MapleAccountMessages.tokenUnusable(TOKEN_NAME, "auto"), signedIn.connectionError)
        assertTrue(server.seen("POST", "/api/token/").isEmpty())
        assertEquals("", link.apiKey)

        val retry = controller.syncModelConnection()
        assertEquals(MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.tokenUnusable(TOKEN_NAME, "auto")), retry)
    }

    @Test
    fun modelCatalogUsesTheAccountGroupEndpointInsteadOfInferenceMetadataGuesses() = runBlocking {
        link.catalog = Result.failure(IOException("offline"))
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        assertEquals("auto", server.seen("GET", "/api/app/models").single().query["group"])
        assertTrue(server.seen("GET", "/api/user/models").isEmpty())
        assertNull(link.applied.first().toolCall)
        assertNull(link.applied.first().contextWindow)
        assertEquals(2, (state.value as MapleAccountState.SignedIn).connection!!.modelCount)
    }

    @Test
    fun twoFactorSignInKeepsTheChallengeAfterAWrongCode() = runBlocking {
        server.ok(
            "POST",
            "/api/user/login",
            """{"require_verification":true,"methods":[{"method":"2fa","available":true}],"flow_token":"flow-1"}""",
        )
        val attempts = AtomicInteger()
        server.on("POST", "/api/user/login/verify") {
            if (attempts.getAndIncrement() == 0) rejected("验证码错误") else success(signed("at-1"))
        }
        controller.start().join()

        assertEquals(MapleSignInResult.TwoFactorRequired, controller.signIn("maple", "secret"))
        assertEquals(MapleAccountState.SignedOut, state.value)
        assertEquals(MapleSignInResult.Failure(MapleFailureKind.Rejected, "验证码错误"), controller.submitTwoFactorCode("000000"))
        assertEquals(MapleSignInResult.Success, controller.submitTwoFactorCode(" 123456 "))
        controller.connectJob!!.join()

        assertTrue(state.value is MapleAccountState.SignedIn)
        val verify = Json.parseToJsonElement(server.seen("POST", "/api/user/login/verify").last().body).jsonObject
        assertEquals("123456", verify["code"]!!.jsonPrimitive.content)
        assertEquals("flow-1", verify["flow_token"]!!.jsonPrimitive.content)
    }

    @Test
    fun twoFactorCodeWithoutPendingSignInAsksToSignInAgain() = runBlocking {
        controller.start().join()

        assertEquals(
            MapleSignInResult.Failure(MapleFailureKind.Unauthorized, MapleAccountMessages.twoFactorExpired()),
            controller.submitTwoFactorCode("123456"),
        )
    }

    @Test
    fun expiredSessionIsRenewedOnRestoreAndTheRequestRetried() = runBlocking {
        store.stored = savedSession("at-old")
        account.validToken = "at-new"
        server.ok("POST", "/api/user/auth/refresh", """{"access_token":"at-new","access_expires_at":4102444800}""")
        controller.start().join()

        val signedIn = state.value as MapleAccountState.SignedIn
        assertFalse(signedIn.refreshing)
        assertNull(signedIn.refreshError)
        assertEquals("Maple", signedIn.user.displayName)
        assertEquals("at-new", store.stored!!.accessToken)
        assertEquals(1, server.seen("POST", "/api/user/auth/refresh").size)
        assertEquals("sid-1", server.seen("POST", "/api/user/auth/refresh").single().sessionId)
        assertEquals(
            listOf("Bearer at-old", "Bearer at-new"),
            server.seen("GET", "/api/user/self").map { it.authorization },
        )
    }

    @Test
    fun rejectedRenewalSignsOutButKeepsTheProviderKey() = runBlocking {
        store.stored = savedSession("at-old")
        link.apiKey = "sk-existing"
        account.validToken = "at-new"
        server.on("POST", "/api/user/auth/refresh") { Reply(401, """{"success":false,"message":"会话已失效"}""") }
        controller.start().join()

        assertEquals(MapleAccountState.SignedOut, state.value)
        assertNull(store.stored)
        assertEquals(0, link.cleared)
        assertEquals("sk-existing", link.apiKey)
        assertEquals(
            MapleResult.Failure(MapleFailureKind.Unauthorized, MapleAccountMessages.notSignedIn()),
            controller.usageLogs(page = 1, pageSize = 20),
        )
    }

    @Test
    fun unreachableServiceOnRestoreKeepsTheSavedAccountAndShowsTheReason() = runBlocking {
        store.stored = savedSession("at-1")
        server.on("GET", "/api/status") { Reply(502, "") }
        controller.start().join()

        val signedIn = state.value as MapleAccountState.SignedIn
        assertEquals("maple", signedIn.user.username)
        assertFalse(signedIn.refreshing)
        assertEquals(MapleAccountMessages.http(502), signedIn.refreshError)
        assertNotNull(store.stored)
    }

    @Test
    fun silentGroupRefreshSharesRequestsWithoutBlockingGroupSelection() = runBlocking {
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob!!.join()
        val before = state.value
        val groupReads = server.seen("GET", "/api/user/self/groups").size
        val statusReads = server.seen("GET", "/api/status").size
        val userReads = server.seen("GET", "/api/user/self").size
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("GET", "/api/user/self/groups") {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            success("""{"default":{"desc":"Updated","ratio":0.8},"new":{"desc":"New","ratio":2},"hidden":{"ratio":7,"hidden":true}}""")
        }
        val requests = List(8) {
            async(start = CoroutineStart.UNDISPATCHED) { controller.refreshGroups() }
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals(before, state.value)
            // 关闭一个面板不取消应用级请求，其他面板仍共享同一次刷新。
            requests.first().cancelAndJoin()
            assertTrue(withTimeout(5_000) { controller.selectGroup("default") } is MapleResult.Success)
            val selected = state.value as MapleAccountState.SignedIn
            assertEquals("default", selected.selectedGroup)
            assertFalse(selected.refreshing)
            release.countDown()

            withTimeout(5_000) { requests.drop(1).awaitAll() }.forEach { assertTrue(it is MapleResult.Success) }
            val updated = state.value as MapleAccountState.SignedIn
            assertEquals(listOf("default", "new"), updated.groups.map { it.name })
            assertEquals(0.8, updated.groups.first().ratio, 0.0)
            assertEquals(selected.copy(groups = updated.groups), updated)
            assertEquals(updated.groups, store.stored!!.groups.map { it.toModel() })
            assertEquals("default", store.stored!!.selectedGroup)
            assertEquals(groupReads + 1, server.seen("GET", "/api/user/self/groups").size)
            assertEquals(statusReads, server.seen("GET", "/api/status").size)
            assertEquals(userReads, server.seen("GET", "/api/user/self").size)

            // 完成后再次打开会读取最新数据，撤掉的分组也随之移除。
            server.ok("GET", "/api/user/self/groups", GROUPS)
            assertTrue(controller.refreshGroups() is MapleResult.Success)
            assertEquals(listOf("default", "auto"), (state.value as MapleAccountState.SignedIn).groups.map { it.name })
            assertEquals(groupReads + 2, server.seen("GET", "/api/user/self/groups").size)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun failedSilentGroupRefreshKeepsTheExistingAccountAndGroups() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value
        val stored = store.stored
        server.on("GET", "/api/user/self/groups") { rejected("temporarily unavailable") }

        assertTrue(controller.refreshGroups() is MapleResult.Failure)

        assertEquals(before, state.value)
        assertEquals(stored, store.stored)
    }

    @Test
    fun silentLabelRefreshKeepsTheExistingKeyAndRoutingSelection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        val ensures = server.seen("POST", "/api/app/token/ensure").size
        server.ok("GET", "/api/user/self/groups", """{"auto":{"label":"智能选择","ratio":"auto"},"default":{"label":"Codex 92+缓","ratio":0.32}}""")

        assertTrue(controller.refreshGroups() is MapleResult.Success)

        val refreshed = state.value as MapleAccountState.SignedIn
        assertEquals("Codex 92+缓", refreshed.groupDisplayName("default"))
        assertEquals(before.copy(groups = refreshed.groups), refreshed)
        assertEquals(key, link.apiKey)
        assertEquals(ensures, server.seen("POST", "/api/app/token/ensure").size)
        assertEquals("Codex 92+缓", store.stored!!.groups.single { it.name == "default" }.toModel().displayName)
    }

    @Test
    fun silentPlatformRefreshUpdatesTheCacheWithoutReplacingTheKey() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        val ensures = server.seen("POST", "/api/app/token/ensure").size
        val updated = before.groups.map { it.copy(platform = "other") }
        server.ok("GET", "/api/user/self/groups", """{"default":{"desc":"Default","ratio":1,"platform":"other"},"auto":{"desc":"Auto","ratio":"auto","platform":"other"}}""")

        assertTrue(controller.refreshGroups() is MapleResult.Success)

        val refreshed = state.value as MapleAccountState.SignedIn
        assertEquals(before.copy(groups = updated), refreshed)
        assertEquals(updated, store.stored!!.groups.map { it.toModel() })
        assertEquals(key, link.apiKey)
        assertEquals(ensures, server.seen("POST", "/api/app/token/ensure").size)
    }

    @Test
    fun switchingRouteReplacesTheExistingKeyUsingTheRoutingNameRatherThanItsLabel() = runBlocking {
        val route = "codex - 企业级高稳专线 - 满智商  - 90+缓（禁止破甲，蒸馏）"
        val label = "Codex - 企业级高稳专线 - 满智商  - 92+缓（禁止破甲，蒸馏）"
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        server.ok("GET", "/api/user/self/groups", """{"$route":{"label":"$label","ratio":0.32},"auto":{"ratio":"auto"}}""")
        controller.refreshGroups()
        server.ok("POST", "/api/app/token/ensure", """{"id":43,"name":"$TOKEN_NAME","group":"$route","key":"sk-default-key"}""")

        assertTrue(controller.selectGroup(route) is MapleResult.Success)

        assertEquals("sk-default-key", link.apiKey)
        val selected = state.value as MapleAccountState.SignedIn
        assertEquals(route, selected.selectedGroup)
        assertEquals(route, selected.connection!!.group)
        assertEquals(label, selected.groupDisplayName(route))
        val body = Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").last().body).jsonObject
        assertEquals(route, body["group"]!!.jsonPrimitive.content)
        assertEquals(78, route.toByteArray(Charsets.UTF_8).size)
        assertEquals(route, server.seen("GET", "/api/app/models").last().query["group"])
    }

    @Test
    fun failedGroupSwitchKeepsThePreviousSelectionAndKey() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        server.on("POST", "/api/app/token/ensure") { Reply(400, """{"success":false,"message":"Invalid parameters"}""") }

        assertTrue(controller.selectGroup("default") is MapleResult.Failure)

        val after = state.value as MapleAccountState.SignedIn
        assertEquals(before.selectedGroup, after.selectedGroup)
        assertEquals(before.connection, after.connection)
        assertEquals(key, link.apiKey)
        assertEquals(before.selectedGroup, store.stored!!.selectedGroup)
        assertNotNull(after.connectionError)
    }

    @Test
    fun failedCatalogForANewGroupKeepsTheCurrentKeyAndModels() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        val models = link.applied
        server.ok("POST", "/api/app/token/ensure", """{"id":43,"name":"$TOKEN_NAME","group":"default","key":"sk-default-key"}""")
        server.on("GET", "/api/app/models") { rejected("catalog unavailable") }

        assertTrue(controller.selectGroup("default") is MapleResult.Failure)

        assertEquals(key, link.apiKey)
        assertEquals(models, link.applied)
        val after = state.value as MapleAccountState.SignedIn
        assertEquals(before.selectedGroup, after.selectedGroup)
        assertEquals(before.connection, after.connection)
    }

    @Test
    fun aKeyForAnotherGroupDoesNotReplaceTheCurrentConnection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        server.ok("POST", "/api/app/token/ensure", """{"id":43,"name":"$TOKEN_NAME","group":"auto","key":"sk-wrong-key"}""")

        assertTrue(controller.selectGroup("default") is MapleResult.Failure)

        assertEquals(key, link.apiKey)
        assertEquals(before.selectedGroup, (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertEquals(before.connection, (state.value as MapleAccountState.SignedIn).connection)
    }

    @Test
    fun restoringAFailedSelectionFromAnOlderVersionKeepsTheConnectedGroupAndKey() = runBlocking {
        store.stored = savedSession("at-1").copy(selectedGroup = "default")
        link.apiKey = "sk-existing"

        controller.start().join()

        val restored = state.value as MapleAccountState.SignedIn
        assertEquals("auto", restored.connection!!.group)
        assertEquals("auto", restored.selectedGroup)
        assertEquals("auto", store.stored!!.selectedGroup)
        assertEquals("sk-existing", link.apiKey)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
    }

    @Test
    fun successfulEmptyGroupRefreshRemovesOldGroupsAndPreservesTheSelectedModelConnection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        server.ok("GET", "/api/user/self/groups", "{}")

        assertTrue(controller.refreshGroups() is MapleResult.Success)

        assertEquals(before.copy(groups = emptyList()), state.value)
        assertTrue(store.stored!!.groups.isEmpty())
    }

    @Test
    fun oldGroupRefreshCannotReplaceOrDelayANewLoginEvenForTheSameAccount() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        server.on("GET", "/api/user/self/groups") {
            if (reads.getAndIncrement() == 0) {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                success("""{"stale":{"ratio":9}}""")
            } else {
                success(GROUPS)
            }
        }
        val old = async(start = CoroutineStart.UNDISPATCHED) { controller.refreshGroups() }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            controller.signOut(removeProvider = false)
            assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
            controller.connectJob!!.join()
            server.ok("GET", "/api/user/self/groups", """{"current":{"ratio":1}}""")
            assertTrue(withTimeout(5_000) { controller.refreshGroups() } is MapleResult.Success)
            val latest = state.value as MapleAccountState.SignedIn
            val stored = store.stored
            assertEquals(listOf("current"), latest.groups.map { it.name })
            release.countDown()

            assertTrue(withTimeout(5_000) { old.await() } is MapleResult.Failure)
            assertEquals(latest, state.value)
            assertEquals(stored, store.stored)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun signOutRemovingProviderClearsKeyAndSession() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        controller.signOut(removeProvider = true)

        assertEquals(MapleAccountState.SignedOut, state.value)
        assertNull(store.stored)
        assertEquals(1, link.cleared)
        assertEquals("", link.apiKey)
        assertEquals(1, server.seen("POST", "/api/user/auth/logout").size)
    }

    @Test
    fun signOutKeepingProviderLeavesTheKeyForInference() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        controller.signOut(removeProvider = false)

        assertEquals(MapleAccountState.SignedOut, state.value)
        assertEquals(0, link.cleared)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
    }

    @Test
    fun unknownGroupAndBlankRedeemCodeAreRejectedLocally() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        assertEquals(
            MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.groupUnknown("vip")),
            controller.selectGroup("vip"),
        )
        assertEquals(
            MapleResult.Failure(MapleFailureKind.Rejected, MapleAccountMessages.redeemCodeBlank()),
            controller.redeem("   "),
        )
        assertTrue(server.seen("POST", "/api/user/topup").isEmpty())
    }

    @Test
    fun failedPasswordSignInStaysSignedOutWithServerReason() = runBlocking {
        server.on("POST", "/api/user/login") { rejected("用户名或密码错误") }
        controller.start().join()

        assertEquals(
            MapleSignInResult.Failure(MapleFailureKind.Rejected, "用户名或密码错误"),
            controller.signIn("maple", "wrong"),
        )
        assertEquals(MapleAccountState.SignedOut, state.value)
        assertNull(store.stored)
    }

    @Test
    fun failedReplacementSignInRestoresTheCookieOnlySession() = runBlocking {
        server.on("POST", "/api/user/login") {
            Reply(200, """{"success":true,"data":{"id":7}}""", listOf("Set-Cookie" to "session=valid; Path=/; HttpOnly"))
        }
        server.on("GET", "/api/user/self") {
            if (it.cookie == "session=valid") success(USER) else Reply(401, """{"success":false}""")
        }
        server.ok("GET", "/api/user/self/groups", GROUPS)
        server.ok("GET", "/api/app/models", """[{"id":"claude-opus-5-5"},{"id":"house-model"}]""")
        server.ok("POST", "/api/app/token/ensure", """{"id":42,"name":"$TOKEN_NAME","group":"auto","key":"sk-$PLAIN_KEY"}""")
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob!!.join()
        server.on("POST", "/api/user/login") { rejected("wrong password") }

        assertTrue(controller.signIn("other", "wrong") is MapleSignInResult.Failure)
        assertTrue(controller.refresh() is MapleResult.Success)

        assertTrue(state.value is MapleAccountState.SignedIn)
        assertEquals("session=valid", server.seen("GET", "/api/user/self").last().cookie)
        assertTrue(server.seen("POST", "/api/user/auth/refresh").isEmpty())
    }

    @Test
    fun lateUnauthorizedRequestDoesNotReplayAfterSignOutAndSignIn() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("POST", "/api/user/topup") {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            Reply(401, """{"success":false,"message":"expired"}""")
        }
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val pending = async(Dispatchers.IO) { controller.redeem("CODE") }
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            controller.signOut(removeProvider = false)
            controller.signIn("maple", "secret")
            controller.connectJob!!.join()
        } finally {
            release.countDown()
        }

        assertTrue(pending.await() is MapleResult.Failure)
        assertEquals(1, server.seen("POST", "/api/user/topup").size)
        assertTrue(server.seen("POST", "/api/user/auth/refresh").isEmpty())
    }

    @Test
    fun appRequestRenewsTheSameSessionAndPreservesConflictData() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        server.on("GET", "/api/app/sync/state") {
            if (it.authorization == "Bearer at-1") Reply(401, """{"success":false}""")
            else Reply(409, """{"success":false,"code":"sync_conflict","data":{"rev":4,"blob":"ciphertext"}}""")
        }
        server.ok("POST", "/api/user/auth/refresh", """{"access_token":"at-new"}""")

        val response = controller.appRequest("GET", "/api/app/sync/state", null)

        assertEquals(409, response.status)
        assertTrue(response.body.contains("ciphertext"))
        assertEquals(listOf("Bearer at-1", "Bearer at-new"), server.seen("GET", "/api/app/sync/state").map { it.authorization })
    }

    @Test
    fun sameAccountNewSignInChangesIdentityWhileSessionRefreshKeepsIt() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val first = identity.value!!

        controller.refresh()
        assertEquals(first, identity.value)
        controller.signOut(removeProvider = false)
        assertNull(identity.value)
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        assertEquals(first.accountId, identity.value!!.accountId)
        assertTrue(first.generation < identity.value!!.generation)
    }

    @Test
    fun appRequestBoundToAnEarlierLoginStopsBeforeSending() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val previous = identity.value!!
        controller.signOut(removeProvider = false)
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        val failure = runCatching { controller.appRequest("PUT", "/api/app/sync/items/memory/global", "{}", previous) }.exceptionOrNull()

        assertTrue(failure is MapleApiException)
        assertEquals(MapleFailureKind.Unauthorized, (failure as MapleApiException).kind)
        assertTrue(server.seen("PUT", "/api/app/sync/items/memory/global").isEmpty())
    }

    @Test
    fun inferenceProofUsesInteractiveVerificationThenResumesTheSameEnsureBody() = runBlocking {
        server.on("POST", "/api/app/token/ensure") {
            if (it.securityProof == "proof-1") success("""{"id":42,"name":"$TOKEN_NAME","group":"auto","status":1,"key":"sk-$PLAIN_KEY"}""")
            else Reply(403, """{"success":false,"code":"SECURITY_PROOF_REQUIRED","message":"verification required"}""")
        }
        server.ok("POST", "/api/token/prepare-create", """{"operation":{"scope":"token.create","context":{"digest":"digest-1"}}}""")
        server.ok("GET", "/api/verify/methods", """{"methods":[{"method":"password","available":true}],"password_encryption_enabled":false}""")
        server.ok("POST", "/api/verify", """{"proof_token":"proof-1","expires_at":4102444800}""")
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        assertEquals(listOf("password"), (state.value as MapleAccountState.SignedIn).inferenceVerification!!.methods)
        assertEquals("", link.apiKey)
        val verified = controller.submitInferenceVerification("password", "secret")

        assertTrue(verified is MapleResult.Success)
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        val body = server.seen("POST", "/api/app/token/ensure").first().body
        assertEquals(body, server.seen("POST", "/api/token/prepare-create").single().body)
        assertEquals(body, server.seen("POST", "/api/app/token/ensure").last().body)
        assertTrue(server.seen("POST", "/api/token/42/key").isEmpty())
    }

    @Test
    fun deletedOrMovedBindingReusesOneProofAndKeepsOtherGroupsUntilSuccess() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val old = (state.value as MapleAccountState.SignedIn).connection
        val originalKey = link.apiKey
        val recoveryId = "af".repeat(32)
        installRecoveryRoutes()
        server.on("POST", "/api/app/token/ensure") {
            if (it.securityProof == "proof-1") success("""{"id":53,"name":"$TOKEN_NAME","group":"default","status":1,"key":"sk-new-binding"}""")
            else Reply(409, """{"success":false,"code":"token_credential_changed","data":{"recovery_id":"$recoveryId"}}""")
        }
        assertTrue(controller.selectGroup("default") is MapleResult.Failure)
        val pending = state.value as MapleAccountState.SignedIn
        assertEquals(listOf("password"), pending.inferenceVerification?.methods)
        assertEquals(old, pending.connection)
        assertEquals("auto", pending.selectedGroup)
        assertEquals(originalKey, link.apiKey)
        assertFalse(pending.toString().contains(recoveryId))
        assertTrue(server.seen("POST", "/api/verify").isEmpty())
        controller.selectGroup("default")
        val prepared = server.seen("POST", "/api/token/prepare-create").single().body
        val body = Json.parseToJsonElement(prepared).jsonObject
        assertEquals(recoveryId, body["recovery_id"]!!.jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").last().body).jsonObject.toMap(), body - "recovery_id")
        assertTrue(controller.submitInferenceVerification("password", "secret") is MapleResult.Success)
        assertEquals(prepared, server.seen("POST", "/api/app/token/ensure").last().body)
        assertEquals("sk-new-binding", link.apiKey)
        assertEquals("default", (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
    }

    @Test
    fun deletedBindingCanBeCancelledAndNeverPersistsItsRecoveryRequest() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        installRecoveryRoutes()
        server.on("POST", "/api/app/token/ensure") {
            Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"0".repeat(64)}"}}""")
        }
        controller.syncModelConnection()
        assertNotNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        controller.cancelInferenceVerification()
        withTimeout(3_000) { state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification == null } }
        assertTrue(controller.submitInferenceVerification("password", "secret") is MapleResult.Failure)
        assertTrue(server.seen("POST", "/api/verify").isEmpty())
        assertTrue(server.seen("POST", "/api/app/token/ensure").none { "recovery_id" in it.body })
        assertNull(store.stored?.connection)
    }

    @Test
    fun retryAfterCatalogFailureRechecksBindingBeforeWritingKey() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val previous = link.apiKey
        server.ok("POST", "/api/app/token/ensure", """{"id":43,"name":"$TOKEN_NAME","group":"default","key":"sk-no-longer-valid"}""")
        server.on("GET", "/api/app/models") { rejected("offline") }
        assertTrue(controller.selectGroup("default") is MapleResult.Failure)

        installRecoveryRoutes()
        server.ok("GET", "/api/app/models", """[{"id":"house-model"}]""")
        server.on("POST", "/api/app/token/ensure") {
            Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"a".repeat(64)}"}}""")
        }
        assertTrue(controller.selectGroup("default") is MapleResult.Failure)
        assertNotNull((state.value as MapleAccountState.SignedIn).inferenceVerification?.recoveryReason)
        assertEquals(previous, link.apiKey)
        assertEquals("auto", store.stored?.connection?.group)
    }

    @Test
    fun cancelledVerificationDropsLateProofBeforeRecovery() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        installRecoveryRoutes()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("POST", "/api/app/token/ensure") {
            Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"c".repeat(64)}"}}""")
        }
        server.on("POST", "/api/verify") {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            success("""{"proof_token":"proof-late"}""")
        }
        controller.selectGroup("default")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { controller.submitInferenceVerification("password", "secret") }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            controller.cancelInferenceVerification()
        } finally {
            release.countDown()
        }
        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Failure)
        withTimeout(5_000) { state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification == null } }
        assertTrue(server.seen("POST", "/api/app/token/ensure").none { it.securityProof != null })
        assertEquals("auto", store.stored?.connection?.group)
    }

    @Test
    fun protectedOrMalformedBindingConflictsNeverStartRecovery() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val original = (state.value as MapleAccountState.SignedIn).connection
        val valid = "0".repeat(64)
        for ((status, code, id) in listOf(
            Triple(409, "token_disabled", valid), Triple(409, "token_expired", valid),
            Triple(409, "insufficient_quota", valid), Triple(409, "token_limit_reached", valid),
            Triple(409, "token_credential_changed", ""), Triple(409, "token_deleted", "A".repeat(64)),
            Triple(409, "token_deleted", valid.drop(1)), Triple(400, "token_deleted", valid),
        )) {
            server.on("POST", "/api/app/token/ensure") {
                Reply(status, """{"success":false,"code":"$code","message":"old server error","data":{"recovery_id":"$id"}}""")
            }
            val failure = controller.selectGroup("default") as MapleResult.Failure
            assertFalse(failure.message.contains("old server error"))
            val signed = state.value as MapleAccountState.SignedIn
            assertNull(signed.inferenceVerification)
            assertEquals(original, signed.connection)
        }
        assertTrue(server.seen("POST", "/api/token/prepare-create").isEmpty())
    }

    @Test
    fun restoredConnectionWaitsForManualSyncBeforePreparingRecovery() = runBlocking {
        store.stored = savedSession("at-1").copy(connection = null)
        installRecoveryRoutes()
        server.on("POST", "/api/app/token/ensure") {
            Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"2".repeat(64)}"}}""")
        }
        controller.start().join()
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertTrue(server.seen("POST", "/api/token/prepare-create").isEmpty())
        controller.syncModelConnection()
        assertNotNull((state.value as MapleAccountState.SignedIn).inferenceVerification?.recoveryReason)
        assertEquals(1, server.seen("POST", "/api/token/prepare-create").size)
        assertTrue(server.seen("POST", "/api/app/token/ensure").none { "recovery_id" in it.body })
    }

    @Test
    fun firstModelChoiceRecoversInTheRequestedGroupAndChecksStaleBindingOnlyOnce() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        installRecoveryRoutes()
        val calls = AtomicInteger()
        server.on("POST", "/api/app/token/ensure") {
            when (calls.incrementAndGet()) {
                1 -> Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"b".repeat(64)}"}}""")
                2 -> Reply(409, """{"success":false,"code":"token_recovery_stale"}""")
                else -> success("""{"id":53,"name":"$TOKEN_NAME","group":"default","status":1,"key":"sk-new-binding"}""")
            }
        }
        choosing.confirmModelChoice("default", MapleModelFamily.ANTHROPIC)
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
        assertTrue(choosing.submitInferenceVerification("password", "secret") is MapleResult.Success)
        val requests = server.seen("POST", "/api/app/token/ensure")
        assertEquals(3, requests.size)
        assertEquals(requests.first().body, requests.last().body)
        assertNull(requests.last().securityProof)
        assertEquals("proof-1", requests[1].securityProof)
        assertTrue("recovery_id" in requests[1].body)
        assertEquals("default", store.stored!!.connection!!.group)
        assertFalse(store.stored!!.awaitingChoice)
    }

    @Test
    fun staleRecoveryDiscardsTheChallengeWithoutCreatingAgain() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        installRecoveryRoutes()
        server.on("POST", "/api/app/token/ensure") {
            if (it.securityProof != null) Reply(409, """{"success":false,"code":"token_recovery_stale"}""")
            else Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"${"1".repeat(64)}"}}""")
        }
        controller.selectGroup("default")
        assertNotNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertTrue(controller.submitInferenceVerification("password", "secret") is MapleResult.Failure)
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertEquals(1, server.seen("POST", "/api/app/token/ensure").count { "recovery_id" in it.body })
        assertEquals(1, server.seen("POST", "/api/token/prepare-create").size)
        assertEquals("auto", (state.value as MapleAccountState.SignedIn).selectedGroup)
    }

    private fun installRecoveryRoutes() {
        server.ok("POST", "/api/token/prepare-create", """{"operation":{"scope":"token.create","context":{"digest":"digest-r"}}}""")
        server.ok("GET", "/api/verify/methods", """{"methods":[{"method":"password","available":true}]}""")
        server.ok("POST", "/api/verify", """{"proof_token":"proof-1","scope":"token.create"}""")
    }

    @Test
    fun inferenceTokenNamesRespectTheUtf8ByteLimitWithoutSplittingCharacters() = runBlocking {
        val namedController = MapleAccountController(
            state, server.api(), store, link, scope, SilentLogger,
            deviceName = { "🌲".repeat(30) },
            deviceId = { "device-emoji" },
            awaitChoiceAfterSignIn = false,
        )
        namedController.start().join()
        namedController.signIn("maple", "secret")
        namedController.connectJob!!.join()
        val name = Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").single().body)
            .jsonObject["name"]!!.jsonPrimitive.content

        assertEquals(MapleBrand.ACCOUNT_TOKEN_NAME_PREFIX + "🌲".repeat(9), name)
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 50)
    }

    @Test
    fun browserProofWaitDoesNotHoldTheAccountLockOrSurviveGroupChangeAndSignOut() = runBlocking {
        val accountUrl = "https://account.example/".toHttpUrl()
        val localApi = MapleAccountApi(
            baseUrl = accountUrl,
            baseClient = OkHttpClient.Builder().addInterceptor { chain ->
                val original = chain.request()
                val local = server.url.newBuilder()
                    .encodedPath(original.url.encodedPath)
                    .encodedQuery(original.url.encodedQuery)
                    .build()
                chain.proceed(original.newBuilder().url(local).build())
            }.build(),
        )
        val browserController = MapleAccountController(
            state, localApi, store, link, scope, SilentLogger,
            deviceName = { "Pixel 9" }, clock = { NOW_MILLIS }, identity = identity, deviceId = { "device-1" },
            awaitChoiceAfterSignIn = false,
        )
        server.on("POST", "/api/app/token/ensure") {
            Reply(403, """{"success":false,"code":"SECURITY_PROOF_REQUIRED"}""")
        }
        server.ok("POST", "/api/token/prepare-create", """{"operation":{"scope":"token.create","context":{"digest":"digest-1"}}}""")
        server.ok("GET", "/api/verify/methods", """{"methods":[{"method":"passkey","available":true}]}""")
        val requestId = "r".repeat(43)
        server.ok("POST", "/api/app/token/proof/start", """{"request_id":"$requestId","verification_uri":"https://account.example/app-token-proof?request_id=$requestId","poll_uri":"/api/app/token/proof/poll","expires_at":${NOW_MILLIS / 1000 + 600},"interval":5}""")
        server.ok("POST", "/api/app/token/proof/cancel", "{}")
        browserController.start().join()
        assertEquals(MapleSignInResult.Success, browserController.signIn("maple", "secret"))
        browserController.connectJob!!.join()
        assertEquals(listOf("passkey"), (state.value as MapleAccountState.SignedIn).inferenceVerification!!.methods)

        browserController.startBrowserInferenceVerification()
        withTimeout(5_000) {
            state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification?.browser is MapleTokenBrowserState.AwaitingApproval }
        }
        assertEquals("https://account.example/app-token-proof?request_id=$requestId", browserController.takeInferenceVerificationBrowserUrl())
        assertNull(browserController.takeInferenceVerificationBrowserUrl())
        assertTrue(browserController.selectGroup("default") is MapleResult.Failure)
        val changed = state.value as MapleAccountState.SignedIn
        assertEquals("default", changed.selectedGroup)
        assertEquals(MapleTokenBrowserState.Idle, changed.inferenceVerification!!.browser)
        assertNull(browserController.takeInferenceVerificationBrowserUrl())
        val preparedBodies = server.seen("POST", "/api/token/prepare-create").map { Json.parseToJsonElement(it.body).jsonObject }
        assertEquals(listOf("auto", "default"), preparedBodies.map { it["group"]!!.jsonPrimitive.content })
        browserController.startBrowserInferenceVerification()
        withTimeout(5_000) {
            state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification?.browser is MapleTokenBrowserState.AwaitingApproval }
        }
        assertEquals("https://account.example/app-token-proof?request_id=$requestId", browserController.takeInferenceVerificationBrowserUrl())
        withTimeout(4_000) { browserController.signOut(removeProvider = false) }

        assertEquals(MapleAccountState.SignedOut, state.value)
        assertNull(identity.value)
        assertNull(browserController.takeInferenceVerificationBrowserUrl())
        assertEquals(2, server.seen("POST", "/api/app/token/ensure").size)
        assertEquals("", link.apiKey)
    }

    /** 产品默认：登录后先等用户选择模型与分组。 */
    private fun choosingController() = MapleAccountController(
        state = state,
        api = server.api(),
        sessions = store,
        provider = link,
        scope = scope,
        logger = SilentLogger,
        deviceName = { "Pixel 9" },
        clock = { NOW_MILLIS },
        identity = identity,
        deviceId = { "device-1" },
        imageConnection = images,
    )

    @Test
    fun imageGroupModelsRemainAvailableWithoutCreatingAKeyOrChangingChatChoice() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS
        val before = state.value

        val listed = choosing.groupImageModels("default") as MapleResult.Success

        assertEquals(listOf("gpt-image-2.6-flare", "gpt-image-2.5-flare"), listed.value.map { it.modelId })
        assertEquals(MapleResult.Success(listOf("gpt-image-2.6-flare", "gpt-image-2.5-flare")), choosing.groupModels("default"))
        assertEquals(before, state.value)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
        assertTrue(images.saved.isEmpty())
    }

    @Test
    fun selectingFreeImageGroupUsesTheExistingMainProviderWithoutSeparateImageSetup() = runBlocking {
        val route = "Free 生图"
        val ids = listOf("gpt-image-2.5-flare", "gpt-image-2.6-flare", "gpt-image-2.6", "gpt-image-1k-th",
            "gpt-image-2.5-sunburst", "gpt-image-2.6-sunburst", "gpt-image-2", "gpt-image-2.5")
        account.models = ids.joinToString(prefix = "[", postfix = "]") { """{"id":"$it"}""" }
        server.ok("GET", "/api/user/self/groups", """{"$route":{"label":"Free 生图","ratio":0}}""")
        val choosing = choosingController()
        choosing.start().join()
        assertEquals(MapleSignInResult.Success, choosing.signIn("maple", "secret"))
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())

        val result = choosing.selectGroup(route) as MapleResult.Success

        assertEquals(route, result.value.group)
        assertEquals(8, result.value.modelCount)
        assertEquals(ids, link.applied.map { it.modelId })
        assertEquals(ids.first(), link.selectedModelId)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        assertEquals(1, server.seen("POST", "/api/app/token/ensure").size)
        assertEquals(route, server.seen("GET", "/api/app/models").single().query["group"])
        assertTrue(images.saved.isEmpty())
        assertEquals(route, (state.value as MapleAccountState.SignedIn).connection!!.group)
    }

    @Test
    fun imageConnectionKeepsTheExistingChatKeyGroupModelsAndSelection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        val storedBefore = store.stored
        val key = link.apiKey
        val models = link.applied
        val selected = link.selectedModelId
        val selections = link.selectedDefault
        account.models = IMAGE_MODELS

        val result = controller.connectImageGeneration("default", "gpt-image-2.6-flare") as MapleResult.Success

        assertEquals("default", result.value.group)
        assertEquals(2, result.value.modelCount)
        val after = state.value as MapleAccountState.SignedIn
        assertEquals(before.copy(imageConnection = result.value), after)
        assertEquals(storedBefore, store.stored)
        assertEquals(key, link.apiKey)
        assertEquals(models, link.applied)
        assertEquals(selected, link.selectedModelId)
        assertEquals(selections, link.selectedDefault)
        assertEquals(listOf(FakeImageConnection.Saved(7, "default", "gpt-image-2.6-flare", "sk-$PLAIN_KEY")), images.saved)
        val body = Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").last().body).jsonObject
        assertEquals("device-1", body["device_id"]!!.jsonPrimitive.content)
        assertEquals("default", body["group"]!!.jsonPrimitive.content)
    }

    @Test
    fun automaticImageConnectionUsesTheSameAccountFlowWithoutChangingTheChatConnection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val chat = state.value as MapleAccountState.SignedIn
        val chatKey = link.apiKey
        account.models = IMAGE_MODELS

        val result = controller.connectImageGeneration("default", "gpt-image-2.6-flare",
            onlyIfUnset = true, expectedIdentity = identity.value) as MapleResult.Success

        assertEquals(chat.connection, (state.value as MapleAccountState.SignedIn).connection)
        assertEquals(chat.selectedGroup, (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertEquals(chatKey, link.apiKey)
        assertEquals("gpt-image-2.6-flare", images.saved.single().model)
        assertEquals(result.value, (state.value as MapleAccountState.SignedIn).imageConnection)
    }

    @Test
    fun automaticImageConnectionHonorsAUserChoiceMadeWhileTheRequestWasInFlight() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val chat = (state.value as MapleAccountState.SignedIn).connection
        account.models = IMAGE_MODELS
        images.userConfigured = true

        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare", onlyIfUnset = true) is MapleResult.Failure)
        assertTrue(images.saved.isEmpty())
        assertEquals(chat, (state.value as MapleAccountState.SignedIn).connection)
    }

    @Test
    fun automaticImageSetupDoesNotCancelAnExistingManualImageVerification() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        account.models = IMAGE_MODELS
        installImageProofRoutes()
        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)
        val verification = (state.value as MapleAccountState.SignedIn).inferenceVerification
        val requests = server.seen("POST", "/api/app/token/ensure").size

        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.5-flare", onlyIfUnset = true) is MapleResult.Failure)

        assertEquals(verification, (state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertEquals(requests, server.seen("POST", "/api/app/token/ensure").size)
        assertTrue(controller.submitInferenceVerification("password", "secret") is MapleResult.Success)
        assertEquals("gpt-image-2.6-flare", images.saved.single().model)
    }

    @Test
    fun automaticImageSetupDoesNotOpenAVerificationPromptAndCanBeConnectedManuallyLater() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        account.models = IMAGE_MODELS
        installImageProofRoutes()

        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare", onlyIfUnset = true) is MapleResult.Failure)
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        assertTrue(server.seen("POST", "/api/token/prepare-create").isEmpty())
        assertTrue(images.saved.isEmpty())
        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)
        assertNotNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
    }

    @Test
    fun automaticImageSetupAfterLoginDoesNotRequireOrCompleteThePendingChatChoice() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        val before = state.value as MapleAccountState.SignedIn
        assertTrue(before.awaitingChoice)
        account.models = IMAGE_MODELS

        assertTrue(choosing.connectImageGeneration("default", "gpt-image-2.6-flare",
            onlyIfUnset = true, expectedIdentity = identity.value) is MapleResult.Success)

        val after = state.value as MapleAccountState.SignedIn
        assertTrue(after.awaitingChoice)
        assertEquals(before.connection, after.connection)
        assertEquals(before.selectedGroup, after.selectedGroup)
        assertEquals("", link.apiKey)
        assertEquals("gpt-image-2.6-flare", images.saved.single().model)
    }

    @Test
    fun missingImageModelOrUnknownGroupDoesNotCreateAKey() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS

        assertTrue(choosing.connectImageGeneration("missing", "gpt-image-2.6-flare") is MapleResult.Failure)
        assertTrue(choosing.connectImageGeneration("default", "not-listed") is MapleResult.Failure)

        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
        assertTrue(images.saved.isEmpty())
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
    }

    @Test
    fun imageProofResumesTheExactRequestAndNeverEntersTheChatConnection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val chat = state.value as MapleAccountState.SignedIn
        val key = link.apiKey
        account.models = IMAGE_MODELS
        installImageProofRoutes()

        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)
        val verification = (state.value as MapleAccountState.SignedIn).inferenceVerification!!
        assertEquals(MapleInferencePurpose.IMAGE, verification.purpose)
        assertTrue(images.saved.isEmpty())
        val beforeDuplicate = server.seen("POST", "/api/app/token/ensure").size
        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)
        assertEquals(beforeDuplicate, server.seen("POST", "/api/app/token/ensure").size)

        val result = controller.submitInferenceVerification("password", "secret") as MapleResult.Success

        assertEquals("default", result.value.group)
        assertEquals(chat.connection, (state.value as MapleAccountState.SignedIn).connection)
        assertEquals(chat.selectedGroup, (state.value as MapleAccountState.SignedIn).selectedGroup)
        assertEquals(key, link.apiKey)
        assertEquals("sk-image-key", images.saved.single().apiKey)
        assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
        val prepared = server.seen("POST", "/api/token/prepare-create").single().body
        assertEquals(prepared, server.seen("POST", "/api/app/token/ensure").last().body)
        assertEquals(prepared, server.seen("POST", "/api/app/token/ensure")[1].body)
    }

    @Test
    fun cancelledImageVerificationDoesNotSaveAKeyOrChangeChatConnection() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS
        installImageProofRoutes()
        assertTrue(choosing.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)

        choosing.cancelInferenceVerification()
        withTimeout(3_000) { state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification == null } }
        assertTrue(choosing.submitInferenceVerification("password", "secret") is MapleResult.Failure)

        assertTrue(images.saved.isEmpty())
        assertEquals("", link.apiKey)
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
        assertTrue(server.seen("POST", "/api/app/token/ensure").none { it.securityProof != null })
    }

    @Test
    fun imageKeySaveFailureReturnsItsReasonAndRetainsTheChatConnection() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        account.models = IMAGE_MODELS
        images.failure = IOException("image credentials write failed")

        val result = controller.connectImageGeneration("default", "gpt-image-2.6-flare") as MapleResult.Failure

        assertTrue(result.message.contains("image credentials write failed"))
        val after = state.value as MapleAccountState.SignedIn
        assertEquals(before.copy(imageConnectionError = result.message), after)
        assertTrue(images.saved.isEmpty())
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
    }

    @Test
    fun imageRecoveryClearsOnlyTheImageBindingAndPreservesTheExactProofBody() = runBlocking {
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()
        val before = state.value as MapleAccountState.SignedIn
        account.models = IMAGE_MODELS
        installImageProofRoutes(recoveryId = "ab".repeat(32))

        assertTrue(controller.connectImageGeneration("default", "gpt-image-2.6-flare") is MapleResult.Failure)
        assertEquals(listOf(7L to "default"), images.clearedBindings)
        assertEquals(before.connection, (state.value as MapleAccountState.SignedIn).connection)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)

        assertTrue(controller.submitInferenceVerification("password", "secret") is MapleResult.Success)

        val prepared = server.seen("POST", "/api/token/prepare-create").single().body
        assertTrue(prepared.contains("\"recovery_id\":\"${"ab".repeat(32)}\""))
        assertEquals(prepared, server.seen("POST", "/api/app/token/ensure").last().body)
        assertEquals(before.selectedGroup, (state.value as MapleAccountState.SignedIn).selectedGroup)
    }

    @Test
    fun cancelledImageVerificationDropsALateIssuedTokenBeforeSaving() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS
        installImageProofRoutes()
        val completing = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("POST", "/api/app/token/ensure") {
            if (it.securityProof != null) {
                completing.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                success("""{"id":53,"name":"$TOKEN_NAME","group":"default","status":1,"key":"sk-late-image"}""")
            } else Reply(403, """{"success":false,"code":"SECURITY_PROOF_REQUIRED"}""")
        }
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { choosing.submitInferenceVerification("password", "secret") }
        try {
            assertTrue(completing.await(5, TimeUnit.SECONDS))
            choosing.cancelInferenceVerification()
        } finally {
            release.countDown()
        }

        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Failure)
        withTimeout(5_000) { state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification == null } }
        assertTrue(images.saved.isEmpty())
        assertNull((state.value as MapleAccountState.SignedIn).imageConnection)
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
        assertEquals("", link.apiKey)
    }

    @Test
    fun imageProofKeepsVerificationUntilTheConnectionReceiptIsPublished() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        installImageProofRoutes()
        val catalog = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        server.on("GET", "/api/app/models") {
            if (reads.incrementAndGet() == 2) {
                catalog.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            success(IMAGE_MODELS)
        }
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { choosing.submitInferenceVerification("password", "secret") }
        try {
            assertTrue(catalog.await(5, TimeUnit.SECONDS))
            val pending = state.value as MapleAccountState.SignedIn
            assertEquals(MapleInferencePurpose.IMAGE, pending.inferenceVerification?.purpose)
            assertTrue(pending.inferenceVerification?.submitting == true)
            assertNull(pending.imageConnection)
        } finally {
            release.countDown()
        }

        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Success)
        val completed = state.value as MapleAccountState.SignedIn
        assertNull(completed.inferenceVerification)
        assertNotNull(completed.imageConnection)
        assertEquals("gpt-image-2.6-flare", images.saved.single().model)
    }

    @Test
    fun imageProofSaveFailureClearsTheConsumedVerificationAndRetainsItsReason() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS
        installImageProofRoutes()
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        images.failure = IOException("image configuration write failed")

        val result = choosing.submitInferenceVerification("password", "secret") as MapleResult.Failure

        val failed = state.value as MapleAccountState.SignedIn
        assertNull(failed.inferenceVerification)
        assertNull(failed.imageConnection)
        assertEquals(result.message, failed.imageConnectionError)
        assertTrue(result.message.contains("image configuration write failed"))
        assertTrue(images.saved.isEmpty())
        val completedRequests = server.seen("POST", "/api/app/token/ensure").size
        assertTrue(choosing.submitInferenceVerification("password", "secret") is MapleResult.Failure)
        assertEquals(completedRequests, server.seen("POST", "/api/app/token/ensure").size)
    }

    @Test
    fun cancellingAfterImageProofDropsTheLateCatalogBeforeSaving() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        installImageProofRoutes()
        val catalog = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        server.on("GET", "/api/app/models") {
            if (reads.incrementAndGet() == 2) {
                catalog.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            success(IMAGE_MODELS)
        }
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { choosing.submitInferenceVerification("password", "secret") }
        try {
            assertTrue(catalog.await(5, TimeUnit.SECONDS))
            choosing.cancelInferenceVerification()
        } finally {
            release.countDown()
        }

        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Failure)
        withTimeout(5_000) { state.first { (it as? MapleAccountState.SignedIn)?.inferenceVerification == null } }
        assertTrue(images.saved.isEmpty())
        assertNull((state.value as MapleAccountState.SignedIn).imageConnection)
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
    }

    @Test
    fun changingImageModelAfterProofDropsThePreviousCatalogBeforeSaving() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        installImageProofRoutes()
        val catalog = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        server.on("GET", "/api/app/models") {
            if (reads.incrementAndGet() == 2) {
                catalog.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            success(IMAGE_MODELS)
        }
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { choosing.submitInferenceVerification("password", "secret") }
        assertTrue(catalog.await(5, TimeUnit.SECONDS))
        val switched = async(start = CoroutineStart.UNDISPATCHED) {
            choosing.connectImageGeneration("default", "gpt-image-2.5-flare")
        }
        release.countDown()

        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Failure)
        assertTrue(withTimeout(5_000) { switched.await() } is MapleResult.Failure)
        assertTrue(images.saved.isEmpty())
        assertTrue(choosing.submitInferenceVerification("password", "secret") is MapleResult.Success)
        assertEquals("gpt-image-2.5-flare", images.saved.single().model)
    }

    @Test
    fun cancellingImageConnectionWithoutProofDropsTheLateIssuedKey() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        val before = state.value as MapleAccountState.SignedIn
        val storedBefore = store.stored
        val previousIdentity = identity.value
        val previousChatKey = link.apiKey
        account.models = IMAGE_MODELS
        val ensuring = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("POST", "/api/app/token/ensure") {
            ensuring.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            success("""{"id":53,"name":"$TOKEN_NAME","group":"default","status":1,"key":"sk-late-image"}""")
        }
        val submitted = async(start = CoroutineStart.UNDISPATCHED) {
            choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        }
        try {
            assertTrue(ensuring.await(5, TimeUnit.SECONDS))
            assertNull((state.value as MapleAccountState.SignedIn).inferenceVerification)
            choosing.cancelInferenceVerification()
        } finally {
            release.countDown()
        }

        val result = withTimeout(5_000) { submitted.await() } as MapleResult.Failure
        assertEquals(MapleFailureKind.Rejected, result.kind)
        assertTrue(images.saved.isEmpty())
        assertEquals(before, state.value)
        assertEquals(storedBefore, store.stored)
        assertEquals(previousIdentity, identity.value)
        assertEquals(previousChatKey, link.apiKey)
        assertTrue(server.seen("POST", "/api/user/auth/refresh").isEmpty())
    }

    @Test
    fun changingImageModelDuringVerificationIsolatesTheLateProof() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        account.models = IMAGE_MODELS
        installImageProofRoutes()
        val verifying = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.on("POST", "/api/verify") {
            verifying.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            success("""{"proof_token":"proof-1"}""")
        }
        choosing.connectImageGeneration("default", "gpt-image-2.6-flare")
        val submitted = async(start = CoroutineStart.UNDISPATCHED) { choosing.submitInferenceVerification("password", "secret") }
        assertTrue(verifying.await(5, TimeUnit.SECONDS))
        val switched = async(start = CoroutineStart.UNDISPATCHED) {
            choosing.connectImageGeneration("default", "gpt-image-2.5-flare")
        }
        release.countDown()

        assertTrue(withTimeout(5_000) { submitted.await() } is MapleResult.Failure)
        assertTrue(withTimeout(5_000) { switched.await() } is MapleResult.Failure)
        assertTrue(server.seen("POST", "/api/app/token/ensure").none { it.securityProof != null })
        assertTrue(images.saved.isEmpty())

        assertTrue(choosing.submitInferenceVerification("password", "secret") is MapleResult.Success)
        assertEquals("gpt-image-2.5-flare", images.saved.single().model)
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
    }

    @Test
    fun imageKeyRemovalFollowsExplicitLogoutChoice() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        choosing.signOut(removeProvider = false)
        assertTrue(images.clearedAccounts.isEmpty())

        choosing.signIn("maple", "secret")
        choosing.signOut(removeProvider = true)
        assertEquals(listOf(7L), images.clearedAccounts)
    }

    @Test
    fun failedChatKeyRemovalDoesNotSkipImageKeyRemoval() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")
        link.clearFailure = IOException("chat clear failed")

        choosing.signOut(removeProvider = true)

        assertEquals(listOf(7L), images.clearedAccounts)
        assertEquals(MapleAccountState.SignedOut, state.value)
    }

    private fun installImageProofRoutes(recoveryId: String? = null) {
        server.on("POST", "/api/app/token/ensure") {
            if (it.securityProof == "proof-1") success("""{"id":53,"name":"$TOKEN_NAME","group":"default","status":1,"key":"sk-image-key"}""")
            else if (recoveryId != null) Reply(409, """{"success":false,"code":"token_deleted","data":{"recovery_id":"$recoveryId"}}""")
            else Reply(403, """{"success":false,"code":"SECURITY_PROOF_REQUIRED"}""")
        }
        server.ok("POST", "/api/token/prepare-create", """{"operation":{"scope":"token.create","context":{"digest":"image-digest"}}}""")
        server.ok("GET", "/api/verify/methods", """{"methods":[{"method":"password","available":true}],"password_encryption_enabled":false}""")
        server.ok("POST", "/api/verify", """{"proof_token":"proof-1","expires_at":4102444800}""")
    }

    @Test
    fun signInWaitsForTheUserChoiceBeforeCreatingAKey() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        assertEquals(MapleSignInResult.Success, choosing.signIn("maple", "secret"))

        val signedIn = state.value as MapleAccountState.SignedIn
        assertTrue(signedIn.awaitingChoice)
        assertFalse(signedIn.refreshing)
        assertNull(signedIn.connection)
        assertNull(choosing.connectJob)
        assertTrue(store.stored!!.awaitingChoice)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
        assertEquals("", link.apiKey)

        // 手动同步也不替用户决定。
        assertTrue(choosing.syncModelConnection() is MapleResult.Failure)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
    }

    @Test
    fun groupModelsReadsTheCatalogWithoutCreatingAKey() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")

        assertEquals(MapleResult.Success(listOf("claude-opus-5-5", "house-model")), choosing.groupModels("auto"))
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
    }

    @Test
    fun confirmingAChoiceCreatesTheKeyAndPrefersTheChosenFamily() = runBlocking {
        account.models = """[{"id":"gpt-6.3-astra","tool_call":true,"context_window":1000000},{"id":"claude-opus-5-5","tool_call":true,"context_window":128000},{"id":"house-model"}]"""
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")

        val result = choosing.confirmModelChoice("auto", MapleModelFamily.ANTHROPIC)

        assertTrue(result is MapleResult.Success)
        val signedIn = state.value as MapleAccountState.SignedIn
        assertFalse(signedIn.awaitingChoice)
        assertEquals("auto", signedIn.selectedGroup)
        assertNotNull(signedIn.connection)
        assertFalse(store.stored!!.awaitingChoice)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        assertEquals("claude-opus-5-5", link.familySelected)
        assertEquals("claude-opus-5-5", link.selectedModelId)
        assertEquals(0, link.selectedDefault)
        val ensured = Json.parseToJsonElement(server.seen("POST", "/api/app/token/ensure").single().body).jsonObject
        assertEquals("auto", ensured["group"]!!.jsonPrimitive.content)
    }

    @Test
    fun confirmingOpenAiFamilyUsesVersionOrderingOnlyWithinThatFamily() = runBlocking {
        account.models = """[{"id":"claude-opus-5-5","tool_call":true,"context_window":2000000},{"id":"gpt-6.1","tool_call":true,"context_window":1000000},{"id":"gpt-6.2-sol","tool_call":true,"context_window":500000},{"id":"gpt-6.3-astra","tool_call":true,"context_window":128000}]"""
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")

        assertTrue(choosing.confirmModelChoice("auto", MapleModelFamily.OPENAI) is MapleResult.Success)

        assertEquals("gpt-6.3-astra", link.familySelected)
        assertEquals("gpt-6.3-astra", link.selectedModelId)
        assertEquals(0, link.selectedDefault)
        assertEquals("auto", (state.value as MapleAccountState.SignedIn).selectedGroup)
    }

    @Test
    fun aFamilyWithoutSyncedModelsFallsBackToTheDefaultSelection() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")

        assertTrue(choosing.confirmModelChoice("auto", MapleModelFamily.OPENAI) is MapleResult.Success)

        assertNull(link.familySelected)
        assertEquals(1, link.selectedDefault)
        assertEquals("claude-opus-5-5", link.selectedModelId)
    }

    @Test
    fun confirmingAnUnknownGroupIsRejectedAndKeepsWaiting() = runBlocking {
        val choosing = choosingController()
        choosing.start().join()
        choosing.signIn("maple", "secret")

        assertTrue(choosing.confirmModelChoice("missing-group", MapleModelFamily.ANTHROPIC) is MapleResult.Failure)

        assertTrue((state.value as MapleAccountState.SignedIn).awaitingChoice)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
    }

    @Test
    fun restoringASessionThatIsStillChoosingDoesNotCreateAKey() = runBlocking {
        store.stored = savedSession("at-1").copy(connection = null, awaitingChoice = true)

        choosingController().start().join()

        val signedIn = state.value as MapleAccountState.SignedIn
        assertTrue(signedIn.awaitingChoice)
        assertNull(signedIn.connection)
        assertTrue(server.seen("POST", "/api/app/token/ensure").isEmpty())
    }

    @Test
    fun modelFamiliesFollowTheModelNames() {
        assertEquals(MapleModelFamily.ANTHROPIC, MapleModelFamily.of("claude-opus-5-5"))
        assertEquals(MapleModelFamily.OPENAI, MapleModelFamily.of("gpt-5.2-codex"))
        assertEquals(MapleModelFamily.OPENAI, MapleModelFamily.of("o4-mini"))
        assertEquals(MapleModelFamily.DOMESTIC, MapleModelFamily.of("deepseek-ai/DeepSeek-V3.2"))
        assertEquals(MapleModelFamily.DOMESTIC, MapleModelFamily.of("kimi-k2"))
        assertEquals(MapleModelFamily.DOMESTIC, MapleModelFamily.of("glm-4.6"))
        assertEquals(MapleModelFamily.OTHER, MapleModelFamily.of("gemini-3-pro"))
        assertEquals(MapleModelFamily.OTHER, MapleModelFamily.of("house-model"))
        assertEquals(
            mapOf(MapleModelFamily.ANTHROPIC to 2, MapleModelFamily.OTHER to 1),
            MapleModelFamily.countsOf(listOf("claude-a", "claude-b", "house-model")),
        )
    }

    private fun savedSession(accessToken: String) = MapleStoredSession(
        userId = 7,
        accessToken = accessToken,
        sessionId = "sid-1",
        selectedGroup = "auto",
        user = MapleStoredSession.StoredUser(id = 7, username = "maple"),
        groups = listOf(MapleStoredSession.StoredGroup("auto", automatic = true)),
        connection = MapleStoredSession.StoredConnection("auto", TOKEN_NAME, "sk-abcd****wxyz", 2, 1L),
    )

    private class AccountRoutes(server: MapleAccountServerFixture) {
        @Volatile
        var validToken = "at-1"
        @Volatile
        var models = """[{"id":"claude-opus-5-5"},{"id":"house-model"}]"""
        val tokens: MutableList<String> = Collections.synchronizedList(mutableListOf())

        init {
            server.ok("GET", "/api/status", STATUS)
            server.ok("POST", "/api/user/login", signed("at-1"))
            server.on("GET", "/api/user/self") { authorized(it) { success(USER) } }
            server.on("GET", "/api/user/self/groups") { authorized(it) { success(GROUPS) } }
            server.on("POST", "/api/app/token/ensure") { seen ->
                authorized(seen) {
                    val body = Json.parseToJsonElement(seen.body).jsonObject
                    val name = body["name"]!!.jsonPrimitive.content
                    val group = body["group"]!!.jsonPrimitive.content
                    val existing = synchronized(tokens) {
                        tokens.map { Json.parseToJsonElement(it).jsonObject }
                            .firstOrNull { it["name"]!!.jsonPrimitive.content == name && it["group"]!!.jsonPrimitive.content == group }
                    }
                    if (existing?.get("status")?.jsonPrimitive?.content == "2") {
                        rejected(MapleAccountMessages.tokenUnusable(name, group))
                    } else {
                        success("""{"id":42,"name":"$name","group":"$group","status":1,"key":"sk-$PLAIN_KEY","created":${existing == null}}""")
                    }
                }
            }
            server.on("GET", "/api/token/search") {
                authorized(it) {
                    val items = synchronized(tokens) { tokens.joinToString(",") }
                    success("""{"items":[$items],"total":${tokens.size}}""")
                }
            }
            server.on("POST", "/api/token/") { seen ->
                authorized(seen) {
                    val body = Json.parseToJsonElement(seen.body).jsonObject
                    tokens += token(42, body["name"]!!.jsonPrimitive.content, body["group"]!!.jsonPrimitive.content)
                    Reply(200, """{"success":true,"message":""}""")
                }
            }
            server.on("POST", "/api/token/42/key") { authorized(it) { success("""{"key":"$PLAIN_KEY"}""") } }
            server.on("GET", "/api/user/models") { authorized(it) { success("""["claude-opus-5-5","house-model"]""") } }
            server.on("GET", "/api/app/models") { authorized(it) { success(models) } }
            server.on("POST", "/api/user/auth/logout") { Reply(200, """{"success":true,"message":""}""") }
        }

        private fun authorized(seen: Seen, reply: () -> Reply): Reply =
            if (seen.authorization == "Bearer $validToken") {
                reply()
            } else {
                Reply(401, """{"success":false,"message":"access token 已过期"}""")
            }
    }

    private class MemorySessionStore : MapleSessionStore {
        @Volatile
        var stored: MapleStoredSession? = null

        override fun read(): MapleStoredSession? = stored

        override fun write(session: MapleStoredSession) {
            stored = session
        }

        override fun clear() {
            stored = null
        }
    }

    private class FakeImageConnection : MapleImageConnection {
        data class Saved(val accountId: Long, val group: String, val model: String, val apiKey: String)
        val saved = mutableListOf<Saved>()
        val clearedBindings = mutableListOf<Pair<Long, String>>()
        val clearedAccounts = mutableListOf<Long>()
        var failure: Exception? = null
        var userConfigured = false

        override suspend fun saveIfUnset(accountId: Long, group: String, modelId: String, apiKey: String): Boolean {
            if (userConfigured) return false
            save(accountId, group, modelId, apiKey)
            return true
        }

        override suspend fun save(accountId: Long, group: String, modelId: String, apiKey: String) {
            failure?.let { throw it }
            saved += Saved(accountId, group, modelId, apiKey)
        }

        override suspend fun clearBoundKey(accountId: Long, group: String) {
            clearedBindings += accountId to group
        }

        override suspend fun clear(accountId: Long) {
            clearedAccounts += accountId
        }
    }

    private class FakeProviderLink : MapleProviderLink {
        @Volatile var registered = 0
        @Volatile var usableSelection = false
        @Volatile var apiKey = ""
        @Volatile var applied: List<Model> = emptyList()
        @Volatile var selectedDefault = 0
        @Volatile var selectedModelId: String? = null
        @Volatile var cleared = 0
        var clearFailure: Exception? = null
        @Volatile var catalog: Result<List<Model>> = Result.success(
            listOf(
                Model(id = "r1", modelId = "claude-opus-5-5", displayName = "claude-opus-5-5", source = ModelSource.REMOTE),
                Model(id = "r2", modelId = "house-model", displayName = "house-model", source = ModelSource.REMOTE),
            ),
        )

        override suspend fun ensureRegistered() {
            registered++
        }

        override suspend fun hasUsableSelection(): Boolean = usableSelection

        override suspend fun writeKey(apiKey: String): ProviderSetting {
            this.apiKey = apiKey
            return OpenAiCompatibleProviderSetting(
                id = MapleBrand.PROVIDER_ID,
                name = MapleBrand.SERVICE_NAME,
                baseUrl = MapleBrand.OPENAI_BASE_URL,
                apiKey = apiKey,
                isBuiltIn = true,
            )
        }

        override suspend fun fetchCatalog(provider: ProviderSetting): Result<List<Model>> = catalog

        override suspend fun applyModels(provider: ProviderSetting, models: List<Model>): Int {
            applied = models
            return models.size
        }

        override suspend fun selectDefaultModel() {
            selectedDefault++
            val chosen = MapleModelCatalog.pickDefault(applied) ?: return
            selectedModelId = chosen.modelId
            usableSelection = true
        }

        /** 按家族选中的模型；没有符合条件的模型时为 null。 */
        @Volatile var familySelected: String? = null

        override suspend fun selectDefaultModel(matching: (Model) -> Boolean): Boolean {
            val chosen = MapleModelCatalog.pickDefault(applied.filter(matching)) ?: return false
            familySelected = chosen.modelId
            selectedModelId = chosen.modelId
            usableSelection = true
            return true
        }

        override suspend fun clear() {
            clearFailure?.let { throw it }
            cleared++
            apiKey = ""
        }
    }

    private object SilentLogger : AgentLogger {
        override fun debug(message: () -> String) = Unit

        override fun info(message: String) = Unit

        override fun warn(message: String) = Unit

        override fun error(message: String, throwable: Throwable?) = Unit
    }

    private companion object {
        const val NOW_MILLIS = 1_765_000_000_000L
        const val TOKEN_NAME = "Maple_Code / Pixel 9"
        const val PLAIN_KEY = "abcdefghijklmnopqrstuvwxyz"
        const val IMAGE_MODELS = """[{"id":"gpt-image-2.6-flare","output_modalities":["image"]},{"id":"gpt-image-2.5-flare","output_modalities":["image"]}]"""

        fun token(id: Long, name: String, group: String, status: Int = 1) =
            """{"id":$id,"name":"$name","group":"$group","status":$status,"expired_time":-1,"key":"abcd****wxyz"}"""
    }
}
