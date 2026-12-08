package io.github.mangi.eta.data.sync

import android.content.Context
import io.github.mangi.eta.data.share.MapleAppApi
import io.github.mangi.eta.data.share.MapleAppResult
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class SyncServerState(
    val enabled: Boolean = false,
    @SerialName("quota_bytes") val quotaBytes: Long = 0,
    @SerialName("used_bytes") val usedBytes: Long = 0,
    @SerialName("key_check") val keyCheck: String? = null,
)

@Serializable
private data class RemoteItem(
    val kind: String,
    val id: String,
    val rev: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long = 0,
    val size: Long = 0,
    val blob: String? = null,
)

@Serializable
private data class ItemPage(
    val items: List<RemoteItem> = emptyList(),
    val cursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
private data class PutItem(@SerialName("base_rev") val baseRev: Long, val blob: String?, val deleted: Boolean)

@Serializable
private data class PutResult(val rev: Long = 0, @SerialName("updated_at") val updatedAt: Long = 0)

/** 每个条目上次同步时的状态：用于判断本机是否改过，以及上传时的 base_rev。 */
@Serializable
private data class SyncedItem(val rev: Long, val hash: String, val updatedAt: Long)

@Serializable
private data class SyncLocalFile(
    val cursors: Map<String, String> = emptyMap(),
    val items: Map<String, SyncedItem> = emptyMap(),
    val lastSyncAt: Long = 0,
)

/** 加密条目封装：明文记录（含修改时间与删除标记）整体加密后作为 blob。 */
@Serializable
private data class SealedRecord(val updatedAt: Long, val deleted: Boolean, val payload: String)

sealed interface CloudSyncState {
    data object Checking : CloudSyncState
    data object SignedOut : CloudSyncState

    /** 服务端没有提供同步接口（或当前版本没有可用的应用接口入口）。 */
    data class Unavailable(val reason: String?) : CloudSyncState
    data class Failed(val message: String) : CloudSyncState

    /** 服务端可用。[unlocked] 为 false 时需要输入同步口令；[firstSetup] 表示云端还没有校验块。 */
    data class Ready(
        val server: SyncServerState,
        val unlocked: Boolean,
        val firstSetup: Boolean,
        val syncing: Boolean = false,
        val progress: String? = null,
        val lastSyncAt: Long = 0,
        val lastResult: String? = null,
        val lastError: String? = null,
    ) : CloudSyncState
}

data class CloudSyncSummary(val pushed: Int, val pulled: Int, val conflicts: Int)

/**
 * 云同步（docs/MAPLE_AI_BACKEND.md §3.8）。会话只通过 [MapleAppApi] 使用，口令派生的密钥只在内存里。
 * 已接入的数据：模型服务商、长期记忆；其余种类在 [sources] 里追加 [SyncSource] 即可。
 */
object CloudSyncRepository {
    private const val FILE_NAME = "cloud_sync_state.json"
    private const val PREFS = "maple_cloud_sync"
    private const val KEY_INCLUDE_KEYS = "include_api_keys"
    private const val MAX_BLOB_BYTES = 4 * 1024 * 1024

    private val mutableState = MutableStateFlow<CloudSyncState>(CloudSyncState.Checking)
    val state: StateFlow<CloudSyncState> = mutableState.asStateFlow()
    private val mutex = Mutex()

    @Volatile
    private var key: SyncCrypto.SyncKey? = null
    private var appContext: Context? = null

    private val sources: List<SyncSource> by lazy {
        listOf(ProviderSyncSource { includeApiKeys() }, MemorySyncSource())
    }

    val syncedKinds: List<String> get() = sources.map { it.kind }

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun includeApiKeys(): Boolean =
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.getBoolean(KEY_INCLUDE_KEYS, false) ?: false

    fun setIncludeApiKeys(include: Boolean) {
        appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putBoolean(KEY_INCLUDE_KEYS, include)?.apply()
    }

    /** 查询服务端状态；`GET /api/app/sync/state` 成功之前同步保持休眠。 */
    suspend fun refresh() {
        mutableState.value = CloudSyncState.Checking
        mutableState.value = when (val result = fetchServerState()) {
            is MapleAppResult.Success -> CloudSyncState.Ready(
                server = result.value,
                unlocked = key != null,
                firstSetup = result.value.keyCheck.isNullOrBlank(),
                lastSyncAt = loadLocal().lastSyncAt,
            )
            MapleAppResult.SignedOut -> CloudSyncState.SignedOut
            is MapleAppResult.Unavailable -> CloudSyncState.Unavailable(result.reason)
            is MapleAppResult.Failure -> CloudSyncState.Failed(result.message)
        }
    }

    /** 首次开启时设置口令并上传校验块；之后在新设备上验证口令。失败返回原因。 */
    suspend fun unlock(passphrase: CharArray): String? = mutex.withLock {
        val ready = mutableState.value as? CloudSyncState.Ready ?: return@withLock null
        try {
            if (ready.firstSetup) {
                val (derived, check) = withContext(Dispatchers.Default) { SyncCrypto.createKeyCheck(passphrase) }
                val body = MapleAppApi.json.encodeToString(
                    JsonObject.serializer(),
                    JsonObject(mapOf("key_check" to JsonPrimitive(check))),
                )
                when (val put = MapleAppApi.call("PUT", "/api/app/sync/key-check", body) { }) {
                    is MapleAppResult.Success -> Unit
                    is MapleAppResult.Failure -> return@withLock put.message
                    MapleAppResult.SignedOut -> return@withLock "signed_out"
                    is MapleAppResult.Unavailable -> return@withLock put.reason ?: "unavailable"
                }
                key = derived
                mutableState.value = ready.copy(
                    unlocked = true,
                    firstSetup = false,
                    server = ready.server.copy(keyCheck = check, enabled = true),
                )
            } else {
                key = withContext(Dispatchers.Default) { SyncCrypto.unlock(passphrase, ready.server.keyCheck.orEmpty()) }
                mutableState.value = ready.copy(unlocked = true)
            }
            null
        } catch (_: SyncPassphraseException) {
            "wrong_passphrase"
        } finally {
            passphrase.fill('\u0000')
        }
    }

    fun lock() {
        key = null
        (mutableState.value as? CloudSyncState.Ready)?.let { mutableState.value = it.copy(unlocked = false) }
    }

    /** 拉取云端变化、合并、上传本机变化。返回结果摘要，失败时抛出带原因的异常并写入状态。 */
    suspend fun syncNow(): CloudSyncSummary? = mutex.withLock {
        val currentKey = key ?: return@withLock null
        val ready = mutableState.value as? CloudSyncState.Ready ?: return@withLock null
        mutableState.value = ready.copy(syncing = true, lastError = null, progress = null)
        try {
            val summary = withContext(Dispatchers.IO) { runSync(currentKey) }
            val local = loadLocal()
            mutableState.update {
                (it as? CloudSyncState.Ready)?.copy(
                    syncing = false,
                    progress = null,
                    lastSyncAt = local.lastSyncAt,
                    lastResult = "${summary.pushed}/${summary.pulled}/${summary.conflicts}",
                ) ?: it
            }
            summary
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            mutableState.update {
                (it as? CloudSyncState.Ready)?.copy(
                    syncing = false,
                    progress = null,
                    lastError = failure.message ?: failure.javaClass.simpleName,
                ) ?: it
            }
            null
        }
    }

    /** 清空云端数据（`DELETE /api/app/sync`），本机数据不变。 */
    suspend fun deleteCloudData(): String? = mutex.withLock {
        when (val result = MapleAppApi.call("DELETE", "/api/app/sync") { }) {
            is MapleAppResult.Success -> {
                key = null
                saveLocal(SyncLocalFile())
                null
            }
            is MapleAppResult.Failure -> result.message
            MapleAppResult.SignedOut -> "signed_out"
            is MapleAppResult.Unavailable -> result.reason ?: "unavailable"
        }
    }

    private suspend fun fetchServerState(): MapleAppResult<SyncServerState> =
        MapleAppApi.call("GET", "/api/app/sync/state") { data ->
            MapleAppApi.json.decodeFromJsonElement(SyncServerState.serializer(), requireNotNull(data) { "data=null" })
        }

    private suspend fun runSync(currentKey: SyncCrypto.SyncKey): CloudSyncSummary {
        var local = loadLocal()
        var pushed = 0
        var pulled = 0
        var conflicts = 0
        val now = System.currentTimeMillis()
        for (source in sources) {
            progress(source.kind)
            // 1. 拉取云端变化。
            val remote = HashMap<String, RemoteItem>()
            var cursor = local.cursors[source.kind]
            do {
                val query = buildString {
                    append("/api/app/sync/items?kind=").append(source.kind).append("&limit=200")
                    if (!cursor.isNullOrEmpty()) append("&since=").append(java.net.URLEncoder.encode(cursor, "UTF-8"))
                }
                val page = expect(
                    MapleAppApi.call("GET", query) { data ->
                        MapleAppApi.json.decodeFromJsonElement(ItemPage.serializer(), requireNotNull(data) { "data=null" })
                    },
                )
                page.items.forEach { remote[it.id] = it }
                cursor = page.cursor ?: cursor
            } while (page.hasMore)

            // 2. 本机当前状态；与上次同步的哈希比较判断是否改过。
            val snapshot = source.snapshot()
            val ids = snapshot.keys + remote.keys + local.items.keys
                .filter { it.startsWith("${source.kind}/") }
                .map { it.removePrefix("${source.kind}/") }
            for (id in ids) {
                val itemKey = "${source.kind}/$id"
                val synced = local.items[itemKey]
                val payload = snapshot[id]
                val localRecord = when {
                    payload != null -> SyncRecord(source.kind, id, 0, payload = payload).let { record ->
                        record.copy(updatedAt = if (synced?.hash == record.hash) synced.updatedAt else now)
                    }
                    synced != null -> SyncRecord(source.kind, id, if (synced.hash == SyncRecord(source.kind, id, 0, true).hash) synced.updatedAt else now, deleted = true)
                    else -> null
                }
                val remoteItem = remote[id]
                val remoteRecord = remoteItem?.let { decode(currentKey, it) }
                val baseRev = remoteItem?.rev ?: synced?.rev ?: 0
                val localChanged = localRecord != null && localRecord.hash != synced?.hash
                val decision = when {
                    remoteRecord == null && !localChanged -> SyncMergeDecision.InSync
                    remoteRecord != null && !localChanged && synced != null -> SyncMergeDecision.ApplyRemote(remoteRecord)
                    else -> SyncMerge.decide(localRecord, remoteRecord)
                }
                if (remoteRecord != null && localChanged) conflicts += 1
                when (decision) {
                    SyncMergeDecision.InSync -> {
                        val record = localRecord ?: remoteRecord
                        if (record != null) {
                            local = local.copy(items = local.items + (itemKey to SyncedItem(baseRev, record.hash, record.updatedAt)))
                        }
                    }
                    is SyncMergeDecision.ApplyRemote -> {
                        val record = decision.record
                        if (record.deleted) source.delete(id) else source.apply(id, record.payload)
                        local = local.copy(items = local.items + (itemKey to SyncedItem(baseRev, record.hash, record.updatedAt)))
                        pulled += 1
                    }
                    is SyncMergeDecision.PushLocal -> {
                        val record = decision.record
                        val rev = push(currentKey, source, record, baseRev)
                        local = local.copy(items = local.items + (itemKey to SyncedItem(rev, record.hash, record.updatedAt)))
                        pushed += 1
                    }
                }
            }
            local = local.copy(cursors = if (cursor != null) local.cursors + (source.kind to cursor) else local.cursors)
            saveLocal(local)
        }
        local = local.copy(lastSyncAt = System.currentTimeMillis())
        saveLocal(local)
        return CloudSyncSummary(pushed, pulled, conflicts)
    }

    /** 上传；HTTP 409 时按服务端当前版本合并：本机仍较新就带新的 base_rev 重试一次，否则写入云端版本。 */
    private suspend fun push(currentKey: SyncCrypto.SyncKey, source: SyncSource, record: SyncRecord, baseRev: Long): Long {
        val blob = encode(currentKey, record)
        val result = MapleAppApi.call(
            "PUT",
            "/api/app/sync/items/${record.kind}/${java.net.URLEncoder.encode(record.id, "UTF-8")}",
            MapleAppApi.json.encodeToString(PutItem.serializer(), PutItem(baseRev, if (record.deleted) null else blob, record.deleted)),
        ) { data -> MapleAppApi.json.decodeFromJsonElement(PutResult.serializer(), requireNotNull(data) { "data=null" }) }
        if (result is MapleAppResult.Failure && result.status == 409) {
            val server = result.data as? JsonObject ?: error(result.message)
            val serverRev = (server["rev"] as? JsonPrimitive)?.longOrNull ?: error(result.message)
            val serverItem = RemoteItem(
                kind = record.kind,
                id = record.id,
                rev = serverRev,
                deleted = (server["deleted"] as? JsonPrimitive)?.booleanOrNull ?: false,
                updatedAt = (server["updated_at"] as? JsonPrimitive)?.longOrNull ?: 0,
                blob = (server["blob"] as? JsonPrimitive)?.contentOrNull,
            )
            val serverRecord = decode(currentKey, serverItem)
            return when (val decision = SyncMerge.decide(record, serverRecord)) {
                is SyncMergeDecision.PushLocal -> expect(
                    MapleAppApi.call(
                        "PUT",
                        "/api/app/sync/items/${record.kind}/${java.net.URLEncoder.encode(record.id, "UTF-8")}",
                        MapleAppApi.json.encodeToString(PutItem.serializer(), PutItem(serverRev, if (record.deleted) null else blob, record.deleted)),
                    ) { data -> MapleAppApi.json.decodeFromJsonElement(PutResult.serializer(), requireNotNull(data) { "data=null" }) },
                ).rev
                is SyncMergeDecision.ApplyRemote -> {
                    if (decision.record.deleted) source.delete(record.id) else source.apply(record.id, decision.record.payload)
                    serverRev
                }
                SyncMergeDecision.InSync -> serverRev
            }
        }
        return expect(result).rev
    }

    private fun encode(currentKey: SyncCrypto.SyncKey, record: SyncRecord): String {
        val sealed = MapleAppApi.json.encodeToString(
            SealedRecord.serializer(),
            SealedRecord(record.updatedAt, record.deleted, record.payload),
        ).toByteArray()
        val blob = SyncCrypto.encrypt(currentKey, sealed, SyncCrypto.itemAad(record.kind, record.id))
        check(blob.length <= MAX_BLOB_BYTES) { "${record.kind}/${record.id}: ${blob.length} > $MAX_BLOB_BYTES" }
        return blob
    }

    private fun decode(currentKey: SyncCrypto.SyncKey, item: RemoteItem): SyncRecord? {
        if (item.deleted || item.blob.isNullOrEmpty()) {
            return SyncRecord(item.kind, item.id, item.updatedAt * 1000, deleted = true)
        }
        val plain = SyncCrypto.decrypt(currentKey, item.blob, SyncCrypto.itemAad(item.kind, item.id))
        val sealed = MapleAppApi.json.decodeFromString(SealedRecord.serializer(), plain.decodeToString())
        return SyncRecord(item.kind, item.id, sealed.updatedAt, sealed.deleted, sealed.payload)
    }

    private fun <T> expect(result: MapleAppResult<T>): T = when (result) {
        is MapleAppResult.Success -> result.value
        is MapleAppResult.Failure -> error(result.message)
        MapleAppResult.SignedOut -> error("signed_out")
        is MapleAppResult.Unavailable -> error(result.reason ?: "unavailable")
    }

    private fun progress(kind: String) {
        mutableState.update { (it as? CloudSyncState.Ready)?.copy(progress = kind) ?: it }
    }

    private fun stateFile(): File? = appContext?.let { File(it.filesDir, FILE_NAME) }

    private fun loadLocal(): SyncLocalFile = runCatching {
        stateFile()?.takeIf { it.isFile }?.readText()?.let {
            MapleAppApi.json.decodeFromString(SyncLocalFile.serializer(), it)
        }
    }.getOrNull() ?: SyncLocalFile()

    private fun saveLocal(value: SyncLocalFile) {
        stateFile()?.writeText(MapleAppApi.json.encodeToString(SyncLocalFile.serializer(), value))
    }

}
