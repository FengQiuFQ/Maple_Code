package io.github.mangi.eta.data.account

import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.ModelSource
import io.github.mangi.eta.data.repository.catalog.ImageGenModelCatalog
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleImageEndpointMetadataTest {
    @Test
    fun freeImageCatalogUsesTheActualNestedPricingEndpointContract() {
        val ids = listOf(
            "gpt-image-1k-th", "gpt-image-2", "gpt-image-2.5", "gpt-image-2.5-flare",
            "gpt-image-2.5-sunburst", "gpt-image-2.6", "gpt-image-2.6-flare", "gpt-image-2.6-sunburst",
        )
        val rows = ids.joinToString(",") { id ->
            """{"id":"$id","display_name":"$id","vendor":"OpenAI","pricing":{"supported_endpoint_types":["image-generation","openai"]},"group_ratios":{"Free 生图 超分":1}}"""
        }

        val models = parse("[$rows]")

        assertEquals(ids, models.map { it.modelId })
        assertEquals(ids, MapleModelCatalog.prepare(models).map { it.modelId })
        models.forEach { model ->
            assertEquals(model.modelId, listOf(Model.IMAGE_MODALITY), model.outputModalities)
            assertEquals(ModelSource.REMOTE, model.source)
            assertTrue(model.modelId, ImageGenModelCatalog.isImageCapable(model))
            assertEquals(emptyList<String>(), model.inputModalities)
        }
    }

    @Test
    fun explicitImageEndpointSupportsUnknownModelNamesWithoutPresetInference() {
        val model = parse(
            """[{"id":"fixture-render-v9","pricing":{"supported_endpoint_types":["image-generation","openai"]}}]""",
        ).single()

        assertEquals(listOf(Model.IMAGE_MODALITY), model.outputModalities)
        assertTrue(ImageGenModelCatalog.isImageCapable(model))
        assertEquals(listOf(model), MapleModelCatalog.prepare(listOf(model)))
    }

    @Test
    fun topLevelEndpointFactsAreAcceptedAlongsideTheNestedContract() {
        val model = parse(
            """[{"id":"fixture-top-level-render","supported_endpoint_types":["IMAGE-GENERATION"],"pricing":{"supported_endpoint_types":["openai"]}}]""",
        ).single()

        assertEquals(listOf(Model.IMAGE_MODALITY), model.outputModalities)
        assertTrue(ImageGenModelCatalog.isImageCapable(model))
    }

    @Test
    fun ordinaryChatAndVisionInputDoNotImplyImageOutput() {
        val models = parse(
            """[
                {"id":"fixture-chat","pricing":{"supported_endpoint_types":["openai"]}},
                {"id":"fixture-vision","input_modalities":["text","image"],"vision":true,"pricing":{"supported_endpoint_types":["openai"]}}
            ]""",
        )

        models.forEach { model ->
            assertEquals(emptyList<String>(), model.outputModalities)
            assertFalse(ImageGenModelCatalog.isImageCapable(model))
        }
        assertTrue(models.last().supportsVision)
        assertEquals(models, MapleModelCatalog.prepare(models))
    }

    @Test
    fun emptyOutputMetadataCanUseEndpointFactsButExplicitTextRemainsAuthoritative() {
        val models = parse(
            """[
                {"id":"fixture-empty-output","output_modalities":[],"pricing":{"supported_endpoint_types":["image-generation"]}},
                {"id":"gpt-image-2.6","output_modalities":["text"],"pricing":{"supported_endpoint_types":["image-generation"]}}
            ]""",
        )

        assertEquals(listOf(Model.IMAGE_MODALITY), models.first().outputModalities)
        assertTrue(ImageGenModelCatalog.isImageCapable(models.first()))
        assertEquals(listOf(Model.TEXT_MODALITY), models.last().outputModalities)
        assertFalse(ImageGenModelCatalog.isImageCapable(models.last()))
    }

    @Test
    fun explicitOutputModalitiesStayUnchangedRegardlessOfEndpointHints() {
        val models = parse(
            """[
                {"id":"fixture-image","output_modalities":["text","image"],"pricing":{"supported_endpoint_types":["openai"]}},
                {"id":"fixture-video","output_modalities":["video"],"supported_endpoint_types":["image-generation"]}
            ]""",
        )

        assertEquals(listOf("text", "image"), models.first().outputModalities)
        assertTrue(ImageGenModelCatalog.isImageCapable(models.first()))
        assertEquals(listOf("video"), models.last().outputModalities)
        assertFalse(ImageGenModelCatalog.isImageCapable(models.last()))
    }

    @Test
    fun missingCapabilitiesRemainUnknownRatherThanBecomingText() {
        val model = parse("""[{"id":"fixture-unknown"}]""").single()

        assertEquals(emptyList<String>(), model.inputModalities)
        assertEquals(emptyList<String>(), model.outputModalities)
    }

    private fun parse(raw: String): List<Model> = MapleModelCatalog.fromAppData(Json.parseToJsonElement(raw))
}
