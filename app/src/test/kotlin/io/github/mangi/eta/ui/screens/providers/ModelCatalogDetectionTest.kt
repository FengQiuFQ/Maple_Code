package io.github.mangi.eta.ui.screens.providers

import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.provider.BuiltinProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelCatalogDetectionTest {
    private val provider = requireNotNull(BuiltinProviders.providerById(BuiltinProviders.MAPLE_AI_ID))

    @Test
    fun explicitCatalogDetectionStillReadsVendorPreset() {
        assertEquals(
            ModelCatalogDetection.Detected(1_050_000, true),
            ModelCatalogDetection.detect(provider, "gpt-6.1-sol"),
        )
    }

    @Test
    fun accountCatalogDoesNotAutomaticallyApplyTheManualDetectionPreset() {
        val model = MapleModelCatalog.prepare(MapleModelCatalog.fromNames(listOf("gpt-6.1-sol"))).single()
        assertNull(model.contextWindow)
        assertNull(model.reasoning)
    }

    @Test
    fun unknownAndEmptyModelsRemainUndetected() {
        assertNull(ModelCatalogDetection.detect(provider, "house-model"))
        assertNull(ModelCatalogDetection.detect(provider, " "))
    }
}
