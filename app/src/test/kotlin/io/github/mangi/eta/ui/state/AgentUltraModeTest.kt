package io.github.mangi.eta.ui.state

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.UserMessageUi
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class AgentUltraModeTest {
    private lateinit var context: Context

    private val tiered = ModelReasoningCapabilities(
        supportedEfforts = listOf(ReasoningEffort.LOW, ReasoningEffort.MEDIUM, ReasoningEffort.HIGH),
        canDisable = true,
    )
    private val toggleOnly = ModelReasoningCapabilities(canDisable = true)
    private val defaultOnly = ModelReasoningCapabilities()

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @Test
    fun ultraIsOfferedOnlyWhenTheModelHasAnEffortAboveDefault() {
        assertTrue(AgentUltraMode.isOffered(tiered.selectableEfforts))
        assertEquals(ReasoningEffort.HIGH, AgentUltraMode.peakEffort(tiered.selectableEfforts))
        assertFalse(AgentUltraMode.isOffered(toggleOnly.selectableEfforts))
        assertFalse(AgentUltraMode.isOffered(defaultOnly.selectableEfforts))
        assertNull(AgentUltraMode.peakEffort(emptyList()))
    }

    @Test
    fun ultraIsTheLastStopAfterTheModelsOwnEfforts() {
        val stops = AgentUltraMode.thinkingStops(tiered.selectableEfforts)
        assertEquals(tiered.selectableEfforts, stops.dropLast(1).map { it.effort })
        assertTrue(stops.dropLast(1).none { it.ultra })
        assertEquals(ThinkingStop(ReasoningEffort.HIGH, ultra = true), stops.last())
        assertEquals(stops.lastIndex, AgentUltraMode.stopIndex(stops, ReasoningEffort.HIGH, ultraMode = true))
        assertEquals(stops.lastIndex - 1, AgentUltraMode.stopIndex(stops, ReasoningEffort.HIGH, ultraMode = false))
        // 两态模型不追加 Ultra，仍保持开关。
        assertEquals(2, AgentUltraMode.thinkingStops(toggleOnly.selectableEfforts).size)
    }

    @Test
    fun selectingUltraUsesThePeakEffortAndAnyOtherStopTurnsItOff() {
        val base = state().copy(reasoningEffort = ReasoningEffort.LOW, thinkingEnabled = true)

        val ultra = base.withUltraModeSelected(enabled = true, capabilities = tiered)
        assertNotNull(ultra)
        ultra!!
        assertTrue(ultra.ultraMode)
        assertEquals(ReasoningEffort.HIGH, ultra.reasoningEffort)
        assertTrue(ultra.thinkingEnabled)

        val medium = ultra.withReasoningEffortSelected(ReasoningEffort.MEDIUM, tiered)
        assertFalse(medium.ultraMode)
        assertEquals(ReasoningEffort.MEDIUM, medium.reasoningEffort)

        // 选回与 Ultra 同一强度的普通档位，也视为离开 Ultra。
        val high = ultra.withReasoningEffortSelected(ReasoningEffort.HIGH, tiered)
        assertFalse(high.ultraMode)
        assertEquals(ReasoningEffort.HIGH, high.reasoningEffort)
    }

    @Test
    fun ultraCannotBeEnabledOnAModelWithoutAHigherEffort() {
        val base = state().copy(reasoningEffort = ReasoningEffort.DEFAULT, thinkingEnabled = true)
        assertNull(base.withUltraModeSelected(enabled = true, capabilities = toggleOnly))
        assertNull(base.withUltraModeSelected(enabled = true, capabilities = null))
    }

    @Test
    fun switchingToAModelWithoutAHigherEffortTurnsUltraOffAndNormalisesTheEffort() {
        val ultra = state().withUltraModeSelected(enabled = true, capabilities = tiered)!!

        val switched = ultra.withReasoningCapabilities(toggleOnly)
        assertFalse(switched.ultraMode)
        assertEquals(toggleOnly.normalize(ReasoningEffort.HIGH), switched.reasoningEffort)
        assertEquals(toggleOnly.selectableEfforts, switched.availableReasoningEfforts)

        val unavailable = ultra.withReasoningCapabilities(null)
        assertFalse(unavailable.ultraMode)
        assertEquals(ReasoningEffort.OFF, unavailable.reasoningEffort)
    }

    @Test
    fun switchingBetweenTieredModelsKeepsUltraAndMovesToTheNewPeak() {
        val ultra = state().withUltraModeSelected(enabled = true, capabilities = tiered)!!
        val larger = ModelReasoningCapabilities(
            supportedEfforts = listOf(ReasoningEffort.MEDIUM, ReasoningEffort.XHIGH),
        )

        val switched = ultra.withReasoningCapabilities(larger)
        assertTrue(switched.ultraMode)
        assertEquals(ReasoningEffort.XHIGH, switched.reasoningEffort)
    }

    @Test
    fun ordinaryEffortsNormaliseExactlyAsBeforeUltraExisted() {
        for (requested in ReasoningEffort.entries) {
            val selection = AgentUltraMode.normalize(requested, ultraMode = false, capabilities = tiered)
            assertFalse(selection.ultraMode)
            assertEquals(tiered.normalize(requested), selection.effort)
        }
        assertEquals(ReasoningEffort.OFF, AgentUltraMode.normalize(ReasoningEffort.HIGH, false, null).effort)
    }

    @Test
    fun storedValueStaysLegacyCompatible() {
        for (effort in ReasoningEffort.entries) {
            // 关闭 Ultra 时写入原样的 wireValue，旧归档与新版本读出一致。
            assertEquals(effort.wireValue, AgentUltraMode.encodeStored(effort, ultraMode = false))
            assertEquals(
                ReasoningSelection(effort, ultraMode = false),
                AgentUltraMode.decodeStored(effort.wireValue),
            )
            assertEquals(
                ReasoningSelection(effort, ultraMode = true),
                AgentUltraMode.decodeStored(AgentUltraMode.encodeStored(effort, ultraMode = true)),
            )
        }
        assertEquals(ReasoningSelection(ReasoningEffort.OFF, false), AgentUltraMode.decodeStored("none"))
        assertEquals(ReasoningSelection(ReasoningEffort.DEFAULT, false), AgentUltraMode.decodeStored(null))
        assertEquals(ReasoningSelection(ReasoningEffort.DEFAULT, false), AgentUltraMode.decodeStored("unknown"))
    }

    @Test
    fun perRunPolicyOpensSubagentToolsForUltraRuns() {
        assertTrue(AgentUltraMode.subagentToolsForRun(globalEnabled = false, ultraRun = true))
        assertTrue(AgentUltraMode.subagentToolsForRun(globalEnabled = true, ultraRun = false))
        assertTrue(AgentUltraMode.subagentToolsForRun(globalEnabled = true, ultraRun = true))
        assertFalse(AgentUltraMode.subagentToolsForRun(globalEnabled = false, ultraRun = false))
    }

    @Test
    fun ultraRoundTripsThroughConversationStorage() = runBlocking {
        val ultra = state("ultra").withUltraModeSelected(enabled = true, capabilities = tiered)!!
        AgentConversationPersistence().save(context, snapshot(mapOf("ultra" to ultra, "plain" to state("plain"))))

        val rows = EtaDatabase.get(context).conversationDao().conversationEntities().associateBy { it.id }
        assertEquals(ReasoningEffort.HIGH.wireValue + AgentUltraMode.STORED_SUFFIX, rows.getValue("ultra").reasoningEffort)
        assertEquals(state().reasoningEffort.wireValue, rows.getValue("plain").reasoningEffort)

        val loaded = AgentConversationStore.loadConversation(context, "ultra")!!
        assertTrue(loaded.ultraMode)
        assertEquals(ReasoningEffort.HIGH, loaded.reasoningEffort)
        assertFalse(AgentConversationStore.loadConversation(context, "plain")!!.ultraMode)

        val listed = AgentConversationStore.load(context).conversationsById.getValue("ultra")
        assertTrue(listed.ultraMode)
        assertEquals(ReasoningEffort.HIGH, listed.reasoningEffort)
    }

    @Test
    fun togglingOnlyUltraIsSavedAsAMetadataChange() = runBlocking {
        val persistence = AgentConversationPersistence()
        val base = state("active").copy(reasoningEffort = ReasoningEffort.HIGH, thinkingEnabled = true)
        val initial = snapshot(mapOf("active" to base))
        persistence.save(context, initial)

        persistence.save(context, initial.copy(conversationsById = mapOf("active" to base.copy(ultraMode = true))))
        assertTrue(AgentConversationStore.loadConversation(context, "active")!!.ultraMode)

        persistence.save(context, initial.copy(conversationsById = mapOf("active" to base.copy(ultraMode = false))))
        assertFalse(AgentConversationStore.loadConversation(context, "active")!!.ultraMode)
    }

    private fun state(id: String = "draft"): AgentChatHomeUiState {
        val history = listOf(AgentModelClient.ConversationMessage(role = "user", content = "请求"))
        return AgentChatHomeUiState(
            messages = listOf(UserMessageUi("$id-user", "请求")),
            history = history, journal = history, input = "", isStreaming = false, thinkingEnabled = false,
        )
    }

    private fun snapshot(states: Map<String, AgentChatHomeUiState>) = AgentConversationStore.Snapshot(
        "active", states, states.keys.associateWith { it }, states.keys.associateWith { 1L },
    )
}
