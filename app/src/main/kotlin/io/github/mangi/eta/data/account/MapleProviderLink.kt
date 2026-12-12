package io.github.mangi.eta.data.account

import android.content.Context
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.model.withApiKey
import io.github.mangi.eta.data.model.withSortOrder
import io.github.mangi.eta.data.repository.ModelRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.data.repository.catalog.RemoteModelCatalog
import io.github.mangi.eta.data.repository.catalog.RemoteModelFetcher

/**
 * 账户层写入内置 Maple_AI 模型服务商的全部入口。推理密钥只经由这里进入服务商，之后走原有 Provider 链路。
 */
internal interface MapleProviderLink {
    /** 确保内置服务商存在，并在已有安装上置顶一次。 */
    suspend fun ensureRegistered()

    /** 当前选择是否已经可用：服务商与模型都启用，且 API Key 方式已填写密钥。 */
    suspend fun hasUsableSelection(): Boolean

    /** 写入推理密钥并启用服务商，返回写入后的服务商。 */
    suspend fun writeKey(apiKey: String): ProviderSetting

    /** 用服务商自身的 /models 接口读取这把密钥可用的模型。 */
    suspend fun fetchCatalog(provider: ProviderSetting): Result<List<Model>>

    /** 把整理后的目录同步进 [provider]（保留用户对同名模型的覆盖），返回同步的模型数。 */
    suspend fun applyModels(provider: ProviderSetting, models: List<Model>): Int

    /** 选中本服务商下的默认模型。 */
    suspend fun selectDefaultModel()

    /** 只在符合 [matching] 的模型里挑默认模型并选中；没有符合的模型时不改动，返回 false。 */
    suspend fun selectDefaultModel(matching: (Model) -> Boolean): Boolean = false

    /** 只丢弃当前失效的账户密钥，保留模型列表和其他连接。 */
    suspend fun clearBoundKey(masked: String) = Unit

    /** 清除密钥与账户同步来的模型；用户手动添加的模型保留，内置服务商本身不删除。 */
    suspend fun clear()
}

internal class RepositoryMapleProviderLink(context: Context) : MapleProviderLink {
    private val preferences = context.applicationContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override suspend fun ensureRegistered() {
        ProviderRepository.ensureBuiltInsMerged()
        if (preferences.getBoolean(KEY_PINNED, false)) return
        // 新安装由内置排序值直接排在最前；已有安装补入时排在末尾，这里置顶一次，之后尊重用户的排序。
        val providers = ProviderRepository.allProviders()
        val maple = providers.firstOrNull { it.id == MapleBrand.PROVIDER_ID } ?: return
        val firstOther = providers.filter { it.id != maple.id }.minOfOrNull { it.sortOrder }
        if (firstOther != null && maple.sortOrder >= firstOther) {
            ProviderRepository.updateProvider(maple.withSortOrder(firstOther - 1))
        }
        preferences.edit().putBoolean(KEY_PINNED, true).apply()
    }

    override suspend fun hasUsableSelection(): Boolean {
        val settings = SettingsDataStore.settings()
        val selected = ProviderRepository.allProviders().enabledModel(settings.selectedModelId) ?: return false
        val provider = selected.provider
        return provider.authMode != ProviderAuthModes.API_KEY || provider.apiKey.isNotBlank()
    }

    override suspend fun writeKey(apiKey: String): ProviderSetting {
        ensureRegistered()
        val current = ProviderRepository.providerById(MapleBrand.PROVIDER_ID)
            ?: throw IllegalStateException(MapleAccountMessages.providerMissing())
        // 账户密钥只能发往 Maple_AI：即使用户改过这一项的地址，写入账户密钥时也恢复为官方入口。
        val updated = when (current) {
            is OpenAiCompatibleProviderSetting -> current.copy(
                baseUrl = MapleBrand.OPENAI_BASE_URL,
                apiKey = apiKey,
                isEnabled = true,
                authMode = ProviderAuthModes.API_KEY,
            )
            else -> current.withApiKey(apiKey)
        }
        if (updated != current) ProviderRepository.updateProvider(updated)
        return ProviderRepository.providerById(MapleBrand.PROVIDER_ID)
            ?: throw IllegalStateException(MapleAccountMessages.providerMissing())
    }

    override suspend fun fetchCatalog(provider: ProviderSetting): Result<List<Model>> =
        RemoteModelFetcher.fetch(provider)

    override suspend fun applyModels(provider: ProviderSetting, models: List<Model>): Int {
        // 目录绑定写入时的连接快照；用户在同步期间改了这一项时，原有校验会拒绝套用旧目录。
        val result = ModelRepository.syncRemoteCatalog(RemoteModelCatalog(models, provider, accountBinding = null))
        RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
        return result.fetchedCount
    }

    override suspend fun selectDefaultModel() {
        val provider = ProviderRepository.providerById(MapleBrand.PROVIDER_ID) ?: return
        val model = MapleModelCatalog.pickDefault(provider.models) ?: return
        RuntimeConfigRepository.setSelectedModelId(model.id)
        RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
    }

    override suspend fun selectDefaultModel(matching: (Model) -> Boolean): Boolean {
        val provider = ProviderRepository.providerById(MapleBrand.PROVIDER_ID) ?: return false
        val model = MapleModelCatalog.pickDefault(provider.models.filter(matching)) ?: return false
        RuntimeConfigRepository.setSelectedModelId(model.id)
        RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
        return true
    }

    override suspend fun clearBoundKey(masked: String) {
        if (masked == "****") return
        val changed = ProviderRepository.clearMatchingApiKey(MapleBrand.PROVIDER_ID) { key ->
            MapleAccountController.mask(key) == masked
        }
        if (changed) RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
    }

    override suspend fun clear() {
        val current = ProviderRepository.providerById(MapleBrand.PROVIDER_ID) ?: return
        if (current.apiKey.isNotEmpty()) ProviderRepository.updateProvider(current.withApiKey(""))
        val accountModels = current.models.filter { it.source != ModelSource.MANUAL }.mapTo(mutableSetOf()) { it.id }
        ModelRepository.deleteModels(current.id, accountModels)
        RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
    }

    private companion object {
        const val PREFERENCES_NAME = "maple_account"
        const val KEY_PINNED = "builtin_provider_pinned_v1"
    }
}
