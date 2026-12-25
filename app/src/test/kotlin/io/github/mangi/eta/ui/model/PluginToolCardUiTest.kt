package io.github.mangi.eta.ui.model

import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginToolPresentation
import io.github.mangi.eta.agent.plugin.PluginToolRunSnapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PluginToolCardUiTest {
    private val owner = PluginEntry("@sample/weather", "1.2.3", "Weather", enabled = true, generation = 7)
    private val toolName = PluginToolRunSnapshot.modelToolName(owner.name, "forecast")

    @Test
    fun savedCardKeepsItsOwnerWithoutAnInstalledOrRunningPlugin() {
        val card = message(presentation()).pluginToolCard()!!

        assertEquals(owner.name, card.entry.name)
        assertEquals(owner.title, card.entry.title)
        assertEquals(owner.version, card.entry.version)
        assertEquals(owner.generation, card.entry.generation)
        assertFalse(card.entry.enabled)
        assertEquals("metric", card.view.getString("type"))
        assertEquals("Forecast text", card.text)
        assertFalse(card.textTruncated)
        assertEquals(12, card.data.getInt("count"))
    }

    @Test
    fun metadataCannotSelectAnotherPluginOrAnotherTool() {
        val raw = presentation()
        val snapshot = JSONObject(raw)
        snapshot.getJSONObject("meta").getJSONObject("dsh-go/view").put("pkg", "@other/plugin")
        val saved = snapshot.toString()

        assertEquals(owner.name, message(saved).pluginToolCard()!!.entry.name)
        assertNull(message(saved).copy(
            toolName = PluginToolRunSnapshot.modelToolName("@other/plugin", "forecast"),
        ).pluginToolCard())
        assertNull(message(saved).copy(
            toolName = PluginToolRunSnapshot.modelToolName(owner.name, "another-tool"),
        ).pluginToolCard())
    }

    @Test
    fun matchesTheOriginalCallAndRejectsMalformedOrOrdinaryToolMetadata() {
        val raw = presentation()
        assertEquals("call-1", pluginToolPresentation(raw, toolName, "call-1")!!.getString("callId"))
        assertNull(pluginToolPresentation(raw, toolName, "call-2"))
        assertNull(pluginToolPresentation(raw, "run_command"))
        assertNull(message("{").pluginToolCard())
        assertNull(message("[]").pluginToolCard())
        assertNull(message(null).pluginToolCard())
    }

    @Test
    fun readsDataFromTheSavedViewEnvelopeBeforeAdditionalMetadata() {
        val snapshot = JSONObject(presentation())
        val meta = snapshot.getJSONObject("meta")
        val node = meta.getJSONObject("dsh-go/view")
        meta.put("dsh-go/view", JSONObject().put("root", node).put("data", JSONObject().put("count", 9)))

        val card = message(snapshot.toString()).pluginToolCard()!!

        assertEquals(9, card.data.getInt("count"))
        assertEquals("metric", card.view.getJSONObject("root").getString("type"))
    }

    @Test
    fun preservesTheRecordedTextTruncationState() {
        val snapshot = JSONObject(presentation()).put("textTruncated", true)

        assertEquals(true, message(snapshot.toString()).pluginToolCard()!!.textTruncated)
    }

    @Test
    fun officialSuggestionHistoryRestoresFullOrderedTextWithoutLivePluginOrActions() {
        val owner = PluginEntry("dsh-suggestion-chips", "0.3.4", "Suggestions", generation = 9, installedFrom = "")
        val label = "Full label ".repeat(300)
        val prompt = "Full prompt ".repeat(400)
        val raw = PluginToolPresentation.create(owner, "suggest_actions", "call-1", "Original model text", false,
            JSONObject().put("rev", "0.3.4").put("displayMode", "chips").put("actions", JSONArray()
                .put(JSONObject().put("label", label).put("prompt", prompt).put("danger", true).put("opensNewSession", true))
                .put(JSONObject().put("label", "Recommended last").put("recommended", true))))!!
        val tool = PluginToolRunSnapshot.modelToolName(owner.name, "suggest_actions")
        val activity = message(raw).copy(toolName = tool)
        val card = activity.pluginToolCard()!!

        assertEquals(listOf(PluginToolSuggestionUi(label, prompt), PluginToolSuggestionUi("Recommended last", null)), card.suggestions)
        assertEquals("Original model text", card.text)
        assertEquals("", card.entry.installedFrom)
        assertFalse(card.entry.enabled)
        assertEquals(9L, card.entry.generation)
        assertNull(activity.copy(status = ToolActivityStatusUi.Failed).pluginToolCard())
        assertNull(activity.copy(toolName = PluginToolRunSnapshot.modelToolName("other", "suggest_actions")).pluginToolCard())
        assertNull(pluginToolPresentation(raw, tool, "other-call"))
    }

    @Test
    fun suggestionComposerTextMatchesTheOfficialPromptThenLabelRuleWithoutTruncating() {
        val prompt = "Full prompt ".repeat(400)
        assertEquals(prompt, PluginToolSuggestionUi("Short label", prompt).composerText)
        assertEquals("Full label", PluginToolSuggestionUi("Full label", null).composerText)
        assertEquals("Full label", PluginToolSuggestionUi("Full label", "").composerText)
        assertEquals(" \n ", PluginToolSuggestionUi("Full label", " \n ").composerText)
    }

    private fun message(raw: String?) = ToolActivityMessageUi(
        id = "run-tool-1-call-1",
        toolName = toolName,
        status = ToolActivityStatusUi.Success,
        argumentsSummary = "Forecast",
        resultSummary = "Done",
        presentationJson = raw,
    )

    private fun presentation(): String = PluginToolPresentation.create(
        entry = owner,
        toolName = "forecast",
        callId = "call-1",
        text = "Forecast text",
        isError = false,
        meta = JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("label", "Count").put("value", 12))
            .put("data", JSONObject().put("count", 12)),
    )!!
}
