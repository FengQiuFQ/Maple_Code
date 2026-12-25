package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginSeamModelsTest {
    @Test
    fun fileAndArtifactActionsHonorExtensionsWhileDiffRequiresTheSavedPreview() {
        val entry = entry("""{
            "files.actions":[
                {"id":"file-any","ready":true},
                {"id":"file-pdf","ready":true,"extensions":[".pdf"]},
                {"id":"file-md","ready":true,"extensions":[".md"]}
            ],
            "artifacts.actions":[
                {"id":"artifact-pdf","ready":true,"extensions":[".pdf"]},
                {"id":"artifact-md","ready":true,"extensions":[".md"]}
            ],
            "diff.actions":[
                {"id":"diff","ready":true}
            ]
        }""")
        val targets = pluginFileActionTargets(listOf(entry), "session", "/workspace/REPORT.PDF",
            artifactId = "artifact", diffPreview = "+change")
        assertEquals(listOf("file-any", "file-pdf", "artifact-pdf", "diff"), targets.ids())
        assertTrue(targets.all { it.sessionId == "session" })
    }

    @Test
    fun directoryOnlyExposesFileActionsWithoutExtensionFilters() {
        val entry = entry("""{
            "files.actions":[
                {"id":"directory","ready":true},
                {"id":"file-only","ready":true,"extensions":[".pdf"]}
            ],
            "artifacts.actions":[{"id":"artifact","ready":true}],
            "diff.actions":[{"id":"diff","ready":true}]
        }""")
        val targets = pluginFileActionTargets(listOf(entry), "", "/workspace/reports.pdf", isDirectory = true,
            artifactId = "stale-artifact", diffPreview = "stale-diff")
        assertEquals(listOf("directory"), targets.ids())
        assertTrue(targets.all { it.surface == "files.actions" })
        assertFalse(pluginEffectScope(targets.single()).has("artifactId"))
    }

    @Test
    fun toolFileActionsKeepTheirActualRunCallAndArtifactScopeWithoutSharingDiffText() {
        val entry = entry("""{
            "files.actions":[{"id":"file","ready":true}],
            "artifacts.actions":[{"id":"artifact","ready":true}],
            "diff.actions":[{"id":"diff","ready":true}]
        }""")
        val run = "run-11111111-1111-1111-1111-111111111111"
        val messageId = "$run-tool-2-edit-call"
        val targets = pluginFileActionTargets(listOf(entry), "conversation", "/workspace/a.kt",
            artifactId = "saved:a.kt", messageId = messageId, diffPreview = "-old\n+new")
        targets.forEach { target ->
            val scope = pluginEffectScope(target)
            assertEquals("conversation", scope.getString("sessionId"))
            assertEquals(messageId, scope.getString("messageId"))
            assertEquals(run, scope.getString("turnId"))
            assertEquals("edit-call", scope.getString("callId"))
            assertEquals("/workspace/a.kt", scope.getString("path"))
            assertEquals("saved:a.kt", scope.getString("artifactId"))
            if (target.surface == "diff.actions") {
                assertEquals("-old\n+new", target.extra.getJSONObject("context").getString("diff"))
            } else {
                assertFalse(target.extra.has("context"))
            }
        }
        val projected = pluginFileActionTargets(listOf(entry), "conversation", "/workspace/a.kt",
            messageId = messageId, turnId = "projected-turn")
        assertEquals("projected-turn", projected.single().turnId)
    }

    @Test
    fun absentPathsArtifactsAndDiffsHaveNoSyntheticContextActions() {
        val entry = entry("""{
            "files.actions":[{"id":"file","ready":true}],
            "artifacts.actions":[{"id":"artifact","ready":true}],
            "diff.actions":[{"id":"diff","ready":true}]
        }""")
        assertTrue(pluginFileActionTargets(listOf(entry), "session", " ").isEmpty())
        assertEquals(listOf("file"), pluginFileActionTargets(listOf(entry), "session", "/workspace/a.kt").ids())
    }

    @Test
    fun sessionActionsUseTheMenuRowsConversationAndNeverInventAnEmptySession() {
        val entry = entry("""{"session.actions":[
            {"id":"summarize","ready":true},
            {"id":"waiting","ready":false},
            {"id":"other-backend","ready":true,"backends":["other"]}
        ]}""")
        assertTrue(pluginSessionActionTargets(listOf(entry), "").isEmpty())
        val target = pluginSessionActionTargets(listOf(entry), "unselected-conversation").single()
        assertEquals("summarize", target.item.getString("id"))
        assertEquals("unselected-conversation", target.sessionId)
        assertEquals("unselected-conversation", pluginEffectScope(target).getString("sessionId"))
        assertEquals("", target.draft)
        assertTrue(pluginSessionActionTargets(listOf(entry.copy(disabledSurfaces = setOf("session.actions"))), "row").isEmpty())
    }

    @Test
    fun drawerNavigationKeepsQuickEntriesAndShortcutsGlobalWithIndependentBudgets() {
        val contributions = JSONObject()
            .put("quickPanel.entries", actions("quick", 10))
            .put("drawer.shortcuts", actions("shortcut", 5))
        val entry = entry(contributions.toString())
        val targets = pluginDrawerActionTargets(listOf(entry))
        assertEquals((1..8).map { "quick-$it" } + (1..3).map { "shortcut-$it" }, targets.ids())
        assertTrue(targets.all { it.sessionId.isEmpty() && pluginEffectScope(it).length() == 0 })
        val shortcutsOnly = pluginDrawerActionTargets(listOf(entry.copy(disabledSurfaces = setOf("quickPanel.entries"))))
        assertEquals(3, shortcutsOnly.size)
        assertTrue(shortcutsOnly.all { it.surface == "drawer.shortcuts" })
    }

    @Test
    fun attachmentMenuUsesComposerToolsAndChatPanelsWhileOtherActionsKeepTheirOwnHosts() {
        val entry = entry("""{
            "composer.tools":[{"id":"tool","ready":true}],
            "quickPanel.entries":[{"id":"global-navigation","ready":true}],
            "session.actions":[{"id":"conversation-action","ready":true}],
            "panels":[
                {"id":"chat-panel","ready":true,"placement":["chat.panel"]},
                {"id":"global-panel","ready":true,"placement":["features"]}
            ]
        }""")
        val targets = pluginChatAttachmentTargets(listOf(entry), "conversation")
        assertEquals(listOf("tool", "chat-panel"), targets.ids())
        assertTrue(targets.all { it.sessionId == "conversation" })
        assertEquals(listOf("tool"), pluginChatAttachmentTargets(listOf(entry), "").ids())
    }

    private fun entry(contributions: String) = PluginEntry("placements", "1", "Placements",
        enabled = true, generation = 1, native = JSONObject().put("contributes", JSONObject(contributions)))

    private fun actions(prefix: String, count: Int) = JSONArray().apply {
        (1..count).forEach { put(JSONObject().put("id", "$prefix-$it").put("ready", true)) }
    }

    private fun List<PluginTarget>.ids() = map { it.item.getString("id") }
}
