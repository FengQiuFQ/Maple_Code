package io.github.mangi.eta.data.t3

import android.content.Context
import io.github.mangi.eta.BuildConfig
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.update.AppLatestRelease
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Main-process lifetime; constructors perform no disk, identity, crypto or network work on the UI thread. */
internal class T3Repository private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val api by lazy { T3Api() }
    private val storage by lazy { T3Storage(appContext) }
    private val accountFlow by lazy { T3AccountFlow(api, storage, T3DeviceIdentity(appContext)::account) }
    private val started = AtomicBoolean(false)
    private val updateMutex = Mutex()
    private var noticeJob: Job? = null
    @Volatile private var email: String? = null
    private val mutableAccess = MutableStateFlow(T3AccessState())
    val access = mutableAccess.asStateFlow()
    private val mutableNotice = MutableStateFlow<String?>(null)
    val notice = mutableNotice.asStateFlow()
    private var cachedUpdate: AppLatestRelease? = null

    fun onForeground() {
        if (started.compareAndSet(false, true)) {
            scope.launch {
                MapleAccountRepository.state.map { (it as? MapleAccountState.SignedIn)?.user?.email?.trim()?.takeIf(String::isNotBlank) }
                    .distinctUntilChanged().collect {
                        email = it
                        synchronizeCore()
                    }
            }
            scope.launch {
                while (isActive) {
                    val state = accountFlow.tick()
                    mutableAccess.value = state
                    if (state.blockedMessage != null) break
                    if (state.connected) synchronizeCore()
                    delay(HEARTBEAT_INTERVAL_MILLIS)
                }
            }
        }
        synchronized(this) {
            if (noticeJob?.isActive == true) return
            noticeJob = scope.launch {
                try {
                    val reply = api.notice()
                    if (reply.successful) {
                        val text = reply.message.takeIf(String::isNotBlank)
                        storage.preferences.edit().putString("last_notice", text).apply()
                        mutableNotice.value = text?.takeIf { storage.preferences.getString("consumed_notice", null) != it }
                    }
                } catch (_: IOException) {
                    val cached = storage.preferences.getString("last_notice", null)
                    mutableNotice.value = cached?.takeIf { storage.preferences.getString("consumed_notice", null) != it }
                }
            }
        }
    }

    fun consumeNotice(text: String) {
        mutableNotice.compareAndSet(text, null)
        scope.launch { storage.preferences.edit().putString("consumed_notice", text).apply() }
    }

    /**
     * 与 Maple 检测一致：每次检查先取强制更新开关（远程变量 StrongUpdate），再查版本。开关取不到时按强制处理；
     * 版本请求失败时沿用上次查到的新版本，并恢复为强制。
     */
    suspend fun checkUpdate(currentVersion: String): AppLatestRelease? = updateMutex.withLock {
        val mandatory = parseT3StrongUpdate(fetchStrongUpdate())
        try {
            parseT3Update(api.update(currentVersion), currentVersion)
                ?.copy(mandatory = mandatory)
                .also { cachedUpdate = it }
        } catch (failure: IOException) {
            cachedUpdate?.copy(mandatory = true) ?: throw failure
        }
    }

    /**
     * 读取远程变量 StrongUpdate。变量接口要用本机的 T3 账号：优先用已登录会话的账号，其次用登录成功后保存的账号；
     * 首次安装时账号可能还在注册登录，最多等 [ACCOUNT_WAIT_MILLIS]。没配置调用码、等不到账号或请求失败时返回 null。
     */
    private suspend fun fetchStrongUpdate(): T3Reply? {
        if (T3Api.GET_VARIABLE.isBlank()) return null
        val account = accountFlow.sessionAccount
            ?: runCatching { storage.readAccount() }.getOrNull()
            ?: withTimeoutOrNull(ACCOUNT_WAIT_MILLIS) {
                access.first { it.connected || it.blockedMessage != null }
                accountFlow.sessionAccount
            }
            ?: return null
        return try {
            api.variable(account, T3Api.STRONG_UPDATE_VARIABLE_ID, T3Api.STRONG_UPDATE_VARIABLE_NAME)
        } catch (_: IOException) {
            null
        }
    }

    private fun synchronizeCore() {
        scope.launch {
            val core = email ?: "${BuildConfig.VERSION_NAME} ${LocalDate.now()}"
            accountFlow.syncCore(core)
        }
    }

    companion object {
        const val HEARTBEAT_INTERVAL_MILLIS = 30_000L
        private const val ACCOUNT_WAIT_MILLIS = 8_000L
        @Volatile private var instance: T3Repository? = null
        fun get(context: Context): T3Repository = instance ?: synchronized(this) {
            instance ?: T3Repository(context).also { instance = it }
        }
    }
}
