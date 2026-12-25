package io.github.mangi.eta.ui.screens.settings

import io.github.mangi.eta.ui.navigation.SettingsCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsCategoriesTest {
    /** 归类前设置主页上的全部设置项；归类只能挪位置，不能少。 */
    private val previousRows = listOf(
        "account", "providers", "default_model", "thinking",
        "system_prompt", "memory", "auto_compaction", "conversation_title", "skills", "mcp",
        "characters", "lore_books", "regex_rules", "quick_messages", "subagents", "scheduled_tasks",
        "tools", "phone", "browser_tools", "web_tools", "image_generation", "local_server",
        "virtual_display", "terminal", "linux_environment", "blocked_paths",
        "appearance", "language", "speech", "system_entry", "permissions", "background_run",
        "data_backup", "cloud_sync", "conversation_share", "about",
    )

    private fun reachableRows(): List<String> =
        SettingsHomeRows +
            SettingsAppRows +
            SETTINGS_ABOUT_ROW +
            SettingsCategory.entries.flatMap { category -> category.groups.flatMap { it.rows } }

    @Test
    fun everyPreviousEntryIsReachableExactlyOnce() {
        val rows = reachableRows()
        assertEquals(rows.size, rows.toSet().size)
        assertEquals(previousRows.toSet() + setOf("conversation_groups", "plugins", "maple_dive"), rows.toSet())
    }

    @Test
    fun everyCategoryIsLinkedFromTheSettingsHomeOnce() {
        val linked = SettingsAgentCategories + SettingsAppCategories
        assertEquals(linked.size, linked.toSet().size)
        assertEquals(SettingsCategory.entries.toSet(), linked.toSet())
    }

    @Test
    fun mapleDiveIsAlongsidePhoneControl() {
        val phoneRows = SettingsCategory.PhoneSystem.groups.single { it.key == "phone" }.rows
        assertEquals(listOf("phone", "maple_dive", "virtual_display"), phoneRows)
    }

    @Test
    fun categoryGroupsAreNonEmptyAndKeyedUniquely() {
        SettingsCategory.entries.forEach { category ->
            val groups = category.groups
            assertTrue(category.name, groups.isNotEmpty())
            assertTrue(category.name, groups.all { it.rows.isNotEmpty() })
            assertEquals(category.name, groups.size, groups.map { it.key }.toSet().size)
        }
    }
}
