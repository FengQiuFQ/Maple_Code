package io.github.mangi.eta.agent.phone

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class PhoneControlSettingsStoreTest {
    @Before
    fun setUp() = resetStore()

    @After
    fun tearDown() = resetStore()

    @Test
    fun concurrentReadersWaitForTheCompletePersistedConfiguration() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = application.getSharedPreferences("maple_phone_control", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().clear()
            .putBoolean("enabled", true)
            .putBoolean("consent", true)
            .putBoolean("live_update", false)
            .putString("dock", "left")
            .putBoolean("auto_restore_a11y", true)
            .commit())
        val reading = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val blockedPreferences = object : SharedPreferences by preferences {
            override fun getBoolean(key: String?, defValue: Boolean): Boolean {
                if (key == "auto_restore_a11y") {
                    reading.countDown()
                    check(releaseRead.await(10, TimeUnit.SECONDS))
                }
                return preferences.getBoolean(key, defValue)
            }
        }
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = blockedPreferences
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val initializer = executor.submit { PhoneControlSettingsStore.init(context) }
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            val readerStarted = CountDownLatch(1)
            val reader = executor.submit<PhoneControlSettings> {
                readerStarted.countDown()
                PhoneControlSettingsStore.current(context)
            }
            assertTrue(readerStarted.await(10, TimeUnit.SECONDS))
            assertThrows(TimeoutException::class.java) { reader.get(200, TimeUnit.MILLISECONDS) }

            releaseRead.countDown()
            initializer.get(10, TimeUnit.SECONDS)

            val expected = PhoneControlSettings(
                enabled = true,
                consentAccepted = true,
                useLiveUpdate = false,
                dock = OverlayDock.LEFT,
                autoRestoreAccessibility = true,
            )
            assertEquals(expected, reader.get(10, TimeUnit.SECONDS))
            assertEquals(expected, PhoneControlSettingsStore.settings.value)
        } finally {
            releaseRead.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun resetStore() {
        PhoneControlSettingsStore::class.java.getDeclaredField("preferences").apply {
            isAccessible = true
        }.set(PhoneControlSettingsStore, null)
        val state = PhoneControlSettingsStore::class.java.getDeclaredField("state").apply {
            isAccessible = true
        }.get(PhoneControlSettingsStore) as MutableStateFlow<PhoneControlSettings>
        state.value = PhoneControlSettings()
    }
}
