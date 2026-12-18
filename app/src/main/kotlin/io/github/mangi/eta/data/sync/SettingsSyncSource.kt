package io.github.mangi.eta.data.sync

import android.content.Context
import io.github.mangi.eta.R
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AssistantOverlaySettings
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.ImageGenAspectRatio
import io.github.mangi.eta.data.model.ImageGenBackend
import io.github.mangi.eta.data.model.ImageGenResolution
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.repository.LanguageSettingsRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStore
import io.github.mangi.eta.data.theme.ThemeStoreException
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.data.theme.describe
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
internal data class SyncedTheme(
    val sourceId: String,
    val storeKey: String,
    val entryId: String? = null,
    val parts: Set<ThemePart>,
    val adjustments: ThemeAdjustments,
) {
    companion object {
        fun from(active: ThemeRuntime): SyncedTheme? {
            return SyncedTheme(
                active.manifest.sourceId ?: return null, active.manifest.storeKey ?: return null,
                active.manifest.storeEntryId, active.parts.toSortedSet(), active.adjustments,
            )
        }
    }
}

@Serializable
private data class SyncedAppearance(
    val appearance: AppearanceSettings,
    val theme: SyncedTheme? = null,
    val localOnly: Boolean = false,
)

/** 只剥离新补齐的固定 ID；其余外观和主题字段必须与旧基线完全一致。 */
internal fun isThemeIdentityMigration(payload: String, previousHash: String): Boolean = runCatching {
    val root = syncWireJson.parseToJsonElement(payload) as? JsonObject ?: return@runCatching false
    val theme = root["theme"] as? JsonObject ?: return@runCatching false
    val entryId = theme["entryId"] as? JsonPrimitive ?: return@runCatching false
    if (!entryId.isString || entryId.content.isBlank()) return@runCatching false
    val variants = listOf(theme + ("entryId" to JsonNull), theme - "entryId")
    variants.any { previous ->
        SyncHash.of(JsonObject(root + ("theme" to JsonObject(previous))).toString()) == previousHash
    }
}.getOrDefault(false)

@Serializable
private data class SyncedModels(
    val provider: String?, val model: String?, val subagent: SubagentSettings,
    val title: ConversationTitleSettings, val overlay: AssistantOverlaySettings,
)

@Serializable
private data class SyncedChat(
    val memory: Boolean, val autoMemory: Boolean, val prompt: String, val reasoning: String,
    val thinking: Boolean, val compaction: Boolean, val subagent: Boolean, val keepScreenOn: Boolean,
)

@Serializable
private data class SyncedImageOptions(
    val enabled: Boolean, val backend: ImageGenBackend, val ratio: ImageGenAspectRatio, val resolution: ImageGenResolution,
)

/** 只转移语音偏好，保留接收端的服务地址、应用身份、存储和凭据。 */
private fun SpeechSettings.preferencesFrom(other: SpeechSettings) = copy(
    asr = other.asr, tts = other.tts, autoSpeak = other.autoSpeak, chatAutoSpeak = other.chatAutoSpeak,
    language = other.language, qwenVoice = other.qwenVoice, doubaoVoice = other.doubaoVoice,
    autoSendSilenceMs = other.autoSendSilenceMs, refineTranscript = other.refineTranscript,
    recognitionEnabled = other.recognitionEnabled, mimoAsr = mimoAsr.copy(language = other.mimoAsr.language),
    geminiTts = other.geminiTts.copy(baseUrl = geminiTts.baseUrl), minimaxTts = other.minimaxTts.copy(baseUrl = minimaxTts.baseUrl),
    mimoTts = other.mimoTts.copy(baseUrl = mimoTts.baseUrl), deepseekTts = other.deepseekTts.copy(baseUrl = deepseekTts.baseUrl),
)

