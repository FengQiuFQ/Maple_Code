package io.github.mangi.eta.ui.model

import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginModelCatalog
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginModelPickerTest {
    private val entry = PluginEntry(
        "dsh-chatdemo-preset", "0.1.1", "ChatDemo", installedFrom = "", enabled = true,
        generation = 1, modelRoutes = listOf(JSONObject(
            """{"provider":"chatdemo","id":"chatdemo-flash","contextWindow":4096}""",
        )),
    )
    private val plugin = PluginModelCatalog.providers(listOf(entry)).single()
    private val pluginId = plugin.models.single().id
    private val regular = OpenAiCompatibleProviderSetting(
        id = "regular", name = "Regular", baseUrl = "", apiKey = "test",
        models = listOf(Model("local-id", "chatdemo-flash", "Regular Flash")),
    )

    @Test
    fun pluginOnlyDraftRequiresExplicitSelectionAndRoleplayExcludesPlugins() {
        val catalog = AgentModelPickerProjector.prepare(listOf(plugin))
        val draft = catalog.project(null, null)
        assertTrue(draft.hasUsableModels)
        assertNull(draft.selectedModel)
        assertNull(draft.pendingKeyProvider)
        val selected = catalog.project(plugin.id, pluginId)
        assertEquals(pluginId, selected.selectedModel?.id)
        assertEquals(4096, selected.selectedModel?.contextWindow)
        assertNull(selected.selectedKeyMissing)

        val roleplay = catalog.project(plugin.id, pluginId, includePluginModels = false)
        assertTrue(roleplay.providerGroups.isEmpty())
        assertTrue(roleplay.availableProviderGroups.isEmpty())
        assertNull(roleplay.selectedModel)
    }

    @Test
    fun disabledBindingDoesNotSwitchToTheSameRemoteModelOnTheDefaultProvider() {
        fun project(current: PluginEntry) = AgentModelPickerProjector.prepare(
            listOf(regular) + PluginModelCatalog.providers(listOf(current)),
        ).project(regular.id, pluginId, visibleProviderId = regular.id)

        val active = project(entry)
        assertEquals(regular.id, active.providerGroups.single().providerId)
        assertEquals(2, active.availableProviderGroups.size)
        assertEquals(plugin.id, active.selectedModel?.providerId)
        assertNull(project(entry.copy(enabled = false)).selectedModel)
        assertNull(project(entry.copy(generation = 0)).selectedModel)
        assertEquals(active, project(entry.copy(generation = 2)))
    }
}
