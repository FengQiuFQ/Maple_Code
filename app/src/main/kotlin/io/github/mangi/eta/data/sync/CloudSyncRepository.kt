package io.github.mangi.eta.data.sync

import android.content.Context
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.share.MapleAppApi
import io.github.mangi.eta.data.share.MapleAppResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class SyncServerState(
    val enabled: Boolean = false,
    @SerialName("quota_bytes") val quotaBytes: Long = 0,
    @SerialName("used_bytes") val usedBytes: Long = 0,
    @SerialName("key_check") val keyCheck: String? = null,
)

sealed interface CloudSyncState {
    data object Checking : CloudSyncState
    data object SignedOut : CloudSyncState
    data class Unavailable(val reason: String?) : CloudSyncState
    data class Failed(val message: String) : CloudSyncState

    /** [firstSetup] 表示云端还没有校验块；[unlocked] 表示当前登录已解锁。 */
    data class Ready(
        val server: SyncServerState,
        val unlocked: Boolean,
        val firstSetup: Boolean,
        val syncing: Boolean = false,
        val progress: String? = null,
        val lastSyncAt: Long = 0,
        val lastResult: CloudSyncSummary? = null,
        val lastError: String? = null,
    ) : CloudSyncState
}

data class CloudSyncSummary(
    val pushed: Int, val pulled: Int, val conflicts: Int,
    val conversationsAdded: Int = 0, val conversationsUpdated: Int = 0, val conversationsDeleted: Int = 0,
)

/** 云同步入口；会话留在账户层，口令派生密钥绑定本次登录且只在内存中保存。 */
object CloudSyncRepository {
    private const val PREFS = "maple_cloud_sync"
    private const val KEY_INCLUDE_KEYS = "include_api_keys"
    private val mutableState = MutableStateFlow<CloudSyncState>(CloudSyncState.Checking)
    val state: StateFlow<CloudSyncState> = mutableState.asStateFlow()
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appContext: Context? = null
    @Volatile private var readyIdentity: MapleSessionIdentity? = null

    private val session: SyncSessionScope by lazy {
        SyncSessionScope(MapleAccountRepository.sessionIdentity, scope) { identity ->
            readyIdentity = null
            mutableState.value = if (identity == null) CloudSyncState.SignedOut else CloudSyncState.Checking
            if (identity != null) scope.launch { refresh() }
        }
    }
    val syncedKinds = listOf(SyncKinds.PROVIDER, SyncKinds.MEMORY, SyncKinds.CONVERSATION, SyncKinds.SETTINGS)

    fun init(context: Context) {
        appContext = context.applicationContext
        session
    }

    fun includeApiKeys(): Boolean {
        val identity = session.identity ?: return false
        return appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?.getBoolean("${KEY_INCLUDE_KEYS}_${identity.accountId}", false) ?: false
    }

    fun setIncludeApiKeys(include: Boolean) {
        val identity = session.identity ?: return
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putBoolean("${KEY_INCLUDE_KEYS}_${identity.accountId}", include)?.apply()
    }

    /** 查询服务端状态；成功之前同步保持休眠。 */
    suspend fun refresh(): Unit = mutex.withLock {
        val identity = session.identity ?: run {
            mutableState.value = CloudSyncState.SignedOut
            return@withLock
        }
        session.run(identity) {
            mutableState.value = CloudSyncState.Checking
            val result = call(identity, "GET", "/api/app/sync/state") { data ->
                MapleAppApi.json.decodeFromJsonElement(SyncServerState.serializer(), requireNotNull(data) { "data=null" })
            }
            readyIdentity = if (result is MapleAppResult.Success) identity else null
            mutableState.value = when (result) {
                is MapleAppResult.Success -> CloudSyncState.Ready(
                    server = result.value,
                    unlocked = session.keyFor(identity) != null,
                    firstSetup = result.value.keyCheck.isNullOrBlank(),
                    lastSyncAt = withContext(Dispatchers.IO) { store().load(identity.accountId).lastSyncAt },
                )
                MapleAppResult.SignedOut -> CloudSyncState.SignedOut
                is MapleAppResult.Unavailable -> CloudSyncState.Unavailable(result.reason)
                is MapleAppResult.Failure -> CloudSyncState.Failed(SyncErrors.failure(result))
            }
        }
    }

    /** 首次开启上传口令校验块；新设备用已有校验块验证口令。 */
    suspend fun unlock(passphrase: CharArray): String? = try {
        mutex.withLock {
            val identity = session.identity ?: return@withLock SyncErrors.signedOut()
            val ready = mutableState.value as? CloudSyncState.Ready ?: return@withLock SyncErrors.notReady()
            if (readyIdentity != identity) return@withLock SyncErrors.signedOut()
            session.run(identity) {
                try {
                    if (ready.firstSetup) {
                        val (derived, check) = withContext(Dispatchers.Default) { SyncCrypto.createKeyCheck(passphrase) }
                        val body = MapleAppApi.json.encodeToString(
                            JsonObject.serializer(), JsonObject(mapOf("key_check" to JsonPrimitive(check))),
                        )
                        val server = when (val put = call(identity, "PUT", "/api/app/sync/key-check", body) { data ->
                            MapleAppApi.json.decodeFromJsonElement(SyncServerState.serializer(), requireNotNull(data) { "data=null" })
                        }) {
                            is MapleAppResult.Success -> put.value
                            is MapleAppResult.Failure -> return@run SyncErrors.failure(put)
                            MapleAppResult.SignedOut -> return@run SyncErrors.signedOut()
                            is MapleAppResult.Unavailable -> return@run put.reason ?: SyncErrors.unavailable()
                        }
                        session.setKey(identity, derived)
                        mutableState.value = ready.copy(
                            unlocked = true,
                            firstSetup = false,
                            server = server,
                        )
                    } else {
                        val derived = withContext(Dispatchers.Default) { SyncCrypto.unlock(passphrase, ready.server.keyCheck.orEmpty()) }
                        session.setKey(identity, derived)
                        mutableState.value = ready.copy(unlocked = true)
                    }
                    null
                } catch (_: SyncPassphraseException) {
                    "wrong_passphrase"
                } catch (_: SyncKeyCheckException) {
                    SyncErrors.invalidKeyCheck()
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    failure.message ?: SyncErrors.notReady()
                }
            }
        }
    } finally {
        passphrase.fill('\u0000')
    }

