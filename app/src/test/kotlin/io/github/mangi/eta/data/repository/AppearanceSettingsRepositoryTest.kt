package io.github.mangi.eta.data.repository

import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [36])
class AppearanceSettingsRepositoryTest {
    @Test
    fun appearanceRoundTripPreservesExistingSettingsFields() = runBlocking {
        val before = SettingsDataStore.settings()
        val providerId = "provider-${UUID.randomUUID()}"
        val modelId = "model-${UUID.randomUUID()}"
        val appearance = AppearanceSettings(
            themeMode = AppearanceThemeMode.DARK,
            monetEnabled = true,
            accentColor = AppearanceAccentColor.TEAL,
        )

        try {
            SettingsDataStore.updateSettings {
                it.copy(
                    selectedProviderId = providerId,
                    selectedModelId = modelId,
                    memoryEnabled = false,
                )
            }
            AppearanceSettingsRepository.update(appearance)

            assertEquals(appearance, AppearanceSettingsRepository.settingsFlow().first())
            val after = SettingsDataStore.settings()
            assertEquals(providerId, after.selectedProviderId)
            assertEquals(modelId, after.selectedModelId)
            assertEquals(false, after.memoryEnabled)
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }

    @Test
    fun transformUpdatesDoNotOverwriteEarlierAppearanceChanges() = runBlocking {
        val before = AppearanceSettingsRepository.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(monetEnabled = true) }
            AppearanceSettingsRepository.update { it.copy(pureBlackEnabled = true) }
            AppearanceSettingsRepository.update { it.copy(progressiveBlurEnabled = false) }

            val actual = AppearanceSettingsRepository.settings()
            assertEquals(true, actual.monetEnabled)
            assertEquals(true, actual.pureBlackEnabled)
            assertEquals(false, actual.progressiveBlurEnabled)
        } finally {
            AppearanceSettingsRepository.update(before)
        }
    }

    @Test
    fun interfaceScaleClampsToSupportedRange() {
        assertEquals(80, AppearanceSettings.clampInterfaceScale(10))
        assertEquals(80, AppearanceSettings.clampInterfaceScale(80))
        assertEquals(115, AppearanceSettings.clampInterfaceScale(115))
        assertEquals(130, AppearanceSettings.clampInterfaceScale(130))
        assertEquals(130, AppearanceSettings.clampInterfaceScale(400))
        assertEquals(100, AppearanceSettings().interfaceScalePercent)
    }

    @Test
    fun interfaceScalePersistsAndIsClampedOnWrite() = runBlocking {
        val before = AppearanceSettingsRepository.settings()
        try {
            AppearanceSettingsRepository.update { it.copy(interfaceScalePercent = 115) }
            assertEquals(115, AppearanceSettingsRepository.settings().interfaceScalePercent)
            assertEquals(115, AppearanceSettingsRepository.settingsFlow().first().interfaceScalePercent)

            AppearanceSettingsRepository.update { it.copy(interfaceScalePercent = 250) }
            assertEquals(130, AppearanceSettingsRepository.settings().interfaceScalePercent)

            AppearanceSettingsRepository.update { it.copy(interfaceScalePercent = 0) }
            assertEquals(80, AppearanceSettingsRepository.settings().interfaceScalePercent)

            // 其他外观字段的更新不会改动缩放。
            AppearanceSettingsRepository.update { it.copy(interfaceScalePercent = 90) }
            AppearanceSettingsRepository.update { it.copy(monetEnabled = !it.monetEnabled) }
            assertEquals(90, AppearanceSettingsRepository.settings().interfaceScalePercent)
        } finally {
            AppearanceSettingsRepository.update(before)
        }
    }
}
