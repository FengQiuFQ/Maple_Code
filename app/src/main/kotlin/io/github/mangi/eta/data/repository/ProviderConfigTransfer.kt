package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.model.AnthropicProviderSetting
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.runtimeProviderType
import io.github.mangi.eta.data.model.withApiKey
import io.github.mangi.eta.data.model.withId
import io.github.mangi.eta.data.model.withModels
import io.github.mangi.eta.data.provider.BuiltinProviders
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
internal data class ProviderTransferEntry(
    val provider: ProviderSetting,
    @SerialName("backup_keys")
    val backupKeys: List<String> = emptyList(),
)

@Serializable
internal data class ProviderTransferFile(
    val format: String = ProviderConfigTransfer.FORMAT,
    @SerialName("exported_at")
    val exportedAt: Long = 0L,
    @SerialName("includes_keys")
    val includesKeys: Boolean = false,
    val providers: List<ProviderTransferEntry> = emptyList(),
)

/** 导入预览里每个服务商会发生什么。 */
internal sealed interface ProviderImportAction {
    /** 本机没有同样的服务商：新建。 */
    data object Add : ProviderImportAction

    /** 本机已有同样的服务商：补入 [newModels] 个本机没有的模型，[fillsApiKey] 为 true 时填入本机缺少的密钥。 */
    data class Merge(
        val targetId: String,
        val newModels: Int,
        val fillsApiKey: Boolean,
        val newBackupKeys: Int,
    ) : ProviderImportAction

    /** 本机已有完全相同的配置，跳过。 */
    data class SkipDuplicate(val targetId: String) : ProviderImportAction

    /** Maple_AI 由账户管理，导入文件里的这一项不生效。 */
    data object SkipManaged : ProviderImportAction
}

internal data class ProviderImportItem(
    val entry: ProviderTransferEntry,
    val action: ProviderImportAction,
)

/**
 * 模型服务商配置的导出与导入（JSON，格式 [FORMAT]）。
 *
 * - API Key（含备用密钥）只有在用户勾选时才写入文件；Maple_AI 由账户管理，从不导出。
 * - 导入前先生成预览：新建、合并模型、跳过重复，用户确认后再写入。
 */
internal object ProviderConfigTransfer {
    const val FORMAT = "maple_providers_v1"
    const val MIME_TYPE = "application/json"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun export(
        providers: List<ProviderSetting>,
        backupKeys: (String) -> List<String>,
        includeKeys: Boolean,
        now: Long = System.currentTimeMillis(),
    ): String {
        val entries = providers
            .filter { it.id != BuiltinProviders.MAPLE_AI_ID }
            .map { provider ->
                val keepKey = includeKeys && provider.authMode == ProviderAuthModes.API_KEY
                ProviderTransferEntry(
                    provider = if (keepKey) provider else provider.withApiKey(""),
                    backupKeys = if (keepKey) backupKeys(provider.id) else emptyList(),
                )
            }
        return json.encodeToString(
            ProviderTransferFile.serializer(),
            ProviderTransferFile(exportedAt = now, includesKeys = includeKeys, providers = entries),
        )
    }

    /** 解析失败时返回带原因的异常；格式不是 [FORMAT] 时同样失败。 */
    fun parse(text: String): Result<ProviderTransferFile> = runCatching {
        val file = json.decodeFromString(ProviderTransferFile.serializer(), text)
        require(file.format == FORMAT) { "format=${file.format}" }
        file
    }

    fun plan(existing: List<ProviderSetting>, incoming: ProviderTransferFile): List<ProviderImportItem> {
        val claimed = mutableSetOf<String>()
        return incoming.providers.map { entry ->
            val provider = entry.provider
            if (provider.id == BuiltinProviders.MAPLE_AI_ID) {
                return@map ProviderImportItem(entry, ProviderImportAction.SkipManaged)
            }
            val target = existing.firstOrNull { it.id !in claimed && it.isBuiltIn && it.id == provider.id }
                ?: existing.firstOrNull {
                    it.id != BuiltinProviders.MAPLE_AI_ID && it.id !in claimed && sameIdentity(it, provider)
                }
            if (target == null) return@map ProviderImportItem(entry, ProviderImportAction.Add)
            claimed += target.id
            val knownModels = target.models.mapTo(hashSetOf()) { it.modelId.trim().lowercase() }
            val newModels = provider.models.count { it.modelId.trim().lowercase() !in knownModels }
            val fillsKey = target.apiKey.isBlank() && provider.apiKey.isNotBlank() &&
                target.authMode == ProviderAuthModes.API_KEY
            val newBackupKeys = entry.backupKeys.count { key ->
                key.isNotBlank() && key.trim() != target.apiKey.trim() && key.trim() != provider.apiKey.trim().takeIf { fillsKey }
            }
            val action = if (newModels == 0 && !fillsKey && newBackupKeys == 0) {
                ProviderImportAction.SkipDuplicate(target.id)
            } else {
                ProviderImportAction.Merge(target.id, newModels, fillsKey, newBackupKeys)
            }
            ProviderImportItem(entry, action)
        }
    }

