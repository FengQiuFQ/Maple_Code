package io.github.mangi.eta.agent.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolPresentationTest {
    private val entry = PluginEntry("@maple/count", "1.0.0", "Count", enabled = true, generation = 9)
    private val meta = JSONObject().put("dsh-go/view", JSONObject().put("type", "metric").put("value", 4))

    @Test
    fun cardSnapshotKeepsTheOwnerIndependentOfPresentationMetadata() {
        meta.put("pkg", "other-plugin")
        val raw = PluginToolPresentation.create(entry, "count", "call-9", "four", false, meta)
        val card = PluginToolPresentation.decode(raw)
        assertNotNull(card)
        assertEquals(entry.name, card!!.getJSONObject("plugin").getString("name"))
        assertEquals("other-plugin", card.getJSONObject("meta").getString("pkg"))
        assertTrue(PluginToolPresentation.matchesToolName(card, PluginToolRunSnapshot.modelToolName(entry.name, "count")))
        assertFalse(PluginToolPresentation.matchesToolName(card, PluginToolRunSnapshot.modelToolName("other-plugin", "count")))
    }

    @Test
    fun missingViewsAndMalformedOrOversizedSnapshotsAreNotRenderable() {
        assertNull(PluginToolPresentation.create(entry, "count", "id", "text", false, JSONObject()))
        val valid = PluginToolPresentation.create(entry, "count", "id", "text", false, meta)!!
        val wrongKind = JSONObject(valid).put("kind", "other").toString()
        assertNull(PluginToolPresentation.decode(wrongKind))
        assertNull(PluginToolPresentation.decode(JSONObject(valid).put("isError", "false").toString()))
        assertNull(PluginToolPresentation.decode(JSONObject(valid).put("plugin", JSONObject().put("name", 5)).toString()))
        assertNull(PluginToolPresentation.decode(JSONObject(valid).put("v", "1").toString()))
        assertNull(PluginToolPresentation.create(entry, "count", "id", "text", false,
            JSONObject().put("dsh-go/view", JSONObject().put("type", "text").put("text", "界".repeat(24_000)))))
    }

    @Test
    fun displayedTextTruncationIsRecordedWithoutBreakingTheJsonEnvelope() {
        val text = "data ".repeat(4_000)
        val card = PluginToolPresentation.decode(PluginToolPresentation.create(entry, "count", "id", text, false, meta))!!
        assertTrue(card.getBoolean("textTruncated"))
        assertEquals(16_000, card.getString("text").length)
    }

    @Test
    fun officialSuggestionsPreserveTheirMetadataAndOriginalOrderWithoutChangingModelText() {
        val official = PluginEntry("dsh-suggestion-chips", "0.3.4", "Suggestions", installedFrom = "", generation = 7)
        val actions = JSONArray().put(JSONObject().put("label", "Second").put("prompt", "Full prompt ".repeat(300))
            .put("danger", true).put("opensNewSession", true))
            .put(JSONObject().put("label", "First").put("recommended", true).put("angle", "standard"))
        for (mode in listOf("both", "chips")) {
            val metadata = JSONObject().put("rev", "0.3.4").put("displayMode", mode).put("actions", actions)
            val raw = PluginToolPresentation.create(official, "suggest_actions", "suggest-1", "Original model text", false, metadata)!!
            val restored = PluginToolPresentation.decode(raw)!!
            assertEquals(metadata.toString(), restored.getJSONObject("meta").toString())
            assertEquals("Original model text", restored.getString("text"))
            assertEquals("", restored.getJSONObject("plugin").getString("installedFrom"))
            assertEquals(actions.toString(), PluginToolPresentation.suggestionActions(restored).toString())
            assertEquals("Second", PluginToolPresentation.suggestionActions(restored)!!.getJSONObject(0).getString("label"))
        }
    }

    @Test
    fun suggestionProjectionRejectsOtherOriginsVersionsToolsErrorsModesAndMalformedActions() {
        val official = PluginEntry("dsh-suggestion-chips", "0.3.4", "Suggestions", installedFrom = "")
        fun metadata() = JSONObject().put("rev", "0.3.4").put("displayMode", "both")
            .put("actions", JSONArray().put(JSONObject().put("label", "Review")))
        fun create(owner: PluginEntry = official, tool: String = "suggest_actions", error: Boolean = false, meta: JSONObject = metadata()) =
            PluginToolPresentation.create(owner, tool, "suggest-1", "Original", error, meta)
        assertNotNull(create())
        assertNotNull(create(meta = metadata().put("actions", JSONArray(List(6) { JSONObject().put("label", "Item $it") }))))
        for (owner in listOf(official.copy(name = "other"), official.copy(version = "0.3.5"),
            official.copy(installedFrom = null), official.copy(installedFrom = "https://example.invalid"))) assertNull(create(owner))
        assertNull(create(tool = "other"))
        assertNull(create(error = true))
        assertNull(create(meta = metadata().put("rev", "0.3.5")))
        assertNull(create(meta = metadata().put("actions", "invalid")))
        for (mode in listOf("tab", "none", "unknown")) assertNull(create(meta = metadata().put("displayMode", mode)))
        for (count in listOf(0, 7)) assertNull(create(meta = metadata().put("actions",
            JSONArray(List(count) { JSONObject().put("label", "Item $it") }))))
        for (action in listOf(JSONObject(), JSONObject().put("label", " "), JSONObject().put("label", 7),
            JSONObject().put("label", "Review").put("prompt", 7))) {
            assertNull(create(meta = metadata().put("actions", JSONArray().put(action))))
        }
        val saved = JSONObject(create()!!)
        saved.getJSONObject("plugin").remove("installedFrom")
        assertNull(PluginToolPresentation.decode(saved.toString()))
    }
}
