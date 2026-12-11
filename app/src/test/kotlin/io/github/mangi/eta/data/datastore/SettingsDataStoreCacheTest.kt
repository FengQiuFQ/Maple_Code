package io.github.mangi.eta.data.datastore

import android.app.Application
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SettingsDataStoreCacheTest {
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