    /** 同一种协议、同一个接口地址、同一个名称视为同一个服务商。 */
    internal fun sameIdentity(a: ProviderSetting, b: ProviderSetting): Boolean =
        a.runtimeProviderType == b.runtimeProviderType &&
            normalizeUrl(a.baseUrl) == normalizeUrl(b.baseUrl) &&
            a.name.trim().equals(b.name.trim(), ignoreCase = true)

    internal fun normalizeUrl(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return trimmed.toHttpUrlOrNull()?.toString()?.trimEnd('/') ?: trimmed
    }

    data class ApplyResult(val added: Int, val merged: Int, val skipped: Int)

    /** 按预览写入。新建的服务商与模型都换成新的本机 ID，不会覆盖已有记录。 */
    suspend fun apply(items: List<ProviderImportItem>): ApplyResult {
        var added = 0
        var merged = 0
        var skipped = 0
        items.forEach { item ->
            val incoming = item.entry.provider
            if (incoming.id == BuiltinProviders.MAPLE_AI_ID ||
                (item.action as? ProviderImportAction.Merge)?.targetId == BuiltinProviders.MAPLE_AI_ID
            ) {
                skipped += 1
                return@forEach
            }
            when (val action = item.action) {
                ProviderImportAction.Add -> {
                    val models = incoming.models.map { it.copy(id = ProviderRepository.newId(), isBuiltIn = false) }
                    val created = ProviderRepository.addProvider(
                        incoming.asUserProvider().withId(ProviderRepository.newId()).withModels(models),
                    )
                    if (item.entry.backupKeys.isNotEmpty()) {
                        ProviderKeyRingRepository.replaceKeys(
                            created.id,
                            item.entry.backupKeys.filter { it.trim() != created.apiKey.trim() },
                        )
                    }
                    added += 1
                }
                is ProviderImportAction.Merge -> {
                    val target = ProviderRepository.mutationMutex.withLock {
                        val stored = ProviderRepository.providerById(action.targetId) ?: return@withLock null
                        val known = stored.models.mapTo(hashSetOf()) { it.modelId.trim().lowercase() }
                        val startOrder = (stored.models.maxOfOrNull(Model::sortOrder) ?: -1) + 1
                        val extra = incoming.models
                            .filter { known.add(it.modelId.trim().lowercase()) }
                            .mapIndexed { index, model ->
                                model.copy(id = ProviderRepository.newId(), isBuiltIn = false, sortOrder = startOrder + index)
                            }
                        if (extra.isNotEmpty()) ProviderRepository.replaceModels(stored.id, stored.models + extra)
                        stored.withModels(stored.models + extra)
                    }
                    if (target == null) {
                        skipped += 1
                        return@forEach
                    }
                    var updated = target
                    if (action.fillsApiKey) updated = updated.withApiKey(incoming.apiKey)
                    ProviderRepository.updateProvider(updated)
                    if (action.newBackupKeys > 0) {
                        item.entry.backupKeys
                            .filter { it.isNotBlank() && it.trim() != updated.apiKey.trim() }
                            .forEach { key -> ProviderKeyRingRepository.addKey(updated.id, updated.apiKey, key) }
                    }
                    merged += 1
                }
                is ProviderImportAction.SkipDuplicate, ProviderImportAction.SkipManaged -> skipped += 1
            }
        }
        return ApplyResult(added, merged, skipped)
    }

    private fun ProviderSetting.asUserProvider(): ProviderSetting = when (this) {
        is OpenAiCompatibleProviderSetting -> copy(isBuiltIn = false)
        is AnthropicProviderSetting -> copy(isBuiltIn = false)
        is GeminiProviderSetting -> copy(isBuiltIn = false)
        is CustomProviderSetting -> copy(isBuiltIn = false)
    }
}
