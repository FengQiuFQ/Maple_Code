package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginModelCatalogTest {
    private val row = JSONObject(
        """{"provider":"chatdemo","providerName":"ChatDemo","id":"chatdemo-flash","name":"Flash",
            "contextWindow":1048576,"efforts":["off","high"],"defaultEffort":"high"}""",
    )
    private val entry = PluginEntry(
        "dsh-chatdemo-preset", "0.1.1", "ChatDemo", installedFrom = "", enabled = true,
        generation = 1, modelRoutes = listOf(row),
    )

    @Test
    fun exposesOnlyLiveMetadataAndResolvesAgainstTheCurrentGeneration() {
        val provider = PluginModelCatalog.providers(listOf(entry)).single()
        val model = provider.models.single()
        assertEquals(PluginModelCatalog.AUTH_MODE, provider.authMode)
        assertEquals(ProviderSourceTypes.CUSTOM, provider.sourceType)
        assertTrue(provider.apiKey.isEmpty() && provider.baseUrl.isEmpty())
        assertTrue(PluginModelCatalog.isModelId(model.id))
        assertTrue(PluginModelCatalog.isModelId("plugin-model:removed:old-model"))
        assertFalse(PluginModelCatalog.isModelId(model.modelId))
        assertEquals("chatdemo-flash", model.modelId)
        assertEquals(1048576, model.effectiveContextWindow)
        assertEquals(ReasoningEffort.HIGH, model.reasoningCapabilities?.defaultEffort)
        assertTrue(model.reasoningCapabilities?.canDisable == true)
        val restarted = entry.copy(generation = 2)
        assertEquals(provider, PluginModelCatalog.providers(listOf(restarted)).single())
        assertEquals(restarted to "chatdemo", PluginModelCatalog.route(listOf(restarted), provider.id, model.modelId))
        assertNull(PluginModelCatalog.route(listOf(restarted), provider.id, model.id))
    }

    @Test
    fun matchingRemoteIdsHaveIndependentPickerIdsAndRoutes() {
        val token = entry.copy(
            name = "dsh-go-tokenworks", version = "0.4.0",
            modelRoutes = listOf(JSONObject("""{"provider":"tokenworks","id":"org/model"}""")),
        )
        val pool = entry.copy(
            name = "dsh-modelscope-pool", version = "0.11.1",
            modelRoutes = listOf(JSONObject("""{"provider":"modelscope-pool","id":"org/model"}""")),
        )
        val entries = listOf(token, pool)
        val tokenProvider = PluginModelCatalog.providers(listOf(token)).single()
        val poolProvider = PluginModelCatalog.providers(listOf(pool)).single()
        assertNotEquals(tokenProvider.models.single().id, poolProvider.models.single().id)
        assertEquals(token to "tokenworks", PluginModelCatalog.route(entries, tokenProvider.id, "org/model"))
        assertEquals(pool to "modelscope-pool", PluginModelCatalog.route(entries, poolProvider.id, "org/model"))
        assertNull(PluginModelCatalog.route(listOf(token), poolProvider.id, "org/model"))
    }

    @Test
    fun inactiveUntrustedOrAmbiguousRoutesAreNotSelectableOrCallable() {
        val provider = PluginModelCatalog.providers(listOf(entry)).single()
        val invalid = listOf(
            entry.copy(enabled = false), entry.copy(generation = 0), entry.copy(needsConfig = true),
            entry.copy(error = "failed"), entry.copy(installedFrom = null), entry.copy(installedFrom = "custom"),
            entry.copy(version = "0.1.2"), entry.copy(name = "other"), entry.copy(modelRoutes = listOf(row, row)),
            entry.copy(modelRoutes = listOf(JSONObject(row.toString()).put("provider", "tokenworks"))),
            entry.copy(modelRoutes = listOf(JSONObject(row.toString()).put("id", "other"))),
        )
        for (entries in invalid.map { listOf(it) } + listOf(listOf(entry, entry))) {
            assertTrue(PluginModelCatalog.providers(entries).isEmpty())
            assertNull(PluginModelCatalog.route(entries, provider.id, "chatdemo-flash"))
        }
    }
}
