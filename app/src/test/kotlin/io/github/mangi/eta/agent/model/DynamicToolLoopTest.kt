package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.model.provider.*
import io.github.mangi.eta.agent.model.provider.gemini.GeminiEphemeralState
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.runtime.AgentRunCancelledException
import io.github.mangi.eta.agent.runtime.ipc.AgentEvent
import io.github.mangi.eta.agent.model.format.AgentFileWriteProgress
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillGroup
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.widget.InlineWidget
import io.github.mangi.eta.agent.widget.InlineWidgetCheck
import io.github.mangi.eta.agent.widget.InlineWidgetIssue
import io.github.mangi.eta.agent.widget.InlineWidgetSnapshot
import io.github.mangi.eta.agent.widget.InlineWidgetToolCatalog
import io.github.mangi.eta.agent.widget.InlineWidgetToolExecutor
import io.github.mangi.eta.ui.components.chat.isWidgetCard
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.ui.model.AgentChatMessageUi
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.state.AgentRunMessageProjector
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DynamicToolLoopTest {
    @Test
    fun widgetFailureThenCorrectionReturnsOneCardAndPreservesTheToolProtocol() {
        for (type in listOf(ProviderTypes.OPENAI_COMPATIBLE, ProviderTypes.ANTHROPIC, ProviderTypes.GEMINI)) {
            val projector = AgentRunMessageProjector { 1_000L }
            var ui = emptyList<AgentChatMessageUi>()
            val good = """<img alt="轨迹" src="https://example.com/plot.png"><input type="range">"""
            val executor = InlineWidgetToolExecutor(verifier = { code, _ ->
                if (code == good) InlineWidgetCheck(InlineWidgetCheck.Status.PASSED, heightCssPx = 240)
                else InlineWidgetCheck(InlineWidgetCheck.Status.FAILED, errors = listOf(InlineWidgetIssue("Infinity", 2)))
            })
            fun widget(id: String, code: String) = signed(call(id, InlineWidget.TOOL_NAME,
                JSONObject().put("title", "轨迹").put("widget_code", code).toString()), type)
            val provider = Provider { index, request ->
                assertTrue(request.tools.toString().contains("\"name\":\"show_widget\""))
                if (index == 0) {
                    widget("attempt", "<p>bad</p>")
                } else {
                    val last = request.messages.getJSONObject(request.messages.length() - 1)
                    assertEquals("tool", last.getString("role"))
                    val feedback = JSONObject(last.getString("content"))
                    if (index == 1) {
                        assertEquals("attempt", last.getString("tool_call_id"))
                        assertFalse(feedback.getBoolean("ok"))
                        assertEquals(2, feedback.getJSONArray("errors").getJSONObject(0).getInt("line"))
                        assertTrue(ui.filterIsInstance<ToolActivityMessageUi>().none { it.isWidgetCard() })
                        widget("corrected", good)
                    } else {
                        assertEquals("corrected", last.getString("tool_call_id"))
                        assertTrue(feedback.getBoolean("ok"))
                        assertFalse(feedback.getJSONObject("external_media").getBoolean("checked"))
                        reply()
                    }
                }
            }
            val result = AgentModelClient.complete(
                config().copy(providerType = type), "用交互图解释轨迹", provider = provider,
                additionalTools = JSONArray().put(InlineWidgetToolCatalog.schema()),
                toolExecutor = AgentModelClient.ToolExecutor(executor::execute),
                onEvent = { ui = projector.applyEvent("widget", it, ui) },
            )
            assertEquals("完成", result.content)
            assertEquals(3, provider.count)
            val shown = ui.filterIsInstance<ToolActivityMessageUi>().single { it.isWidgetCard() }
            assertEquals(good, InlineWidgetSnapshot.decode(shown.command)?.code)
        }
    }

    @Test
    fun discoveredCallsKeepProtocolNamesSignaturesAndRealExecutionNamesAcrossProviders() {
        for (providerType in listOf(ProviderTypes.OPENAI_COMPATIBLE, ProviderTypes.ANTHROPIC, ProviderTypes.GEMINI)) {
            val declarations = mutableListOf<String>()
            val prefixes = mutableListOf<String>()
            val events = mutableListOf<AgentEvent>()
            val calls = mutableListOf<AgentModelClient.ToolCall>()
            val invokeArgs = """{"name":"replace_text","arguments":{"text":"你好","index":2,"observation_id":"obs"}}"""
            val provider = Provider { index, request ->
                declarations += request.tools.toString()
                prefixes += request.messages.getJSONObject(0).toString()
                when (index) {
                    0 -> {
                        assertFalse(request.tools.toString().contains("\"name\":\"replace_text\""))
                        signed(call("search", "tool_search", """{"names":["replace_text"]}"""), providerType)
                    }
                    1 -> {
                        val result = (0 until request.messages.length()).map { request.messages.getJSONObject(it) }
                            .first { it.optString("role") == "tool" && it.optString("tool_call_id") == "search" }
                        assertTrue(JSONObject(result.getString("content")).getJSONArray("tools").getJSONObject(0).has("parameters"))
                        signed(call("invoke", "tool_invoke", invokeArgs), providerType)
                    }
                    else -> {
                        val assistant = (0 until request.messages.length()).map { request.messages.getJSONObject(it) }
                            .first { it.optJSONArray("tool_calls")?.optJSONObject(0)?.optString("id") == "invoke" }
                        val function = assistant.getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function")
                        assertEquals("tool_invoke", function.getString("name"))
                        assertEquals(invokeArgs, function.getString("arguments"))
                        reply()
                    }
                }
            }
            val result = AgentModelClient.complete(config().copy(providerType = providerType), "输入你好", provider = provider,
                toolExecutor = AgentModelClient.ToolExecutor { calls += it; AgentModelClient.ToolResult("""{"ok":true,"unchanged":"result"}""") },
                onEvent = { events += it })
            assertEquals("完成", result.content)
            assertEquals(3, provider.count)
            assertEquals(1, calls.size)
            assertEquals("replace_text", calls.single().name)
            assertEquals("invoke", calls.single().id)
            assertEquals("你好", JSONObject(calls.single().argumentsJson).getString("text"))
            assertEquals(1, declarations.distinct().size)
            assertEquals(1, prefixes.distinct().size)
            assertTrue(events.filterIsInstance<AgentEvent.ToolStarted>().any { it.name == "replace_text" })
            assertFalse(events.filterIsInstance<AgentEvent.ToolStarted>().any { it.name == "tool_invoke" })
        }
    }

    @Test
    fun coreFileAndPhoneCallsNeedNoDiscoveryRoundAndKeepOriginalArguments() {
        val executed = mutableListOf<AgentModelClient.ToolCall>()
        val args = """{ "text" : "hello", "mode" : "append" }"""
        val provider = Provider { index, _ -> if (index == 0) call("input", "type_text", args) else reply() }
        AgentModelClient.complete(config(), "输入 hello", provider = provider,
            toolExecutor = AgentModelClient.ToolExecutor { executed += it; AgentModelClient.ToolResult("ok") })
        assertEquals(2, provider.count)
        assertEquals(args, executed.single().argumentsJson)
    }

    @Test
    fun unknownOrUnavailableTargetsNeverReachOriginalExecutor() {
        for (name in listOf("tool_invoke", "terminal", "unknown")) {
            val provider = Provider { index, request ->
                if (index == 0) call("bad", "tool_invoke", """{"name":"$name","arguments":{}}""") else {
                    assertTrue(request.messages.toString().contains("INVALID_TOOL_ARGUMENTS"))
                    reply()
                }
            }
            AgentModelClient.complete(config(), "测试", provider = provider,
                toolExecutor = AgentModelClient.ToolExecutor { error("Unavailable tool executed") })
        }
    }

    @Test
    fun callerFilteredToolsStayUnavailableThroughTheGenericEntry() {
        val provider = Provider { index, request ->
            if (index == 0) call("bad", "tool_invoke", """{"name":"write_file","arguments":{"path":"x","content":"x"}}""")
            else {
                assertTrue(request.messages.toString().contains("INVALID_TOOL_ARGUMENTS"))
                reply()
            }
        }
        AgentModelClient.complete(config(), "只读", provider = provider,
            toolFilter = { tools -> JSONArray((0 until tools.length()).map(tools::getJSONObject)
                .filter { it.getJSONObject("function").getString("name") == "read_file" }) },
            toolExecutor = AgentModelClient.ToolExecutor { error("Filtered writer executed") })
    }

    @Test
    fun tightenedFilterAffectsSearchAndExecutionWithoutChangingTheRequestPrefix() {
        var restricted = false
        var prefix = ""
        val provider = Provider { index, request -> when (index) {
            0 -> {
                prefix = request.tools.toString()
                restricted = true
                call("first", "get_current_context", "{}")
            }
            1 -> {
                assertEquals(prefix, request.tools.toString())
                call("search", "tool_search", """{"names":["paste_text","mcp_fixture"]}""")
            }
            2 -> {
                val result = JSONObject(request.messages.getJSONObject(request.messages.length() - 1).getString("content"))
                assertEquals("paste_text", result.getJSONArray("unavailable_names").getString(0))
                assertEquals(1, result.getInt("total"))
                assertEquals("mcp_fixture", result.getJSONArray("tools").getJSONObject(0).getString("name"))
                call("blocked", "tool_invoke", """{"name":"paste_text","arguments":{"text":"x"}}""")
            }
            else -> {
                assertTrue(request.messages.toString().contains("TOOL_NOT_AVAILABLE"))
                reply()
            }
        } }
        val executed = mutableListOf<String>()
        AgentModelClient.complete(config(), "测试", provider = provider,
            additionalTools = JSONArray().put(AgentToolSchema.function("mcp_fixture", "fixture", JSONObject().put("type", "object"))),
            toolFilter = { tools -> if (!restricted) tools else JSONArray((0 until tools.length()).map(tools::getJSONObject)
                .filterNot { it.getJSONObject("function").getString("name") == "paste_text" }) },
            toolExecutor = AgentModelClient.ToolExecutor { executed += it.name; AgentModelClient.ToolResult("ok") })
        assertEquals(listOf("get_current_context"), executed)
    }

    @Test
    fun goalProgressUsesRealToolsAndDoesNotCountCatalogQueriesAsWork() {
        var reported = emptyList<String>()
        val provider = Provider { index, _ -> when (index) {
            0 -> call("search", "tool_search", """{"names":["get_current_context"]}""")
            1 -> call("invoke", "tool_invoke", """{"name":"get_current_context","arguments":{}}""")
            else -> reply()
        } }
        AgentModelClient.complete(config(), "查询", provider = provider,
            toolExecutor = AgentModelClient.ToolExecutor { AgentModelClient.ToolResult("ok") },
            goalContinuation = object : AgentGoalContinuation {
                override fun next(turnToolNames: List<String>): AgentGoalContinuationStep? {
                    reported = turnToolNames
                    return null
                }
            })
        assertEquals(listOf("get_current_context"), reported)
    }

    @Test
    fun cancellationBeforeACompleteInvocationNeverExecutesIt() {
        val controller = AgentRunController()
        val provider = Provider { _, _ ->
            controller.cancel()
            call("cancelled", "tool_invoke", """{"name":"type_text","arguments":{"text":"hello"}}""")
        }
        val failure = assertThrows(AgentModelExecutionException::class.java) {
            AgentModelClient.complete(config(), "输入", provider = provider, runController = controller,
                toolExecutor = AgentModelClient.ToolExecutor { error("Cancelled invocation executed") })
        }
        assertTrue(failure.cause is AgentRunCancelledException)
    }

    @Test
    fun completedInvocationIsNotRepeatedWhenTheFollowingModelRequestIsRetried() {
        var attempts = 0
        var executions = 0
        val provider = Provider { index, _ -> when (index) {
            0 -> call("once", "tool_invoke", """{"name":"type_text","arguments":{"text":"hello"}}""")
            1 -> throw AgentModelFailure("FIXTURE_RETRY", true, "retry fixture")
            else -> reply()
        } }
        val full = io.github.mangi.eta.agent.model.catalog.AgentToolCatalog.build(false, false)
        val discovery = AgentToolDiscovery(full)
        AgentLoop(config(), JSONArray().put(JSONObject().put("role", "user").put("content", "输入")),
            discovery.update(full), provider,
            AgentModelClient.ToolExecutor { executions++; AgentModelClient.ToolResult("ok") },
            AgentRunController(), io.github.mangi.eta.agent.model.format.AgentTraceFormatter(), {},
            executionToolNames = discovery::executionNames, resolveToolCall = discovery::resolve,
            modelRetry = AgentModelRetry { _, _ -> attempts++ },
        ).run()
        assertEquals(1, executions)
        assertEquals(1, attempts)
        assertEquals(3, provider.count)
    }

    @Test
    fun wrappedWriteProgressAndNameReachTheExistingUiBeforeExecution() {
        var requests = 0
        var executions = 0
        var visible = emptyList<AgentChatMessageUi>()
        val projector = AgentRunMessageProjector { 1_000L }
        val args = """{"name":"write_file","arguments":{"path":"/index.html","content":"one\ntwo\n"}}"""
        val provider = object : AgentProviderClient {
            override val id = "wrapped-stream"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, true)
            override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse {
                if (requests++ > 0) return ProviderResponse(reply())
                onEvent(ProviderEvent.BlockStart(AssistantBlockKind.TOOL_CALL, 0, "writer", "tool_invoke"))
                args.forEach { onEvent(ProviderEvent.BlockDelta(AssistantBlockKind.TOOL_CALL, 0, it.toString())) }
                fun assertProgress() {
                    val item = visible.filterIsInstance<ToolActivityMessageUi>().single()
                    assertEquals("write_file", item.toolName)
                    assertEquals(AgentFileWriteProgress("/index.html", 2, 0), item.writeProgress)
                    assertEquals(args.length.toLong(), item.preparation!!.receivedChars)
                    assertEquals(0, executions)
                }
                assertProgress()
                onEvent(ProviderEvent.BlockEnd(AssistantBlockKind.TOOL_CALL, 0, "writer", "tool_invoke", args))
                assertProgress()
                return ProviderResponse(call("writer", "tool_invoke", args))
            }
        }
        AgentModelClient.complete(config().copy(terminalTools = true), "写文件", provider = provider,
            toolExecutor = AgentModelClient.ToolExecutor {
                assertEquals("write_file", it.name)
                executions++
                AgentModelClient.ToolResult("""{"ok":true}""")
            }, onEvent = { visible = projector.applyEvent("stream", it, visible) })
        assertEquals(1, executions)
        assertEquals(2, requests)
    }

    @Test(timeout = 10_000)
    fun indirectSubagentsStillExecuteTogetherNotSequentially() {
        val arrivals = CountDownLatch(2)
        val executed = AtomicInteger()
        val provider = Provider { index, _ ->
            if (index == 0) JSONObject().put("role", "assistant").put("finish_reason", "tool_calls").put("tool_calls", JSONArray()
                .put(toolCall("a", "tool_invoke", """{"name":"subagent","arguments":{"prompt":"a"}}"""))
                .put(toolCall("b", "subagent", """{"prompt":"b"}"""))) else reply()
        }
        AgentModelClient.complete(config(), "并行", provider = provider,
            additionalTools = JSONArray().put(AgentToolSchema.function("subagent", "fixture", JSONObject().put("type", "object"))),
            toolExecutor = AgentModelClient.ToolExecutor {
                assertEquals("subagent", it.name)
                arrivals.countDown()
                check(arrivals.await(3, TimeUnit.SECONDS)) { "Subagents became sequential" }
                executed.incrementAndGet()
                AgentModelClient.ToolResult("ok")
            })
        assertEquals(2, executed.get())
    }

    @Test
    fun compactSkillIndexDoesNotInjectUnrelatedNamesOrBodies() {
        val skill = SkillIndexEntry("android-analysis", "Android analysis", "very-specific-unused-description", rootPath = "/skills/a",
            skillFilePath = "/skills/a/SKILL.md", hasScripts = true, hasReferences = false, hasAssets = false, hasEvals = false)
        val provider = Provider { _, request ->
            val text = request.messages.toString()
            assertTrue(text.contains("mobile"))
            assertFalse(text.contains("very-specific-unused-description"))
            assertFalse(text.contains("android-analysis"))
            assertTrue(text.contains("skills_list"))
            reply()
        }
        AgentModelClient.complete(config(), "你好", provider = provider, memoryContext = AgentMemoryContext.DISABLED,
            skillContext = SkillContext(listOf(skill), listOf(SkillGroup("mobile", "手机", listOf(skill.id)))),
            toolExecutor = AgentModelClient.ToolExecutor { error("No tool needed for chat") })
    }

    @Test
    fun compactPromptMeasurablyReducesBackgroundWithoutChangingUserPrompt() {
        val skills = (1..60).map { SkillIndexEntry("skill-$it", "skill-$it", "Unrelated skill description ".repeat(8),
            rootPath = "/skills/$it", skillFilePath = "/skills/$it/SKILL.md", hasScripts = true, hasReferences = true, hasAssets = true, hasEvals = false) }
        fun prompt(dynamic: Boolean) = AgentPromptBuilder.buildSystemMessages(
            config = config().copy(terminalTools = true, browserTools = true),
            skillContext = SkillContext(skills), memoryContext = AgentMemoryContext.DISABLED, rootAvailable = false,
            toolNames = setOf("observe_screen", "type_text", "terminal", "read_file", "write_file", "web_search", "skills_list", "skills_read"),
            dynamicTools = dynamic,
        ).toString()
        val before = prompt(false).toByteArray().size
        val after = prompt(true).toByteArray().size
        assertTrue("before=$before after=$after", after < before / 2)
        println("DYNAMIC_PROMPT before_bytes=$before after_bytes=$after skills=60")
    }

    private class Provider(val response: (Int, ProviderRequest) -> JSONObject) : AgentProviderClient {
        override val id = "dynamic-fixture"
        override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, true)
        var count = 0
        override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse =
            ProviderResponse(response(count++, request))
    }

    private fun config() = AgentModelClient.ModelConfig(baseUrl = "https://fixture.invalid/v1", apiKey = "fixture", model = "fixture", systemPrompt = "", browserTools = false)
    private fun reply() = JSONObject().put("role", "assistant").put("content", "完成").put("finish_reason", "stop")
    private fun toolCall(id: String, name: String, args: String) = JSONObject().put("id", id).put("type", "function")
        .put("function", JSONObject().put("name", name).put("arguments", args))
    private fun call(id: String, name: String, args: String) = JSONObject().put("role", "assistant").put("finish_reason", "tool_calls")
        .put("tool_calls", JSONArray().put(toolCall(id, name, args)))
    private fun signed(message: JSONObject, providerType: String): JSONObject = message.also {
        val tool = message.getJSONArray("tool_calls").getJSONObject(0)
        val function = tool.getJSONObject("function")
        val id = tool.getString("id")
        val name = function.getString("name")
        val input = JSONObject(function.getString("arguments"))
        if (providerType == ProviderTypes.ANTHROPIC) AnthropicEphemeralState.attachContentBlocks(message, JSONArray()
            .put(JSONObject().put("type", "thinking").put("thinking", "").put("signature", "fixture-signature"))
            .put(JSONObject().put("type", "tool_use").put("id", id).put("name", name).put("input", input)))
        if (providerType == ProviderTypes.GEMINI) GeminiEphemeralState.attachSteps(message, JSONArray()
            .put(JSONObject().put("type", "function_call").put("name", name).put("args", input).put("id", id).put("thought_signature", "fixture-signature")))
    }
}
