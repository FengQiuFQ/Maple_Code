package io.github.mangi.eta.agent.widget

import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.model.AgentWorkGuidance
import io.github.mangi.eta.agent.model.catalog.AgentToolCatalog
import io.github.mangi.eta.agent.model.format.AgentTraceFormatter
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.runtime.AgentRuntimeRunExecutor
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.ui.components.chat.AgentTimelineEntry
import io.github.mangi.eta.ui.components.chat.isWidgetCard
import io.github.mangi.eta.ui.components.chat.toTimelineEntries
import io.github.mangi.eta.ui.model.AgentMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.ToolPreparationUi
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineWidgetIntegrationTest {
    private val arguments = JSONObject().put("title", "曲柄滑槽机构").put("widget_code", InlineWidgetTest.SAMPLE).toString()

    @Test
    fun widgetToolIsOnlyInInteractiveRunCatalogsAndRespectsTheToolSwitch() {
        fun catalog(include: Boolean, enabled: Boolean = true) = AgentRuntimeRunExecutor.buildRunTools(
            mcpTools = JSONArray(), subagentAllowed = false, includeHistoryTool = false,
            includeCharacterMemoryTools = false, includeWidgetTool = include, isToolEnabled = { enabled },
        )
        assertEquals(0, catalog(false).length())
        assertEquals(0, catalog(true, enabled = false).length())
        val function = catalog(true).getJSONObject(0).getJSONObject("function")
        assertEquals(InlineWidget.TOOL_NAME, function.getString("name"))
        val parameters = function.getJSONObject("parameters")
        assertEquals("[\"title\",\"widget_code\"]", parameters.getJSONArray("required").toString())
        assertEquals(InlineWidget.MAX_CODE_CHARS, parameters.getJSONObject("properties").getJSONObject("widget_code").getInt("maxLength"))
    }

    @Test
    fun descriptionTellsTheModelWhenToUseItWithoutBeingAskedAndHowToRecover() {
        val function = InlineWidgetToolCatalog.schema().getJSONObject("function")
        val purpose = function.getString("description")
        val fragment = function.getJSONObject("parameters").getJSONObject("properties").getJSONObject("widget_code").getString("description")
        val description = "$purpose\n$fragment"
        listOf(
            "on your own initiative, without being asked",
            "picture of a physics, math or engineering problem",
            "both ends of each slider and full 360° rotations",
            "data-drag",
            "public HTTPS direct URLs",
            "WIDGET_UNVERIFIED",
            "ok=false",
            "Never paste the widget code into your reply",
        ).forEach { phrase -> assertTrue("missing: $phrase", description.contains(phrase)) }
        assertTrue("Keep each schema description compact", purpose.length <= 1024 && fragment.length <= 1024)
    }

    @Test
    fun widgetToolIsDeclaredDirectlySoTheModelNeverHasToSearchForIt() {
        val full = AgentToolCatalog.build(
            terminalTools = true, browserTools = true, deviceSensitiveReadTools = true, deviceSensitiveActionTools = true,
            skillGitHubDiscovery = true, skillGitHubInstall = true, memoryTools = true,
        ).also { it.put(InlineWidgetToolCatalog.schema()) }
        val projected = AgentToolDiscovery(full).update(full)
        val names = (0 until projected.length()).map { projected.getJSONObject(it).getJSONObject("function").getString("name") }
        assertTrue(AgentToolDiscovery.SEARCH in names)
        assertTrue(InlineWidget.TOOL_NAME in names)
    }

    @Test
    fun workGuidanceAsksForProactiveVisualsOnlyWhenTheToolIsAvailable() {
        val config = AgentModelClient.ModelConfig(baseUrl = "https://example.invalid", apiKey = "", model = "test-model", systemPrompt = "")
        fun guidance(tools: Set<String>, roleplay: Boolean = false) = AgentWorkGuidance.build(
            config = config, tools = tools, rootAvailable = false, roleplay = roleplay, rewriteReply = false, executionContext = null,
        )
        assertTrue(guidance(setOf(InlineWidget.TOOL_NAME)).contains("不必等用户要求"))
        assertFalse(guidance(setOf("web_search")).contains(InlineWidget.TOOL_NAME))
        assertFalse(guidance(setOf(InlineWidget.TOOL_NAME), roleplay = true).contains("不必等用户要求"))
        assertTrue(guidance(setOf(InlineWidget.TOOL_NAME)).contains(InlineWidgetDesign.guidance))
        assertFalse(guidance(setOf("web_search")).contains(InlineWidgetDesign.guidance))
        assertFalse(guidance(setOf(InlineWidget.TOOL_NAME), roleplay = true).contains(InlineWidgetDesign.guidance))
        assertTrue("Keep optional design guidance compact", InlineWidgetDesign.guidance.length <= 1_000)
        assertTrue(InlineWidgetDesign.guidance.contains("not a template"))
        assertTrue(InlineWidgetDesign.guidance.contains("follow explicit user styling"))
    }

    @Test
    fun traceCarriesTheFullSnapshotAndAReadableSummary() {
        val formatter = AgentTraceFormatter()
        val call = AgentModelClient.ToolCall("call-1", InlineWidget.TOOL_NAME, arguments)
        val snapshot = InlineWidgetSnapshot.decode(formatter.displayCommand(call))!!
        assertEquals(InlineWidgetTest.SAMPLE.trim(), snapshot.code)
        assertEquals("交互图示 · 曲柄滑槽机构", formatter.summarizeArguments(call))
        assertNull(formatter.displayCommand(call.copy(argumentsJson = "{}")))
        val shown = AgentModelClient.ToolResult(JSONObject().put("ok", true).put("message", "已显示交互图示").toString())
        assertEquals("已显示交互图示", formatter.summarizeResult(InlineWidget.TOOL_NAME, shown))
    }

    @Test
    fun streamedDemoKeepsItsTimelineSlotUntilTheCardIsShown() {
        var now = 1_000L
        val projector = AgentRunMessageProjector { now }
        val kind = AgentEvent.AssistantBlockKind.TOOL_CALL
        val name = InlineWidget.TOOL_NAME
        var messages = projector.applyEvent("r", AgentEvent.AssistantBlockStart(1, kind, 0, "call", name), emptyList())
        var entries = messages.toTimelineEntries()
        val slot = entries.single().key
        assertTrue(entries.single() is AgentTimelineEntry.Message)
        fun advance(event: AgentEvent): ToolActivityMessageUi {
            now += 1_000L
            messages = projector.applyEvent("r", event, messages)
            entries = messages.toTimelineEntries(entries)
            assertEquals(slot, entries.single().key)
            val row = messages.single() as ToolActivityMessageUi
            assertTrue(row.isWidgetCard())
            return row
        }
        val streaming = advance(AgentEvent.AssistantBlockDelta(1, kind, 0, 25, "{"))
        assertEquals(25L, streaming.preparation!!.receivedChars)
        assertNull(streaming.command)
        val waiting = advance(AgentEvent.AssistantBlockEnd(1, kind, 0, "call", name, contentChars = arguments.length))
        assertEquals(1_000L, waiting.preparation!!.startedAtElapsedMs)
        val command = InlineWidgetSnapshot.initial(arguments)!!.encode()
        val checking = advance(AgentEvent.ToolStarted(1, "call", name, "演示", command))
        assertNull(checking.preparation)
        assertEquals(ToolActivityStatusUi.Running, checking.status)
        val finished = advance(AgentEvent.ToolFinished(1, "call", name, "OK", 0, 0, success = true))
        assertEquals(ToolActivityStatusUi.Success, finished.status)
        assertEquals(command, finished.command)
    }

    @Test
    fun shownWidgetsAreStandaloneCardsWhileFailedAttemptsStayInTheWorkProcess() {
        val command = InlineWidgetSnapshot.initial(arguments)!!.encode()
        fun widget(id: String, status: ToolActivityStatusUi, command: String? = null, preparing: Boolean = false) = ToolActivityMessageUi(
            id = id, toolName = InlineWidget.TOOL_NAME, status = status, argumentsSummary = "交互图示", command = command,
            preparation = if (preparing) ToolPreparationUi(blockIndex = 0, startedAtElapsedMs = 0) else null,
        )
        val preparing = widget("prep", ToolActivityStatusUi.Running, preparing = true)
        val failed = widget("failed", ToolActivityStatusUi.Failed, command)
        val shown = widget("shown", ToolActivityStatusUi.Success, command)
        val restored = widget("restored", ToolActivityStatusUi.Unknown, command)
        val invalid = widget("invalid", ToolActivityStatusUi.Running, command = null)
        assertTrue(preparing.isWidgetCard())
        assertFalse(failed.isWidgetCard())
        assertTrue(shown.isWidgetCard())
        assertFalse("Unknown includes interrupted checks and must not run a widget", restored.isWidgetCard())
        assertFalse(shown.copy(toolName = "other").isWidgetCard())
        assertFalse(invalid.isWidgetCard())

        val entries = listOf(UserMessageUi("u", "这个机构怎么动？"), failed, shown, AgentMessageUi("a", "拖动 φ 看 BC 的速度。"))
            .toTimelineEntries()
        assertEquals(4, entries.size)
        assertTrue(entries[1] is AgentTimelineEntry.WorkProcess)
        assertEquals("failed", (entries[1] as AgentTimelineEntry.WorkProcess).messages.single().id)
        assertEquals("shown", ((entries[2] as AgentTimelineEntry.Message).message).id)
    }
}
