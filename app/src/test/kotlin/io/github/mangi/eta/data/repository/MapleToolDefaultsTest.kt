package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.web.WebToolsRuntimeConfig
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.model.WebToolBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MapleToolDefaultsTest {
    @Test
    fun loginImageDefaultsOnlyReadChannelsWhoseNameOrLabelContainsShengTu() {
        org.junit.Assert.assertTrue(MapleToolDefaults.isImageGroup("Free 生图", ""))
        org.junit.Assert.assertTrue(MapleToolDefaults.isImageGroup("route-2", "Maple 生图"))
        org.junit.Assert.assertFalse(MapleToolDefaults.isImageGroup("default", "OpenAI"))
        org.junit.Assert.assertFalse(MapleToolDefaults.isImageGroup("image", "DeepSeek"))
    }

    private val deepSeek = AgentModelClient.ModelConfig(providerId = MapleBrand.PROVIDER_ID,
        baseUrl = MapleBrand.OPENAI_BASE_URL, apiKey = "maple-fixture-key", model = "DeepSeek-V4", systemPrompt = "")

    @Test
    fun untouchedMapleDeepSeekUsesTheSameChannelKeyAndUrlForBothTools() {
        val result = MapleToolDefaults.web(WebToolsRuntimeConfig(deepSeekApiKey = "unrelated-official-key"), deepSeek, false)
        assertEquals(WebToolBackend.DEEPSEEK, result.searchBackend)
        assertEquals(WebToolBackend.DEEPSEEK, result.fetchBackend)
        assertEquals(deepSeek.baseUrl, result.deepSeekBaseUrl)
        assertEquals(deepSeek.apiKey, result.deepSeekApiKey)
    }

    @Test
    fun explicitlySavedBuiltInAndCustomConfigurationsRemainUnchanged() {
        for (backend in WebToolBackend.entries) {
            val saved = WebToolsRuntimeConfig(searchBackend = backend, fetchBackend = backend, deepSeekApiKey = "user-fixture-key")
            assertSame(saved, MapleToolDefaults.web(saved, deepSeek, true))
        }
    }

    @Test
    fun otherModelsAndProvidersDoNotInheritTheMapleKey() {
        val original = WebToolsRuntimeConfig()
        for (model in listOf(null, deepSeek.copy(model = "gpt-6.3"), deepSeek.copy(providerId = "other-provider"),
            deepSeek.copy(apiKey = ""), deepSeek.copy(baseUrl = "https://other.fixture/v1"))) {
            assertSame(original, MapleToolDefaults.web(original, model, false))
        }
        assertEquals(WebToolBackend.DEEPSEEK,
            MapleToolDefaults.web(original, deepSeek.copy(model = "vendor/DeepSeek-V4"), false).fetchBackend)
    }
}
