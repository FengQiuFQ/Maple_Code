package io.github.mangi.eta.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationGroupsStateTest {
    private val work = ConversationGroup("grp-0123456789abcdef", "Work", 1L)
    private val home = ConversationGroup("grp-fedcba9876543210", "Home", 2L)
    private val state = ConversationGroupsState(
        groups = listOf(work, home),
        assignments = mapOf("conv-a" to work.id, "conv-b" to work.id, "conv-c" to home.id, "conv-d" to "grp-missing0000"),
    )

    @Test
    fun resolvesGroupsAndCounts() {
        assertEquals(work, state.groupOf("conv-a"))
        assertEquals(home, state.groupOf("conv-c"))
        assertNull(state.groupOf("conv-none"))
        assertNull(state.groupOf("conv-d"))
        assertEquals(2, state.conversationCount(work.id))
        assertEquals(1, state.conversationCount(home.id))
    }
}
