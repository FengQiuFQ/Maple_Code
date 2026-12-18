package io.github.mangi.eta.data.repository

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.web.WebToolsRuntimeConfig
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleSessionIdentity
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.WebToolBackend
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Defaults fill untouched configurations only. Saving even the original defaults is an explicit choice. */
internal object MapleToolDefaults {
    private val imageSetup = Mutex()

    private fun usesMaple(model: AgentModelClient.ModelConfig?): Boolean =
        model?.providerId == MapleBrand.PROVIDER_ID && model.apiKey.isNotBlank() &&
            model.baseUrl.trimEnd('/') in setOf(MapleBrand.OPENAI_BASE_URL, MapleBrand.API_BASE_URL)

    fun usesMapleDeepSeek(model: AgentModelClient.ModelConfig?): Boolean =
        usesMaple(model) && MapleModelCatalog.vendorOf(model!!.model) == ProviderSourceTypes.DEEPSEEK

    fun web(current: WebToolsRuntimeConfig, model: AgentModelClient.ModelConfig?, userConfigured: Boolean): WebToolsRuntimeConfig =
        if (userConfigured || !usesMapleDeepSeek(model)) current else current.copy(
            searchBackend = WebToolBackend.DEEPSEEK,
            fetchBackend = WebToolBackend.DEEPSEEK,
            deepSeekBaseUrl = model!!.baseUrl,
            deepSeekApiKey = model.apiKey,
        )

    fun isImageGroup(name: String, label: String): Boolean = "生图" in name || "生图" in label

    suspend fun prepareImageGeneration(context: Context, identity: MapleSessionIdentity) {
        try {
            imageSetup.withLock {
                if (ImageGenSettingsRepository.isConfigured(context)) return@withLock
                val account = MapleAccountRepository.state.value as? MapleAccountState.SignedIn ?: return@withLock
                if (MapleAccountRepository.sessionIdentity.value != identity || account.inferenceVerification != null) return@withLock
                val groups = account.groups.filter { isImageGroup(it.name, it.label) }.sortedBy { it.ratio }
                // Catalog reads do not generate images or consume the chat group's key. Use the existing
                // account connection/proof flow for a separate image group, never a second login flow.
                withTimeoutOrNull(15_000L) {
                    val candidates = mutableListOf<Pair<String, io.github.mangi.eta.data.model.Model>>()
                    for (group in groups) {
                        if (ImageGenSettingsRepository.isConfigured(context) || MapleAccountRepository.sessionIdentity.value != identity) return@withTimeoutOrNull
                        val listed = MapleAccountRepository.groupImageModels(group.name) as? MapleResult.Success ?: continue
                        candidates += listed.value.map { group.name to it }
                    }
                    val image = ImageGenModelCatalog.pickLatest(candidates.map { it.second }) ?: return@withTimeoutOrNull
                    val group = candidates.first { it.second.id == image.id }.first
                    MapleAccountRepository.connectImageGenerationIfUnset(identity, group, image.modelId)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // An optional default must not interrupt an otherwise usable chat connection.
            AndroidAgentLogger.warn("Maple image default setup did not finish: type=${failure.safeLogType()}")
        }
    }
}
