package io.github.mangi.eta.data.repository

import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import kotlinx.coroutines.runBlocking
import org.junit.After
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
class ProviderImagePersistenceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val image = Model(
        id = "persisted-image-model",
        modelId = "gpt-image-2.6-flare",
        displayName = "Image fixture",
        outputModalities = emptyList(),
        source = ModelSource.REMOTE,
    )

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        runBlocking { SettingsDataStore.setSelection(null, null) }
    }

    @After
    fun tearDown() {
        EtaDatabase.closeForTests()
    }

    @Test
    fun unknownOutputRemainsUnknownAcrossRoomAndDatabaseReopen() = runBlocking {
        val provider = provider("third-party-image", listOf(image))
        ProviderRepository.addProvider(provider)

        val stored = reopen(provider.id)

        assertTrue(stored.models.single().outputModalities.isEmpty())
        assertEquals("[]", EtaDatabase.get(context).providerDao().models(provider.id).single().outputModalitiesJson)
        assertEquals(provider.apiKey, stored.apiKey)
        assertTrue(RuntimeConfigRepository.buildRuntimeConfig(stored, stored.models.single()).isImageGeneration)
    }

    @Test
    fun explicitTextAndImageOutputsRemainUnchangedForOtherProviders() = runBlocking {
        val text = image.copy(id = "explicit-text", outputModalities = listOf(Model.TEXT_MODALITY))
        val explicitImage = image.copy(id = "explicit-image", sortOrder = 1, outputModalities = listOf(Model.IMAGE_MODALITY))
        val provider = provider("explicit-output-fixture", listOf(text, explicitImage))
        ProviderRepository.addProvider(provider)

        val stored = reopen(provider.id)

        assertEquals(listOf(text, explicitImage), stored.models)
        assertFalse(RuntimeConfigRepository.buildRuntimeConfig(stored, stored.models[0]).isImageGeneration)
        assertTrue(RuntimeConfigRepository.buildRuntimeConfig(stored, stored.models[1]).isImageGeneration)
    }

    @Test
    fun freshMapleCatalogKeepsExplicitTextAuthoritativeAfterTheOneTimeMigration() = runBlocking {
        val text = image.copy(id = "explicit-text", outputModalities = listOf(Model.TEXT_MODALITY))
        val vision = image.copy(id = "vision", modelId = "vision-chat",
            inputModalities = listOf(Model.TEXT_MODALITY, Model.IMAGE_MODALITY),
            outputModalities = listOf(Model.TEXT_MODALITY))
        val explicitImage = image.copy(id = "explicit-image", outputModalities = listOf(Model.IMAGE_MODALITY))
        val manual = image.copy(id = "manual-image", outputModalities = listOf(Model.TEXT_MODALITY), source = ModelSource.MANUAL)
        val provider = maple(listOf(text, vision, explicitImage, manual))
        ProviderRepository.addProvider(provider)
        SettingsDataStore.setSelection(provider.id, text.id)

        val stored = reopen(provider.id)
        val models = stored.models.associateBy { it.id }

        assertEquals(text, models.getValue(text.id))
        assertEquals(vision, models.getValue(vision.id))
        assertEquals(explicitImage, models.getValue(explicitImage.id))
        assertEquals(manual, models.getValue(manual.id))
        assertEquals(provider.apiKey, stored.apiKey)
        assertEquals(text.id, SettingsDataStore.settings().selectedModelId)
        assertFalse(RuntimeConfigRepository.buildRuntimeConfig(stored, models.getValue(text.id)).isImageGeneration)
        assertFalse(RuntimeConfigRepository.buildRuntimeConfig(stored, models.getValue(vision.id)).isImageGeneration)
        assertTrue(RuntimeConfigRepository.buildRuntimeConfig(stored, models.getValue(explicitImage.id)).isImageGeneration)
        val picker = AgentModelPickerProjector.project(listOf(stored), provider.id, text.id, includeImageModels = true)
        assertEquals(text.id, picker.selectedModel!!.id)
    }

    private fun provider(id: String, models: List<Model>) = OpenAiCompatibleProviderSetting(
        id = id,
        name = "Provider fixture",
        baseUrl = "https://provider.example/v1",
        apiKey = "image-persistence-fixture-key",
        models = models,
    )

    private fun maple(models: List<Model>) = provider(BuiltinProviders.MAPLE_AI_ID, models).copy(
        baseUrl = MapleBrand.OPENAI_BASE_URL,
        isBuiltIn = true,
    )

    private suspend fun reopen(providerId: String): OpenAiCompatibleProviderSetting {
        EtaDatabase.closeForTests()
        ProviderRepository.init(context)
        return ProviderRepository.providerById(providerId) as OpenAiCompatibleProviderSetting
    }
}
