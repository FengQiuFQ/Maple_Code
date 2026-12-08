package io.github.mangi.eta.data.account

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.signed
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Companion.success
import io.github.mangi.eta.data.account.MapleAccountServerFixture.Reply
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleDeviceAuthorizationTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val server = MapleAccountServerFixture()
    private val time = PollClock()
    private val completed = Collections.synchronizedList(mutableListOf<Pair<MapleCredentials, List<String>>>())
    private val jars = Collections.synchronizedList(mutableListOf<MapleCookieJar>())
    private val controller = MapleDeviceAuthController(
        scope = scope,
        complete = { credentials, cookies ->
            completed += credentials to cookies
            MapleSignInResult.Success
        },
        apiFactory = {
            MapleCookieJar().let { jar ->
                jars += jar
                server.api(jar)
            }
        },
        clock = { time.now },
        pause = time::pause,
    )

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun authorizationPendingThenSlowDownUsesServerIntervalsAndInstallsTheIndependentSession() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        val calls = AtomicInteger()
        server.on("POST", TOKEN_PATH) {
            when (calls.getAndIncrement()) {
                0 -> authorizationPending(5)
                1 -> protocol("slow_down", 10)
                2 -> authorizationPending(5)
                else -> signedReply("new-session", "new-refresh")
            }
        }
        controller.start("Pixel 9")
        val waiting = state<MapleDeviceLoginState.AwaitingApproval>()
        assertEquals("ABCD-EFGH", waiting.userCode)
        assertEquals("${server.url.resolve("/device")}?code=ABCD-EFGH", waiting.verificationUrl)
        assertFalse(waiting.toString().contains(DEVICE_CODE))
        time.advance(5_000)
        time.advance(5_000)
        time.awaitPause(10_000)
        assertEquals(10L, state<MapleDeviceLoginState.AwaitingApproval>().intervalSeconds)
        time.resume()
        time.awaitPause(10_000)
        assertEquals(10L, state<MapleDeviceLoginState.AwaitingApproval>().intervalSeconds)
        time.resume()
        state<MapleDeviceLoginState.Idle>()
        joinJobs()

        assertEquals(4, server.seen("POST", TOKEN_PATH).size)
        assertEquals(1, completed.size)
        assertEquals("new-session", completed.single().first.sessionId)
        assertTrue(completed.single().second.any { it.startsWith("new_api_refresh=new-refresh;") })
        assertTrue(jars.single().snapshot().isEmpty())
        val codeRequest = server.seen("POST", CODE_PATH).single()
        val body = Json.parseToJsonElement(codeRequest.body).jsonObject
        assertEquals("maple_code", body["client"]!!.jsonPrimitive.content)
        assertEquals("Pixel 9", body["device_name"]!!.jsonPrimitive.content)
        server.requests.forEach { request ->
            assertNull(request.authorization)
            assertNull(request.sessionId)
            assertNull(request.cookie)
        }
        server.seen("POST", TOKEN_PATH).forEach { request ->
            assertEquals(setOf("device_code"), Json.parseToJsonElement(request.body).jsonObject.keys)
        }
    }

    @Test
    fun deniedStopsPollingAndLeavesARetryableFailure() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.on("POST", TOKEN_PATH) { protocol("access_denied", 5) }
        controller.start("Pixel")
        time.advance(5_000)
        val failure = state<MapleDeviceLoginState.Failed>()
        assertEquals(
            AppStrings.get(R.string.maple_account_device_denied, "本次浏览器登录已被拒绝，可重新发起登录"),
            failure.message,
        )
        joinJobs()
        assertEquals(1, server.seen("POST", TOKEN_PATH).size)
        assertTrue(completed.isEmpty())
    }

    @Test
    fun expiredTokenStopsPolling() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.on("POST", TOKEN_PATH) { protocol("expired_token", 5) }
        controller.start("Pixel")
        time.advance(5_000)
        val failure = state<MapleDeviceLoginState.Failed>()
        assertEquals(
            AppStrings.get(R.string.maple_account_device_expired, "本次登录已过期，请重新发起浏览器登录"),
            failure.message,
        )
        joinJobs()
        assertEquals(1, server.seen("POST", TOKEN_PATH).size)
        assertTrue(completed.isEmpty())
    }

    @Test
    fun localExpiryDoesNotSendAPollAfterTheDeadline() = runBlocking {
        server.ok("POST", CODE_PATH, grant(expires = 5))
        controller.start("Pixel")
        time.advance(5_000)
        state<MapleDeviceLoginState.Failed>()
        joinJobs()
        assertTrue(server.seen("POST", TOKEN_PATH).isEmpty())
    }

    @Test
    fun cancellationDuringTheDelayStopsTheRequestAndDuplicateStartIsIgnored() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        controller.start("First")
        time.awaitPause(5_000)
        controller.start("Duplicate")
        controller.cancel()
        joinJobs()
        assertEquals(MapleDeviceLoginState.Idle, controller.state.value)
        assertEquals(1, server.seen("POST", CODE_PATH).size)
        assertTrue(server.seen("POST", TOKEN_PATH).isEmpty())
        assertTrue(completed.isEmpty())
    }

    @Test
    fun githubHintUsesTheSameDeviceGrantAndOnlyChangesTheTrustedBrowserUrl() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        controller.start("Pixel", MapleDeviceLoginProvider.GitHub)
        val waiting = state<MapleDeviceLoginState.AwaitingApproval>()
        assertEquals("${server.url.resolve("/device")}?code=ABCD-EFGH&provider=github", waiting.verificationUrl)
        assertEquals(waiting.verificationUrl, controller.takeBrowserUrl())
        assertNull(controller.takeBrowserUrl())
        time.awaitPause(5_000)
        val body = Json.parseToJsonElement(server.seen("POST", CODE_PATH).single().body).jsonObject
        assertEquals(setOf("client", "device_name"), body.keys)
        controller.start("Duplicate", MapleDeviceLoginProvider.GitHub)
        assertEquals(1, server.seen("POST", CODE_PATH).size)
        controller.cancel()
        assertNull(controller.takeBrowserUrl())
        joinJobs()
        assertTrue(completed.isEmpty())
    }

    @Test
    fun choosingGithubReplacesAPendingGenericLoginAndOpensTheNewAttemptOnce() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        controller.start("Pixel")
        time.awaitPause(5_000)
        val original = state<MapleDeviceLoginState.AwaitingApproval>()
        assertEquals(original.verificationUrl, controller.takeBrowserUrl())
        controller.start("Pixel", MapleDeviceLoginProvider.GitHub)
        time.awaitPause(5_000)
        val replacement = state<MapleDeviceLoginState.AwaitingApproval>()
        assertEquals("${original.verificationUrl}&provider=github", replacement.verificationUrl)
        assertEquals(replacement.verificationUrl, controller.takeBrowserUrl())
        assertNull(controller.takeBrowserUrl())
        assertEquals(2, server.seen("POST", CODE_PATH).size)
        assertTrue(server.seen("POST", TOKEN_PATH).isEmpty())
        controller.cancel()
        joinJobs()
    }

    @Test
    fun browserLaunchIsNotRepeatedOnPollUpdatesButIsAvailableForANewAttempt() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.on("POST", TOKEN_PATH) { protocol("slow_down", 10) }
        controller.start("Pixel")
        time.awaitPause(5_000)
        val waiting = state<MapleDeviceLoginState.AwaitingApproval>()
        assertEquals(waiting.verificationUrl, controller.takeBrowserUrl())
        time.resume()
        time.awaitPause(10_000)
        assertEquals(10L, state<MapleDeviceLoginState.AwaitingApproval>().intervalSeconds)
        assertNull(controller.takeBrowserUrl())
        controller.cancel()
        controller.start("Pixel")
        time.awaitPause(5_000)
        assertEquals(waiting.verificationUrl, controller.takeBrowserUrl())
        controller.cancel()
        joinJobs()
    }

    @Test
    fun cancelledLateResponseCannotInstallCookiesOrReplaceTheNextLogin() = runBlocking {
        val firstEntered = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val firstReturned = CountDownLatch(1)
        val grants = AtomicInteger()
        server.on("POST", CODE_PATH) {
            success(grant(deviceCode = if (grants.getAndIncrement() == 0) DEVICE_CODE else SECOND_CODE))
        }
        server.on("POST", TOKEN_PATH) { request ->
            if (request.body.contains(DEVICE_CODE)) {
                firstEntered.countDown()
                releaseFirst.await(10, TimeUnit.SECONDS)
                firstReturned.countDown()
                signedReply("cancelled-session", "cancelled-refresh")
            } else {
                signedReply("current-session", "current-refresh")
            }
        }
        try {
            controller.start("First")
            time.advance(5_000)
            assertTrue(firstEntered.await(10, TimeUnit.SECONDS))
            controller.cancel()
            controller.start("Second")
            time.awaitPause(5_000)
            releaseFirst.countDown()
            assertTrue(firstReturned.await(10, TimeUnit.SECONDS))
            time.resume()
            state<MapleDeviceLoginState.Idle>()
            joinJobs()
            assertEquals(listOf("current-session"), completed.map { it.first.sessionId })
            assertFalse(completed.single().second.any { it.contains("cancelled-refresh") })
            assertEquals(2, jars.size)
            assertTrue(jars.all { it.snapshot().isEmpty() })
        } finally {
            releaseFirst.countDown()
        }
    }

    @Test
    fun serviceErrorWithAuthorizationPendingBodyIsNotTreatedAsPending() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.on("POST", TOKEN_PATH) {
            Reply(503, """{"success":false,"message":"Database unavailable","code":"APP_DEVICE_AUTHORIZATION_PENDING","data":{"error":"authorization_pending","interval":5}}""")
        }
        controller.start("Pixel")
        time.advance(5_000)
        val failure = state<MapleDeviceLoginState.Failed>()
        assertEquals("Database unavailable", failure.message)
        joinJobs()
        assertEquals(1, server.seen("POST", TOKEN_PATH).size)
        assertTrue(completed.isEmpty())
    }

    @Test
    fun verificationUrlMustMatchTheAccountOriginAndDevicePath() = runBlocking {
        server.ok("POST", CODE_PATH, grant(uri = "https://elsewhere.invalid/device"))
        controller.start("Pixel")
        state<MapleDeviceLoginState.Failed>()
        assertTrue(server.seen("POST", TOKEN_PATH).isEmpty())
        assertTrue(completed.isEmpty())
    }

    @Test
    fun deviceNameIsLimitedByUtf8BytesWithoutBreakingCharacters() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        controller.start("\r\n枫😀".repeat(100))
        time.awaitPause(5_000)
        val body = Json.parseToJsonElement(server.seen("POST", CODE_PATH).single().body).jsonObject
        val name = body["device_name"]!!.jsonPrimitive.content
        assertTrue(name.toByteArray(Charsets.UTF_8).size <= 128)
        assertFalse(name.contains('\r') || name.contains('\n') || name.contains('\u0000'))
        assertFalse(name.last().isHighSurrogate())
        controller.cancel()
        joinJobs()
    }

    @Test
    fun successfulEnvelopeWithoutSessionDoesNotCompleteLogin() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.ok("POST", TOKEN_PATH, """{"user":{"id":7},"access_token":"token"}""")
        controller.start("Pixel")
        time.advance(5_000)
        state<MapleDeviceLoginState.Failed>()
        assertTrue(completed.isEmpty())
    }

    @Test
    fun successfulEnvelopeWithoutRefreshCookieDoesNotInstallAShortLivedSession() = runBlocking {
        server.ok("POST", CODE_PATH, grant())
        server.ok("POST", TOKEN_PATH, signed("device-access", "device-session"))
        controller.start("Pixel")
        time.advance(5_000)
        state<MapleDeviceLoginState.Failed>()
        assertTrue(completed.isEmpty())
    }

    private suspend inline fun <reified T : MapleDeviceLoginState> state(): T =
        withTimeout(10_000) { controller.state.first { it is T } as T }

    private suspend fun joinJobs() {
        withTimeout(10_000) { scope.coroutineContext[Job]!!.children.toList().forEach { it.join() } }
    }

    private fun grant(
        deviceCode: String = DEVICE_CODE,
        uri: String = server.url.resolve("/device").toString(),
        expires: Int = 600,
    ) = """{"device_code":"$deviceCode","user_code":"ABCD-EFGH","verification_uri":"$uri",
        "verification_uri_complete":"$uri?code=ABCD-EFGH","expires_in":$expires,"interval":5}"""

    private fun protocol(error: String, interval: Int) = Reply(
        200, """{"success":false,"message":"","data":{"error":"$error","interval":$interval}}""",
    )

    private fun authorizationPending(interval: Int) = Reply(
        200,
        """{"success":false,"message":"","code":"APP_DEVICE_AUTHORIZATION_PENDING","data":{"error":"authorization_pending","interval":$interval}}""",
    )

    private fun signedReply(sid: String, refresh: String) = Reply(
        200, success(signed("device-access", sid)).body,
        listOf("Set-Cookie" to "new_api_refresh=$refresh; Path=/api/user/auth; HttpOnly; Max-Age=3600"),
    )

    /** 手动推进每个真实轮询阶段，测试不依赖墙上时钟或休眠。 */
    private class PollClock {
        @Volatile var now = 1_800_000_000_000L
        private val waits = Channel<Long>(Channel.UNLIMITED)
        private val releases = Channel<Unit>(Channel.UNLIMITED)

        suspend fun pause(millis: Long) {
            waits.send(millis)
            releases.receive()
            now += millis
        }

        suspend fun awaitPause(expected: Long) {
            assertEquals(expected, withTimeout(10_000) { waits.receive() })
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
        const val CODE_PATH = "/api/app/device/code"
        const val TOKEN_PATH = "/api/app/device/token"
        val DEVICE_CODE = "a".repeat(43)
        val SECOND_CODE = "b".repeat(43)
    }
}
