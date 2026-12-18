package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.account.MapleModelCatalog
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RuntimeConfigDirectImageTest {
    private val context = RuntimeEnvironment.getApplication()
    private val reasoning = ModelReasoningCapabilities(
        supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.HIGH),
        canDisable = true,
    )
    private val image = Model(
        id = "image-local-id",
        modelId = "fixture-remote-image",
        displayName = "Image fixture",
        outputModalities = listOf(Model.IMAGE_MODALITY),
        reasoning = true,
        reasoningCapabilities = reasoning,
        customHeaders = listOf(CustomHeader("X-Model-Fixture", "image-options")),
        source = ModelSource.REMOTE,
    )
    private val text = Model(
        id = "text-local-id",
        modelId = "fixture-text",
        displayName = "Text fixture",
        reasoning = true,
        reasoningCapabilities = reasoning,
    )
    private val provider = OpenAiCompatibleProviderSetting(
        id = "image-provider-fixture",
        name = "Selected image provider",
        baseUrl = "https://fixture.example/v1",
        apiKey = "selected-provider-fixture-key",
        customHeaders = listOf(CustomHeader("X-Group-Fixture", "free-images")),
        models = listOf(text, image),
    )

    @Before
    fun setUp() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        requireNotNull(Prefs.localAgentPreferences()).edit()
            .putBoolean(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED, true).commit()
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        runBlocking {
            SettingsDataStore.setSelection(providerId = null, modelId = null)
            ImageGenSettingsRepository.save(ImageGenSettings(enabled = false))
        }
    }

    @After
    fun tearDown() {
        requireNotNull(Prefs.localAgentPreferences()).edit()
            .remove(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED).commit()
        EtaDatabase.closeForTests()
    }

    @Test
    fun screenshotFallbackUsesTheSelectedModelsImageInputCapability() {
        assertFalse(RuntimeConfigRepository.buildRuntimeConfig(provider, text).supportsImageInput)
        assertTrue(RuntimeConfigRepository.buildRuntimeConfig(provider, text.copy(attachment = true)).supportsImageInput)
        assertTrue(RuntimeConfigRepository.buildRuntimeConfig(provider,
            text.copy(inputModalities = listOf(Model.TEXT_MODALITY, Model.IMAGE_MODALITY))).supportsImageInput)
    }

    @Test
    fun imageFromRemoteCatalogCanBeSelectedInChatAndKeepsSelectedProviderConnection() = runBlocking {
        ProviderRepository.addProvider(provider)
        val storedProvider = requireNotNull(ProviderRepository.providerById(provider.id))
        assertEquals(listOf(image.id), ImageGenModelCatalog.prepare(storedProvider.models).map { it.id })
        val picker = AgentModelPickerProjector.project(
            providers = listOf(storedProvider),
            selectedProviderId = provider.id,
            selectedModelId = image.id,
            includeImageModels = true,
        )
        assertEquals(image.id, picker.selectedModel!!.id)
        assertTrue(picker.providerGroups.single().models.any { it.id == image.id })

        RuntimeConfigRepository.setSelectedModelId(image.id)
        val current = requireNotNull(RuntimeConfigRepository.currentRuntimeConfig())
        val bound = requireNotNull(RuntimeConfigRepository.runtimeConfigFor(image.id))

        assertEquals(current, bound)
        assertTrue(current.isImageGeneration)
        assertEquals(provider.id, current.providerId)
        assertEquals(image.modelId, current.model)
        assertEquals(provider.apiKey, current.apiKey)
        assertEquals(provider.baseUrl, current.baseUrl)
        assertEquals(provider.customHeaders + image.customHeaders, current.customHeaders)
        assertFalse(current.thinkingEnabled)
        assertEquals(ReasoningEffort.OFF, current.reasoningEffort)
        assertNull(current.reasoningCapabilities)
        assertFalse(current.autoCompactionEnabled)
        val restored = Json.decodeFromString<AgentModelClient.ModelConfig>(RuntimeConfigRepository.runtimeConfigJson(current))
        assertEquals(current, restored)
        assertTrue(restored.isImageGeneration)
    }

    @Test
    fun switchingBackToTextRestoresReasoningAndCompactionWithoutChangingProvider() = runBlocking {
        ProviderRepository.addProvider(provider)
        RuntimeConfigRepository.setSelectedModelId(text.id)
        val before = requireNotNull(RuntimeConfigRepository.currentRuntimeConfig())
        assertFalse(before.isImageGeneration)
        assertTrue(before.thinkingEnabled)
        assertEquals(ReasoningEffort.DEFAULT, before.reasoningEffort)
        assertTrue(before.autoCompactionEnabled)

        RuntimeConfigRepository.setSelectedModelId(image.id)
        val selectedImage = requireNotNull(RuntimeConfigRepository.currentRuntimeConfig())
        assertTrue(selectedImage.isImageGeneration)
        assertFalse(selectedImage.thinkingEnabled)
        assertFalse(selectedImage.autoCompactionEnabled)

        RuntimeConfigRepository.setSelectedModelId(text.id)
        val restoredText = requireNotNull(RuntimeConfigRepository.currentRuntimeConfig())
        assertEquals(before, restoredText)
        assertEquals(provider.id, SettingsDataStore.settings().selectedProviderId)
        assertEquals(text.id, SettingsDataStore.settings().selectedModelId)
        assertEquals(provider.models.map { it.id }.toSet(), ProviderRepository.providerById(provider.id)!!.models.map { it.id }.toSet())
    }

    @Test
    fun manuallyAddedImageModelUsesDirectModeDespiteLegacyDefaultTextModality() = runBlocking {
        val manual = image.copy(
            id = "manual-image-local-id",
            modelId = "gpt-image-fixture",
            outputModalities = listOf(Model.TEXT_MODALITY),
            source = ModelSource.MANUAL,
        )
        ProviderRepository.addProvider(provider.copy(models = listOf(manual)))
        RuntimeConfigRepository.setSelectedModelId(manual.id)

        val config = requireNotNull(RuntimeConfigRepository.currentRuntimeConfig())
        assertTrue(config.isImageGeneration)
        assertEquals(manual.modelId, config.model)
        assertEquals(provider.apiKey, config.apiKey)
        assertFalse(config.thinkingEnabled)
        assertFalse(config.autoCompactionEnabled)
    }

    @Test
    fun mapleAccountImageCatalogWithoutTopLevelModalitiesSurvivesRoomReopenAndSelection() = runBlocking {
        val modelIds = listOf(
            "gpt-image-1k-th",
            "gpt-image-2",
            "gpt-image-2.5",
            "gpt-image-2.5-flare",
            "gpt-image-2.5-sunburst",
            "gpt-image-2.6",
            "gpt-image-2.6-flare",
            "gpt-image-2.6-sunburst",
        )
        val rows = modelIds.joinToString(prefix = "[", postfix = "]") { modelId ->
            """{"id":"$modelId","vendor":"openai","pricing":{"supported_endpoint_types":["image-generation","openai"]}}"""
        }
        val models = MapleModelCatalog.prepare(MapleModelCatalog.fromAppData(Json.parseToJsonElement(rows)))
        assertEquals(modelIds, models.map { it.modelId })
        ProviderRepository.addProvider(provider.copy(models = models))
        EtaDatabase.closeForTests()
        ProviderRepository.init(context)

        val reloadedProvider = requireNotNull(ProviderRepository.providerById(provider.id))
        assertEquals(models.map { it.outputModalities }, reloadedProvider.models.map { it.outputModalities })
        val picker = AgentModelPickerProjector.project(
            providers = listOf(reloadedProvider),
            selectedProviderId = provider.id,
            selectedModelId = models.first().id,
            includeImageModels = true,
        )
        assertEquals(modelIds, picker.providerGroups.single().models.map { it.modelId })
        for (model in reloadedProvider.models) {
            RuntimeConfigRepository.setSelectedModelId(model.id)
            val runtime = requireNotNull(RuntimeConfigRepository.runtimeConfigFor(model.id))
            assertTrue(model.modelId, runtime.isImageGeneration)
            assertEquals(provider.id, runtime.providerId)
            assertEquals(model.modelId, runtime.model)
            assertEquals(provider.baseUrl, runtime.baseUrl)
            assertEquals(provider.apiKey, runtime.apiKey)
            assertEquals(provider.customHeaders, runtime.customHeaders)
            assertFalse(runtime.thinkingEnabled)
            assertFalse(runtime.autoCompactionEnabled)
        }
    }
}
