package io.github.mangi.eta.ui.state

import android.content.Context
import android.content.res.Configuration
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.goal.AgentGoalContinuationController
import io.github.mangi.eta.agent.goal.ConversationTaskState
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.lore.AndroidAtomicFileRenameShadow
import io.github.mangi.eta.data.model.Model
import io.github.mangi.eta.data.model.OpenAiCompatibleProviderSetting
import io.github.mangi.eta.data.repository.ConversationTaskRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS", shadows = [AndroidAtomicFileRenameShadow::class])
class AgentAppStateGoalRoundsTest {
    private lateinit var context: Context
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)
    private val conversationIds = mutableSetOf<String>()

    @Before
    fun setUp() = runBlocking {
        context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        Prefs.initLocal(context)
        Prefs.localAgentPreferences()?.edit()?.clear()?.commit()
        SettingsDataStore.init(context)
        ProviderRepository.init(context)
        ProviderRepository.addProvider(
            OpenAiCompatibleProviderSetting(
                id = "provider-goal-rounds",
                name = "Goal rounds fixture",
                baseUrl = "https://example.invalid/v1",
                apiKey = "test-key",
                models = listOf(Model(id = "goal-model", modelId = "test-model", displayName = "Test Model")),
            ),
        )
        RuntimeConfigRepository.setSelectedModelId("goal-model")
    }

    @After
    fun tearDown() {
        scope.cancel()
        try {
            configureUnboundRuntimeForStateTest(context)
            awaitCondition { job.isCompleted }
            conversationIds.forEach { ConversationTaskRepository.delete(context, it) }
        } finally {
            Prefs.localAgentPreferences()?.edit()?.clear()?.commit()
            EtaDatabase.closeForTests()
        }
    }

    @Test
    fun newDraftCanSetRoundsBeforeItHasAConversationOrGoal() {
        val state = newState()
        assertNull(state.conversationPaneState.selectedConversationId)
        assertFalse(state.homeState.goalModeArmed)

        state.updateDraftGoalMaxContinuations(7)
        assertEquals(7, state.homeState.draftGoalMaxContinuations)
        assertNull(state.conversationPaneState.selectedConversationId)

        listOf(0, -1, Int.MIN_VALUE).forEach { invalid ->
            state.updateDraftGoalMaxContinuations(invalid)
            assertEquals(7, state.homeState.draftGoalMaxContinuations)
        }
        state.updateDraftGoalMaxContinuations(Int.MAX_VALUE)
        assertEquals(Int.MAX_VALUE, state.homeState.draftGoalMaxContinuations)
    }

    @Test
    fun aNewDraftUsesItsOwnDefaultRatherThanThePreviousDraftSetting() {
        val state = newState()
        state.updateDraftGoalMaxContinuations(73)
        state.updateGoalModeArmed(true)

        state.createConversation()

        assertNull(state.conversationPaneState.selectedConversationId)
        assertEquals(ConversationTaskState.DEFAULT_MAX_CONTINUATIONS, state.homeState.draftGoalMaxContinuations)
        assertFalse(state.homeState.goalModeArmed)
    }

    @Test
    fun firstMessageTransfersDraftLimitToTheGoalAndItsContinuationController() {
        val state = newState()
        state.updateDraftGoalMaxContinuations(2)
        state.updateGoalModeArmed(true)
        state.sendCurrentMessage("Finish the requested work")
        val id = checkNotNull(state.conversationPaneState.selectedConversationId).also(conversationIds::add)
        awaitCondition { ConversationTaskRepository.get(context, id).goal != null }

        assertEquals(2, ConversationTaskRepository.get(context, id).maxContinuations)
        assertFalse(state.homeState.goalModeArmed)
        val controller = AgentGoalContinuationController(ConversationTaskRepository.storeFor(context, id))
        controller.onRunStart()
        assertEquals(1, controller.next(listOf("terminal"))?.turn)
        assertEquals(2, controller.next(listOf("terminal"))?.turn)
        assertNull(controller.next(listOf("terminal")))
    }

    @Test
    fun draftLimitPersistsWithoutAGoalAndLaterRunsKeepTheSavedConversationSetting() {
        val state = newState()
        state.updateDraftGoalMaxContinuations(5)
        state.sendCurrentMessage("First message without goal mode")
        val id = checkNotNull(state.conversationPaneState.selectedConversationId).also(conversationIds::add)
        awaitCondition { !state.homeState.isStreaming }
        assertEquals(5, ConversationTaskRepository.get(context, id).maxContinuations)
        assertNull(ConversationTaskRepository.get(context, id).goal)

        ConversationTaskRepository.setMaxContinuations(context, id, 9)
        state.updateDraftGoalMaxContinuations(3)
        state.updateGoalModeArmed(true)
        state.sendCurrentMessage("Start a goal in the existing conversation")
        awaitCondition { ConversationTaskRepository.get(context, id).goal != null }

        assertEquals(9, ConversationTaskRepository.get(context, id).maxContinuations)
        state.createConversation()
        assertEquals(ConversationTaskState.DEFAULT_MAX_CONTINUATIONS, state.homeState.draftGoalMaxContinuations)
        state.selectConversation(id)
        awaitCondition { state.homeState.isConversationLoaded && state.conversationPaneState.selectedConversationId == id }
        assertEquals(9, ConversationTaskRepository.get(context, id).maxContinuations)
    }

    @Test
    fun bothDescriptionsShowTheSelectedRoundCountInEverySupportedLanguage() {
        listOf("en-US", "zh-Hans", "zh-Hant").forEach { language ->
            val configuration = Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(language))
            }
            val localized = context.createConfigurationContext(configuration)
            listOf(R.string.goal_rounds_summary, R.string.goal_sheet_footnote).forEach { resource ->
                val first = localized.getString(resource, 7)
                val changed = localized.getString(resource, 73)
                assertTrue("$language must show 7: $first", first.contains("7"))
                assertTrue("$language must show 73: $changed", changed.contains("73"))
                assertFalse("$language description must update", first == changed)
            }
        }
    }

    private fun newState(): AgentAppState = AgentAppState(context, scope).also { state ->
        awaitCondition { state.modelPickerState.selectedModel?.id == "goal-model" }
    }

    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
            Thread.sleep(1)
        }
        assertTrue("Condition did not become true before timeout", condition())
    }
}
