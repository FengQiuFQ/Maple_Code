package io.github.mangi.eta.data.sync

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.account.MapleAccountMessages
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.share.MapleAppResult
import java.io.File
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal val syncWireJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
internal data class RemoteSyncItem(
    val kind: String,
    val id: String,
    val rev: Long = 0,
    val deleted: Boolean = false,
    @SerialName("updated_at") val updatedAt: Long = 0,
    val size: Long = 0,
    val blob: String? = null,
)

@Serializable
internal data class SyncItemPage(
    val items: List<RemoteSyncItem> = emptyList(),
    val cursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
private data class PutSyncItem(@SerialName("base_rev") val baseRev: Long, val blob: String, val deleted: Boolean)

@Serializable
private data class PutSyncResult(val rev: Long = 0)

/** 每个条目上次实际采用的状态，用于判断本机变化及上传版本。 */
@Serializable
internal data class SyncedSyncItem(val rev: Long, val hash: String, val updatedAt: Long, val size: Long = -1)

@Serializable
internal data class SyncLocalState(
    val cursors: Map<String, String> = emptyMap(),
    val items: Map<String, SyncedSyncItem> = emptyMap(),
    val lastSyncAt: Long = 0,
)

@Serializable
private data class SealedSyncRecord(val updatedAt: Long, val deleted: Boolean, val payload: String)

internal fun interface SyncApi {
    suspend fun request(method: String, path: String, jsonBody: String?): MapleAppResult<JsonElement?>
}

internal interface SyncStateStore {
    fun load(accountId: Long): SyncLocalState
    fun save(accountId: Long, state: SyncLocalState)
}

/** 旧的共享状态文件没有所属账户信息，保留原文件但不作为任何账户的基线。 */
internal class FileSyncStateStore(private val directory: File) : SyncStateStore {
    private fun file(accountId: Long) = File(directory, "cloud_sync_state_$accountId.json")

    override fun load(accountId: Long): SyncLocalState = runCatching {
        file(accountId).takeIf { it.isFile }?.readText()?.let {
            syncWireJson.decodeFromString(SyncLocalState.serializer(), it)
        }
    }.getOrNull() ?: SyncLocalState()

    override fun save(accountId: Long, state: SyncLocalState) {
        file(accountId).writeText(syncWireJson.encodeToString(SyncLocalState.serializer(), state))
    }
}

internal class SyncSessionChangedException : CancellationException("sync session changed")

internal object SyncRecordCodec {
    const val MAX_BLOB_BYTES = 4 * 1024 * 1024

    fun encode(key: SyncCrypto.SyncKey, record: SyncRecord): String {
        val plain = syncWireJson.encodeToString(
            SealedSyncRecord.serializer(), SealedSyncRecord(record.updatedAt, record.deleted, record.payload),
        ).toByteArray()
        return SyncCrypto.encrypt(key, SyncCompression.encode(plain), SyncCrypto.itemAad(record.kind, record.id)).also(::checkSize)
    }

    fun decode(key: SyncCrypto.SyncKey, item: RemoteSyncItem): SyncRecord {
        if (item.deleted) return SyncRecord(item.kind, item.id, item.updatedAt * 1000, deleted = true)
        val blob = requireNotNull(item.blob?.takeIf { it.isNotEmpty() }) { MapleAccountMessages.invalidResponse(200) }
        checkSize(blob)
        val plain = SyncCompression.decode(SyncCrypto.decrypt(key, blob, SyncCrypto.itemAad(item.kind, item.id)))
        val sealed = syncWireJson.decodeFromString(SealedSyncRecord.serializer(), plain.decodeToString())
        return SyncRecord(item.kind, item.id, sealed.updatedAt, sealed.deleted, sealed.payload)
    }

    private fun checkSize(blob: String) {
        // 先按带 padding Base64 的长度限流，避免为了计数额外分配一整份密文字节。
        require(blob.length % 4 == 0) { "invalid sync ciphertext encoding" }
        check(blobSize(blob) <= MAX_BLOB_BYTES) {
            AppStrings.get(R.string.data_sync_payload_too_large, "压缩后的同步条目超过 4 MiB 上限")
        }
    }

    fun blobSize(blob: String): Long {
        val padding = when {
            blob.endsWith("==") -> 2
            blob.endsWith("=") -> 1
            else -> 0
        }
        return blob.length.toLong() / 4 * 3 - padding
    }
}

/** 同步编排可独立注入网络、状态文件与账户身份；界面仍由 CloudSyncRepository 管理。 */
internal class CloudSyncEngine(
    private val sources: List<SyncSource>,
    private val api: SyncApi,
    private val store: SyncStateStore,
    private val currentIdentity: () -> MapleSessionIdentity?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val progress: (String) -> Unit = {},
    private val quota: SyncQuota? = null,
) {
    suspend fun run(identity: MapleSessionIdentity, key: SyncCrypto.SyncKey): CloudSyncSummary {
        checkSession(identity)
        var local = store.load(identity.accountId)
        var pushed = 0
        var pulled = 0
        var conflicts = 0
        var added = 0
        var updated = 0
        var removed = 0
        fun countChange(before: String?, after: SyncRecord) {
            val content = after.payload.takeUnless { after.deleted }
            if (before == content) return
            pulled++
            if (after.kind == SyncKinds.CONVERSATION) when {
                before == null -> added++
                after.deleted -> removed++
                else -> updated++
            }
        }
        val now = clock()
        for (source in sources) {
            checkSession(identity)
            progress(source.kind)
            val remote = linkedMapOf<String, RemoteSyncItem>()
            // 旧基线没有字节数，只在升级后的首次同步补齐该类条目的大小。
            val needsSizes = quota != null && local.items.any { (id, item) -> id.startsWith("${source.kind}/") && item.size < 0 }
            var cursor = local.cursors[source.kind].takeUnless { needsSizes }
            var resetCursor = false
            while (true) {
                val query = buildString {
                    append("/api/app/sync/items?kind=").append(source.kind).append("&limit=200")
                    if (!cursor.isNullOrEmpty()) append("&since=").append(URLEncoder.encode(cursor, "UTF-8"))
                }
                val result = request(identity, "GET", query)
                if (result is MapleAppResult.Failure && result.status == 409 && result.code == "sync_cursor_expired" && !resetCursor) {
                    resetCursor = true
                    cursor = null
                    remote.clear()
                    local = local.copy(cursors = local.cursors - source.kind)
                    save(identity, local)
                    continue
                }
                val page = syncWireJson.decodeFromJsonElement(SyncItemPage.serializer(), requireNotNull(expect(result)))
                page.items.forEach {
                    check(it.kind == source.kind) { MapleAccountMessages.invalidResponse(200) }
                    if (source.accepts(it.id)) remote[it.id] = it
                }
                val nextCursor = page.cursor ?: cursor
                if (page.hasMore) check(!nextCursor.isNullOrEmpty() && nextCursor != cursor) { MapleAccountMessages.invalidResponse(200) }
                cursor = nextCursor
                if (!page.hasMore) break
            }

            checkSession(identity)
            val snapshot = source.index()
            checkSession(identity)
            val ids = remote.keys + snapshot.ids + local.items.keys
                .filter { it.startsWith("${source.kind}/") }
                .map { it.removePrefix("${source.kind}/") }
            for (id in ids) {
                if (!source.accepts(id)) continue
                checkSession(identity)
                val itemKey = "${source.kind}/$id"
                val synced = local.items[itemKey]
                val payload = snapshot.read(id)
                checkSession(identity)
                val modifiedAt = snapshot.modifiedAt[id]
                val localRecord = when {
                    payload != null -> SyncRecord(source.kind, id, 0, payload = payload).let { record ->
                        val keepsEditTime = synced != null && (synced.hash == record.hash ||
                            source.isMetadataOnlyChange(id, payload, synced.hash))
                        record.copy(updatedAt = if (keepsEditTime) requireNotNull(synced).updatedAt else modifiedAt ?: now)
                    }
                    synced != null -> SyncRecord(source.kind, id, 0, deleted = true).let { record ->
                        record.copy(updatedAt = if (synced.hash == record.hash) synced.updatedAt else now)
                    }
                    else -> null
                }
                val remoteItem = remote[id]
                // 上传后下一页可能回送自身的修订；本地规范化过的同一版本也无需反复应用。
                val remoteRecord = remoteItem?.takeUnless { it.rev == synced?.rev }?.let { SyncRecordCodec.decode(key, it) }
                val baseRev = remoteItem?.rev ?: synced?.rev ?: 0
                val previousSize = remoteItem?.storedSize() ?: synced?.size?.coerceAtLeast(0) ?: 0
                val localChanged = localRecord != null && localRecord.hash != synced?.hash
                val decision = when {
                    remoteRecord != null && (remoteRecord.hash == localRecord?.hash ||
                        (remoteRecord.deleted && localRecord == null)) -> SyncMergeDecision.InSync
                    // 对话自带修改时间；没有可信时间的配置在首次恢复时以云端为准。
                    synced == null && remoteRecord != null && modifiedAt == null -> SyncMergeDecision.ApplyRemote(remoteRecord)
                    remoteRecord == null && !localChanged -> SyncMergeDecision.InSync
                    remoteRecord != null && !localChanged -> SyncMergeDecision.ApplyRemote(remoteRecord)
                    else -> SyncMerge.decide(localRecord, remoteRecord)
                }
                val hadConflict = synced != null && remoteRecord != null && localChanged && localRecord.hash != remoteRecord.hash
                if (hadConflict) conflicts++
                when (decision) {
                    SyncMergeDecision.InSync -> {
                        val record = remoteRecord ?: localRecord
                        if (record != null) local = local.withRecord(itemKey, baseRev, record, previousSize)
                    }
                    is SyncMergeDecision.ApplyRemote -> {
                        val adopted = apply(identity, source, decision.record, key, requireNotNull(remoteItem))
                        local = local.withRecord(itemKey, baseRev, adopted, previousSize)
                        countChange(payload, adopted)
                    }
                    is SyncMergeDecision.PushLocal -> {
                        val outcome = push(identity, key, source, decision.record, baseRev, previousSize)
                        local = local.withRecord(itemKey, outcome.rev, outcome.record, outcome.size)
                        if (outcome.uploaded) pushed++ else if (outcome.applied) countChange(payload, outcome.record)
                        if (outcome.conflicted && !hadConflict) conflicts++
                    }
                }
            }
            checkSession(identity)
            source.commit()
            local = local.copy(cursors = if (cursor != null) local.cursors + (source.kind to cursor) else local.cursors - source.kind)
            save(identity, local)
        }
        local = local.copy(lastSyncAt = clock())
        save(identity, local)
        return CloudSyncSummary(pushed, pulled, conflicts, added, updated, removed)
    }

    private data class PushOutcome(val record: SyncRecord, val rev: Long, val uploaded: Boolean, val applied: Boolean = false, val conflicted: Boolean = false, val size: Long = 0)

    private suspend fun push(identity: MapleSessionIdentity, key: SyncCrypto.SyncKey, source: SyncSource, record: SyncRecord, baseRev: Long, previousSize: Long): PushOutcome {
        val blob = if (record.deleted) "" else SyncRecordCodec.encode(key, record)
        val nextSize = SyncRecordCodec.blobSize(blob)
        val path = "/api/app/sync/items/${record.kind}/${URLEncoder.encode(record.id, "UTF-8")}"
        suspend fun put(rev: Long, oldSize: Long): MapleAppResult<JsonElement?> {
            quota?.checkChange(oldSize, nextSize)
            return request(identity, "PUT", path,
                syncWireJson.encodeToString(PutSyncItem.serializer(), PutSyncItem(rev, blob, record.deleted)),
            )
        }
        val result = put(baseRev, previousSize)
        if (result is MapleAppResult.Failure && result.status == 409 && (result.code == null || result.code == "sync_conflict")) {
            val data = result.data as? JsonObject ?: error(SyncErrors.failure(result))
            val server = syncWireJson.decodeFromJsonElement(
                RemoteSyncItem.serializer(), JsonObject(data + ("kind" to kotlinx.serialization.json.JsonPrimitive(record.kind)) + ("id" to kotlinx.serialization.json.JsonPrimitive(record.id))),
            )
            val serverSize = server.storedSize()
            quota?.applyChange(previousSize, serverSize)
            val serverRecord = SyncRecordCodec.decode(key, server)
            return when (val decision = SyncMerge.decide(record, serverRecord)) {
                is SyncMergeDecision.PushLocal -> {
                    val written = decodePut(expect(put(server.rev, serverSize)))
                    quota?.applyChange(serverSize, nextSize)
                    PushOutcome(record, written.rev, uploaded = true, conflicted = true, size = nextSize)
                }
                is SyncMergeDecision.ApplyRemote -> {
                    val adopted = apply(identity, source, decision.record, key, server)
                    PushOutcome(adopted, server.rev, uploaded = false, applied = true, conflicted = true, size = serverSize)
                }
                SyncMergeDecision.InSync -> PushOutcome(serverRecord, server.rev, uploaded = false, conflicted = true, size = serverSize)
            }
        }
        val written = decodePut(expect(result))
        quota?.applyChange(previousSize, nextSize)
        return PushOutcome(record, written.rev, uploaded = true, size = nextSize)
    }

    private fun decodePut(data: JsonElement?) = syncWireJson.decodeFromJsonElement(PutSyncResult.serializer(), requireNotNull(data))

    private suspend fun request(identity: MapleSessionIdentity, method: String, path: String, body: String? = null): MapleAppResult<JsonElement?> {
        checkSession(identity)
        return api.request(method, path, body).also { checkSession(identity) }
    }

    private suspend fun apply(
        identity: MapleSessionIdentity, source: SyncSource, record: SyncRecord,
        key: SyncCrypto.SyncKey, item: RemoteSyncItem,
    ): SyncRecord {
        checkSession(identity)
        val adopted = source.adopt(record) { SyncRecordCodec.decode(key, item) }
        checkSession(identity)
        return adopted
    }

    private suspend fun save(identity: MapleSessionIdentity, local: SyncLocalState) {
        checkSession(identity)
        store.save(identity.accountId, local)
    }

    private suspend fun checkSession(identity: MapleSessionIdentity) {
        currentCoroutineContext().ensureActive()
        if (currentIdentity() != identity) throw SyncSessionChangedException()
    }

    private fun <T> expect(result: MapleAppResult<T>): T = when (result) {
        is MapleAppResult.Success -> result.value
        is MapleAppResult.Failure -> error(SyncErrors.failure(result))
        MapleAppResult.SignedOut -> throw SyncSessionChangedException()
        is MapleAppResult.Unavailable -> error(result.reason ?: MapleAccountMessages.requestFailed())
    }

    private fun RemoteSyncItem.storedSize(): Long = if (deleted) 0 else blob?.let(SyncRecordCodec::blobSize) ?: size

    private fun SyncLocalState.withRecord(itemKey: String, rev: Long, record: SyncRecord, size: Long) =
        copy(items = items + (itemKey to SyncedSyncItem(rev, record.hash, record.updatedAt, size)))
}
