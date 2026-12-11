package io.github.mangi.eta.data.t3

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class T3AccountFlowTest {
    private val account = T3Account("01234567", "fixture-password", "0123456789abcdef0123456789abcdef")
    private val calls = mutableListOf<String>()
    private val logins = ArrayDeque<T3Reply>()
    private val heartbeats = ArrayDeque<T3Reply>()
    private val storage = MemoryStorage()
    private var coreFailure = false
    private var registrationFailure = false
    private val api = object : T3AccountApi {
        override suspend fun register(account: T3Account): T3Reply {
            calls += "register"
            if (registrationFailure) throw IOException("lost response")
            return reply(200, "注册成功")
        }
        override suspend fun login(account: T3Account): T3Reply {
            calls += "login"
            return if (logins.isEmpty()) loginOk() else logins.removeFirst()
        }
        override suspend fun heartbeat(account: T3Account, stateCode: String): T3Reply {
            calls += "heartbeat:$stateCode"
            return if (heartbeats.isEmpty()) reply(200, "心跳成功") else heartbeats.removeFirst()
        }
        override suspend fun modifyCore(account: T3Account, core: String): T3Reply {
            calls += "core:$core"
            if (coreFailure) throw IOException("offline")
            return reply(200, "修改成功")
        }
    }

    @Test fun newAccountRegistersLogsInCachesThenVerifiesFirstHeartbeat() = runBlocking {
        val flow = T3AccountFlow(api, storage) { account }
        assertTrue(flow.tick().connected)
        assertSame(account, storage.account)
        assertEquals(listOf("register", "login", "heartbeat:$STATE"), calls)
        assertTrue(flow.tick().connected)
        assertEquals(1, calls.count { it == "login" })
        assertEquals(2, calls.count { it.startsWith("heartbeat:") })
    }

    @Test fun cachedAccountSkipsRegistrationAndGetsFreshSession() = runBlocking {
        storage.account = account
        assertTrue(T3AccountFlow(api, storage) { error("must use cached account") }.tick().connected)
        assertEquals(listOf("login", "heartbeat:$STATE"), calls)
    }

    @Test fun missingCachedUserRegistersOnlyThatSameAccountThenRetries() = runBlocking {
        storage.account = account
        logins += reply(400, "用户不存在")
        assertTrue(T3AccountFlow(api, storage) { error("must use cached account") }.tick().connected)
        assertEquals(listOf("login", "register", "login", "heartbeat:$STATE"), calls)
    }

    @Test fun registrationTimeoutStillAttemptsLogin() = runBlocking {
        registrationFailure = true
        assertTrue(T3AccountFlow(api, storage) { account }.tick().connected)
    }

    @Test fun bannedUserStopsFutureHeartbeatAndCoreWrites() = runBlocking {
        logins += reply(403, "用户被禁用")
        val flow = T3AccountFlow(api, storage) { account }
        assertEquals("用户被禁用", flow.tick().blockedMessage)
        val count = calls.size
        flow.tick()
        assertFalse(flow.syncCore("someone@example.com"))
        assertEquals(count, calls.size)
    }

    @Test fun missingProgramAndDisabledInterfaceAreNotUserBanOrMissingUser() {
        listOf("程序不存在", "机器码不存在", "接口已禁用", "IP被禁用").forEach {
            assertFalse(T3AccountFlow.isUserMissing(reply(400, it)))
            assertFalse(T3AccountFlow.isAccountBlocked(reply(400, it)))
        }
    }

    @Test fun failedLoginIsRetriedWithoutFabricatingAConnectedSession() = runBlocking {
        logins += reply(503, "服务维护")
        val flow = T3AccountFlow(api, storage) { account }
        assertFalse(flow.tick().connected)
        assertFalse(flow.syncCore("someone@example.com"))
        assertTrue(flow.tick().connected)
    }

    @Test fun missingStateCodeIsNotAcceptedAsSuccessfulLogin() = runBlocking {
        logins += reply(200, "登录成功")
        val state = T3AccountFlow(api, storage) { account }.tick()
        assertFalse(state.connected)
        assertFalse(calls.any { it.startsWith("heartbeat:") })
    }

    @Test fun heartbeatInvalidationGetsFreshLoginOnNextTick() = runBlocking {
        val flow = T3AccountFlow(api, storage) { account }
        assertTrue(flow.tick().connected)
        heartbeats += reply(400, "登录状态已过期")
        assertFalse(flow.tick().connected)
        assertFalse(flow.syncCore("someone@example.com"))
        assertTrue(flow.tick().connected)
        assertEquals(2, calls.count { it == "login" })
        assertEquals(1, calls.count { it == "register" })
    }

    @Test fun emailSyncCommitsOnlyAfterSuccessAndRetriesFailure() = runBlocking {
        val flow = T3AccountFlow(api, storage) { account }
        flow.tick()
        coreFailure = true
        assertFalse(flow.syncCore("user@example.com"))
        assertNull(storage.syncedCore)
        coreFailure = false
        assertTrue(flow.syncCore("user@example.com"))
        assertTrue(flow.syncCore("user@example.com"))
        assertEquals(2, calls.count { it == "core:user@example.com" })
        assertTrue(flow.syncCore("changed@example.com"))
        assertFalse(storage.syncedCore!!.contains("@"))
    }

    @Test fun slowCoreWriteDoesNotBlockHeartbeat() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val slowApi = object : T3AccountApi by api {
            override suspend fun modifyCore(account: T3Account, core: String): T3Reply {
                entered.complete(Unit)
                release.await()
                return reply(200, "ok")
            }
        }
        val flow = T3AccountFlow(slowApi, storage) { account }
        flow.tick()
        val sync = async { flow.syncCore("user@example.com") }
        entered.await()
        assertTrue(flow.tick().connected)
        release.complete(Unit)
        assertTrue(sync.await())
    }

    @Test fun secretsAreRedactedFromObjectDescriptions() {
        assertFalse(account.toString().contains(account.password))
        assertFalse(loginOk().toString().contains(STATE))
    }

    @Test fun successfulReloginForcesCoreSyncEvenIfTheEmailHasNotChanged() = runBlocking {
        val firstProcess = T3AccountFlow(api, storage) { account }
        firstProcess.tick()
        assertTrue(firstProcess.syncCore("user@example.com"))
        val restartedProcess = T3AccountFlow(api, storage) { error("cached account required") }
        restartedProcess.tick()
        assertTrue(restartedProcess.syncCore("user@example.com"))
        assertEquals(2, calls.count { it == "core:user@example.com" })
    }

    private class MemoryStorage : T3AccountStorage {
        var account: T3Account? = null
        override fun readAccount(): T3Account? = account
        override fun writeAccount(account: T3Account) { this.account = account }
        override var syncedCore: String? = null
    }

    private fun loginOk() = T3Reply(200, "ok", JSONObject().put("statecode", STATE))
    private fun reply(code: Int, message: String) = T3Reply(code, message, JSONObject())
    private companion object { const val STATE = "0123456789abcdef0123456789abcdef" }
}
