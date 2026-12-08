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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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

class MapleAccountControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MapleAccountServerFixture()
    private val account = AccountRoutes(server)
    private val store = MemorySessionStore()
    private val link = FakeProviderLink()
    private val state = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)
    private val controller = MapleAccountController(
        state = state,
        api = server.api(),
        sessions = store,
        provider = link,
        scope = scope,
        logger = SilentLogger,
        deviceName = { "Pixel 9" },
        clock = { NOW_MILLIS },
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

        val login = Json.parseToJsonElement(server.seen("POST", "/api/user/login").single().body).jsonObject
        assertEquals("maple", login["username"]!!.jsonPrimitive.content)
        val created = Json.parseToJsonElement(server.seen("POST", "/api/token/").single().body).jsonObject
        assertEquals(TOKEN_NAME, created["name"]!!.jsonPrimitive.content)
        assertEquals("auto", created["group"]!!.jsonPrimitive.content)

        // 本机只保存会话：没有口令，也没有推理密钥。
        val saved = Json.encodeToString(MapleStoredSession.serializer(), store.stored!!)
        assertEquals("at-1", store.stored!!.accessToken)
        assertFalse(saved.contains("secret"))
        assertFalse(saved.contains(PLAIN_KEY))
        assertEquals(connection, store.stored!!.connection!!.toModel())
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
        assertEquals(1, server.seen("POST", "/api/token/42/key").size)
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        assertEquals(0, link.selectedDefault)
        assertNotNull((state.value as MapleAccountState.SignedIn).connection)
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
    fun keyCatalogFailureFallsBackToTheAccountModelList() = runBlocking {
        link.catalog = Result.failure(IOException("offline"))
        controller.start().join()
        controller.signIn("maple", "secret")
        controller.connectJob!!.join()

        assertEquals("auto", server.seen("GET", "/api/user/models").single().query["group"])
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
        val tokens: MutableList<String> = Collections.synchronizedList(mutableListOf())

        init {
            server.ok("GET", "/api/status", STATUS)
            server.ok("POST", "/api/user/login", signed("at-1"))
            server.on("GET", "/api/user/self") { authorized(it) { success(USER) } }
            server.on("GET", "/api/user/self/groups") { authorized(it) { success(GROUPS) } }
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

    private class FakeProviderLink : MapleProviderLink {
        @Volatile var registered = 0
        @Volatile var usableSelection = false
        @Volatile var apiKey = ""
        @Volatile var applied: List<Model> = emptyList()
        @Volatile var selectedDefault = 0
        @Volatile var cleared = 0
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
        }

        override suspend fun clear() {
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

        fun token(id: Long, name: String, group: String, status: Int = 1) =
            """{"id":$id,"name":"$name","group":"$group","status":$status,"expired_time":-1,"key":"abcd****wxyz"}"""
    }
}
