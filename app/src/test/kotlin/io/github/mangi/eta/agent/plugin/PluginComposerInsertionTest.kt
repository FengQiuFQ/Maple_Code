package io.github.mangi.eta.agent.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginComposerInsertionTest {
    private val fill = PluginComposerInsertion("session-a", "Suggested text", requireEmptyDraft = true)

    @Test
    fun suggestionFillRequiresTheSameVisibleSelectedComposerAtConsumption() {
        assertTrue(fill.canApply("session-a", "session-a", "", editing = false))
        assertFalse(fill.canApply("session-b", "session-b", "", editing = false))
        // The old composer can still be mounted while the selected session has already changed.
        assertFalse(fill.canApply("session-a", "session-b", "", editing = false))
        assertFalse(fill.canApply("session-a", null, "", editing = false))
        assertFalse(fill.copy(sessionId = "").canApply("", "", "", editing = false))
        assertFalse(fill.copy(sessionId = " ").canApply(" ", " ", "", editing = false))
    }

    @Test
    fun suggestionFillChecksTheCurrentDraftIncludingWhitespaceAfterTheTap() {
        val draft = StringBuilder()
        assertTrue(fill.canApply("session-a", "session-a", draft, editing = false))
        draft.append("Typed after the tap")
        assertFalse(fill.canApply("session-a", "session-a", draft, editing = false))
        assertFalse(fill.canApply("session-a", "session-a", " \n", editing = false))
    }

    @Test
    fun suggestionFillDoesNotChangeAMessageBeingEditedEvenWhenItsTextIsEmpty() {
        assertFalse(fill.canApply("session-a", "session-a", "", editing = true))
        assertFalse(fill.canApply("session-a", "session-a", "Existing message", editing = true))
    }

    @Test
    fun ordinaryPluginInsertionsKeepTheExistingSessionAndSelectionPolicy() {
        val insertion = PluginComposerInsertion("session-a", "Inserted text")
        assertTrue(insertion.canApply("session-a", null, "Existing draft", editing = true))
        assertFalse(insertion.canApply("session-b", "session-a", "", editing = false))
        assertTrue(insertion.copy(sessionId = "").canApply("", null, "Unsaved chat", editing = false))
    }
}
