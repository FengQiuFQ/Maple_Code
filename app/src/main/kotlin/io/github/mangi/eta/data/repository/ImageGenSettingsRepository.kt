package io.github.mangi.eta.data.repository

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.imagegen.ImageGenRuntimeConfig
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.CustomProviderSetting
import io.github.mangi.eta.data.model.DoubaoImageConfig
import io.github.mangi.eta.data.model.GeminiEndpointMode
import io.github.mangi.eta.data.model.GeminiImageConfig
import io.github.mangi.eta.data.model.GeminiProviderSetting
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenCredentials
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.model.OpenAiImageConfig
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.QwenImageConfig
import io.github.mangi.eta.data.model.SiliconFlowImageConfig
import io.github.mangi.eta.data.model.XaiImageConfig
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.provider.ProviderSourceRegistry
import io.github.mangi.eta.data.repository.catalog.RemoteModelFetcher
import java.net.InetAddress
import java.net.URI
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

internal class ImageGenCredentialsUnavailable : IllegalStateException(
    AppStrings.get(
        R.string.imagegen_error_credentials_unavailable,
        "AI 生图凭据暂时不可用，请重新填写并保存",
    ),
)

internal data class LinkedImageProviderOption(
    val id: String,
    val name: String,
    val hasApiKey: Boolean,
    val baseUrl: String,
)

internal object ImageGenSettingsRepository {
    private const val PREFS_NAME = "eta_image_gen_secrets"
    private const val KEY_CREDENTIALS = "credentials"
    private const val KEYSTORE_ALIAS = "eta_image_gen_credentials_v1"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val configurationMutex = Mutex()

    fun settingsFlow(): Flow<ImageGenSettings> = SettingsDataStore.imageGenSettingsFlow()

    suspend fun settings(): ImageGenSettings = withConfiguration { SettingsDataStore.imageGenSettings() }

    suspend fun save(settings: ImageGenSettings) = withConfiguration { SettingsDataStore.setImageGenSettings(settings) }

    suspend fun credentials(context: Context): ImageGenCredentials = withContext(Dispatchers.IO) {
        withConfiguration { readCredentials(context) }
    }

    suspend fun readConfiguration(context: Context): Pair<ImageGenSettings, ImageGenCredentials> = withContext(Dispatchers.IO) {
        withConfiguration { SettingsDataStore.imageGenSettings() to readCredentials(context) }
    }

