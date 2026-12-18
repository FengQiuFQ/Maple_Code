package io.github.mangi.eta.data.repository.catalog

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenModelCatalogTest {
    @Test
    fun automaticSelectionUsesOnlyAvailableImageModelsAndNumericVersions() {
        val old = model("gpt-image-2.9-flare")
        val latest = model("gpt-image-2.10-flare")
        val disabled = model("gpt-image-9.0").copy(isEnabled = false)
        assertEquals(latest, ImageGenModelCatalog.pickLatest(listOf(
            model("gpt-9.9"), old, disabled, latest, model("gpt-image-1k-th"))))
        assertEquals(null, ImageGenModelCatalog.pickLatest(listOf(model("gpt-9.9"), disabled)))
    }

    @Test
    fun mapleFreeImageModelsRemainAvailableWhenTheCatalogOmitsModalities() {
        val ids = listOf(
            "gpt-image-2.5-flare",
            "gpt-image-2.6-flare",
            "gpt-image-2.6",
            "gpt-image-1k-th",
            "gpt-image-2.5-sunburst",
            "gpt-image-2.6-sunburst",
            "gpt-image-2",
            "gpt-image-2.5",
        )

        assertEquals(ids, ImageGenModelCatalog.prepare(ids.map(::model)).map { it.modelId })
    }

    @Test
    fun explicitImageOutputIncludesUnknownAndMultimodalModelNames() {
        val unknown = model("future-renderer", outputs = listOf("image"))
        val multimodal = model("gemini-future", outputs = listOf("text", "IMAGE"))

        assertTrue(ImageGenModelCatalog.isImageCapable(unknown))
        assertTrue(ImageGenModelCatalog.isImageCapable(multimodal))
        assertEquals(listOf(unknown, multimodal), ImageGenModelCatalog.prepare(listOf(unknown, multimodal)))
    }

    @Test
    fun explicitNonImageOutputOverridesAnImageLikeModelName() {
        listOf(
            model("gpt-image-2.6", outputs = listOf("text")),
            model("flux-video", outputs = listOf("video")),
            model("image-recognition", outputs = listOf("text", "audio")),
        ).forEach { candidate ->
            assertFalse(candidate.modelId, ImageGenModelCatalog.isImageCapable(candidate))
        }
    }

    @Test
    fun manuallyAddedImageModelsRecognizeTheDefaultTextMetadataWithoutASeparateConfiguration() {
        listOf("gpt-image-2.6", "vendor/dall-e-3", "gemini-3.1-flash-image", "flux.1-schnell")
            .forEach { id ->
                val manual = Model(id = id, modelId = id, displayName = id)
                assertTrue(id, ImageGenModelCatalog.isImageCapable(manual))
                assertFalse(id, RemoteModelFetcher.isChatCapableModel(manual))
            }
        val manualChat = Model(id = "chat", modelId = "vision-chat", displayName = "Vision",
            inputModalities = listOf("text", "image"))
        assertFalse(ImageGenModelCatalog.isImageCapable(manualChat))
        assertTrue(RemoteModelFetcher.isChatCapableModel(manualChat))
    }

    @Test
    fun visionInputAndAttachmentCapabilityDoNotImplyImageGeneration() {
        listOf(
            model("gpt-6.3-astra", outputs = listOf("text")).copy(
                inputModalities = listOf("text", "image"), attachment = true,
            ),
            model("claude-future").copy(inputModalities = listOf("text", "image"), attachment = true),
            model("gemini-3-pro").copy(inputModalities = listOf("text", "image")),
        ).forEach { candidate ->
            assertFalse(candidate.modelId, ImageGenModelCatalog.isImageCapable(candidate))
        }
    }

    @Test
    fun knownImageFamiliesAndRoutedNamesAreRecognizedWithoutOutputMetadata() {
        listOf(
            "vendor/GPT-IMAGE-2.6",
            "openai/dall-e-3",
            "black-forest-labs/FLUX.1-schnell",
            "imagen-4.0-generate-001",
            "gemini-3.1-flash-image",
            "gemini-nano-banana-2.1",
            "doubao-seedream-4-5",
            "Qwen/Qwen-Image",
            "wanx-v1",
            "stable-diffusion-xl",
            "Kwai-Kolors/Kolors",
            "HiDream-I1-Full",
            "ideogram-v3",
        ).forEach { id ->
            assertTrue(id, ImageGenModelCatalog.isImageCapable(model(id)))
        }
    }

    @Test
    fun unrelatedImageWordsAndVideoModelsAreNotGuessedAsImageGenerators() {
        listOf("image-understanding-chat", "sora-2", "veo-3", "vidu-q1", "wan-video", "custom-renderer")
            .forEach { id -> assertFalse(id, ImageGenModelCatalog.isImageCapable(model(id))) }
    }

    @Test
    fun preparationExcludesDisabledBlankAndReviewOnlyModels() {
        val image = model("gpt-image-2.6")
        val candidates = listOf(
            image,
            model("gpt-image-2.5").copy(isEnabled = false),
            model("  ", outputs = listOf("image")),
            model(" CODEX-AUTO-REVIEW ", outputs = listOf("image")),
            model("gpt-6.3-astra", outputs = listOf("text")),
        )

        assertEquals(listOf(image), ImageGenModelCatalog.prepare(candidates))
    }

    @Test
    fun preparationDeduplicatesNormalizedIdsAndPreservesCatalogOrderAndMetadata() {
        val first = model("gpt-image-2.6").copy(displayName = "First image", sortOrder = 7)
        val next = model("gpt-image-2.5")
        val duplicate = model(" GPT-IMAGE-2.6 ").copy(displayName = "Duplicate")

        assertEquals(listOf(first, next), ImageGenModelCatalog.prepare(listOf(first, next, duplicate)))
    }

    @Test
    fun emptyAndChatOnlyCatalogsNeverAddPresetModels() {
        assertEquals(emptyList<Model>(), ImageGenModelCatalog.prepare(emptyList()))
        assertEquals(emptyList<Model>(), ImageGenModelCatalog.prepare(listOf(model("gpt-6.3-astra"))))
    }

    private fun model(id: String, outputs: List<String> = emptyList()): Model = Model(
        id = "fixture-$id",
        modelId = id,
        displayName = id,
        inputModalities = listOf("text"),
        outputModalities = outputs,
        source = ModelSource.REMOTE,
    )
}
