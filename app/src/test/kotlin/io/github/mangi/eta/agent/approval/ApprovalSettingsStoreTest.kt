package io.github.mangi.eta.agent.approval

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
class ApprovalSettingsStoreTest {
    @Before
    fun setUp() = resetStore()

    @After
    fun tearDown() = resetStore()

    @Test
    fun `并行读取等待初始化完成后返回完整持久规则`() {
        val application = RuntimeEnvironment.getApplication()
        val preferences = application.getSharedPreferences("maple_approval", Context.MODE_PRIVATE)
        assertTrue(preferences.edit().clear()
            .putString("mode", ApprovalMode.NO_CONFIRM_THIS_TASK.wire)
            .putBoolean("full_access", true)
            .putString("app_rules", """{"fixture.target":"dont_touch"}""")
            .commit())
        val reading = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        val blockedPreferences = object : SharedPreferences by preferences {
            override fun getString(key: String?, defValue: String?): String? {
                if (key == "app_rules") {
                    reading.countDown()
                    check(releaseRead.await(10, TimeUnit.SECONDS))
                }
                return preferences.getString(key, defValue)
            }
        }
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = blockedPreferences
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val initializer = executor.submit { ApprovalSettingsStore.init(context) }
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            val readerStarted = CountDownLatch(1)
            val reader = executor.submit<ApprovalSettings> {
                readerStarted.countDown()
                ApprovalSettingsStore.current(context)
            }
            assertTrue(readerStarted.await(10, TimeUnit.SECONDS))

            // 持久规则尚未读完，current 应等待完整配置。
            assertThrows(TimeoutException::class.java) { reader.get(200, TimeUnit.MILLISECONDS) }
            releaseRead.countDown()
            initializer.get(10, TimeUnit.SECONDS)

            val expected = ApprovalSettings(
                mode = ApprovalMode.NO_CONFIRM_THIS_TASK,
                fullAccess = true,
                appRules = mapOf("fixture.target" to AppRule.DONT_TOUCH),
            )
            assertEquals(expected, reader.get(10, TimeUnit.SECONDS))
            assertEquals(expected, ApprovalSettingsStore.settings.value)
        } finally {
            releaseRead.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS))
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun resetStore() {
        ApprovalSettingsStore::class.java.getDeclaredField("preferences").apply {
            isAccessible = true
        }.set(ApprovalSettingsStore, null)
        val state = ApprovalSettingsStore::class.java.getDeclaredField("state").apply {
            isAccessible = true
        }.get(ApprovalSettingsStore) as MutableStateFlow<ApprovalSettings>
        state.value = ApprovalSettings()
    }
}
