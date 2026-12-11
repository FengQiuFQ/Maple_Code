package io.github.mangi.eta.data.t3

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class T3Account(val user: String, val password: String, val deviceId: String) {
    override fun toString(): String = "T3Account(<redacted>)"
}

internal interface T3AccountStorage {
    fun readAccount(): T3Account?
    fun writeAccount(account: T3Account)
    var syncedCore: String?
}

internal data class T3AccessState(
    val connected: Boolean = false,
    val blockedMessage: String? = null,
    val failure: String? = null,
)

/** One serialized login/heartbeat flow; core writes use a separate mutex and never delay heartbeats. */
internal class T3AccountFlow(
    private val api: T3AccountApi,
    private val storage: T3AccountStorage,
    private val createAccount: suspend () -> T3Account,
) {
    private val accountMutex = Mutex()
    private val coreMutex = Mutex()
    @Volatile private var session: Session? = null

    /** 当前已登录会话的账号；还没登录成功（或会话失效后尚未重登）时为 null。 */
    val sessionAccount: T3Account? get() = session?.account
    private var pendingAccount: T3Account? = null
    private var blocked: String? = null

    suspend fun tick(): T3AccessState = accountMutex.withLock {
        blocked?.let { return@withLock T3AccessState(blockedMessage = it) }
        try {
            if (session == null) {
                val cached = storage.readAccount()
                val account = cached ?: pendingAccount ?: createAccount().also { pendingAccount = it }
                if (cached == null) try { api.register(account) } catch (_: IOException) { /* An ambiguous registration still proceeds to login. */ }
                var reply = api.login(account)
                if (cached != null && isUserMissing(reply)) {
                    try { api.register(account) } catch (_: IOException) { /* Login resolves an ambiguous response. */ }
                    reply = api.login(account)
                }
                if (isAccountBlocked(reply)) return@withLock block(reply)
                if (!reply.successful) return@withLock T3AccessState(failure = reply.message)
                val stateCode = reply.stateCode ?: return@withLock T3AccessState(
                    failure = AppStrings.get(R.string.maple_t3_invalid_session, "验证服务没有返回有效登录状态"),
                )
                session = Session(account, stateCode)
                // A storage error must not destroy the successfully established in-memory session.
                runCatching { storage.writeAccount(account) }
            }
            val active = checkNotNull(session)
            val reply = api.heartbeat(active.account, active.stateCode)
            when {
                isAccountBlocked(reply) -> block(reply)
                isSessionExpired(reply) -> {
                    session = null
                    T3AccessState(failure = reply.message)
                }
                reply.successful -> T3AccessState(connected = true)
                else -> T3AccessState(failure = reply.message)
            }
        } catch (failure: IOException) {
            T3AccessState(failure = failure.message)
        }
    }

    suspend fun syncCore(core: String): Boolean = coreMutex.withLock {
        val active = session ?: return@withLock false
        val marker = MessageDigest.getInstance("SHA-256")
            .digest("${active.account.user}\u0000${active.account.deviceId}\u0000$core".toByteArray()).toHex()
        if (active.coreSynced && storage.syncedCore == marker) return@withLock true
        try {
            val reply = api.modifyCore(active.account, core)
            if (!reply.successful || session !== active) return@withLock false
            storage.syncedCore = marker
            active.coreSynced = true
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun block(reply: T3Reply): T3AccessState {
        session = null
        blocked = reply.message.ifBlank { AppStrings.get(R.string.maple_t3_account_disabled, "账号已停用") }
        return T3AccessState(blockedMessage = blocked)
    }

    private class Session(val account: T3Account, val stateCode: String, var coreSynced: Boolean = false)

    companion object {
        private val nonAccountScope = listOf("程序", "版本", "系统", "维护", "功能", "接口", "网络", "更新", "服务器", "IP", "ip", "机器码")
        fun isAccountBlocked(reply: T3Reply): Boolean = !reply.successful &&
            nonAccountScope.none(reply.message::contains) &&
            listOf("禁用", "停用", "封禁", "拉黑", "黑名单", "冻结", "禁止登录").any(reply.message::contains)

        fun isUserMissing(reply: T3Reply): Boolean = !reply.successful && reply.message.contains("不存在") &&
            listOf("用户", "账号", "账户").any(reply.message::contains) && nonAccountScope.none(reply.message::contains)

        fun isSessionExpired(reply: T3Reply): Boolean = !reply.successful && listOf(
            "状态码不可为空", "状态码不存在", "登录状态不存在", "登录状态失效", "登录状态已过期", "用户使用时间已到期",
        ).any(reply.message::contains)
    }
}
