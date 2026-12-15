package io.github.mangi.eta.data.repository

import io.github.mangi.eta.agent.imagegen.ImageGenRuntimeConfig
import io.github.mangi.eta.data.model.CustomHeader
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenCredentials
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiImageConfig
import io.github.mangi.eta.data.model.QwenImageConfig
import io.github.mangi.eta.data.model.SpeechRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageGenCatalogProviderTest {
    @Test
    fun geminiCatalogKeepsTheResolvedPlatformAndCredentialTogether() {
        val config = runtime(ImageGenBackend.GEMINI).copy(
            baseUrl = "https://vertex.fixture/v1beta1",
            geminiEndpointMode = GeminiEndpointMode.VERTEX_AI,
            vertexProject = "fixture-project",
            vertexLocation = "asia-southeast1",
        )

        val provider = ImageGenSettingsRepository.catalogProvider(config) as GeminiProviderSetting

        assertEquals(config.baseUrl, provider.baseUrl)
        assertEquals(config.apiKey, provider.apiKey)
        assertEquals(config.customHeaders, provider.customHeaders)
        assertEquals(GeminiEndpointMode.VERTEX_AI, provider.endpointMode)
        assertEquals(config.vertexProject, provider.vertexProject)
        assertEquals(config.vertexLocation, provider.vertexLocation)
    }

    @Test
    fun openAiCompatibleImageBackendsKeepTheirResolvedEndpointAndHeaders() {
        listOf(
            ImageGenBackend.OPENAI_COMPATIBLE,
            ImageGenBackend.XAI,
            ImageGenBackend.DOUBAO,
            ImageGenBackend.SILICONFLOW,
        ).forEach { backend ->
            val config = runtime(backend)

            val provider = ImageGenSettingsRepository.catalogProvider(config)

            assertTrue(backend.name, provider is OpenAiCompatibleProviderSetting)
            assertEquals(backend.name, config.baseUrl, provider.baseUrl)
            assertEquals(backend.name, config.apiKey, provider.apiKey)
            assertEquals(backend.name, config.customHeaders, provider.customHeaders)
        }
    }

    @Test
    fun linkedImageCatalogUsesTheLinkedHostKeyAndHeadersRatherThanDraftStandaloneFields() {
        val linked = OpenAiCompatibleProviderSetting(
            id = "linked-images",
            name = "Linked",
            baseUrl = "https://linked.fixture/v1",
            apiKey = "linked-fixture-key",
            customHeaders = listOf(CustomHeader("X-Tenant", "linked")),
        )
        val config = ImageGenSettingsRepository.resolveRuntimeConfigPure(
            settings = ImageGenSettings(
                backend = ImageGenBackend.OPENAI_COMPATIBLE,
                openAi = OpenAiImageConfig(linkedProviderId = linked.id, baseUrl = "https://standalone.fixture/v1"),
            ),
            credentials = ImageGenCredentials(),
            allProviders = listOf(linked),
        )

        val provider = ImageGenSettingsRepository.catalogProvider(config)

        assertEquals(linked.baseUrl, provider.baseUrl)
        assertEquals(linked.apiKey, provider.apiKey)
        assertEquals(linked.customHeaders, provider.customHeaders)
    }

    @Test
    fun standaloneImageCatalogDoesNotInheritTheLinkedCredentialOrHeaders() {
        val linked = OpenAiCompatibleProviderSetting(
            id = "linked-images",
            name = "Linked",
            baseUrl = "https://linked.fixture/v1",
            apiKey = "linked-fixture-key",
            customHeaders = listOf(CustomHeader("X-Tenant", "linked")),
        )
        val config = ImageGenSettingsRepository.resolveRuntimeConfigPure(
            settings = ImageGenSettings(
                backend = ImageGenBackend.OPENAI_COMPATIBLE,
                openAi = OpenAiImageConfig(
                    linkedProviderId = ImageGenSettings.STANDALONE_LINK_ID,
                    baseUrl = "https://standalone.fixture/custom/v1",
                ),
            ),
            credentials = ImageGenCredentials(openAiApiKey = "standalone-fixture-key"),
            allProviders = listOf(linked),
        )

        val provider = ImageGenSettingsRepository.catalogProvider(config)

        assertEquals("https://standalone.fixture/custom/v1", provider.baseUrl)
        assertEquals("standalone-fixture-key", provider.apiKey)
        assertTrue(provider.customHeaders.isEmpty())
    }

    @Test
    fun qwenCatalogUsesTheResolvedRegionForItsCompatibleModelsEndpoint() {
        val config = ImageGenSettingsRepository.resolveRuntimeConfigPure(
            settings = ImageGenSettings(
                backend = ImageGenBackend.QWEN,
                qwen = QwenImageConfig(
                    linkedProviderId = ImageGenSettings.STANDALONE_LINK_ID,
                    region = SpeechRegion.SINGAPORE,
                ),
            ),
            credentials = ImageGenCredentials(qwenApiKey = "singapore-fixture-key"),
            allProviders = emptyList(),
        )

        val provider = ImageGenSettingsRepository.catalogProvider(config)

        assertEquals("https://dashscope-intl.aliyuncs.com/compatible-mode/v1", provider.baseUrl)
        assertEquals("singapore-fixture-key", provider.apiKey)
        assertTrue(provider.customHeaders.isEmpty())
    }

    @Test
    fun dashScopeAnthropicAliasesNormalizeToTheirOriginalRegionalRoot() {
        listOf("https://dashscope.aliyuncs.com", "https://dashscope-intl.aliyuncs.com").forEach { root ->
            listOf("/apps/anthropic", "/apps/anthropic/v1", "/apps/anthropic/v1/").forEach { suffix ->
                assertEquals(root, ImageGenSettingsRepository.normalizeDashScopeEndpoint(root + suffix, "https://fallback.fixture"))
            }
        }
        assertEquals(
            "https://workspace.fixture/custom",
            ImageGenSettingsRepository.normalizeDashScopeEndpoint("https://workspace.fixture/custom/apps/anthropic/v1", "https://fallback.fixture"),
        )
    }

    @Test
    fun siliconFlowOnlyAddsV1ToTheExactOfficialBareHosts() {
        listOf("https://api.siliconflow.cn", "https://api.siliconflow.com").forEach { root ->
            assertEquals("$root/v1", ImageGenSettingsRepository.normalizeSiliconFlowEndpoint("$root/", "https://fallback.fixture/v1"))
            assertEquals("$root/v1", ImageGenSettingsRepository.normalizeSiliconFlowEndpoint("$root/v1", "https://fallback.fixture/v1"))
        }
        listOf(
            "https://proxy.fixture/custom",
            "https://api.siliconflow.cn/proxy/v2",
            "https://api.siliconflow.cn.proxy.fixture",
        ).forEach { endpoint ->
            assertEquals(endpoint, ImageGenSettingsRepository.normalizeSiliconFlowEndpoint(endpoint, "https://fallback.fixture/v1"))
        }
        assertEquals("https://fallback.fixture/v1", ImageGenSettingsRepository.normalizeSiliconFlowEndpoint(" ", "https://fallback.fixture/v1/"))
    }

    private fun runtime(backend: ImageGenBackend) = ImageGenRuntimeConfig(
        enabled = true,
        backend = backend,
        model = "fixture-image-model",
        baseUrl = "https://image.fixture/custom/v1",
        apiKey = "fixture-image-key",
        customHeaders = listOf(CustomHeader("X-Image-Workspace", "fixture")),
    )
}