/** 每类偏好独立合并；主题作为外观的索引保存，绝不上传主题包或自定义下载地址。 */
internal class SettingsSyncSource(
    private val context: Context,
    private val themes: ThemeStoreService = ThemeStore.get(context),
) : SnapshotSyncSource {
    override val kind = SyncKinds.SETTINGS
    private val language by lazy { LanguageSettingsRepository(context) }
    private val ids = listOf("models", "chat", "speech", "image_options", "appearance", "language")

    override fun accepts(id: String) = id in ids

    override fun isMetadataOnlyChange(id: String, payload: String, previousHash: String): Boolean =
        id == "appearance" && isThemeIdentityMigration(payload, previousHash)

    override suspend fun snapshot(): Map<String, String> = ids.associateWith { read(it) }

    override suspend fun adopt(record: SyncRecord, reload: () -> SyncRecord): SyncRecord {
        if (!record.deleted) apply(record.id, record.payload)
        return record.copy(deleted = false, payload = read(record.id))
    }

    private suspend fun read(id: String): String = when (id) {
        "models" -> SettingsDataStore.settings().let {
            syncWireJson.encodeToString(SyncedModels(it.selectedProviderId, it.selectedModelId,
                SettingsDataStore.subagentSettings(), SettingsDataStore.conversationTitleSettings(),
                SettingsDataStore.assistantOverlaySettings()))
        }
        "chat" -> syncWireJson.encodeToString(SyncedChat(
            SettingsDataStore.settings().memoryEnabled, Prefs.memoryAutoUpdateEnabled(), Prefs.globalSystemPrompt(),
            Prefs.defaultReasoningEffort().wireValue, Prefs.isEnabled(Prefs.Keys.AGENT_THINKING_ENABLED),
            Prefs.isEnabled(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED), Prefs.isEnabled(Prefs.Keys.AGENT_SUBAGENT_ENABLED),
            Prefs.isEnabled(Prefs.Keys.AGENT_KEEP_SCREEN_ON_ENABLED),
        ))
        "speech" -> syncWireJson.encodeToString(SpeechSettings().preferencesFrom(SettingsDataStore.speechSettings()))
        "image_options" -> SettingsDataStore.imageGenSettings().let {
            syncWireJson.encodeToString(SyncedImageOptions(it.enabled, it.backend, it.defaultAspectRatio, it.defaultResolution))
        }
        "appearance" -> {
            val active = themes.activeForSync()
            val theme = active?.let(SyncedTheme::from)
            syncWireJson.encodeToString(SyncedAppearance(SettingsDataStore.settings().appearance, theme, active != null && theme == null))
        }
        "language" -> language.selectedLocale()?.toLanguageTag() ?: "system"
        else -> error(id)
    }

    override suspend fun apply(id: String, payload: String) {
        when (id) {
            "models" -> {
                val models = syncWireJson.decodeFromString<SyncedModels>(payload)
                val provider = models.provider?.let { ProviderRepository.providerById(it) }
                if (provider != null && provider.isEnabled) {
                    val model = provider.models.firstOrNull { it.id == models.model && it.isEnabled }
                    if (model != null || models.model == null) SettingsDataStore.setSelection(provider.id, model?.id)
                }
                SettingsDataStore.setConversationTitleSettings(models.title)
                SettingsDataStore.setSubagentSettings(models.subagent)
                SettingsDataStore.setAssistantOverlaySettings(models.overlay)
            }
            "chat" -> {
                val chat = syncWireJson.decodeFromString<SyncedChat>(payload)
                SettingsDataStore.setMemoryEnabled(chat.memory)
                check(Prefs.setMemoryAutoUpdateEnabled(chat.autoMemory) && Prefs.setGlobalSystemPrompt(chat.prompt) &&
                    requireNotNull(Prefs.localAgentPreferences()).edit()
                        .putString(Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, ReasoningEffort.fromWireValue(chat.reasoning)?.wireValue)
                        .putBoolean(Prefs.Keys.AGENT_THINKING_ENABLED, chat.thinking)
                        .putBoolean(Prefs.Keys.AGENT_AUTO_COMPACTION_ENABLED, chat.compaction)
                        .putBoolean(Prefs.Keys.AGENT_SUBAGENT_ENABLED, chat.subagent)
                        .putBoolean(Prefs.Keys.AGENT_KEEP_SCREEN_ON_ENABLED, chat.keepScreenOn).commit()) { SyncErrors.notReady() }
            }
            "speech" -> SettingsDataStore.setSpeechSettings(SettingsDataStore.speechSettings().preferencesFrom(
                syncWireJson.decodeFromString<SpeechSettings>(payload)))
            "image_options" -> {
                val image = syncWireJson.decodeFromString<SyncedImageOptions>(payload)
                io.github.mangi.eta.data.repository.ImageGenSettingsRepository.withConfiguration {
                    SettingsDataStore.setImageGenSettings(SettingsDataStore.imageGenSettings().copy(enabled = image.enabled,
                        backend = image.backend, defaultAspectRatio = image.ratio, defaultResolution = image.resolution))
                }
            }
            "appearance" -> restoreAppearance(syncWireJson.decodeFromString<SyncedAppearance>(payload))
            "language" -> {
                val locale = language.supportedLocales.firstOrNull { it.toLanguageTag() == payload }
                if ((locale != null || payload == "system") && locale != language.selectedLocale()) language.selectLocale(locale)
            }
        }
    }

    private suspend fun restoreAppearance(value: SyncedAppearance) {
        val theme = value.theme
        if (theme != null) {
            try {
                val installed = themes.ensureInstalled(theme.sourceId, theme.storeKey, theme.entryId)
                currentCoroutineContext().ensureActive()
                themes.apply(installed.id, theme.parts)
                themes.updateAdjustments { theme.adjustments }
            } catch (failure: ThemeStoreException) {
                throw IllegalStateException(AppStrings.get(
                    R.string.data_sync_theme_failed, "主题恢复失败：%1\$s", failure.describe(context),
                ), failure)
            }
        } else if (!value.localOnly && themes.active.value?.manifest?.storeKey != null) {
            themes.clearActive(restoreColors = false)
        }
        // 应用主题会写入包内颜色；最后再恢复用户自定义的外观。
        SettingsDataStore.setAppearanceSettings(value.appearance)
    }

    // 设置项始终存在。清空云端或删除旧格式条目不重置设备设置。
    override suspend fun delete(id: String) = Unit
}