    fun lock() {
        session.lock()
        mutableState.update { (it as? CloudSyncState.Ready)?.copy(unlocked = false, syncing = false, progress = null) ?: it }
    }

    /** 拉取、合并与上传；所有请求和本地应用都核对当前登录身份。 */
    internal suspend fun syncNow(access: ConversationSyncAccess): CloudSyncSummary? = mutex.withLock {
        val identity = session.identity ?: return@withLock null
        val currentKey = session.keyFor(identity) ?: return@withLock null
        val ready = mutableState.value as? CloudSyncState.Ready ?: return@withLock null
        if (readyIdentity != identity) return@withLock null
        session.run(identity) {
            mutableState.value = ready.copy(syncing = true, lastResult = null, lastError = null, progress = null)
            try {
                val latest = when (val result = call(identity, "GET", "/api/app/sync/state") { data ->
                    MapleAppApi.json.decodeFromJsonElement(SyncServerState.serializer(), requireNotNull(data) { "data=null" })
                }) {
                    is MapleAppResult.Success -> result.value
                    is MapleAppResult.Failure -> error(SyncErrors.failure(result))
                    MapleAppResult.SignedOut -> throw SyncSessionChangedException()
                    is MapleAppResult.Unavailable -> error(result.reason ?: SyncErrors.notReady())
                }
                if (!latest.enabled || latest.keyCheck != ready.server.keyCheck) {
                    session.clearKey()
                    mutableState.value = ready.copy(
                        server = latest, unlocked = false, firstSetup = latest.keyCheck.isNullOrBlank(),
                        lastError = SyncErrors.keyChanged(),
                    )
                    return@run null
                }
                val quota = SyncQuota(latest)
                val store = store()
                val summary = withContext(Dispatchers.IO) {
                    val context = requireNotNull(appContext)
                    val keys = includeApiKeys()
                    val sources = listOf(ProviderSyncSource { keys }, MemorySyncSource(),
                        ConversationSyncSource(EtaDatabase.get(context), access), SettingsSyncSource(context))
                    CloudSyncEngine(
                        sources = sources,
                        api = SyncApi { method, path, body -> MapleAppApi.call(method, path, body, expectedIdentity = identity) { it } },
                        store = store,
                        currentIdentity = { session.identity },
                        progress = { kind -> mutableState.update { (it as? CloudSyncState.Ready)?.copy(progress = kind) ?: it } },
                        quota = quota,
                    ).run(identity, currentKey)
                }
                session.check(identity)
                mutableState.update {
                    (it as? CloudSyncState.Ready)?.copy(
                        syncing = false,
                        progress = null,
                        lastSyncAt = System.currentTimeMillis(),
                        lastResult = summary,
                        server = latest.copy(usedBytes = quota.usedBytes),
                    ) ?: it
                }
                summary
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                session.check(identity)
                mutableState.update {
                    (it as? CloudSyncState.Ready)?.copy(
                        syncing = false, progress = null, lastError = failure.message ?: failure.javaClass.simpleName,
                    ) ?: it
                }
                null
            } finally {
                if (session.identity == identity) mutableState.update {
                    (it as? CloudSyncState.Ready)?.copy(syncing = false, progress = null) ?: it
                }
            }
        }
    }

    /** 仅清空当前账户的云端数据和同步基线。 */
    suspend fun deleteCloudData(): String? = mutex.withLock {
        val identity = session.identity ?: return@withLock SyncErrors.signedOut()
        session.run(identity) {
            when (val result = call(identity, "DELETE", "/api/app/sync") { }) {
                is MapleAppResult.Success -> {
                    session.clearKey()
                    store().save(identity.accountId, SyncLocalState())
                    mutableState.update { state ->
                        (state as? CloudSyncState.Ready)?.copy(
                            server = state.server.copy(enabled = false, usedBytes = 0, keyCheck = null),
                            unlocked = false, firstSetup = true, lastSyncAt = 0, lastResult = null, lastError = null,
                        ) ?: state
                    }
                    null
                }
                is MapleAppResult.Failure -> SyncErrors.failure(result)
                MapleAppResult.SignedOut -> SyncErrors.signedOut()
                is MapleAppResult.Unavailable -> result.reason ?: SyncErrors.unavailable()
            }
        }
    }

    private suspend fun <T> call(
        identity: MapleSessionIdentity,
        method: String,
        path: String,
        body: String? = null,
        decode: (kotlinx.serialization.json.JsonElement?) -> T,
    ): MapleAppResult<T> {
        currentCoroutineContext().ensureActive()
        session.check(identity)
        return MapleAppApi.call(method, path, body, expectedIdentity = identity, decode = decode).also {
            currentCoroutineContext().ensureActive()
            session.check(identity)
        }
    }

    private fun store(): SyncStateStore = FileSyncStateStore(requireNotNull(appContext).filesDir)
}
