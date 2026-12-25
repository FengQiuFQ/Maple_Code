package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginMentionQueryTest {
    private fun query(text: String, start: Int = text.length, end: Int = start) =
        pluginMentionQuery(text, start, end, setOf("memo", "docs"))

    @Test
    fun onlyTheCurrentAtWordBecomesAQuery() {
        val text = "Private draft with credentials\nPlease use @memo:中文😀 tail"
        val caret = text.indexOf(" tail")
        val result = query(text, caret)!!
        assertEquals("中文😀", result.query)
        assertEquals("memo", result.prefix)
        assertEquals("@memo:中文😀", result.token)
        assertEquals(text.indexOf('@'), result.start)
        assertEquals("readme", query("@readme")?.query)
        assertNull(query("mail@memo:value"))
        assertNull(query("@memo:hello "))
        assertNull(query("@memo:value", 1, 5))
        assertNull(query("plain text"))
        assertNull(query(""))
    }

    @Test
    fun reservedPrefixesAndPathsStayWithBuiltinSources() {
        for (prefix in listOf("file", "files", "session", "sessions", "agent", "subagent", "FILE")) {
            assertNull(prefix, query("@$prefix:value"))
        }
        assertNull(query("@src/file.kt"))
        assertNull(query("@\"some/path"))
        assertNull(query("@\"some path"))
        assertEquals("some/path", query("@docs:some/path")?.query)
        assertEquals("unknown:value", query("@unknown:value")?.query)
        assertNull(pluginMentionQuery("@memo:value", 11, 11, emptySet()))
    }

    @Test
    fun limitsCountUnicodeCharactersAndParamsContainOnlyTheMentionQuery() {
        val token = query("sensitive full draft @memo:" + "😀".repeat(128))!!
        assertNull(query("@memo:" + "😀".repeat(129)))
        val params = pluginMentionParams(token, "real-session", "zh-Hans")
        assertEquals(setOf("v", "query", "prefix", "scope", "locale"), params.keys().asSequence().toSet())
        assertEquals("😀".repeat(128), params.getString("query"))
        assertEquals("real-session", params.getJSONObject("scope").getString("sessionId"))
        assertFalse(params.toString().contains("sensitive"))
        assertFalse(pluginMentionParams(query("@word")!!, "session", "en").has("prefix"))
    }

    @Test
    fun insertionReplacesOnlyTheCapturedWordAndRechecksTheCaret() {
        val text = "Before @memo:old after"
        val caret = text.indexOf(" after")
        val token = query(text, caret)!!
        val insertion = pluginMentionInsertion(text, caret, caret, token, "actual callback result")!!
        assertEquals("Before actual callback result after", text.replaceRange(token.start, token.end, insertion.first))
        assertEquals("Before actual callback result ".length, insertion.second)
        val atEnd = query("@word")!!
        assertEquals("actual ", pluginMentionInsertion("@word", 5, 5, atEnd, "actual")?.first)
        assertNull(pluginMentionInsertion(text, caret - 1, caret - 1, token, "wrong"))
        assertNull(pluginMentionInsertion(text.replace("old", "new"), caret, caret, token, "wrong"))
        assertNull(pluginMentionInsertion(text, caret - 1, caret, token, "wrong"))
    }

    @Test
    fun sourcesRequireAnActiveReadyGenerationAndRespectReservedPrefixes() {
        val entry = mentionEntry()
        val sources = pluginMentionSources(listOf(entry))
        assertEquals(listOf("memo"), sources.map { it.prefix })
        assertTrue(pluginMentionSources(listOf(entry.copy(enabled = false))).isEmpty())
        assertTrue(pluginMentionSources(listOf(entry.copy(generation = 0))).isEmpty())
        assertTrue(pluginMentionSources(listOf(entry.copy(error = "failure"))).isEmpty())
        assertTrue(pluginMentionSourceCurrent(sources.first(), listOf(entry)))
        assertFalse(pluginMentionSourceCurrent(sources.first(), listOf(entry.copy(generation = 8))))
        assertFalse(pluginMentionSourceCurrent(sources.first(), emptyList()))
    }

    @Test
    fun resultsMustBelongToAQueriedSourceAndStayWithinItsBudget() {
        val entry = mentionEntry()
        val sources = pluginMentionSources(listOf(entry))
        val rows = JSONArray().put(mentionItem(entry.name, "wrong", "memo"))
            .put(mentionItem("another-plugin", "source", "memo"))
            .put(mentionItem(entry.name, "source", "different"))
            .put(mentionItem(entry.name, "source", "memo").put("insertText", "😀".repeat(257)))
            .put(mentionItem(entry.name, "source", "memo"))
        val result = pluginMentionItems(JSONObject().put("v", 1).put("items", rows), sources)
        assertEquals(1, result.size)
        assertEquals("actual", result.single().insertText)
        assertNotNull(result.single().source)
    }

    @Test
    fun processRepliesShareTheOriginalAggregateByteBudget() {
        val sources = pluginMentionSources(listOf(mentionEntry()))
        val raw = mentionItem().put("label", "😀".repeat(40)).put("detail", "😀".repeat(60))
            .put("insertText", "😀".repeat(256))
        val items = pluginMentionItems(JSONObject().put("v", 1).put("items", JSONArray().put(raw)), sources)
        val limited = pluginMentionBudget(List(50) { items.single() })
        assertTrue(limited.size < 50)
        assertTrue(limited.sumOf { it.wireBytes + 1 } + 18 <= 16 * 1024)
    }
}

internal fun mentionEntry(): PluginEntry = PluginEntry(
    name = "fixture-mentions", version = "1.0.0", title = "Fixture", enabled = true, generation = 7,
    native = JSONObject().put("contributes", JSONObject().put("composer.mentions", JSONArray()
        .put(JSONObject().put("id", "source").put("prefix", "memo").put("label", "Memo").put("ready", true))
        .put(JSONObject().put("id", "reserved").put("prefix", "file").put("label", "File").put("ready", true)))),
)

internal fun mentionItem(pkg: String = "fixture-mentions", id: String = "source", prefix: String = "memo"): JSONObject =
    JSONObject().put("pkg", pkg).put("id", id).put("prefix", prefix).put("label", "Result").put("insertText", "actual")
