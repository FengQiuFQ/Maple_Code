package io.github.mangi.eta.ui.state

import android.content.Context
import android.provider.Settings
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.agent.runtime.GuiControlStatus
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.UserMessageUi
import java.time.Instant
import java.util.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class ConversationSummaryProjectorTest {
    private lateinit var context: Context
    private lateinit var originalTimeZone: TimeZone
    private var originalClockSetting: String? = null
    private var now = millis("2026-12-09T12:00:00Z")
    private val guiStatuses = mutableMapOf<String, GuiControlStatus>()
    private lateinit var projector: ConversationSummaryProjector

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        originalTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        originalClockSetting = Settings.System.getString(context.contentResolver, Settings.System.TIME_12_24)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        projector = ConversationSummaryProjector(context, { it.name }, guiStatuses::get, { now })
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalTimeZone)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, originalClockSetting)
    }

    @Test
    fun unrelatedInputChangesReuseSummariesAndOnlyChangedPreviewsAreRebuilt() {
        val first = state(AgentMessageUi("first-message", "First answer"))
        val second = state(AgentMessageUi("second-message", "Second answer"))
        val original = project(mapOf("first" to first, "second" to second))
        val inputChanged = project(mapOf("first" to first.copy(input = "Typing"), "second" to second))

        assertSame(original, inputChanged)

        val next = project(mapOf(
            "first" to first.copy(messages = listOf(AgentMessageUi("first-message", "Updated answer"))),
            "second" to second,
        ))

        assertEquals("Updated answer", next[0].preview)
        assertNotSame(original[0], next[0])
        assertSame(original[1], next[1])

        val renamed = projector.project(
            mapOf("first" to first, "second" to second),
            mapOf("first" to "Renamed"), emptyMap(), emptySet(), "", emptySet(),
        )
        assertEquals("Renamed", renamed[0].title)
        assertSame(original[1], renamed[1])
    }

    @Test
    fun pinsTimestampsAndMembershipKeepTheExpectedOrder() {
        val conversations = mapOf("first" to state(), "second" to state(), "third" to state())
        val timestamps = mapOf("first" to 1L, "second" to 3L, "third" to 2L)
        assertEquals(listOf("second", "third", "first"), project(conversations, timestamps).map { it.id })
        assertEquals(listOf("first", "second", "third"), project(conversations, timestamps, setOf("first")).map { it.id })
        assertEquals(listOf("third", "second", "first"), project(conversations, timestamps + ("third" to 4L)).map { it.id })
        assertEquals(listOf("third", "first"), project(conversations - "second", timestamps).map { it.id })
    }

    @Test
    fun roleplayStreamingAndGuiChangesInvalidateOnlyTheirSummary() {
        val originalState = state().copy(conversationCharacterName = "Stored character", conversationCharacterAvatarPath = "old.png")
        val original = project(mapOf("first" to originalState)).single()
        val roleplay = originalState.copy(roleplay = RoleplayBinding("character", "{}", "Live character", "new.png"))
        val characterChanged = project(mapOf("first" to roleplay)).single()
        assertEquals("Live character", characterChanged.characterName)
        assertEquals("new.png", characterChanged.characterAvatarPath)
        assertNotSame(original, characterChanged)

        guiStatuses["first"] = GuiControlStatus.Waiting
        val streaming = project(mapOf("first" to roleplay.copy(isStreaming = true))).single()
        assertTrue(streaming.isActiveRun)
        assertEquals(context.getString(R.string.time_now), streaming.timeLabel)
        assertEquals(context.getString(R.string.run_waiting_for_gui), streaming.runStatus)
    }

    @Test
    fun midnightTimezoneClockAndLocaleChangesRefreshTimeLabels() {
        val conversations = mapOf("first" to state())
        val timestamps = mapOf("first" to millis("2026-12-08T23:30:00Z"))
        now = millis("2026-12-08T23:45:00Z")
        assertEquals("23:30", project(conversations, timestamps).single().timeLabel)
        now = millis("2026-12-09T00:15:00Z")
        assertEquals(context.getString(R.string.time_yesterday), project(conversations, timestamps).single().timeLabel)

        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
        assertEquals("15:30", project(conversations, timestamps).single().timeLabel)
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "12")
        assertEquals("3:30 PM", project(conversations, timestamps).single().timeLabel)

        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        RuntimeEnvironment.setQualifiers("zh-rCN")
        assertEquals(context.getString(R.string.time_yesterday), project(conversations, timestamps).single().timeLabel)
    }

    @Test
    fun searchTracksEarlierMessagesAndPersistedMatchesAndEvictionDropsCachedSummary() {
        val tail = AgentMessageUi("tail", "Last answer")
        val conversations = mapOf("first" to state(UserMessageUi("earlier", "needle"), tail))
        val original = project(conversations).single()
        assertEquals(listOf("first"), project(conversations, query = "needle").map { it.id })
        val changed = mapOf("first" to state(UserMessageUi("earlier", "different"), tail))
        assertTrue(project(changed, query = "needle").isEmpty())
        assertEquals(listOf("first"), project(changed, query = "needle", persistedMatches = setOf("first")).map { it.id })
        assertSame(original, project(changed).single())

        projector.evict("first")
        assertNotSame(original, project(changed).single())
        projector.clearCache()
        assertEquals("Last answer", project(changed).single().preview)
    }

    private fun project(
        conversations: Map<String, AgentChatHomeUiState>,
        updatedAt: Map<String, Long> = emptyMap(),
        pinnedIds: Set<String> = emptySet(),
        query: String = "",
        persistedMatches: Set<String> = emptySet(),
    ) = projector.project(conversations, emptyMap(), updatedAt, pinnedIds, query, persistedMatches)

    private fun state(vararg messages: AgentChatMessageUi) = AgentChatHomeUiState(
        messages = messages.toList(),
        input = "",
        isStreaming = false,
        thinkingEnabled = false,
    )

    private fun millis(value: String): Long = Instant.parse(value).toEpochMilli()
}
