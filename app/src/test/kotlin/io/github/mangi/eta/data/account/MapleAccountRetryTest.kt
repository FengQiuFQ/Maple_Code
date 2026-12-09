package io.github.mangi.eta.data.account

import io.github.mangi.eta.core.AgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.GROUPS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.STATUS
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.USER
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.signed
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.success
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderSetting
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 幂等读取的单次自动重试、写请求不重试，以及推理接入从失败的那一步继续。 */
class MapleAccountRetryTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MapleAccountServerFixture()

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun readRetriesOnceAfterAGatewayError() = runBlocking {
        val calls = AtomicInteger()
        server.on("GET", "/api/status") {
            if (calls.getAndIncrement() == 0) Reply(503, "") else success(STATUS)
        }

        val status = api().status()

        assertEquals(500000.0, status.quotaPerUnit, 0.0)
        assertEquals(2, server.seen("GET", "/api/status").size)
    }

    @Test
    fun readRetriesOnceAfterADroppedConnection() = runBlocking {
        val calls = AtomicInteger()
        server.on("GET", "/api/user/self") {
            // 处理中抛出异常时本地服务端直接断开连接，客户端得到网络错误。
            if (calls.getAndIncrement() == 0) throw IllegalStateException("drop") else success(USER)
        }

        val user = api().self(CREDENTIALS)

        assertEquals("maple", user.username)
        assertEquals(2, server.seen("GET", "/api/user/self").size)
    }

    @Test
    fun readReportsTheSecondFailureAfterOneRetry() = runBlocking {
        server.on("GET", "/api/user/self/groups") { Reply(502, "") }

        val failure = expectFailure { api().groups(CREDENTIALS) }

        assertEquals(MapleFailureKind.Server, failure.kind)
        assertEquals(MapleAccountMessages.http(502), failure.message)
        assertEquals(2, server.seen("GET", "/api/user/self/groups").size)
    }

    @Test
    fun rejectionsAreNotRetried() = runBlocking {
        server.on("GET", "/api/log/self") { Reply(500, """{"success":false,"message":"db down"}""") }

        val failure = expectFailure { api().usageLogs(CREDENTIALS, page = 1, pageSize = 20) }

        assertEquals("db down", failure.message)
        assertEquals(1, server.seen("GET", "/api/log/self").size)
    }

    @Test
    fun writesAreNeverRetried() = runBlocking {
        server.on("POST", "/api/user/login") { Reply(503, "") }
        server.on("POST", "/api/user/topup") { Reply(504, "") }
        server.on("POST", "/api/user/pay") { Reply(502, "") }

        expectFailure { api().login("maple", "secret", encryptPassword = false) }
        expectFailure { api().redeem(CREDENTIALS, "code") }
        expectFailure {
            api().createTopUpPayment(CREDENTIALS, MapleTopUpMethod("alipay", "Alipay", MapleTopUpKind.Epay, 1), 5)
        }

        assertEquals(1, server.seen("POST", "/api/user/login").size)
        assertEquals(1, server.seen("POST", "/api/user/topup").size)
        assertEquals(1, server.seen("POST", "/api/user/pay").size)
    }

    @Test
    fun connectionRetryResumesWithoutCreatingASecondKey() = runBlocking {
        val ensures = AtomicInteger()
        server.ok("GET", "/api/status", STATUS)
        server.ok("POST", "/api/user/login", signed("at-1"))
        server.ok("GET", "/api/user/self", USER)
        server.ok("GET", "/api/user/self/groups", GROUPS)
        // ensure 第一次失败不自动重放；用户重试时使用同设备和分组绑定取得同一密钥。
        server.on("POST", "/api/app/token/ensure") {
            if (ensures.getAndIncrement() == 0) Reply(500, """{"success":false,"message":"busy"}""")
            else success("""{"id":42,"name":"Maple_Code / Pixel 9","group":"auto","key":"sk-$PLAIN_KEY","created":false}""")
        }
        server.ok("GET", "/api/app/models", """[{"id":"house-model"}]""")
        val link = CatalogLink()
        val state = MutableStateFlow<MapleAccountState>(MapleAccountState.Restoring)
        val controller = MapleAccountController(
            state = state,
            api = api(),
            sessions = MemorySessionStore(),
            provider = link,
            scope = scope,
            logger = SilentLogger,
            deviceName = { "Pixel 9" },
            clock = { NOW_MILLIS },
            awaitChoiceAfterSignIn = false,
        )
        controller.start().join()
        assertEquals(MapleSignInResult.Success, controller.signIn("maple", "secret"))
        controller.connectJob!!.join()

        val failed = state.value as MapleAccountState.SignedIn
        assertNull(failed.connection)
        assertEquals("busy", failed.connectionError)

        val retried = controller.syncModelConnection()

        assertTrue(retried is MapleResult.Success)
        assertEquals(2, server.seen("POST", "/api/app/token/ensure").size)
        assertEquals(1, server.seen("POST", "/api/app/token/ensure").map { it.body }.distinct().size)
        assertTrue(server.seen("POST", "/api/token/").isEmpty())
        assertTrue(server.seen("POST", "/api/token/42/key").isEmpty())
        assertTrue(server.seen("GET", "/api/token/search").isEmpty())
        assertEquals("sk-$PLAIN_KEY", link.apiKey)
        // “当前没有可用选择”在第一次接入、写入密钥之前就已判定，重试沿用。
        assertEquals(1, link.selectedDefault)
        assertNotNull((state.value as MapleAccountState.SignedIn).connection)
    }

    private fun api() = MapleAccountApi(
        baseUrl = server.url,
        cookieJar = MapleCookieJar(),
        baseClient = OkHttpClient(),
        readRetryDelayMillis = 10L,
    )

    private suspend fun expectFailure(block: suspend () -> Unit): MapleApiException {
        try {
            block()
        } catch (failure: MapleApiException) {
            return failure
        }
        fail("expected MapleApiException")
        throw AssertionError()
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

    private class CatalogLink : MapleProviderLink {
        @Volatile var apiKey = ""
        @Volatile var selectedDefault = 0

        override suspend fun ensureRegistered() = Unit

        override suspend fun hasUsableSelection(): Boolean = apiKey.isNotEmpty()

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

        override suspend fun fetchCatalog(provider: ProviderSetting): Result<List<Model>> = Result.success(
            listOf(Model(id = "r1", modelId = "claude-opus-5-5", displayName = "claude-opus-5-5", source = ModelSource.REMOTE)),
        )

        override suspend fun applyModels(provider: ProviderSetting, models: List<Model>): Int = models.size

        override suspend fun selectDefaultModel() {
            selectedDefault++
        }

        override suspend fun clear() {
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
        const val PLAIN_KEY = "abcdefghijklmnopqrstuvwxyz"
        val CREDENTIALS = MapleCredentials(userId = 7, accessToken = "at-1", accessExpiresAt = 4102444800, sessionId = "sid-1")
    }
}
