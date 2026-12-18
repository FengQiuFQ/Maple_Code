package io.github.mangi.eta.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderModelSelectionTest {
    private val image = Model(id = "image", modelId = "gpt-image-2.6", displayName = "Image", sortOrder = 0)
    private val chat = Model(id = "chat", modelId = "gpt-6.3-astra", displayName = "Chat", sortOrder = 5)

    @Test
    fun automaticSelectionPrefersChatEvenWhenImageIsFirst() {
        val provider = provider(listOf(image, chat))
        assertEquals(chat, provider.selectedOrFirstModel(null))
        assertEquals(chat, provider.selectedOrFirstModel("removed"))
    }

    @Test
    fun explicitImageSelectionIsNeverReplacedByAChatDefault() {
        val provider = provider(listOf(image, chat))
        assertEquals(image, provider.selectedOrFirstModel(image.id))
        assertEquals(image, listOf(provider).enabledModel(image.id)?.model)
    }

    @Test
    fun imageOnlyProviderSelectsAnAvailableImageAndKeepsItsSortOrder() {
        val next = image.copy(id = "next", modelId = "gpt-image-2.5", sortOrder = 3)
        assertEquals(image, provider(listOf(next, image)).selectedOrFirstModel(null))
        assertEquals(next, provider(listOf(image.copy(isEnabled = false), next)).selectedOrFirstModel(null))
    }

    private fun provider(models: List<Model>) = OpenAiCompatibleProviderSetting(
        id = "fixture", name = "Fixture", baseUrl = "https://fixture.test/v1", apiKey = "fixture-key", models = models,
    )
}
