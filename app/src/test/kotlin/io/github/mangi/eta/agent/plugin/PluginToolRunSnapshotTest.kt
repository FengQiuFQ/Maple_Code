package io.github.mangi.eta.agent.plugin

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolRunSnapshotTest {
    @Test
    fun screenConfirmationRequiresAnActiveOfficialGenerationAndRegistration() {
        val active = PluginEntry("dsh-screen-read-confirm", "0.1.2", "screen", enabled = true,
            generation = 5, installedFrom = "", commands = listOf(JSONObject().put("name", "screen-confirm-reset")))
        assertEquals(active, PluginToolRunSnapshot.capture(listOf(active)).screenConfirm)
        for (invalid in listOf(active.copy(enabled = false), active.copy(generation = 0),
            active.copy(installedFrom = null), active.copy(commands = emptyList()), active.copy(version = "0.2.0"))) {
            assertEquals(null, PluginToolRunSnapshot.capture(listOf(invalid)).screenConfirm)
        }
        assertEquals(null, PluginToolRunSnapshot.capture(listOf(active, active)).screenConfirm)
    }

    @Test
    fun sameLocalNamesHaveDistinctStableMappingsAndKeepTheOriginalSchema() {
        val schema = JSONObject("""{"type":"function","function":{"name":"format","description":"Original description","strict":true,"parameters":{"type":"object","properties":{"source":{"oneOf":[{"type":"string"},{"type":"object"}]}},"required":["source"],"additionalProperties":false}}}""")
        val entries = listOf(entry("@one/toolbox", schema), entry("@two/toolbox", schema))
        val first = PluginToolRunSnapshot.capture(entries)
        val reordered = PluginToolRunSnapshot.capture(entries.reversed())
        assertEquals(2, first.tools.size)
        assertNotEquals(first.tools[0].modelName, first.tools[1].modelName)
        assertEquals(first.tools.map { it.modelName }.toSet(), reordered.tools.map { it.modelName }.toSet())
        first.tools.forEach { tool ->
            assertTrue(tool.modelName.matches(Regex("[A-Za-z0-9_-]{1,64}")))
            val projected = JSONObject(tool.schemaJson).getJSONObject("function")
            assertEquals(schema.getJSONObject("function").getJSONObject("parameters").toString(), projected.getJSONObject("parameters").toString())
            assertEquals("Original description", projected.getString("description"))
            assertTrue(projected.getBoolean("strict"))
        }
        assertEquals("format", schema.getJSONObject("function").getString("name"))
    }

    @Test
    fun unavailableOrAmbiguousDefinitionsNeverEnterTheRunDirectory() {
        val tool = JSONObject("""{"type":"function","function":{"name":"tool","parameters":{"type":"object"}}}""")
        val ready = entry("ready", tool)
        val entries = listOf(ready, ready.copy(name = "disabled", enabled = false), ready.copy(name = "failed", error = "exited"),
            ready.copy(name = "starting", generation = 0), ready.copy(name = "duplicateTool", tools = listOf(tool, tool)),
            ready.copy(name = "duplicatePackage"), ready.copy(name = "duplicatePackage"))
        assertEquals(listOf("ready"), PluginToolRunSnapshot.capture(entries).tools.map { it.entry.name })
    }

    @Test
    fun publishedSchemaDoesNotMutateAfterCaptureOrThroughTheReturnedArray() {
        val tool = JSONObject("""{"type":"function","function":{"name":"tool","parameters":{"type":"object","properties":{"x":{"type":"integer"}}}}}""")
        val snapshot = PluginToolRunSnapshot.capture(listOf(entry("package", tool)))
        tool.getJSONObject("function").getJSONObject("parameters").put("changed", true)
        val first = JSONArray().also(snapshot::appendModelTools)
        first.getJSONObject(0).getJSONObject("function").getJSONObject("parameters").put("changedAgain", true)
        val published = JSONArray().also(snapshot::appendModelTools).getJSONObject(0).getJSONObject("function").getJSONObject("parameters")
        assertFalse(published.has("changed"))
        assertFalse(published.has("changedAgain"))
    }

    private fun entry(name: String, schema: JSONObject) = PluginEntry(name, "1.0.0", name, enabled = true, generation = 1, tools = listOf(schema))
}
