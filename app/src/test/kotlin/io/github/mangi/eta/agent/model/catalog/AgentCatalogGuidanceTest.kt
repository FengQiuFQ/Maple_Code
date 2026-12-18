package io.github.mangi.eta.agent.model.catalog

import org.json.JSONArray
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCatalogGuidanceTest {
    private val functions = JSONArray().also { tools ->
        AgentWebToolCatalog.appendTo(tools)
        AgentFileToolCatalog.appendTo(tools)
        AgentTerminalToolCatalog.appendTo(tools)
    }.let { tools ->
        (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function") }
            .associateBy { it.getString("name") }
    }

    @Test
    fun paginationMapsReturnedValuesToDeclaredInputs() {
        fun checkMapping(name: String, input: String, output: String) {
            val function = functions.getValue(name)
            val properties = function.getJSONObject("parameters").getJSONObject("properties")
            assertTrue(name, properties.has(input))
            assertFalse(name, properties.has(output))
            assertTrue(name, "$input=上次返回的 $output" in function.getString("description"))
        }
        checkMapping("fetch_url", "offset_chars", "next_offset_chars")
        checkMapping("read_file", "offset_bytes", "next_offset_bytes")
        checkMapping("list_directory", "offset", "next_offset")
        for (name in listOf("read_file", "list_directory")) checkMapping(name, "expected_revision", "revision")
        for (name in listOf("glob_files", "grep_files")) checkMapping(name, "cursor", "next_cursor")
    }

    @Test
    fun descriptionsDoNotDependOnOtherOptionalTools() {
        val optional = functions.keys + "browser_use"
        for ((name, function) in functions) {
            val words = Regex("[a-zA-Z0-9_]+").findAll(function.getString("description")).map { it.value }
            assertFalse(name, words.any { it != name && it in optional })
        }
    }
}
