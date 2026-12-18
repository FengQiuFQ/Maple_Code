package io.github.mangi.eta.data.account

import android.content.Context
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.repository.ImageGenSettingsRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 账户层只把已验证的生图密钥交给现有加密生图配置，不接触聊天服务商。 */
internal interface MapleImageConnection {
    suspend fun save(accountId: Long, group: String, modelId: String, apiKey: String)
    suspend fun clearBoundKey(accountId: Long, group: String) = Unit
    suspend fun clear(accountId: Long) = Unit
    suspend fun saveIfUnset(accountId: Long, group: String, modelId: String, apiKey: String): Boolean = false
}

internal class RepositoryMapleImageConnection(context: Context) : MapleImageConnection {
    private val appContext = context.applicationContext

    override suspend fun save(accountId: Long, group: String, modelId: String, apiKey: String) {
        saveConnection(accountId, group, modelId, apiKey, onlyIfUnset = false)
    }

    override suspend fun saveIfUnset(accountId: Long, group: String, modelId: String, apiKey: String): Boolean =
        saveConnection(accountId, group, modelId, apiKey, onlyIfUnset = true)

    private suspend fun saveConnection(accountId: Long, group: String, modelId: String, apiKey: String, onlyIfUnset: Boolean): Boolean {
        val (settings, credentials) = ImageGenSettingsRepository.readConfiguration(appContext)
        val next = settings.copy(
            enabled = true,
            backend = ImageGenBackend.OPENAI_COMPATIBLE,
            openAi = settings.openAi.copy(
                linkedProviderId = ImageGenSettings.STANDALONE_LINK_ID,
                model = modelId,
                baseUrl = MapleBrand.OPENAI_BASE_URL,
                mapleGroup = group,
                mapleAccountId = accountId,
            ),
        )
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            ImageGenSettingsRepository.saveConfiguration(appContext, next, credentials.copy(openAiApiKey = apiKey), onlyIfUnset)
        }
    }

    override suspend fun clearBoundKey(accountId: Long, group: String) {
        ImageGenSettingsRepository.clearMapleConnectionCredentials(appContext, accountId, group)
    }

    override suspend fun clear(accountId: Long) {
        ImageGenSettingsRepository.clearMapleConnectionCredentials(appContext, accountId)
    }
}
