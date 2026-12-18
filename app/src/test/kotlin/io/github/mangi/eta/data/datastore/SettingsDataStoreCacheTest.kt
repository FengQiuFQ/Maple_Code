package io.github.mangi.eta.data.datastore

import android.app.Application
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsDataStoreCacheTest {
    @Test
    fun savingOrDisablingAnAutomaticImageDefaultMarksItAsAnExplicitUserChoice() = runBlocking {
        SettingsDataStore.init(RuntimeEnvironment.getApplication())
        val present = SettingsDataStore.hasImageGenSettings()
        val automatic = SettingsDataStore.imageGenSettingsAreAutomatic()
        val previous = SettingsDataStore.imageGenSettings()
        try {
            SettingsDataStore.setImageGenSettings(previous.copy(enabled = true), automatic = true)
            assertTrue(SettingsDataStore.imageGenSettingsAreAutomatic())
            SettingsDataStore.setImageGenSettings(previous.copy(enabled = false))
            assertFalse(SettingsDataStore.imageGenSettingsAreAutomatic())
            assertTrue(SettingsDataStore.hasImageGenSettings())
        } finally {
            if (present) SettingsDataStore.setImageGenSettings(previous, automatic)
            else SettingsDataStore.clearImageGenSettings()
        }
    }
    @Test
    fun appearanceOnlyReadRefreshesCachedSelection() = runBlocking {
        SettingsDataStore.init(RuntimeEnvironment.getApplication())
        val before = SettingsDataStore.settings()
        val provider = "provider-${UUID.randomUUID()}"
        val model = "model-${UUID.randomUUID()}"
        try {
            SettingsDataStore.setSelection(provider, model)
            SettingsDataStore.appearanceSettingsFlow().first()

            val cached = SettingsDataStore.cachedSettingsOrNull()
            assertEquals(provider, cached?.selectedProviderId)
            assertEquals(model, cached?.selectedModelId)
            assertEquals(before.appearance, cached?.appearance)
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }

    @Test
    fun jsonOnlyReadRefreshesCachedAppearance() = runBlocking {
        SettingsDataStore.init(RuntimeEnvironment.getApplication())
        val before = SettingsDataStore.settings()
        val appearance = before.appearance.copy(pureBlackEnabled = !before.appearance.pureBlackEnabled)
        try {
            SettingsDataStore.setAppearanceSettings(appearance)
            SettingsDataStore.webToolsSettingsFlow().first()

            assertEquals(appearance, SettingsDataStore.cachedSettingsOrNull()?.appearance)
            assertEquals(before.selectedModelId, SettingsDataStore.cachedSettingsOrNull()?.selectedModelId)
        } finally {
            SettingsDataStore.updateSettings { before }
        }
    }
}