    private fun readCredentials(context: Context): ImageGenCredentials {
        val encoded = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CREDENTIALS, null) ?: return ImageGenCredentials()
        return try {
            val bytes = Base64.getDecoder().decode(encoded)
            require(bytes.size > 12)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes, 0, 12))
            json.decodeFromString<ImageGenCredentials>(
                cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8),
            )
        } catch (_: Exception) {
            throw ImageGenCredentialsUnavailable()
        }
    }

    suspend fun saveCredentials(context: Context, credentials: ImageGenCredentials) = withContext(Dispatchers.IO) {
        withConfiguration { writeCredentials(context, credentials) }
    }

    private fun writeCredentials(context: Context, credentials: ImageGenCredentials) {
        writeCredentialBlob(context, encryptCredentials(credentials))
    }

    private fun encryptCredentials(credentials: ImageGenCredentials): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.iv + cipher.doFinal(json.encodeToString(credentials).toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }

    private fun writeCredentialBlob(context: Context, encoded: String?) {
        check(
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CREDENTIALS, encoded)
                .commit(),
        ) {
            AppStrings.get(R.string.imagegen_error_credentials_save_failed, "AI 生图凭据保存失败")
        }
    }

    /** URL、模型与凭据是同一个连接，运行读取只能看到保存前或保存后的完整配置。 */
    suspend fun isConfigured(context: Context): Boolean = withContext(Dispatchers.IO) {
        withConfiguration { hasUserConfiguration(context) }
    }

    private suspend fun hasUserConfiguration(context: Context): Boolean =
        !SettingsDataStore.imageGenSettingsAreAutomatic() &&
            (SettingsDataStore.hasImageGenSettings() || readCredentials(context) != ImageGenCredentials())

    suspend fun saveConfiguration(
        context: Context,
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        onlyIfUnset: Boolean = false,
    ) =
        withContext(Dispatchers.IO) {
            var previousAutomatic = false
            var previousPresent = false
            saveConfiguration<String?>(
                settings, encryptCredentials(credentials),
                readSettings = {
                    previousPresent = SettingsDataStore.hasImageGenSettings()
                    previousAutomatic = SettingsDataStore.imageGenSettingsAreAutomatic()
                    SettingsDataStore.imageGenSettings()
                },
                readCredentials = {
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_CREDENTIALS, null)
                },
                writeSettings = { SettingsDataStore.setImageGenSettings(it, automatic = onlyIfUnset) },
                writeCredentials = { writeCredentialBlob(context, it) },
                canWrite = { !onlyIfUnset || !hasUserConfiguration(context) },
                restoreSettings = {
                    if (previousPresent) SettingsDataStore.setImageGenSettings(it, automatic = previousAutomatic)
                    else SettingsDataStore.clearImageGenSettings()
                },
            )
        }

    suspend fun clearMapleConnectionCredentials(context: Context, accountId: Long, group: String? = null) =
        withContext(Dispatchers.IO) {
            withConfiguration {
                val current = SettingsDataStore.imageGenSettings().openAi
                if (current.mapleAccountId != accountId || group != null && current.mapleGroup != group ||
                    current.linkedProviderId != ImageGenSettings.STANDALONE_LINK_ID ||
                    current.baseUrl != MapleBrand.OPENAI_BASE_URL
                ) return@withConfiguration
                val credentials = readCredentials(context)
                if (credentials.openAiApiKey.isNotBlank()) writeCredentials(context, credentials.copy(openAiApiKey = ""))
            }
        }

    internal suspend fun <T> withConfiguration(read: suspend () -> T): T = configurationMutex.withLock { read() }

    internal suspend fun <C> saveConfiguration(
        settings: ImageGenSettings,
        credentials: C,
        readSettings: suspend () -> ImageGenSettings,
        readCredentials: suspend () -> C,
        writeSettings: suspend (ImageGenSettings) -> Unit,
        writeCredentials: suspend (C) -> Unit,
        canWrite: suspend () -> Boolean = { true },
        restoreSettings: suspend (ImageGenSettings) -> Unit = writeSettings,
    ) = withConfiguration {
        if (!canWrite()) return@withConfiguration false
        val previousSettings = readSettings()
        val previousCredentials = readCredentials()
        try {
            writeCredentials(credentials)
            writeSettings(settings)
        } catch (failure: Throwable) {
            withContext(NonCancellable) {
                runCatching { writeCredentials(previousCredentials) }.exceptionOrNull()
                    ?.takeIf { it !== failure }?.let(failure::addSuppressed)
                runCatching { restoreSettings(previousSettings) }.exceptionOrNull()
                    ?.takeIf { it !== failure }?.let(failure::addSuppressed)
            }
            throw failure
        }
        true
    }

    /** 返回可用于指定生图服务一键复用的模型服务商列表（过滤掉不支持 API Key 的 OAuth 账号）。 */
    suspend fun availableLinkedProviders(backend: ImageGenBackend): List<LinkedImageProviderOption> =
        withContext(Dispatchers.IO) {
            runCatching {
                ProviderRepository.allProviders()
                    .filter { provider ->
                        if (ProviderAuthModes.isOAuth(provider.authMode)) return@filter false
                        when (backend) {
                            ImageGenBackend.GEMINI -> provider is GeminiProviderSetting
                            ImageGenBackend.OPENAI_COMPATIBLE ->
                                provider is OpenAiCompatibleProviderSetting || provider is CustomProviderSetting
                            ImageGenBackend.XAI ->
                                ProviderSourceRegistry.resolve(provider) == ProviderSourceTypes.XAI ||
                                    provider.baseUrl.contains("api.x.ai", ignoreCase = true)
                            ImageGenBackend.QWEN ->
                                ProviderSourceRegistry.resolve(provider) == ProviderSourceTypes.BAILIAN ||
                                    provider.baseUrl.contains("dashscope", ignoreCase = true) ||
                                    provider.baseUrl.contains("maas.aliyuncs.com", ignoreCase = true)
                            ImageGenBackend.DOUBAO ->
                                (provider is OpenAiCompatibleProviderSetting || provider is CustomProviderSetting) &&
                                    (provider.baseUrl.contains("volces.com", ignoreCase = true) ||
                                        provider.name.contains("火山", ignoreCase = true) ||
                                        provider.name.contains("豆包", ignoreCase = true))
                            ImageGenBackend.SILICONFLOW ->
                                ProviderSourceRegistry.resolve(provider) == ProviderSourceTypes.SILICONFLOW ||
                                    provider.baseUrl.contains("siliconflow", ignoreCase = true)
                        }
                    }
                    .map { provider ->
                        LinkedImageProviderOption(
                            id = provider.id,
                            name = provider.name,
                            hasApiKey = provider.apiKey.isNotBlank(),
                            baseUrl = provider.baseUrl.trim(),
                        )
                    }
            }.getOrDefault(emptyList())
        }

    suspend fun resolveRuntimeConfig(
        context: Context,
        settingsOverride: ImageGenSettings? = null,
        credentialsOverride: ImageGenCredentials? = null,
    ): ImageGenRuntimeConfig = withContext(Dispatchers.IO) {
        val (settings, credentials) = withConfiguration {
            val settings = settingsOverride ?: runCatching { SettingsDataStore.imageGenSettings() }.getOrDefault(ImageGenSettings())
            val credentials = credentialsOverride ?: runCatching { readCredentials(context) }.getOrDefault(ImageGenCredentials())
            settings to credentials
        }
        val allProviders = runCatching { ProviderRepository.allProviders() }.getOrDefault(emptyList())
        resolveRuntimeConfigPure(settings, credentials, allProviders)
    }

    /** 目录读取使用与实际生图相同的连接快照，不修改聊天模型或保存未确认的草稿。 */
    suspend fun availableModels(
        context: Context,
        settingsOverride: ImageGenSettings? = null,
        credentialsOverride: ImageGenCredentials? = null,
    ): Result<List<Model>> = withContext(Dispatchers.IO) {
        try {
            val config = resolveRuntimeConfig(context, settingsOverride, credentialsOverride)
            require(config.apiKey.isNotBlank()) {
                AppStrings.get(R.string.imagegen_error_test_requires_api_key, "请先填写 API Key 或关联已有服务商")
            }
            validateEndpointUrl(config.baseUrl)?.let { throw IllegalArgumentException(it) }
            RemoteModelFetcher.fetchImageModels(catalogProvider(config))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }

    internal fun catalogProvider(config: ImageGenRuntimeConfig): ProviderSetting =
        if (config.backend == ImageGenBackend.GEMINI) {
            GeminiProviderSetting(
                id = "imagegen-${config.backend.wireValue}",
                name = config.backend.wireValue,
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                customHeaders = config.customHeaders,
                endpointMode = config.geminiEndpointMode,
                vertexProject = config.vertexProject,
                vertexLocation = config.vertexLocation,
            )
        } else {
            OpenAiCompatibleProviderSetting(
                id = "imagegen-${config.backend.wireValue}",
                name = config.backend.wireValue,
                baseUrl = if (config.backend == ImageGenBackend.QWEN) {
                    "${config.baseUrl.trimEnd('/')}/compatible-mode/v1"
                } else config.baseUrl,
                apiKey = config.apiKey,
                customHeaders = config.customHeaders,
            )
        }

    /**
     * 凭据与目标地址必须绑定同一连接配置，避免 A 服务商的 Key/Header 误发给 B 主机：
     * - 独立模式（选了「独立填写」或填入了非空独立 API Key）完全使用独立配置的地址与地域，不继承任何关联服务商的地址和 Header；
     * - 关联模式完全使用所选关联服务商的 API Key、Base URL、CustomHeaders 及平台字段。
     */
    internal fun resolveRuntimeConfigPure(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig = when (settings.backend) {
        ImageGenBackend.GEMINI -> resolveGemini(settings, credentials, allProviders)
        ImageGenBackend.OPENAI_COMPATIBLE -> resolveOpenAi(settings, credentials, allProviders)
        ImageGenBackend.XAI -> resolveXai(settings, credentials, allProviders)
        ImageGenBackend.DOUBAO -> resolveDoubao(settings, credentials, allProviders)
        ImageGenBackend.QWEN -> resolveQwen(settings, credentials, allProviders)
        ImageGenBackend.SILICONFLOW -> resolveSiliconFlow(settings, credentials, allProviders)
    }

    private fun resolveGemini(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.gemini
        val standaloneKey = credentials.geminiApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else {
            findLinkedProvider(cfg.linkedProviderId, allProviders) { providers ->
                providers.filterIsInstance<GeminiProviderSetting>().firstOrNull {
                    it.id == BuiltinProviders.GEMINI_ID && it.apiKey.isNotBlank()
                } ?: providers.filterIsInstance<GeminiProviderSetting>().firstOrNull { it.apiKey.isNotBlank() }
            } as? GeminiProviderSetting
        }

        val endpointMode = if (linked != null) {
            GeminiEndpointMode.normalize(linked.endpointMode)
        } else {
            GeminiEndpointMode.normalize(cfg.endpointMode)
        }
        val defaultUrl = if (endpointMode == GeminiEndpointMode.VERTEX_AI) {
            GeminiProviderSetting.DEFAULT_VERTEX_BASE_URL
        } else {
            GeminiProviderSetting.DEFAULT_BASE_URL
        }
        val baseUrl = if (linked != null) {
            linked.baseUrl.trim().ifEmpty { defaultUrl }
        } else {
            cfg.baseUrl.trim().ifEmpty { defaultUrl }
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.GEMINI,
            model = cfg.model.trim().ifEmpty { GeminiImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
            geminiEndpointMode = endpointMode,
            vertexProject = if (linked != null) linked.vertexProject.trim() else cfg.vertexProject.trim(),
            vertexLocation = if (linked != null) {
                linked.vertexLocation.trim().ifEmpty { GeminiProviderSetting.DEFAULT_VERTEX_LOCATION }
            } else {
                cfg.vertexLocation.trim().ifEmpty { GeminiProviderSetting.DEFAULT_VERTEX_LOCATION }
            },
        )
    }

    private fun resolveOpenAi(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.openAi
        val standaloneKey = credentials.openAiApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else {
            findLinkedProvider(cfg.linkedProviderId, allProviders) { providers ->
                providers.firstOrNull {
                    it.id == BuiltinProviders.OPENAI_ID &&
                        !ProviderAuthModes.isOAuth(it.authMode) &&
                        it.apiKey.isNotBlank()
                } ?: providers.firstOrNull {
                    ProviderSourceRegistry.resolve(it) == ProviderSourceTypes.OPENAI &&
                        !ProviderAuthModes.isOAuth(it.authMode) &&
                        it.apiKey.isNotBlank()
                }
            }
        }
        val baseUrl = if (linked != null) {
            linked.baseUrl.trim().ifEmpty { OpenAiImageConfig.DEFAULT_BASE_URL }
        } else {
            cfg.baseUrl.trim().ifEmpty { OpenAiImageConfig.DEFAULT_BASE_URL }
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.OPENAI_COMPATIBLE,
            model = cfg.model.trim().ifEmpty { OpenAiImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
            openAiQuality = cfg.quality.trim().ifEmpty { "auto" },
        )
    }

    private fun resolveXai(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.xai
        val standaloneKey = credentials.xaiApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else {
            findLinkedProvider(cfg.linkedProviderId, allProviders) { providers ->
                providers.firstOrNull {
                    it.id == BuiltinProviders.XAI_ID &&
                        !ProviderAuthModes.isOAuth(it.authMode) &&
                        it.apiKey.isNotBlank()
                } ?: providers.firstOrNull {
                    ProviderSourceRegistry.resolve(it) == ProviderSourceTypes.XAI &&
                        !ProviderAuthModes.isOAuth(it.authMode) &&
                        it.apiKey.isNotBlank()
                }
            }
        }
        val baseUrl = if (linked != null) {
            linked.baseUrl.trim().ifEmpty { XaiImageConfig.DEFAULT_BASE_URL }
        } else {
            cfg.baseUrl.trim().ifEmpty { XaiImageConfig.DEFAULT_BASE_URL }
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.XAI,
            model = cfg.model.trim().ifEmpty { XaiImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
        )
    }

    private fun resolveDoubao(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.doubao
        val standaloneKey = credentials.doubaoApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else findLinkedProvider(cfg.linkedProviderId, allProviders) { null }
        val baseUrl = if (linked != null) {
            linked.baseUrl.trim().ifEmpty { DoubaoImageConfig.DEFAULT_BASE_URL }
        } else {
            cfg.baseUrl.trim().ifEmpty { DoubaoImageConfig.DEFAULT_BASE_URL }
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.DOUBAO,
            model = cfg.model.trim().ifEmpty { DoubaoImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
            watermark = cfg.watermark,
        )
    }

    private fun resolveQwen(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.qwen
        val standaloneKey = credentials.qwenApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else {
            findLinkedProvider(cfg.linkedProviderId, allProviders) { providers ->
                providers.firstOrNull {
                    it.id == BuiltinProviders.BAILIAN_ID && it.apiKey.isNotBlank()
                } ?: providers.firstOrNull {
                    ProviderSourceRegistry.resolve(it) == ProviderSourceTypes.BAILIAN && it.apiKey.isNotBlank()
                }
            }
        }
        // 独立模式按用户所选地域与自定义域名决定地址，绝不继承关联北京服务商地址。
        val baseUrl = if (linked != null) {
            normalizeDashScopeEndpoint(linked.baseUrl, cfg.defaultEndpoint())
        } else {
            normalizeDashScopeEndpoint(cfg.baseUrl, cfg.defaultEndpoint())
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.QWEN,
            model = cfg.model.trim().ifEmpty { QwenImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
            watermark = cfg.watermark,
            promptExtend = cfg.promptExtend,
        )
    }

    private fun resolveSiliconFlow(
        settings: ImageGenSettings,
        credentials: ImageGenCredentials,
        allProviders: List<ProviderSetting>,
    ): ImageGenRuntimeConfig {
        val cfg = settings.siliconFlow
        val standaloneKey = credentials.siliconFlowApiKey.trim()
        val useStandalone = cfg.linkedProviderId.trim() == ImageGenSettings.STANDALONE_LINK_ID || standaloneKey.isNotEmpty()
        val linked = if (useStandalone) null else {
            findLinkedProvider(cfg.linkedProviderId, allProviders) { providers ->
                providers.firstOrNull {
                    it.id == BuiltinProviders.SILICONFLOW_ID && it.apiKey.isNotBlank()
                } ?: providers.firstOrNull {
                    ProviderSourceRegistry.resolve(it) == ProviderSourceTypes.SILICONFLOW && it.apiKey.isNotBlank()
                }
            }
        }
        val baseUrl = if (linked != null) {
            normalizeSiliconFlowEndpoint(linked.baseUrl, SiliconFlowImageConfig.DEFAULT_BASE_URL)
        } else {
            cfg.baseUrl.trim().ifEmpty { SiliconFlowImageConfig.DEFAULT_BASE_URL }
        }
        return ImageGenRuntimeConfig(
            enabled = settings.enabled,
            backend = ImageGenBackend.SILICONFLOW,
            model = cfg.model.trim().ifEmpty { SiliconFlowImageConfig.DEFAULT_MODEL },
            baseUrl = baseUrl,
            apiKey = if (linked != null) linked.apiKey.trim() else standaloneKey,
            defaultAspectRatio = settings.defaultAspectRatio,
            defaultResolution = settings.defaultResolution,
            customHeaders = linked?.customHeaders.orEmpty(),
        )
    }

    private fun findLinkedProvider(
        linkedProviderId: String,
        allProviders: List<ProviderSetting>,
        autoMatch: (List<ProviderSetting>) -> ProviderSetting?,
    ): ProviderSetting? {
        val trimmed = linkedProviderId.trim()
        if (trimmed == ImageGenSettings.STANDALONE_LINK_ID) return null
        if (trimmed.isNotEmpty()) {
            return allProviders.firstOrNull {
                it.id == trimmed && !ProviderAuthModes.isOAuth(it.authMode)
            }
        }
        return autoMatch(allProviders)
    }

    /** 校验带凭据的接口地址：公网必须使用 HTTPS，仅本机与局域网私网允许 HTTP。 */
    internal fun validateEndpointUrl(baseUrl: String): String? {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) {
            return AppStrings.get(R.string.imagegen_error_url_empty, "接口地址不能为空")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return AppStrings.get(R.string.imagegen_error_url_invalid, "接口地址格式无效")
        val scheme = uri.scheme?.lowercase()
            ?: return AppStrings.get(R.string.imagegen_error_url_missing_scheme, "接口地址缺少协议头（https://）")
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return AppStrings.get(R.string.imagegen_error_url_missing_host, "接口地址缺少有效主机名")
        if (scheme == "https") return null
        if (scheme == "http" && isLocalOrPrivateHost(host)) return null
        return AppStrings.get(
            R.string.imagegen_error_url_https_required,
            "携带 API Key 的公网接口必须使用 HTTPS 协议",
        )
    }

    private fun isLocalOrPrivateHost(host: String): Boolean {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) return true
        val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        return addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress
    }

    /** 将阿里百炼兼容端点规范化为 DashScope 原生接口根域名，保留用户专属业务空间域名。 */
    internal fun normalizeDashScopeEndpoint(raw: String, fallback: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return fallback.trimEnd('/')
        val withoutCompat = trimmed
            .removeSuffix("/compatible-mode/v1")
            .removeSuffix("/compatible-mode")
            .removeSuffix("/apps/anthropic/v1")
            .removeSuffix("/apps/anthropic")
            .removeSuffix("/api/v1/services/aigc/multimodal-generation/generation")
            .removeSuffix("/api/v1")
            .trimEnd('/')
        return withoutCompat.ifEmpty { fallback.trimEnd('/') }
    }

    /** 官方硅基流动的裸根域名供生图复用时补齐 /v1，中转路径保持原样。 */
    internal fun normalizeSiliconFlowEndpoint(raw: String, fallback: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return fallback.trimEnd('/')
        return if (trimmed.equals("https://api.siliconflow.cn", ignoreCase = true) ||
            trimmed.equals("https://api.siliconflow.com", ignoreCase = true)
        ) "$trimmed/v1" else trimmed
    }

    @Synchronized
    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEYSTORE_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
            generateKey()
        }
    }
}
