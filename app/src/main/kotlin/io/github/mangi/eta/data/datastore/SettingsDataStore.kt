package io.github.mangi.eta.data.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceColorSpec
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.model.AssistantOverlaySettings
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.ImageGenSettings
import io.github.mangi.eta.data.model.SpeechSettings
import io.github.mangi.eta.data.model.SubagentSettings
import io.github.mangi.eta.data.model.WebToolsSettings
import kotlinx.serialization.json.Json
import io.github.mangi.eta.data.model.Settings
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

internal object SettingsDataStore {
    private val SPEECH_SETTINGS = stringPreferencesKey("speech_settings_v1")
    private val WEB_TOOLS_SETTINGS = stringPreferencesKey("web_tools_settings_v1")
    private val IMAGE_GEN_SETTINGS = stringPreferencesKey("image_gen_settings_v1")
    private val IMAGE_GEN_AUTOMATIC = booleanPreferencesKey("image_gen_automatic_maple_v1")
    private val SUBAGENT_SETTINGS = stringPreferencesKey("subagent_settings_v1")
    private val CONVERSATION_TITLE_SETTINGS = stringPreferencesKey("conversation_title_settings_v1")
    private val ASSISTANT_OVERLAY_SETTINGS = stringPreferencesKey("assistant_overlay_settings_v1")
    private val speechJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun speechSettingsFlow(): Flow<SpeechSettings> {
        ensureInitialized()
        return dataStore.data.onEach { cachedPreferences = it }.distinctPreference(SPEECH_SETTINGS).map { raw ->
            raw?.let { speechJson.decodeFromString<SpeechSettings>(it) }
                ?: SpeechSettings()
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun speechSettings() = speechSettingsFlow().first()

    suspend fun setSpeechSettings(settings: SpeechSettings) {
        ensureInitialized()
        dataStore.edit { it[SPEECH_SETTINGS] = speechJson.encodeToString(settings) }
    }

    suspend fun setSpeechSettingsIfUnchanged(expected: SpeechSettings, next: SpeechSettings) {
        ensureInitialized()
        dataStore.edit { prefs ->
            val current = prefs[SPEECH_SETTINGS]?.let { speechJson.decodeFromString<SpeechSettings>(it) } ?: SpeechSettings()
            if (current == expected) prefs[SPEECH_SETTINGS] = speechJson.encodeToString(next)
        }
    }

    fun webToolsSettingsFlow(): Flow<WebToolsSettings> {
        ensureInitialized()
        return preferencesFlow()
            .distinctPreference(WEB_TOOLS_SETTINGS)
            .map { value ->
                value?.let { raw ->
                    runCatching { speechJson.decodeFromString<WebToolsSettings>(raw) }.getOrNull()
                } ?: WebToolsSettings()
            }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun webToolsSettings(): WebToolsSettings = webToolsSettingsFlow().first()

    suspend fun hasWebToolsSettings(): Boolean = preferencesFlow().first()[WEB_TOOLS_SETTINGS] != null

    suspend fun setWebToolsSettings(settings: WebToolsSettings) {
        ensureInitialized()
        dataStore.edit { it[WEB_TOOLS_SETTINGS] = speechJson.encodeToString(settings) }
    }

    fun imageGenSettingsFlow(): Flow<ImageGenSettings> {
        ensureInitialized()
        return preferencesFlow()
            .distinctPreference(IMAGE_GEN_SETTINGS)
            .map { value ->
                value?.let { raw ->
                    runCatching { speechJson.decodeFromString<ImageGenSettings>(raw) }.getOrNull()
                } ?: ImageGenSettings()
            }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun imageGenSettings(): ImageGenSettings = imageGenSettingsFlow().first()

    suspend fun hasImageGenSettings(): Boolean = preferencesFlow().first()[IMAGE_GEN_SETTINGS] != null

    suspend fun imageGenSettingsAreAutomatic(): Boolean = preferencesFlow().first().let {
        it[IMAGE_GEN_SETTINGS] != null && it[IMAGE_GEN_AUTOMATIC] == true
    }

    suspend fun clearImageGenSettings() {
        ensureInitialized()
        dataStore.edit {
            it.remove(IMAGE_GEN_SETTINGS)
            it.remove(IMAGE_GEN_AUTOMATIC)
        }
    }

    suspend fun setImageGenSettings(settings: ImageGenSettings, automatic: Boolean = false) {
        ensureInitialized()
        dataStore.edit {
            it[IMAGE_GEN_SETTINGS] = speechJson.encodeToString(settings)
            it[IMAGE_GEN_AUTOMATIC] = automatic
        }
    }

    fun subagentSettingsFlow(): Flow<SubagentSettings> {
        ensureInitialized()
        return preferencesFlow()
            .distinctPreference(SUBAGENT_SETTINGS)
            .map { value ->
                value?.let { raw ->
                    runCatching { speechJson.decodeFromString<SubagentSettings>(raw) }.getOrNull()
                } ?: SubagentSettings()
            }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun subagentSettings(): SubagentSettings = subagentSettingsFlow().first()

    suspend fun setSubagentSettings(settings: SubagentSettings) {
        ensureInitialized()
        dataStore.edit { it[SUBAGENT_SETTINGS] = speechJson.encodeToString(settings) }
    }

    fun conversationTitleSettingsFlow(): Flow<ConversationTitleSettings> {
        ensureInitialized()
        return preferencesFlow()
            .distinctPreference(CONVERSATION_TITLE_SETTINGS)
            .map { value ->
                value?.let { raw ->
                    runCatching { speechJson.decodeFromString<ConversationTitleSettings>(raw) }.getOrNull()
                } ?: ConversationTitleSettings()
            }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun conversationTitleSettings(): ConversationTitleSettings = conversationTitleSettingsFlow().first()

    suspend fun setConversationTitleSettings(settings: ConversationTitleSettings) {
        ensureInitialized()
        dataStore.edit { it[CONVERSATION_TITLE_SETTINGS] = speechJson.encodeToString(settings) }
    }

    fun assistantOverlaySettingsFlow(): Flow<AssistantOverlaySettings> {
        ensureInitialized()
        return preferencesFlow()
            .distinctPreference(ASSISTANT_OVERLAY_SETTINGS)
            .map { value ->
                value?.let { raw ->
                    runCatching { speechJson.decodeFromString<AssistantOverlaySettings>(raw) }.getOrNull()
                } ?: AssistantOverlaySettings()
            }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    suspend fun assistantOverlaySettings(): AssistantOverlaySettings = assistantOverlaySettingsFlow().first()

    suspend fun setAssistantOverlaySettings(settings: AssistantOverlaySettings) {
        ensureInitialized()
        dataStore.edit { it[ASSISTANT_OVERLAY_SETTINGS] = speechJson.encodeToString(settings) }
    }

    private const val STORE_NAME = "eta_settings"

    private val SELECTED_PROVIDER_ID = stringPreferencesKey("selected_provider_id")
    private val SELECTED_MODEL_ID = stringPreferencesKey("selected_model_id")
    private val OFFICIAL_MODEL_CATALOG_REVISION = intPreferencesKey("official_model_catalog_revision")
    private val MEMORY_ENABLED = booleanPreferencesKey("memory_enabled")
    private val LINUX_DISTRIBUTION = stringPreferencesKey("linux_distribution")
    private val APPEARANCE_THEME_MODE = stringPreferencesKey("appearance_theme_mode")
    private val APPEARANCE_PLUGIN_THEME_ID = stringPreferencesKey("appearance_plugin_theme_id")
    private val APPEARANCE_MONET_ENABLED = booleanPreferencesKey("appearance_monet_enabled")
    private val APPEARANCE_PALETTE_STYLE = stringPreferencesKey("appearance_palette_style")
    private val APPEARANCE_ACCENT_COLOR = stringPreferencesKey("appearance_accent_color")
    private val APPEARANCE_CUSTOM_ACCENT_COLOR = intPreferencesKey("appearance_custom_accent_color")
    private val APPEARANCE_COLOR_SPEC = stringPreferencesKey("appearance_color_spec")
    private val APPEARANCE_PURE_BLACK_ENABLED = booleanPreferencesKey("appearance_pure_black_enabled")
    private val APPEARANCE_PROGRESSIVE_BLUR_ENABLED =
        booleanPreferencesKey("appearance_progressive_blur_enabled")
    private val APPEARANCE_SWIPE_DISMISS_ENABLED =
        booleanPreferencesKey("appearance_swipe_dismiss_enabled")
    private val APPEARANCE_PREDICTIVE_BACK_ENABLED =
        booleanPreferencesKey("appearance_predictive_back_enabled")
    private val APPEARANCE_HAPTIC_FEEDBACK_ENABLED =
        booleanPreferencesKey("appearance_haptic_feedback_enabled")
    private val APPEARANCE_INTERFACE_SCALE_PERCENT =
        intPreferencesKey("appearance_interface_scale_percent")
    private const val SELECTED_MODEL_BY_PROVIDER_PREFIX = "selected_model_id_by_provider."

    private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = STORE_NAME)

    @Volatile
    private lateinit var dataStore: DataStore<Preferences>

    @Volatile
    private var cachedPreferences: Preferences? = null

    fun init(context: Context) {
        if (!::dataStore.isInitialized) {
            dataStore = context.applicationContext.dataStore
        }
    }

    fun cachedSettingsOrNull(): Settings? = cachedPreferences?.toSettings()

    fun settingsFlow(): Flow<Settings> {
        ensureInitialized()
        return preferencesFlow()
            .map { preferences -> preferences.toSettings() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
    }

    suspend fun settings(): Settings = settingsFlow().first()

    suspend fun officialModelCatalogRevision(): Int {
        ensureInitialized()
        return dataStore.data.first()[OFFICIAL_MODEL_CATALOG_REVISION] ?: 0
    }

    suspend fun setOfficialModelCatalogRevision(revision: Int) {
        ensureInitialized()
        dataStore.edit { preferences ->
            preferences[OFFICIAL_MODEL_CATALOG_REVISION] = revision
        }
    }

    suspend fun updateSettings(transform: (Settings) -> Settings) {
        ensureInitialized()
        dataStore.edit { prefs ->
            val current = prefs.toSettings()
            val updated = transform(current)
            prefs.putOrRemove(SELECTED_PROVIDER_ID, updated.selectedProviderId)
            prefs.putOrRemove(SELECTED_MODEL_ID, updated.selectedModelId)
            prefs[MEMORY_ENABLED] = updated.memoryEnabled
            prefs.putAppearance(updated.appearance)
        }
    }

    fun selectedProviderIdFlow(): Flow<String?> =
        preferencesFlow().distinctPreference(SELECTED_PROVIDER_ID)

    fun selectedModelIdFlow(): Flow<String?> =
        preferencesFlow().distinctPreference(SELECTED_MODEL_ID)

    suspend fun selectedModelIdForProvider(providerId: String): String? {
        ensureInitialized()
        return dataStore.data
            .catch { cause ->
                if (cause is IOException) {
                    emit(emptyPreferences())
                } else {
                    throw cause
                }
            }
            .map { prefs -> prefs[selectedModelByProviderKey(providerId)] }
            .first()
    }

    fun memoryEnabledFlow(): Flow<Boolean> =
        preferencesFlow().distinctPreference(MEMORY_ENABLED).map { it ?: true }.distinctUntilChanged()

    fun linuxDistributionFlow(): Flow<String?> {
        ensureInitialized()
        return dataStore.data
            .catch { cause ->
                if (cause is IOException) emit(emptyPreferences()) else throw cause
            }
            .map { preferences -> preferences[LINUX_DISTRIBUTION] }
            .distinctUntilChanged()
    }

    fun linuxBackendFlow(distribution: String): Flow<String?> {
        ensureInitialized()
        return dataStore.data.catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }.distinctPreference(stringPreferencesKey("linux_backend.$distribution"))
    }

    suspend fun setLinuxBackend(distribution: String, backend: String?) {
        ensureInitialized()
        dataStore.edit { preferences ->
            val key = stringPreferencesKey("linux_backend.$distribution")
            if (backend == null) preferences.remove(key) else preferences[key] = backend
        }
    }

    fun appearanceSettingsFlow(): Flow<AppearanceSettings> =
        preferencesFlow().map { it.toAppearanceSettings() }.distinctUntilChanged().flowOn(Dispatchers.Default)

    suspend fun setSelectedProviderId(id: String?) {
        updateSettings { it.copy(selectedProviderId = id) }
    }

    suspend fun setSelectedModelId(id: String?) {
        updateSettings { it.copy(selectedModelId = id) }
    }

    suspend fun setSelection(providerId: String?, modelId: String?) {
        ensureInitialized()
        dataStore.edit { prefs ->
            val previousProviderId = prefs[SELECTED_PROVIDER_ID]
            val previousModelId = prefs[SELECTED_MODEL_ID]
            if (previousProviderId != null && previousModelId != null) {
                prefs[selectedModelByProviderKey(previousProviderId)] = previousModelId
            }

            prefs.putOrRemove(SELECTED_PROVIDER_ID, providerId)
            prefs.putOrRemove(SELECTED_MODEL_ID, modelId)
            if (providerId != null && modelId != null) {
                prefs[selectedModelByProviderKey(providerId)] = modelId
            }
        }
    }

    suspend fun clearSelectedModelIdForProvider(providerId: String) {
        ensureInitialized()
        dataStore.edit { prefs ->
            prefs.remove(selectedModelByProviderKey(providerId))
        }
    }

    suspend fun setMemoryEnabled(enabled: Boolean) {
        updateSettings { it.copy(memoryEnabled = enabled) }
    }

    suspend fun setLinuxDistribution(value: String?) {
        ensureInitialized()
        dataStore.edit { preferences -> preferences.putOrRemove(LINUX_DISTRIBUTION, value) }
    }

    suspend fun setAppearanceSettings(settings: AppearanceSettings) {
        updateSettings { it.copy(appearance = settings) }
    }

    suspend fun updateAppearanceSettings(transform: (AppearanceSettings) -> AppearanceSettings) {
        updateSettings { settings ->
            settings.copy(appearance = transform(settings.appearance))
        }
    }

    private fun ensureInitialized() {
        check(::dataStore.isInitialized) {
            "SettingsDataStore.init(context) must be called in Application.onCreate()"
        }
    }

    private fun preferencesFlow(): Flow<Preferences> {
        ensureInitialized()
        return dataStore.data.catch { cause ->
            if (cause is IOException) emit(emptyPreferences()) else throw cause
        }.onEach { cachedPreferences = it }
    }

    private fun selectedModelByProviderKey(providerId: String): Preferences.Key<String> =
        stringPreferencesKey("$SELECTED_MODEL_BY_PROVIDER_PREFIX$providerId")

    private fun MutablePreferences.putOrRemove(key: Preferences.Key<String>, value: String?) {
        if (value.isNullOrBlank()) {
            remove(key)
        } else {
            this[key] = value
        }
    }

    private fun Preferences.toSettings(): Settings = Settings(
        selectedProviderId = this[SELECTED_PROVIDER_ID],
        selectedModelId = this[SELECTED_MODEL_ID],
        memoryEnabled = this[MEMORY_ENABLED] ?: true,
        appearance = toAppearanceSettings(),
    )

    private fun Preferences.toAppearanceSettings(): AppearanceSettings = AppearanceSettings(
            themeMode = AppearanceThemeMode.fromPersistedValue(this[APPEARANCE_THEME_MODE]),
            pluginThemeId = this[APPEARANCE_PLUGIN_THEME_ID],
            monetEnabled = this[APPEARANCE_MONET_ENABLED] ?: false,
            paletteStyle = AppearancePaletteStyle.fromPersistedValue(this[APPEARANCE_PALETTE_STYLE]),
            accentColor = AppearanceAccentColor.fromPersistedValue(this[APPEARANCE_ACCENT_COLOR]),
            customAccentColor = this[APPEARANCE_CUSTOM_ACCENT_COLOR] ?: AppearanceSettings.DEFAULT_CUSTOM_ACCENT,
            colorSpec = AppearanceColorSpec.fromPersistedValue(this[APPEARANCE_COLOR_SPEC]),
            pureBlackEnabled = this[APPEARANCE_PURE_BLACK_ENABLED] ?: false,
            progressiveBlurEnabled = this[APPEARANCE_PROGRESSIVE_BLUR_ENABLED] ?: true,
            swipeDismissEnabled = this[APPEARANCE_SWIPE_DISMISS_ENABLED] ?: true,
            predictiveBackEnabled = this[APPEARANCE_PREDICTIVE_BACK_ENABLED] ?: true,
            hapticFeedbackEnabled = this[APPEARANCE_HAPTIC_FEEDBACK_ENABLED] ?: true,
            interfaceScalePercent = AppearanceSettings.clampInterfaceScale(
                this[APPEARANCE_INTERFACE_SCALE_PERCENT] ?: AppearanceSettings.DEFAULT_INTERFACE_SCALE,
            ),
    )

    private fun MutablePreferences.putAppearance(settings: AppearanceSettings) {
        this[APPEARANCE_THEME_MODE] = settings.themeMode.persistedValue
        putOrRemove(APPEARANCE_PLUGIN_THEME_ID, settings.pluginThemeId)
        this[APPEARANCE_MONET_ENABLED] = settings.monetEnabled
        this[APPEARANCE_PALETTE_STYLE] = settings.paletteStyle.persistedValue
        this[APPEARANCE_ACCENT_COLOR] = settings.accentColor.persistedValue
        this[APPEARANCE_CUSTOM_ACCENT_COLOR] = settings.customAccentColor
        this[APPEARANCE_COLOR_SPEC] = settings.colorSpec.persistedValue
        this[APPEARANCE_PURE_BLACK_ENABLED] = settings.pureBlackEnabled
        this[APPEARANCE_PROGRESSIVE_BLUR_ENABLED] = settings.progressiveBlurEnabled
        this[APPEARANCE_SWIPE_DISMISS_ENABLED] = settings.swipeDismissEnabled
        this[APPEARANCE_PREDICTIVE_BACK_ENABLED] = settings.predictiveBackEnabled
        this[APPEARANCE_HAPTIC_FEEDBACK_ENABLED] = settings.hapticFeedbackEnabled
        this[APPEARANCE_INTERFACE_SCALE_PERCENT] = AppearanceSettings.clampInterfaceScale(settings.interfaceScalePercent)
    }
}

/** 先过滤未变的原始设置，再交给下游解析，其他设置写入不会重复解码。 */
internal fun <T> Flow<Preferences>.distinctPreference(key: Preferences.Key<T>): Flow<T?> =
    map { it[key] }.distinctUntilChanged()
