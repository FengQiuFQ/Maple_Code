package io.github.mangi.eta.data.datastore

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPreferenceFlowTest {
    private val selected = stringPreferencesKey("selected")
    private val unrelated = stringPreferencesKey("unrelated")

    @Test
    fun unrelatedWritesDoNotRepeatDownstreamParsing() = runBlocking {
        var parses = 0
        val values = flowOf(
            preferencesOf(selected to "settings", unrelated to "one"),
            preferencesOf(selected to "settings", unrelated to "two"),
            preferencesOf(selected to "settings", unrelated to "three"),
        ).distinctPreference(selected).map {
            parses++
            it
        }.toList()

        assertEquals(listOf("settings"), values)
        assertEquals(1, parses)
    }

    @Test
    fun changesAndRemovalStillReachSubscribers() = runBlocking {
        val values = flowOf(
            emptyPreferences(),
            preferencesOf(selected to "first"),
            preferencesOf(selected to "first", unrelated to "changed"),
            preferencesOf(selected to "second"),
            emptyPreferences(),
        ).distinctPreference(selected).toList()

        assertEquals(listOf(null, "first", "second", null), values)
    }

    @Test
    fun missingSettingIsEmittedOnceAcrossUnrelatedWrites() = runBlocking {
        val values = flowOf(
            emptyPreferences(),
            preferencesOf(unrelated to "one"),
            preferencesOf(unrelated to "two"),
        ).distinctPreference(selected).toList()

        assertEquals(listOf<String?>(null), values)
    }

    @Test
    fun eachFreshReadSeesCurrentPreferences() = runBlocking {
        val preferences = MutableStateFlow(preferencesOf(selected to "first"))
        val values = preferences.distinctPreference(selected)
        assertEquals("first", values.first())

        preferences.value = preferencesOf(selected to "second")
        assertEquals("second", values.first())
    }
}
