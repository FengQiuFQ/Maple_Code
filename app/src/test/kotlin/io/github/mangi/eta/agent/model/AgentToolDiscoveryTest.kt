package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AgentToolDiscoveryTest {
    @Test
    fun initialProjectionShrinksSchemasAndKeepsCommonOperationsDirect() {
        val full = fullCatalog()
        val projection = AgentToolDiscovery(full).update(full)
        val names = projection.names()
        assertTrue(names.containsAll(setOf("type_text", "observe_screen", "terminal", "terminal_job", "write_file", "tool_search", "tool_invoke")))
        assertFalse(names.contains("replace_text"))
        assertFalse(names.contains("paste_text"))
        assertTrue("full=${full.length()}, projected=${projection.length()}", projection.length() < full.length())
        assertTrue("full=${full.toString().length}, projected=${projection.toString().length}", projection.toString().length < full.toString().length * 0.75)
        println("DYNAMIC_TOOLS full_count=${full.length()} initial_count=${projection.length()} full_bytes=${full.toString().toByteArray().size} initial_bytes=${projection.toString().toByteArray().size}")
    }

    @Test
    fun everyOriginalToolIsDiscoverableWithItsExactSchemaAndInvocable() {
        val full = fullCatalog()
        val discovery = AgentToolDiscovery(full)
        for (index in 0 until full.length()) {
            val function = full.getJSONObject(index).getJSONObject("function")
            val name = function.getString("name")
            val found = JSONObject(discovery.search(JSONObject().put("names", JSONArray().put(name)).toString()).content)
                .getJSONArray("tools").getJSONObject(0)
            assertEquals(name, found.getString("name"))
            assertEquals(function.getJSONObject("parameters").toString(), found.getJSONObject("parameters").toString())
            val call = AgentModelClient.ToolCall("id", "tool_invoke", JSONObject()
                .put("name", name).put("arguments", JSONObject().put("nested", JSONObject().put("text", "你好\n\""))).toString(), 4)
            val resolved = discovery.resolve(call)
            assertEquals(name, resolved.name)
            assertEquals(call.id, resolved.id)
            assertEquals(call.round, resolved.round)
            assertEquals("你好\n\"", JSONObject(resolved.argumentsJson).getJSONObject("nested").getString("text"))
        }
    }

    @Test
    fun searchesDoNotChangeNativeDeclarationsAndCanPageThroughTheEntireCatalog() {
        val full = fullCatalog()
        val discovery = AgentToolDiscovery(full)
        val before = discovery.update(full).toString()
        val seen = linkedSetOf<String>()
        var offset = 0
        do {
            val page = JSONObject(discovery.search("""{"offset":$offset,"limit":3}""").content)
            page.getJSONArray("tools").names().forEach { assertTrue(seen.add(it)) }
            offset = page.optInt("next_offset", -1)
        } while (offset >= 0)
        assertEquals(full.names(), seen)
        assertEquals(before, discovery.update(full).toString())
    }

    @Test
    fun disabledAndFilteredToolsAreNotDiscoverableOrInvocable() {
        val full = AgentToolCatalog.build(true, true, disabledTools = setOf("paste_text", "terminal"))
        val discovery = AgentToolDiscovery(full)
        assertFalse("paste_text" in discovery.executionNames())
        val page = JSONObject(discovery.search("""{"names":["paste_text","terminal"]}""").content)
        assertEquals(0, page.getJSONArray("tools").length())
        for (name in listOf("paste_text", "terminal", "tool_invoke", "tool_search", "missing")) {
            assertThrows(IllegalArgumentException::class.java) {
                discovery.resolve(AgentModelClient.ToolCall("id", "tool_invoke", """{"name":"$name","arguments":{}}"""))
            }
        }
    }

    @Test
    fun disabledPhoneControlStaysAbsentDespiteTaskAndHistoryReferences() {
        val tools = AgentToolCatalog.build(
            terminalTools = true,
            browserTools = true,
            capabilities = AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = false),
        )
        val history = listOf(AgentModelClient.ConversationMessage("assistant", toolCallsJson =
            """[{"function":{"name":"paste_text","arguments":"{}"}}]"""))
        val discovery = AgentToolDiscovery(tools, history, "observe_screen tap paste_text")
        assertFalse(discovery.executionNames().any(AgentToolRequirements::requiresGuiControl))
        assertTrue("release_gui" in discovery.executionNames())
        assertTrue("terminal" in discovery.executionNames())
        val result = JSONObject(discovery.search("""{"names":["observe_screen","tap","paste_text"]}""").content)
        assertEquals(0, result.getJSONArray("tools").length())
        assertThrows(IllegalArgumentException::class.java) {
            discovery.resolve(AgentModelClient.ToolCall("id", "tool_invoke", """{"name":"paste_text","arguments":{}}"""))
        }
    }

    @Test
    fun historicalCallsKeepTheirOriginalFunctionDirectWithoutLoadingOtherTools() {
        val full = fullCatalog()
        val history = listOf(AgentModelClient.ConversationMessage("assistant", toolCallsJson =
            """[{"function":{"name":"tool_invoke","arguments":"{\"name\":\"paste_text\",\"arguments\":{\"text\":\"hello\"}}"}}]"""))
        val names = AgentToolDiscovery(full, history).update(full).names()
        assertTrue("paste_text" in names)
        assertFalse("replace_text" in names)
    }

    @Test
    fun explicitlyNamedToolsAreDirectInTheFirstRequestWithoutRestoringTheEntireCatalog() {
        val full = fullCatalog()
        val names = AgentToolDiscovery(full, task = "使用 paste_text 粘贴，再用 get_clipboard 核对。read_private_data 不是工具。")
            .update(full).names()
        assertTrue(names.containsAll(setOf("paste_text", "get_clipboard")))
        assertFalse("replace_text" in names)
        assertFalse("read_private_data" in names)
    }

    @Test
    fun onlyRealDistinctExtensionsUseTheDirectNameBudget() {
        val tools = fullCatalog()
        val noise = (1..12).joinToString(" ") { "unknown_$it read_file" }
        val names = AgentToolDiscovery(tools, task = "$noise 用swipe，再wait 并用 paste_text。")
            .update(tools).names()
        assertTrue(names.containsAll(setOf("swipe", "wait", "paste_text")))
        assertFalse("replace_text" in names)
    }

    @Test
    fun mcpAndCustomSchemasStayUntouchedAndTaskGuidanceIsReturnedOnlyOnSearch() {
        val schema = JSONObject("""{"type":"object","properties":{"payload":{"anyOf":[{"type":"string"},{"type":"object"}]}}}""")
        val full = JSONArray().put(AgentToolSchema.function("mcp_fixture", "Analyze fixture", schema))
        var guidanceCalls = 0
        val discovery = AgentToolDiscovery(full) { names -> guidanceCalls++; "Selected ${names.single()}" }
        assertEquals(0, guidanceCalls)
        assertFalse("mcp_fixture" in discovery.update(full).names())
        val found = JSONObject(discovery.search("""{"category":"mcp"}""").content)
        assertEquals(schema.toString(), found.getJSONArray("tools").getJSONObject(0).getJSONObject("parameters").toString())
        assertEquals("Selected mcp_fixture", found.getString("usage_guidance"))
        assertEquals(1, guidanceCalls)
    }

    @Test
    fun existingReaDiscoveryIsDirectInsteadOfAddingAnExtraSearchLayer() {
        val tools = JSONArray().put(AgentToolSchema.function("rea_search_tools", "search", JSONObject().put("type", "object")))
            .put(AgentToolSchema.function("rea_call_tool", "call", JSONObject().put("type", "object")))
        assertTrue(AgentToolDiscovery(tools).update(tools).names().containsAll(setOf("rea_search_tools", "rea_call_tool")))
    }

    @Test
    fun coreOnlyAndEmptyCatalogsDoNotAddDiscoveryOverhead() {
        val tools = JSONArray().put(AgentToolSchema.function("read_file", "read", JSONObject().put("type", "object")))
        val discovery = AgentToolDiscovery(tools)
        assertEquals(setOf("read_file"), discovery.update(tools).names())
        assertEquals(setOf("read_file"), discovery.executionNames())
        val empty = AgentToolDiscovery(JSONArray())
        assertTrue(empty.executionNames().isEmpty())
    }

    @Test
    fun unchangedCatalogReusesTheProjectionAcrossRounds() {
        val full = fullCatalog()
        val discovery = AgentToolDiscovery(full)
        val first = discovery.update(full)
        repeat(10_000) { assertSame(first, discovery.update(full)) }
    }

    @Test
    fun oldHistoryDoesNotRepopulateTheWholeCatalog() {
        val history = (1..100).map { index -> AgentModelClient.ConversationMessage("assistant", toolCallsJson =
            """[{"function":{"name":"extension_$index","arguments":"{}"}}]""") }
        val tools = JSONArray((1..100).map { AgentToolSchema.function("extension_$it", "fixture", JSONObject().put("type", "object")) })
        val projected = AgentToolDiscovery(tools, history).update(tools).names()
        assertFalse("extension_1" in projected)
        assertTrue("extension_100" in projected)
        assertTrue(projected.size <= 10)
    }

    @Test
    fun englishAndChineseSearchCanFindLocalizedTools() {
        val discovery = AgentToolDiscovery(fullCatalog())
        val english = JSONObject(discovery.search("""{"query":"turn on flashlight"}""").content).getJSONArray("tools").names()
        assertTrue("set_flashlight" in english)
        val noisy = JSONObject(discovery.search("""{"query":"please turn the flashlight on","limit":2}""").content).getJSONArray("tools").names()
        assertEquals(setOf("get_flashlight", "set_flashlight"), noisy)
        val chinese = JSONObject(discovery.search("""{"category":"phone","query":"输入"}""").content).getJSONArray("tools").names()
        assertTrue(chinese.any { it in setOf("type_text", "input_text", "replace_text", "paste_text") })
    }

    @Test
    fun explicitToolAtEndOfLongDraftKeepsItsSchemaAndRespectsTheAvailableSet() {
        val full = fullCatalog()
        val text = "long draft ".repeat(2_000) + "[tool:stat_file] [tool:missing_tool]"
        val visible = AgentToolDiscovery(full, task = text).update(full).names()
        assertTrue("stat_file" in visible)
        assertFalse("missing_tool" in visible)
    }

    private fun fullCatalog() = AgentToolCatalog.build(
        terminalTools = true, browserTools = true, deviceSensitiveReadTools = true, deviceSensitiveActionTools = true,
        skillGitHubDiscovery = true, skillGitHubInstall = true, memoryTools = true,
    )

    private fun JSONArray.names(): Set<String> = (0 until length()).mapTo(linkedSetOf()) {
        getJSONObject(it).optJSONObject("function")?.getString("name") ?: getJSONObject(it).getString("name")
    }
}
