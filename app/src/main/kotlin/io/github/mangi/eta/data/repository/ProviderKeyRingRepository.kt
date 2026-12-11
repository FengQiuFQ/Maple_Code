package io.github.mangi.eta.data.repository

import android.content.Context
import io.github.mangi.eta.data.model.ProviderKeyEntry
import io.github.mangi.eta.data.model.ProviderKeyFingerprint
import io.github.mangi.eta.data.model.ProviderKeyHealth
import io.github.mangi.eta.data.model.ProviderKeyRingFile
import io.github.mangi.eta.data.model.ProviderKeyStatus
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 模型服务商的备用 API Key 与每把密钥的健康状态。
 *
 * 主密钥仍在 [io.github.mangi.eta.data.model.ProviderSetting.apiKey]；这里的备用密钥只在请求层轮换时使用。
 * 数据保存在应用私有目录的一个 JSON 文件里，不改动 Room 表结构。健康状态来自真实请求结果。
 */
internal object ProviderKeyRingRepository {
    private const val FILE_NAME = "provider_key_ring.json"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val mutableState = MutableStateFlow(ProviderKeyRingFile())

    @Volatile
    private var file: File? = null

    val state: StateFlow<ProviderKeyRingFile> = mutableState.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            if (file != null) return
            val target = File(context.applicationContext.filesDir, FILE_NAME)
            file = target
            mutableState.value = runCatching {
                if (target.isFile) json.decodeFromString(ProviderKeyRingFile.serializer(), target.readText()) else null
            }.getOrNull() ?: ProviderKeyRingFile()
        }
    }

    /** 未初始化（纯 JVM 测试、独立进程）时返回空，调用方按单密钥处理。 */
    fun extraKeys(providerId: String): List<ProviderKeyEntry> =
        mutableState.value.keys[providerId].orEmpty()

    fun health(key: String): ProviderKeyHealth? =
        mutableState.value.health[ProviderKeyFingerprint.of(key)]

    sealed interface AddResult {
        data object Added : AddResult
        data object Blank : AddResult
        data object Duplicate : AddResult
    }

    suspend fun addKey(providerId: String, primaryKey: String, key: String, label: String = ""): AddResult =
        withContext(Dispatchers.IO) {
            val trimmed = key.trim()
            if (trimmed.isEmpty()) return@withContext AddResult.Blank
            val id = ProviderKeyFingerprint.of(trimmed)
            var result: AddResult = AddResult.Added
            update { current ->
                val existing = current.keys[providerId].orEmpty()
                if (existing.any { it.id == id } || (primaryKey.isNotBlank() && ProviderKeyFingerprint.of(primaryKey) == id)) {
                    result = AddResult.Duplicate
                    return@update current
                }
                val entry = ProviderKeyEntry(id = id, key = trimmed, label = label.trim(), addedAt = System.currentTimeMillis())
                current.copy(keys = current.keys + (providerId to existing + entry))
            }
            result
        }

    suspend fun removeKey(providerId: String, id: String) = withContext(Dispatchers.IO) {
        update { current ->
            val remaining = current.keys[providerId].orEmpty().filterNot { it.id == id }
            current.copy(
                keys = if (remaining.isEmpty()) current.keys - providerId else current.keys + (providerId to remaining),
                health = current.health - id,
            )
        }
    }

    /** 导入或同步时整体替换某个服务商的备用密钥。 */
    suspend fun replaceKeys(providerId: String, keys: List<String>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val entries = keys.map(String::trim).filter(String::isNotEmpty).distinct().map { key ->
            ProviderKeyEntry(id = ProviderKeyFingerprint.of(key), key = key, addedAt = now)
        }
        update { current ->
            current.copy(keys = if (entries.isEmpty()) current.keys - providerId else current.keys + (providerId to entries))
        }
    }

    /** 删除服务商时调用：备用密钥与它们的健康记录一起移除。 */
    fun forget(providerId: String) {
        update { current ->
            val removed = current.keys[providerId].orEmpty().map { it.id }.toSet()
            if (removed.isEmpty()) return@update current
            current.copy(keys = current.keys - providerId, health = current.health - removed)
        }
    }

    /** 清除某把密钥的失败记录，让它重新排到前面。 */
    suspend fun resetHealth(key: String) = withContext(Dispatchers.IO) {
        val id = ProviderKeyFingerprint.of(key)
        update { current -> current.copy(health = current.health - id) }
    }

    fun recordSuccess(key: String) {
        val id = ProviderKeyFingerprint.of(key)
        val now = System.currentTimeMillis()
        update { current ->
            val previous = current.health[id]
            if (previous?.status == ProviderKeyStatus.OK && now - previous.lastSuccessAt < SUCCESS_WRITE_INTERVAL_MS) {
                return@update current
            }
            current.copy(health = current.health + (id to ProviderKeyHealth(ProviderKeyStatus.OK, "", now, now)))
        }
    }

    fun recordFailure(key: String, status: ProviderKeyStatus, reason: String) {
        val id = ProviderKeyFingerprint.of(key)
        val now = System.currentTimeMillis()
        update { current ->
            val previous = current.health[id]
            current.copy(
                health = current.health + (
                    id to ProviderKeyHealth(status, reason, now, previous?.lastSuccessAt ?: 0L)
                ),
            )
        }
    }

    private inline fun update(transform: (ProviderKeyRingFile) -> ProviderKeyRingFile) {
        synchronized(lock) {
            val current = mutableState.value
            val next = transform(current)
            if (next == current) return
            mutableState.value = next
            persist(next)
        }
    }

    private fun persist(value: ProviderKeyRingFile) {
        val target = file ?: return
        runCatching {
            val temp = File(target.parentFile, "$FILE_NAME.tmp")
            temp.writeText(json.encodeToString(ProviderKeyRingFile.serializer(), value))
            if (!temp.renameTo(target)) {
                target.writeText(temp.readText())
                temp.delete()
            }
        }
    }

    /** 成功状态写盘的最小间隔，避免每次请求都写文件。 */
    private const val SUCCESS_WRITE_INTERVAL_MS = 60_000L
}
