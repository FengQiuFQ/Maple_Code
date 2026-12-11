package io.github.mangi.eta.ui.screens.settings

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [36])
class SettingsPageStateTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private lateinit var preferences: RecordingPreferences
    private lateinit var history: EnhancementSettingsHistory

    @Before
    fun setUp() {
        val stored = context.getSharedPreferences("settings_async_test", Context.MODE_PRIVATE)
        stored.edit().clear()
            .putBoolean(Prefs.Keys.AGENT_THINKING_ENABLED, false)
            .putBoolean(Prefs.Keys.AGENT_BROWSER_TOOLS, false)
            .putString(Prefs.Keys.AGENT_DEFAULT_REASONING_EFFORT, ReasoningEffort.HIGH.wireValue)
            .putString(Prefs.Keys.AGENT_GLOBAL_SYSTEM_PROMPT, "  Saved prompt  ")
            .putString(Prefs.Keys.AGENT_DISABLED_TOOLS_JSON, "[\"browser_use\"]")
            .commit()
        preferences = RecordingPreferences(stored)
        history = EnhancementSettingsHistory(context)
    }

    @Test
    fun constructingThePageStateDoesNotReadPreferences() {
        val state = SettingsPreferenceState(preferences, history, Mutex())

        assertFalse(state.snapshot.isLoaded)
        assertTrue(preferences.readThreads.isEmpty())
    }

    @Test
    fun constructingFrameworkHistoryDoesNotOpenItsPreferenceFile() {
        var openedFiles = 0
        val wrapped = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this

            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                openedFiles += 1
                return context.getSharedPreferences(name, mode)
            }
        }

        val deferred = EnhancementSettingsHistory(wrapped)
        assertEquals(0, openedFiles)
        deferred.checked(Prefs.Keys.ASSISTANT_AUTO_CONFIG, false)
        deferred.hasConnected
        assertEquals(1, openedFiles)
    }

    @Test
    fun initialReadAndToolJsonParsingPublishRealValuesOffTheCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        val state = SettingsPreferenceState(preferences, history, Mutex())

        state.refresh()

        assertTrue(state.snapshot.isLoaded)
        assertFalse(state.snapshot.defaultThinkingEnabled)
        assertFalse(state.snapshot.browserGroupEnabled)
        assertEquals(ReasoningEffort.HIGH, state.snapshot.defaultEffort)
        assertEquals("Saved prompt", state.snapshot.systemPrompt)
        assertEquals(setOf("browser_use"), state.snapshot.disabledTools)
        assertTrue(preferences.readThreads.isNotEmpty())
        assertTrue(preferences.readThreads.all { it !== caller })
    }

    @Test
    fun reopeningThePageUsesCommittedDisplayValuesWithoutSynchronousReads() = runBlocking {
        val state = SettingsPreferenceState(preferences, history, Mutex())
        state.refresh()
        preferences.readThreads.clear()

        val reopened = SettingsPreferenceState(preferences, history, Mutex())

        assertEquals(state.snapshot, reopened.snapshot)
        assertTrue(reopened.snapshot.isLoaded)
        assertTrue(preferences.readThreads.isEmpty())
    }

    @Test
    fun anInitialReadCannotPublishOverAnAlreadyCommittedUserChange() = runBlocking {
        val readStarted = CountDownLatch(1)
        val releaseRead = CountDownLatch(1)
        preferences.beforeRead = { key ->
            if (key == Prefs.Keys.AGENT_THINKING_ENABLED) {
                readStarted.countDown()
                check(releaseRead.await(5, TimeUnit.SECONDS))
            }
        }
        val writes = Mutex()
        val state = SettingsPreferenceState(preferences, history, writes)
        val initialRead = async(Dispatchers.Default) { state.refresh() }
        try {
            assertTrue(readStarted.await(5, TimeUnit.SECONDS))
            val write = async(Dispatchers.Default) {
                writes.withLock {
                    assertTrue(withContext(Dispatchers.IO) {
                        preferences.edit().putBoolean(Prefs.Keys.AGENT_THINKING_ENABLED, true).commit()
                    })
                    state.update(state.snapshot.copy(defaultThinkingEnabled = true))
                }
            }
            releaseRead.countDown()
            initialRead.await()
            write.await()

            assertTrue(state.snapshot.defaultThinkingEnabled)
            assertTrue(SettingsPreferenceState(preferences, history, writes).snapshot.defaultThinkingEnabled)
        } finally {
            releaseRead.countDown()
        }
    }

    private class RecordingPreferences(private val stored: SharedPreferences) : SharedPreferences by stored {
        val readThreads: MutableList<Thread> = Collections.synchronizedList(mutableListOf())
        var beforeRead: (String) -> Unit = {}

        override fun getBoolean(key: String, defaultValue: Boolean): Boolean {
            readThreads += Thread.currentThread()
            beforeRead(key)
            return stored.getBoolean(key, defaultValue)
        }

        override fun getString(key: String, defaultValue: String?): String? {
            readThreads += Thread.currentThread()
            beforeRead(key)
            return stored.getString(key, defaultValue)
        }
    }
}
