package io.github.mangi.eta.ui.screens.providers

import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.provider.OfficialModelCatalog

/** 按模型 ID 在内置模型目录里查上下文窗口与思考能力；查不到返回 null。 */
internal object ModelCatalogDetection {
    data class Detected(val contextWindow: Int?, val reasoning: Boolean?)

    fun detect(provider: ProviderSetting, modelId: String): Detected? {
        val id = modelId.trim()
        if (id.isEmpty()) return null
        val probe = Model(
            id = "catalog_probe",
            modelId = id,
            displayName = id,
            inputModalities = emptyList(),
            outputModalities = emptyList(),
        )
        // 先查当前服务商自己的目录，再按模型名前缀认出厂商目录。
        val fromProvider = OfficialModelCatalog.enrich(provider, listOf(probe)).single()
        val enriched = if (fromProvider.contextWindow != null || fromProvider.reasoning != null) {
            fromProvider
        } else {
            MapleModelCatalog.vendorOf(id)?.let { vendor ->
                OfficialModelCatalog.enrich(catalogId = vendor, models = listOf(probe)).single()
            } ?: probe
        }
        return Detected(enriched.contextWindow, enriched.reasoning)
            .takeIf { it.contextWindow != null || it.reasoning != null }
    }
}
