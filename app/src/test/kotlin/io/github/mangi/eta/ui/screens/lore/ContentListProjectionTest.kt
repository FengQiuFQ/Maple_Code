package io.github.mangi.eta.ui.screens.lore

import io.github.mangi.eta.agent.roleplay.CharacterCardCodec
import io.github.mangi.eta.agent.roleplay.CharacterProfile
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.ui.state.filterCharacterLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ContentListProjectionTest {
    @Test
    fun emptyLoreSearchKeepsTheOriginalImmutableList() {
        val entries = List(5_000) { LoreEntry(id = "$it", content = "entry $it") }
        assertSame(entries, filterLoreEntries(entries, " \n "))
    }

    @Test
    fun loreSearchKeepsItsOriginalFieldsAndOrder() {
        val entries = listOf(
            LoreEntry(id = "name", name = "Maple"),
            LoreEntry(id = "key", keys = listOf("MAPLE")),
            LoreEntry(id = "secondary", secondaryKeys = listOf("maple")),
            LoreEntry(id = "content", content = "some Maple content"),
            LoreEntry(id = "other", content = "different"),
        )
        assertEquals(listOf("name", "key", "secondary", "content"), filterLoreEntries(entries, " maple ").map { it.id })
    }

    @Test
    fun characterSearchKeepsFavoriteFirstAndNewestWithinEachGroup() {
        fun profile(id: String, name: String, updated: Long, favorite: Boolean = false) = CharacterProfile(
            id = id,
            card = CharacterCardCodec.create(name).withFavorite(favorite),
            createdAt = 1L,
            updatedAt = updated,
        )
        val profiles = listOf(
            profile("new", "Maple newest", 30),
            profile("favorite", "Maple favorite", 10, favorite = true),
            profile("old", "Maple old", 5),
            profile("other", "Other", 100),
        )
        assertEquals(listOf("favorite", "new", "old"), filterCharacterLibrary(profiles, " maple ").map { it.id })
    }
}
