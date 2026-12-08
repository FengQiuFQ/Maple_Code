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

/** 某一种同步数据在本机的读写入口：列出当前明文（id → payload），写入云端来的版本。 */
interface SyncSource {
    val kind: String
    suspend fun snapshot(): Map<String, String>
    suspend fun apply(id: String, payload: String)
    suspend fun delete(id: String)
}

private val syncJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

@Serializable
private data class SyncedProvider(val provider: ProviderSetting, val backupKeys: List<String> = emptyList())

/**
 * 模型服务商。Maple_AI 由账户管理，不同步；API Key 只有 [includeKeys] 为 true 时才写入（含备用密钥），
 * 否则云端版本不带密钥，写回本机时保留本机已有的密钥。
 */
class ProviderSyncSource(private val includeKeys: () -> Boolean) : SyncSource {
    override val kind: String = SyncKinds.PROVIDER

    override suspend fun snapshot(): Map<String, String> {
        val withKeys = includeKeys()
        return ProviderRepository.allProviders()
            .filter { it.id != BuiltinProviders.MAPLE_AI_ID }
            .associate { provider ->
                val keep = withKeys && provider.authMode == ProviderAuthModes.API_KEY
                provider.id to syncJson.encodeToString(
                    SyncedProvider.serializer(),
                    SyncedProvider(
                        provider = if (keep) provider else provider.withApiKey(""),
                        backupKeys = if (keep) ProviderKeyRingRepository.extraKeys(provider.id).map { it.key } else emptyList(),
                    ),
                )
            }
    }

    override suspend fun apply(id: String, payload: String) {
        if (id == BuiltinProviders.MAPLE_AI_ID) return
        val incoming = syncJson.decodeFromString(SyncedProvider.serializer(), payload)
        val existing = ProviderRepository.providerById(id)
        var provider = incoming.provider
        if (provider.apiKey.isBlank() && existing != null) provider = provider.withApiKey(existing.apiKey)
        if (existing == null) ProviderRepository.addProvider(provider) else ProviderRepository.updateProvider(provider)
        if (incoming.backupKeys.isNotEmpty()) ProviderKeyRingRepository.replaceKeys(id, incoming.backupKeys)
    }

    override suspend fun delete(id: String) {
        ProviderRepository.deleteProvider(id)
    }
}

/** 长期记忆：整份记忆是一条记录。 */
class MemorySyncSource : SyncSource {
    override val kind: String = SyncKinds.MEMORY

    override suspend fun snapshot(): Map<String, String> =
        mapOf(MEMORY_ID to AgentMemoryRepository.snapshot().content)

    override suspend fun apply(id: String, payload: String) {
        if (id == MEMORY_ID) AgentMemoryRepository.replaceAll(payload)
    }

    override suspend fun delete(id: String) {
        if (id == MEMORY_ID) AgentMemoryRepository.replaceAll("")
    }

    private companion object {
        const val MEMORY_ID = "global"
    }
}
