package io.github.mangi.eta.ui.components.pane

import io.github.mangi.eta.ui.model.ConversationModeUi
import io.github.mangi.eta.ui.model.ConversationSummaryUi
import java.time.Instant
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationDrawerGroupsTest {
    @Test
    fun emptyListHasNoSections() {
        assertTrue(emptyList<ConversationSummaryUi>().groupForDrawer().isEmpty())
    }

    @Test
    fun preservesConversationOrderAndOnlyCombinesAdjacentSections() {
        val conversations = listOf(
            conversation("pinned", pinned = true),
            conversation("active", updatedAt = instant("2020-01-01T00:00:00Z"), active = true),
            conversation("unknown-time"),
            conversation("today", updatedAt = instant("2026-12-09T03:00:00Z")),
            conversation("old-a", updatedAt = 1L, label = "Earlier"),
            conversation("old-b", updatedAt = 2L, label = "Earlier"),
            conversation("another-day", updatedAt = 3L, label = "Older"),
            conversation("old-c", updatedAt = 4L, label = "Earlier"),
        )

        val groups = conversations.groupForDrawer(
            nowMillis = instant("2026-12-09T12:00:00Z"),
            timeZone = TimeZone.getTimeZone("UTC"),
        )

        assertEquals(
            listOf(
                ConversationDrawerSection.Pinned,
                ConversationDrawerSection.Today,
                ConversationDrawerSection.Dated("Earlier"),
                ConversationDrawerSection.Dated("Older"),
                ConversationDrawerSection.Dated("Earlier"),
            ),
            groups.map { it.section },
        )
        assertEquals(listOf(1, 3, 2, 1, 1), groups.map { it.items.size })
        assertEquals(conversations, groups.flatMap { it.items })
    }

    @Test
    fun pinnedWinsOverActiveAndMissingTime() {
        val groups = listOf(conversation("pinned", pinned = true, active = true))
            .groupForDrawer()

        assertEquals(ConversationDrawerSection.Pinned, groups.single().section)
    }

    @Test
    fun todayUsesLocalMidnightAndExcludesTomorrow() {
        val groups = listOf(
            conversation("yesterday", updatedAt = instant("2026-12-08T15:59:59.999Z"), label = "Yesterday"),
            conversation("start", updatedAt = instant("2026-12-08T16:00:00Z")),
            conversation("end", updatedAt = instant("2026-12-09T15:59:59.999Z")),
            conversation("tomorrow", updatedAt = instant("2026-12-09T16:00:00Z"), label = "Tomorrow"),
        ).groupForDrawer(
            nowMillis = instant("2026-12-09T04:00:00Z"),
            timeZone = TimeZone.getTimeZone("Asia/Shanghai"),
        )

        assertEquals(
            listOf(
                ConversationDrawerSection.Dated("Yesterday"),
                ConversationDrawerSection.Today,
                ConversationDrawerSection.Dated("Tomorrow"),
            ),
            groups.map { it.section },
        )
        assertEquals(listOf("start", "end"), groups[1].items.map { it.id })
    }

    @Test
    fun todayIncludesTheExtraHourAtTheEndOfDaylightSavingTime() {
        val groups = listOf(
            conversation("start", updatedAt = instant("2026-11-01T04:00:00Z")),
            conversation("extra-hour", updatedAt = instant("2026-11-02T04:30:00Z")),
            conversation("tomorrow", updatedAt = instant("2026-11-02T05:00:00Z"), label = "Tomorrow"),
        ).groupForDrawer(
            nowMillis = instant("2026-11-01T18:00:00Z"),
            timeZone = TimeZone.getTimeZone("America/New_York"),
        )

        assertEquals(listOf("start", "extra-hour"), groups.first().items.map { it.id })
        assertEquals(ConversationDrawerSection.Today, groups.first().section)
        assertEquals(ConversationDrawerSection.Dated("Tomorrow"), groups.last().section)
    }

    @Test
    fun largeSingleSectionRetainsEveryConversationInOrder() {
        val conversations = List(10_000) { conversation(it.toString(), updatedAt = 1L, label = "Earlier") }

        val groups = conversations.groupForDrawer(
            nowMillis = instant("2026-12-09T12:00:00Z"),
            timeZone = TimeZone.getTimeZone("UTC"),
        )

        assertEquals(1, groups.size)
        assertEquals(conversations, groups.single().items)
    }

    private fun conversation(
        id: String,
        updatedAt: Long = 0L,
        label: String = "Today",
        pinned: Boolean = false,
        active: Boolean = false,
    ) = ConversationSummaryUi(
        id = id,
        title = id,
        preview = "",
        timeLabel = label,
        updatedAtMillis = updatedAt,
        mode = ConversationModeUi.Chat,
        isPinned = pinned,
        isActiveRun = active,
    )

    private fun instant(value: String): Long = Instant.parse(value).toEpochMilli()
}
