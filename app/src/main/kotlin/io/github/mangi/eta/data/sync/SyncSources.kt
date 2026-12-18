package io.github.mangi.eta.data.sync

import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.withApiKey
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.ProviderKeyRingRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 对话只列出索引，逐个读取正文；设置等小对象可以直接使用内存快照。 */
internal class SyncIndex(
    val ids: Set<String>,
    val modifiedAt: Map<String, Long> = emptyMap(),
    val read: suspend (String) -> String?,
) {
    constructor(items: Map<String, String>) : this(items.keys, read = { items[it] })
}

internal interface SyncSource {
    val kind: String
    fun accepts(id: String): Boolean = true
    /** 仅补齐存储元数据时沿用原编辑时间，仍可上传迁移后的内容。 */
    fun isMetadataOnlyChange(id: String, payload: String, previousHash: String): Boolean = false
    suspend fun index(): SyncIndex
    /** 延后批量提交的来源只保留密文读取器，不常驻整批明文。 */
    suspend fun adopt(record: SyncRecord, reload: () -> SyncRecord): SyncRecord
    suspend fun commit() = Unit
}

internal interface SnapshotSyncSource : SyncSource {
    suspend fun snapshot(): Map<String, String>
    suspend fun apply(id: String, payload: String)
    suspend fun delete(id: String)
    override suspend fun index() = SyncIndex(snapshot())

    override suspend fun adopt(record: SyncRecord, reload: () -> SyncRecord): SyncRecord {
        if (record.deleted) delete(record.id) else apply(record.id, record.payload)
        // 本机 Key 与仓库排序可能规范化 payload，采用实际写入结果作为基线。
        val payload = snapshot()[record.id]
        return record.copy(deleted = payload == null, payload = payload.orEmpty())
    }
}

private val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
private data class SyncedProvider(
    val provider: ProviderSetting,
    val backupKeys: List<String> = emptyList(),
    // null 兼容旧记录：旧版只有非空密钥能表明包含了密钥。
    val keysIncluded: Boolean? = null,
)

internal interface ProviderSyncStore {
    suspend fun allProviders(): List<ProviderSetting>
    suspend fun providerById(id: String): ProviderSetting?
    suspend fun saveProvider(provider: ProviderSetting, isNew: Boolean)
    suspend fun deleteProvider(id: String)
    fun backupKeys(id: String): List<String>
    suspend fun replaceBackupKeys(id: String, keys: List<String>)
}

private object RepositoryProviderSyncStore : ProviderSyncStore {
    override suspend fun allProviders(): List<ProviderSetting> = ProviderRepository.allProviders()
    override suspend fun providerById(id: String): ProviderSetting? = ProviderRepository.providerById(id)
    override suspend fun saveProvider(provider: ProviderSetting, isNew: Boolean) {
        if (isNew) ProviderRepository.addProvider(provider) else ProviderRepository.updateProvider(provider, includeModels = true)
    }
    override suspend fun deleteProvider(id: String) = ProviderRepository.deleteProvider(id)
    override fun backupKeys(id: String): List<String> = ProviderKeyRingRepository.extraKeys(id).map { it.key }
    override suspend fun replaceBackupKeys(id: String, keys: List<String>) = ProviderKeyRingRepository.replaceKeys(id, keys)
}

/**
 * 模型服务商。Maple_AI 由账户管理，不同步；API Key 只有 [includeKeys] 为 true 时才写入（含备用密钥），
 * 否则云端版本不带密钥，写回本机时保留本机已有的密钥。
 */
internal class ProviderSyncSource(
    private val includeKeys: () -> Boolean,
    private val store: ProviderSyncStore,
) : SnapshotSyncSource {
    constructor(includeKeys: () -> Boolean) : this(includeKeys, RepositoryProviderSyncStore)

    override val kind: String = SyncKinds.PROVIDER
    override fun accepts(id: String) = id != BuiltinProviders.MAPLE_AI_ID

    override suspend fun snapshot(): Map<String, String> {
        val withKeys = includeKeys()
        return store.allProviders()
            .filter { it.id != BuiltinProviders.MAPLE_AI_ID }
            .associate { provider ->
                val keep = withKeys && provider.authMode == ProviderAuthModes.API_KEY
                provider.id to syncJson.encodeToString(
                    SyncedProvider.serializer(),
                    SyncedProvider(
                        provider = if (keep) provider else provider.withApiKey(""),
                        backupKeys = if (keep) store.backupKeys(provider.id) else emptyList(),
                        keysIncluded = keep,
                    ),
                )
            }
    }

    override suspend fun apply(id: String, payload: String) {
        if (id == BuiltinProviders.MAPLE_AI_ID) return
        val incoming = syncJson.decodeFromString(SyncedProvider.serializer(), payload)
        require(incoming.provider.id == id) { "provider id mismatch: $id" }
        val existing = store.providerById(id)
        val keysIncluded = incoming.keysIncluded
            ?: (incoming.provider.apiKey.isNotBlank() || incoming.backupKeys.isNotEmpty())
        val provider = if (keysIncluded) incoming.provider
            else incoming.provider.withApiKey(existing?.apiKey.orEmpty())
        store.saveProvider(provider, isNew = existing == null)
        if (keysIncluded) store.replaceBackupKeys(id, incoming.backupKeys)
    }

    override suspend fun delete(id: String) {
        if (id != BuiltinProviders.MAPLE_AI_ID) store.deleteProvider(id)
    }
}

/** 长期记忆：整份记忆是一条记录。 */
internal class MemorySyncSource(
    private val read: () -> String,
    private val write: (String) -> Unit,
) : SnapshotSyncSource {
    constructor() : this({ AgentMemoryRepository.snapshot().content }, { AgentMemoryRepository.replaceAll(it) })

    override val kind: String = SyncKinds.MEMORY
    override fun accepts(id: String) = id == MEMORY_ID

    override suspend fun snapshot(): Map<String, String> {
        val content = read()
        return if (content.isEmpty()) emptyMap() else mapOf(MEMORY_ID to content)
    }

    override suspend fun apply(id: String, payload: String) {
        if (id == MEMORY_ID) write(payload)
    }

    override suspend fun delete(id: String) {
        if (id == MEMORY_ID) write("")
    }

    private companion object {
        const val MEMORY_ID = "global"
    }
}
