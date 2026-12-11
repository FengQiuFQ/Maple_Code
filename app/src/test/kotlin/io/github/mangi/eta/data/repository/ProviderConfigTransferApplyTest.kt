package io.github.mangi.eta.data.repository

import android.content.Context
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.provider.BuiltinProviders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProviderConfigTransferApplyTest {
    private lateinit var context: Context

    @Before
    fun setUp() = runBlocking {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        SettingsDataStore.setSelection(providerId = null, modelId = null)
    }

    @Test
    fun mergePersistsNewModelsAndKeepsExistingModelsAndSelection() = runBlocking {
        val kept = Model(
            id = "kept", modelId = "model-a", displayName = "My model", sortOrder = 4,
            contextWindowOverride = 64_000, createdAt = 1,
        )
        val local = ProviderRepository.addProvider(OpenAiCompatibleProviderSetting(
            id = "local", name = "My Service", baseUrl = "https://example.com/v1", apiKey = "fixture-key",
            models = listOf(kept),
        ))
        SettingsDataStore.setSelection(local.id, kept.id)
        val imported = OpenAiCompatibleProviderSetting(
            id = "imported", name = local.name, baseUrl = local.baseUrl, apiKey = "imported-key",
            models = listOf(
                kept.copy(id = "remote-existing", modelId = "MODEL-A", displayName = "Imported name"),
                Model(id = "remote-new", modelId = "model-b", displayName = "B", isBuiltIn = true,
                    contextWindowOverride = 128_000, createdAt = 2),
            ),
        )
        val items = ProviderConfigTransfer.plan(
            listOf(local), ProviderTransferFile(providers = listOf(ProviderTransferEntry(imported))),
        )

        assertEquals(ProviderConfigTransfer.ApplyResult(0, 1, 0), ProviderConfigTransfer.apply(items))
        EtaDatabase.closeForTests()
        val stored = requireNotNull(ProviderRepository.providerById(local.id))
        assertEquals(2, stored.models.size)
        assertEquals(kept, stored.models.first { it.id == kept.id })
        val added = stored.models.first { it.modelId == "model-b" }
        assertTrue(added.id != "remote-new")
        assertFalse(added.isBuiltIn)
        assertEquals(5, added.sortOrder)
        assertEquals(128_000, added.contextWindowOverride)
        assertEquals("fixture-key", stored.apiKey)
        assertEquals(kept.id, SettingsDataStore.settings().selectedModelId)

        ProviderConfigTransfer.apply(items)
        assertEquals(2, ProviderRepository.providerById(local.id)?.models?.size)
    }

    @Test
    fun applyRejectsDirectMergeIntoManagedMaple() = runBlocking {
        val managed = ProviderRepository.addProvider(OpenAiCompatibleProviderSetting(
            id = BuiltinProviders.MAPLE_AI_ID, name = "Maple_AI", baseUrl = "https://example.com/v1",
            models = listOf(Model(id = "managed-model", modelId = "managed", displayName = "Managed")),
        ))
        val incoming = OpenAiCompatibleProviderSetting(
            id = "imported", name = managed.name, baseUrl = managed.baseUrl, apiKey = "fixture-imported",
            models = listOf(Model(id = "extra", modelId = "extra", displayName = "Extra")),
        )

        val result = ProviderConfigTransfer.apply(listOf(ProviderImportItem(
            ProviderTransferEntry(incoming),
            ProviderImportAction.Merge(managed.id, newModels = 1, fillsApiKey = true, newBackupKeys = 0),
        )))

        assertEquals(ProviderConfigTransfer.ApplyResult(0, 0, 1), result)
        assertEquals(managed, ProviderRepository.providerById(managed.id))
    }
}
