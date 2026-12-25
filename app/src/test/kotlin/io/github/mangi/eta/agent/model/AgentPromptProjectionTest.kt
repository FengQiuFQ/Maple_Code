package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentModelExecutionException
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.plugin.PluginEntry
import io.github.mangi.eta.agent.plugin.PluginModelRoute
import io.github.mangi.eta.agent.plugin.PluginRunContext
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.skill.ResolvedSkillContext
import io.github.mangi.eta.agent.skill.SkillReferenceProjection
import io.github.mangi.eta.agent.subagent.SubagentProfile
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderTypes
import io.github.mangi.eta.data.model.ReasoningEffort
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPromptProjectionTest {
    @Test
    fun pluginModelSelectionUsesTheActualConfigAndRecordsResponsesWithoutUsageEvents() {
        for (effort in listOf(null, ReasoningEffort.XHIGH)) {
            val plugin = PluginEntry("route-prompt", "1", "Route", enabled = true, generation = 4, registeredPrompts = 1)
            val selected = config.copy(providerId = "selected-provider", providerName = "PRIVATE-PROVIDER-NAME",
                model = "selected-model", reasoningEffort = effort, thinkingEnabled = true,
                baseUrl = "https://private-endpoint.invalid/v1", apiKey = "PRIVATE-API-KEY", systemPrompt = "PRIVATE-HOST-PROMPT",
                extraBodyJson = """{"private":"PRIVATE-EXTRA-BODY"}""")
            val route = PluginModelRoute(selected.providerId, selected.model, effort?.wireValue)
            val records = mutableListOf<Triple<PluginEntry, String, PluginModelRoute>>()
            val events = mutableListOf<String>()
            val context = PluginRunContext("session-route", { listOf(plugin) }, { _, op, params ->
                events += "prompts"
                assertEquals("prompts", op)
                assertEquals(setOf("scope", "toolStep", "modelSelection"), params.keys().asSequence().toSet())
                val selection = params.getJSONObject("modelSelection")
                assertEquals(setOf("provider", "model") + if (effort == null) emptySet() else setOf("reasoningEffort"),
                    selection.keys().asSequence().toSet())
                assertEquals(selected.providerId, selection.getString("provider"))
                assertEquals(selected.model, selection.getString("model"))
                if (effort != null) assertEquals(effort.wireValue, selection.getString("reasoningEffort"))
                assertEquals("session-route", params.getJSONObject("scope").getString("sessionId"))
                assertEquals("run-route", params.getJSONObject("scope").getString("turnId"))
                assertFalse(params.toString().contains("PRIVATE-"))
                assertFalse(params.toString().contains("private-endpoint"))
                JSONObject("""{"sections":[{"name":"route","order":0,"text":"ROUTE-GUIDANCE"}]}""")
            }, { _, op -> error(op) }, runId = "run-route", recordResponse = { owner, session, actual ->
                events += "record"
                records += Triple(owner, session, actual)
            })
            val provider = CapturingProvider {
                assertTrue(records.isEmpty())
                events += "provider"
            }

            AgentModelClient.complete(selected, "PRIVATE-USER-PROMPT", { error("No tool call") },
                provider = provider, pluginContext = context, sessionId = "session-route")

            assertEquals(listOf("prompts", "provider", "record"), events)
            assertEquals(listOf(Triple(plugin, "session-route", route)), records)
            assertTrue(provider.requests.single().messages.toString().contains("ROUTE-GUIDANCE"))
        }
    }

    @Test
    fun pluginResponseIsNotRecordedWhenTheProviderRequestFails() {
        val plugin = PluginEntry("route-prompt", "1", "Route", enabled = true, generation = 4, registeredPrompts = 1)
        var queries = 0
        val records = mutableListOf<PluginModelRoute>()
        val context = PluginRunContext("session-failed", { listOf(plugin) }, { _, _, _ ->
            queries++
            JSONObject()
        }, { _, op -> error(op) }, recordResponse = { _, _, route -> records += route })
        val provider = CapturingProvider { error("provider-failure") }

        assertThrows(AgentModelExecutionException::class.java) {
            AgentModelClient.complete(config.copy(providerId = "selected-provider"), "fixture", { error("No tool call") },
                provider = provider, pluginContext = context)
        }

        assertEquals(1, queries)
        assertEquals(1, provider.requests.size)
        assertTrue(records.isEmpty())
    }

    @Test
    fun missingProviderOrModelNeverSharesOrRecordsARoute() {
        val plugin = PluginEntry("route-prompt", "1", "Route", enabled = true, generation = 4, registeredPrompts = 1)
        for (selected in listOf(config, config.copy(providerId = " \t "), config.copy(providerId = "selected-provider", model = " "))) {
            var queries = 0
            val records = mutableListOf<PluginModelRoute>()
            val context = PluginRunContext("session-empty", { listOf(plugin) }, { _, _, params ->
                queries++
                assertEquals(setOf("scope", "toolStep"), params.keys().asSequence().toSet())
                JSONObject()
            }, { _, op -> error(op) }, recordResponse = { _, _, route -> records += route })
            val provider = CapturingProvider()
            val complete = {
                AgentModelClient.complete(selected, "fixture", { error("No tool call") }, provider = provider, pluginContext = context)
            }

            if (selected.model.isBlank()) {
                assertThrows(IllegalArgumentException::class.java) { complete() }
                assertEquals(0, queries)
                assertTrue(provider.requests.isEmpty())
            } else {
                complete()
                assertEquals(1, queries)
                assertEquals(1, provider.requests.size)
            }
            assertTrue(records.isEmpty())
        }
    }

    @Test
    fun pluginGuidanceReachesProviderRequestsOnlyAndIsRevokedBeforeToolContinuation() {
        val plugin = io.github.mangi.eta.agent.plugin.PluginEntry("session-prompt", "1", "Session",
            enabled = true, generation = 4, registeredPrompts = 1)
        var live = plugin
        var queries = 0
        val context = io.github.mangi.eta.agent.plugin.PluginRunContext("session-A", { listOf(live) }, { _, op, input ->
            queries++
            assertEquals("prompts", op)
            assertEquals(setOf("scope", "toolStep"), input.keys().asSequence().toSet())
            assertEquals("session-A", input.getJSONObject("scope").getString("sessionId"))
            assertEquals("run-A", input.getJSONObject("scope").getString("turnId"))
            assertEquals(0, input.getInt("toolStep"))
            JSONObject("""{"sections":[{"name":"custom","order":1,"text":"PLUGIN-GUIDANCE"}],
                "context":[{"name":"runtime","order":100,"text":"PLUGIN-CONTEXT"}],
                "user":[{"name":"style","order":1,"text":"PLUGIN-STYLE"}]}""")
        }, { _, op -> error(op) }, runId = "run-A")
        val provider = CapturingProvider(firstCall = "get_current_context") {
            if (it == 1) live = plugin.copy(disabledSurfaces = setOf("systemPrompt"))
        }
        val result = AgentModelClient.complete(config.copy(systemPrompt = "HOST-INSTRUCTIONS"), "Plain input",
            { AgentModelClient.ToolResult("{}") }, provider = provider, pluginContext = context)
        assertEquals(2, provider.requests.size)
        assertEquals(1, queries)
        provider.requests.forEachIndexed { i, request ->
            val chat = io.github.mangi.eta.agent.model.provider.openai.OpenAiRequestMessages.forChatCompletions(request.messages)
            val responses = io.github.mangi.eta.agent.model.provider.openai.ResponsesRequestBuilder.build(
                request.config, request.messages, request.tools,
            )
            for (instructions in listOf(chat.getJSONObject(0).getString("content"), responses.getString("instructions"))) {
                assertTrue(instructions.contains("HOST-INSTRUCTIONS"))
                assertEquals(i == 0, instructions.contains("PLUGIN-GUIDANCE"))
                assertEquals(i == 0, instructions.contains("PLUGIN-CONTEXT"))
                assertFalse(instructions.contains("PLUGIN-STYLE"))
            }
            if (i == 0) {
                assertEquals("user", chat.getJSONObject(1).getString("role"))
                assertTrue(chat.getJSONObject(1).getString("content").contains("PLUGIN-STYLE"))
            }
            assertEquals("Plain input", chat.getJSONObject(if (i == 0) 2 else 1).getString("content"))
            assertEquals(i == 0, responses.getJSONArray("input").toString().contains("PLUGIN-STYLE"))
            assertFalse(responses.getJSONArray("input").toString().contains("PLUGIN-GUIDANCE"))
        }
        assertFalse(result.transcript.toString().contains("PLUGIN-GUIDANCE"))
        assertFalse(result.transcript.toString().contains("PLUGIN-STYLE"))
    }

    @Test
    fun typedSlashSkillUsesTheExactInstalledSkillBodyWithoutASettingsVisit() {
        val entry = SkillIndexEntry(id = "exact-id", name = "PrettySkill", description = "", rootPath = "", skillFilePath = "",
            hasScripts = false, hasReferences = false, hasAssets = false, hasEvals = false)
        val skills = SkillContext(listOf(entry))
        for (prompt in listOf("请使用 /exact-id", "/skill:exact-id", "/PrettySkill")) {
            var reads = 0
            val reference = SkillReferenceProjection(skills) {
                reads++
                ResolvedSkillContext(it.id, emptyMap(), bodyMarkdown = "ACTUAL-SKILL-INSTRUCTIONS", triggerReason = "user")
            }
            val provider = CapturingProvider()
            AgentModelClient.complete(config, prompt, { error("No immediate tool execution") },
                provider = provider, skillContext = skills, skillReferences = reference)
            assertEquals(prompt, 1, reads)
            assertTrue(provider.requests.single().messages.toString().contains("ACTUAL-SKILL-INSTRUCTIONS"))
        }
    }
    @Test
    fun selectedMcpServerReachesProviderWithRealToolSchemasAndDoesNotRewriteTranscript() {
        val definition = io.github.mangi.eta.data.model.McpToolDefinition("lookup", description = "Find a fixture record",
            inputSchemaJson = """{"type":"object","properties":{"id":{"type":"string"}}}""")
        val setting = io.github.mangi.eta.data.model.McpServerSetting("lookup-server", "Fixture MCP", "https://example.invalid/mcp",
            tools = listOf(definition), enabledToolNames = setOf("lookup"))
        val snapshot = io.github.mangi.eta.agent.mcp.McpRunSnapshot.project(listOf(setting to "private-token"))
        val reference = io.github.mangi.eta.agent.mcp.McpReferenceProjection(snapshot)
        val tools = JSONArray().also(snapshot::appendModelTools)
        val provider = CapturingProvider(firstCall = snapshot.tools.single().modelName)
        val prompt = "使用 [mcp:lookup-server] 查询 id=one"
        var transcript = emptyList<AgentModelClient.ConversationMessage>()
        var calls = 0
        AgentModelClient.complete(config, prompt, {
            assertEquals(snapshot.tools.single().modelName, it.name)
            calls++
            AgentModelClient.ToolResult("""{"ok":true}""")
        }, provider = provider, mcpReferences = reference, additionalTools = tools, onTranscript = { transcript = it })
        assertEquals(1, calls)
        val request = provider.requests.first()
        assertTrue(snapshot.tools.single().modelName in request.toolNames())
        val messages = request.messages.toString()
        assertTrue("Fixture MCP" in messages && "Find a fixture record" in messages)
        assertFalse("private-token" in messages)
        assertTrue(transcript.isNotEmpty())
        assertFalse(transcript.any { "Find a fixture record" in it.content })
    }
    private val config = AgentModelClient.ModelConfig(
        baseUrl = "https://example.invalid/v1",
        apiKey = "test-key",
        model = "test-model",
        systemPrompt = "custom-instructions",
        browserTools = true,
        terminalTools = true,
        subagentTools = true,
        hostedWebSearchEnabled = false,
    )

    @Test
    fun catalogCachePreservesCompleteRequestsAcrossCapabilitiesAndProviders() {
        val skills = SkillContext(List(120) { index ->
            SkillIndexEntry(
                id = "s$index", name = "Skill $index", description = "fixture ".repeat(30),
                rootPath = "/skills/$index", skillFilePath = "/skills/$index/SKILL.md",
                hasScripts = false, hasReferences = true, hasAssets = false, hasEvals = false,
            )
        })
        val configs = listOf(
            config,
            config.copy(openAiEndpointMode = OpenAiEndpointMode.RESPONSES, hostedWebSearchEnabled = true),
            config.copy(providerType = ProviderTypes.ANTHROPIC),
            config.copy(providerType = ProviderTypes.GEMINI),
        )
        for (base in configs) for (terminal in listOf(false, true)) for (browser in listOf(false, true)) {
            for (root in listOf(false, true)) for (changeCapabilities in listOf(false, true)) {
                fun requests(cached: Boolean): List<Pair<String, String>> {
                    val provider = CapturingProvider(firstCall = "get_current_context")
                    AgentModelClient.complete(
                        config = base.copy(terminalTools = terminal, browserTools = browser),
                        prompt = "fixture", provider = provider, skillContext = skills,
                        memoryContext = AgentMemoryContext.DISABLED.copy(enabled = true, coreContent = "remembered"),
                        operationId = "cache-equivalence", sessionId = "cache-equivalence",
                        initialUserMessageId = "user-cache-equivalence",
                        capabilitiesProvider = {
                            val changed = changeCapabilities && provider.requests.isNotEmpty()
                            AgentToolCapabilities(
                                rootAvailable = if (changed) !root else root,
                                accessibilityAvailable = changed,
                                notificationsAllowed = !changed,
                            )
                        },
                        toolFilter = if (cached) null else { tools -> tools },
                        toolExecutor = { AgentModelClient.ToolResult("{\"ok\":true}") },
                    )
                    return provider.requests.map { it.tools.toString() to it.messages.toString() }
                }
                assertEquals(requests(cached = false), requests(cached = true))
            }
        }
    }

    @Test
    fun stableCatalogRetainsItsPrefixAndStillChecksEveryToolExecution() {
        var requests = 0
        var captures = 0
        var executions = 0
        var firstTools: JSONArray? = null
        var firstGuidance: JSONObject? = null
        val provider = object : AgentProviderClient {
            override val id = "stable-catalog"
            override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
            override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse {
                if (requests == 0) {
                    firstTools = request.tools
                    firstGuidance = request.messages.getJSONObject(1)
                } else {
                    assertSame(firstTools, request.tools)
                    assertSame(firstGuidance, request.messages.getJSONObject(1))
                }
                val message = JSONObject().put("role", "assistant").put("content", "")
                if (requests++ < 2) {
                    message.put("finish_reason", "tool_calls").put("tool_calls", JSONArray().put(
                        JSONObject().put("id", "call-$requests").put("type", "function")
                            .put("function", JSONObject().put("name", "get_current_context").put("arguments", "{}")),
                    ))
                } else message.put("finish_reason", "stop").put("content", "done")
                return ProviderResponse(message)
            }
        }
        AgentModelClient.complete(
            config, "inspect", {
                executions++
                AgentModelClient.ToolResult("{\"ok\":true}")
            }, provider = provider,
            capabilitiesProvider = { captures++; AgentToolCapabilities(rootAvailable = false) },
        )
        assertEquals(3, requests)
        assertEquals(2, executions)
        assertEquals(6, captures) // 初次、三轮快照，以及两次执行前核查。
    }

    @Test
    fun callerFilterRemainsDynamicBetweenRounds() {
        var filters = 0
        val provider = CapturingProvider(firstCall = "get_current_context")
        AgentModelClient.complete(
            config, "inspect", { AgentModelClient.ToolResult("{\"ok\":true}") },
            provider = provider, toolFilter = { filters++; it },
        )
        assertEquals(2, provider.requests.size)
        assertEquals(3, filters)
    }

    @Test
    fun readOnlyProfileGetsFileAndMemoryGuidanceWithoutFilteredTools() {
        val allowed = setOf("read_file", "grep_files", "memory_get")
        val profile = SubagentProfile.EXPLORE.copy(explicitTools = allowed)
        val provider = CapturingProvider()
        AgentModelClient.complete(
            config = config.copy(systemPrompt = profile.buildSystemPrompt()),
            prompt = "inspect the project",
            provider = provider,
            toolExecutor = { error("Unexpected tool call") },
            toolFilter = profile::filterTools,
            memoryContext = AgentMemoryContext.DISABLED.copy(enabled = true, coreContent = "project-snapshot"),
        )

        val request = provider.requests.single()
        assertEquals(allowed, request.toolNames())
        val system = request.systemText()
        assertTrue("project-snapshot" in system)
        assertTrue("memory_get" in system)
        assertTrue("read_file" in system || "grep_files" in system)
        for (name in listOf("observe_screen", "terminal", "browser_use", "subagent", "memory_write", "edit_file", "write_file")) {
            assertFalse(name, name in system)
        }
    }

    @Test
    fun accessibilityGrantAddsScreenGuidanceAlongsideToolWithoutReplacingHistory() {
        var connected = false
        val provider = CapturingProvider(firstCall = "get_current_context")
        val result = """{"ok":true,"value":"context-result"}"""
        AgentModelClient.complete(
            config = config,
            prompt = "current-question",
            history = listOf(
                AgentModelClient.ConversationMessage("user", "previous-question"),
                AgentModelClient.ConversationMessage("assistant", "previous-answer"),
            ),
            provider = provider,
            capabilitiesProvider = { AgentToolCapabilities(rootAvailable = false, accessibilityAvailable = connected) },
            toolExecutor = {
                connected = true
                AgentModelClient.ToolResult(result)
            },
        )

        assertEquals(2, provider.requests.size)
        val (before, after) = provider.requests
        assertFalse("observe_screen" in before.toolNames())
        assertFalse("observe_screen" in before.systemText())
        assertTrue("observe_screen" in after.toolNames())
        assertTrue("observe_screen" in after.systemText())
        assertTrue("custom-instructions" in after.systemText())
        val messages = after.messages.objects().dropWhile { it.getString("role") == "system" }
        assertEquals(listOf("user", "assistant", "user", "assistant", "tool"), messages.map { it.getString("role") })
        assertEquals(listOf("previous-question", "previous-answer", "current-question"), messages.take(3).map { it.getString("content") })
        assertEquals("context-id", messages[3].getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("context-id", messages[4].getString("tool_call_id"))
        assertEquals(result, messages[4].getString("content"))
    }

    @Test
    fun disabledPhoneControlRemovesGuiToolsAndGuidanceWithSystemCapabilitiesAvailable() {
        val provider = CapturingProvider()
        AgentModelClient.complete(
            config = config,
            prompt = "inspect",
            provider = provider,
            capabilitiesProvider = {
                AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = false)
            },
            additionalTools = androidShellTool(),
            toolExecutor = { error("Unexpected tool call") },
        )

        val request = provider.requests.single()
        assertTrue(request.toolNames().containsAll(setOf("get_current_context", "search_apps", "release_gui", "terminal")))
        assertFalse(request.toolNames().any(AgentToolRequirements::requiresGuiControl))
        assertFalse("android_shell" in request.toolNames())
        assertFalse("observe_screen" in request.systemText())
        assertTrue("手机操控已关闭" in request.systemText())
        assertTrue("终端、MCP" in request.systemText())
    }

    @Test
    fun disablingPhoneControlReplacesToolsAndGuidanceWithoutReplacingHistory() {
        var enabled = true
        val provider = CapturingProvider(firstCall = "get_current_context")
        val result = """{"ok":true,"value":"context-result"}"""
        AgentModelClient.complete(
            config = config,
            prompt = "current-question",
            history = listOf(
                AgentModelClient.ConversationMessage("user", "previous-question"),
                AgentModelClient.ConversationMessage("assistant", "previous-answer"),
            ),
            provider = provider,
            capabilitiesProvider = {
                AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = enabled)
            },
            additionalTools = androidShellTool(),
            toolExecutor = {
                enabled = false
                AgentModelClient.ToolResult(result)
            },
        )

        val (before, after) = provider.requests
        assertTrue("observe_screen" in before.toolNames())
        assertTrue("observe_screen" in before.systemText())
        assertFalse("手机操控已关闭" in before.systemText())
        assertFalse(after.toolNames().any(AgentToolRequirements::requiresGuiControl))
        assertFalse("android_shell" in after.toolNames())
        assertFalse("observe_screen" in after.systemText())
        assertTrue("手机操控已关闭" in after.systemText())
        val messages = after.messages.objects().dropWhile { it.getString("role") == "system" }
        assertEquals(listOf("user", "assistant", "user", "assistant", "tool"), messages.map { it.getString("role") })
        assertEquals(listOf("previous-question", "previous-answer", "current-question"), messages.take(3).map { it.getString("content") })
        assertEquals("context-id", messages[3].getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        assertEquals("context-id", messages[4].getString("tool_call_id"))
        assertEquals(result, messages[4].getString("content"))
    }

    @Test
    fun enablingPhoneControlRestoresGuiToolsAndGuidanceInTheNextRound() {
        var enabled = false
        val provider = CapturingProvider(firstCall = "get_current_context")
        AgentModelClient.complete(
            config = config,
            prompt = "inspect",
            provider = provider,
            capabilitiesProvider = {
                AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = enabled)
            },
            toolExecutor = {
                enabled = true
                AgentModelClient.ToolResult("{\"ok\":true}")
            },
        )

        val (before, after) = provider.requests
        assertFalse("observe_screen" in before.toolNames())
        assertTrue("手机操控已关闭" in before.systemText())
        assertTrue("observe_screen" in after.toolNames())
        assertTrue("observe_screen" in after.systemText())
        assertFalse("手机操控已关闭" in after.systemText())
    }

    @Test
    fun inFlightSearchAndInvokeRecheckPhoneControlBeforeUsingOldDeclarations() {
        for (name in listOf("tool_search", "tool_invoke", "android_shell", "tap")) {
            var enabled = true
            var executions = 0
            val arguments = when (name) {
                "tool_search" -> """{"names":["tap","paste_text","android_shell"]}"""
                "tool_invoke" -> """{"name":"paste_text","arguments":{"text":"fixture"}}"""
                else -> "{}"
            }
            val provider = CapturingProvider(name, arguments) { count -> if (count == 1) enabled = false }
            AgentModelClient.complete(
                config = config,
                prompt = "inspect",
                provider = provider,
                capabilitiesProvider = {
                    AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = enabled)
                },
                additionalTools = androidShellTool(),
                toolExecutor = { executions++; AgentModelClient.ToolResult("{\"ok\":true}") },
            )

            assertEquals(name, 0, executions)
            val result = JSONObject(provider.requests.last().messages.objects().last { it.optString("role") == "tool" }.getString("content"))
            if (name == "tool_search") {
                assertEquals(0, result.getJSONArray("tools").length())
            } else {
                assertEquals(name, "PHONE_CONTROL_OFF", result.getString("code"))
            }
        }
    }

    @Test
    fun subagentProfileCannotRestorePhoneToolsWhenPhoneControlIsDisabled() {
        val profile = SubagentProfile.CODER.copy(explicitTools = setOf("get_current_context", "get_clipboard", "android_shell", "read_file"))
        val provider = CapturingProvider()
        AgentModelClient.complete(
            config = config.copy(systemPrompt = profile.buildSystemPrompt()),
            prompt = "inspect",
            provider = provider,
            capabilitiesProvider = { AgentToolCapabilities(rootAvailable = true, phoneControlEnabled = false) },
            additionalTools = androidShellTool(),
            toolFilter = profile::filterTools,
            toolExecutor = { error("Unexpected tool call") },
        )

        assertEquals(setOf("get_current_context", "read_file"), provider.requests.single().toolNames())
        assertTrue("手机操控已关闭" in provider.requests.single().systemText())
    }

    @Test
    fun emptyCatalogWithoutHostedSearchKeepsCustomInstructionsButNoToolReferences() {
        val provider = CapturingProvider()
        AgentModelClient.complete(
            config = config,
            prompt = "translate this",
            provider = provider,
            toolExecutor = { error("Unexpected tool call") },
            toolFilter = { JSONArray() },
        )

        val request = provider.requests.single()
        assertTrue(request.toolNames().isEmpty())
        val system = request.systemText()
        assertTrue("custom-instructions" in system)
        val toolNames = AgentToolRequirements.toolNames + setOf("subagent", "subagent_profile", "update_plan", "google_search")
        val identifiers = Regex("[a-zA-Z0-9_]+").findAll(system).map { it.value }.toSet()
        assertEquals(emptySet<String>(), identifiers.intersect(toolNames))
    }

    @Test
    fun slashReferencesResolveOnlyExplicitSkillsAndOnlyIntoCurrentProviderRequests() {
        val skills = SkillContext(listOf("foo-bar", "foobar", "other", "disabled").map {
            SkillIndexEntry(it, "same", "", rootPath = "", skillFilePath = "", hasScripts = false,
                hasReferences = false, hasAssets = false, hasEvals = false, enabled = it != "disabled")
        })
        val loaded = mutableListOf<String>()
        val controller = AgentRunController()
        val provider = CapturingProvider("get_current_context")
        val result = AgentModelClient.complete(
            config = config,
            prompt = "[skill:foo-bar] [skill:foo-bar] [tool:stat_file] [skill:disabled] [skill:unknown] test",
            provider = provider, skillContext = skills, runController = controller,
            history = listOf(AgentModelClient.ConversationMessage("user", "[skill:other]", messageId = "old")),
            skillReferences = SkillReferenceProjection(skills) {
                loaded += it.id
                ResolvedSkillContext(it.id, emptyMap(), bodyMarkdown = "BODY_${it.id}!", triggerReason = "user")
            },
            toolExecutor = {
                controller.steer("[skill:foobar] second")
                AgentModelClient.ToolResult("[skill:other]")
            },
        )
        assertEquals(listOf("foo-bar", "foobar"), loaded)
        val (first, second) = provider.requests
        assertTrue("stat_file" in first.toolNames())
        assertFalse("BODY_" in first.systemText())
        assertFalse("BODY_" in second.systemText())
        assertEquals(1, "BODY_foo-bar!".toRegex().findAll(first.messages.toString()).count())
        assertFalse("BODY_foobar!" in first.messages.toString())
        assertTrue("BODY_foobar!" in second.messages.toString())
        assertFalse("BODY_" in result.transcript.toString())
    }

    @Test
    fun slashReferenceProjectionPreservesMultimodalSourceAndHonorsToolFilter() {
        val entry = SkillIndexEntry("example", "Example", "", rootPath = "", skillFilePath = "",
            hasScripts = false, hasReferences = false, hasAssets = false, hasEvals = false)
        val skills = SkillContext(listOf(entry))
        var reads = 0
        val references = SkillReferenceProjection(skills) {
            reads++
            ResolvedSkillContext(it.id, emptyMap(), bodyMarkdown = "A".repeat(40_000), triggerReason = "user")
        }
        AgentModelClient.complete(config = config, prompt = "[skill:example]", provider = CapturingProvider(),
            skillContext = skills, skillReferences = references, toolFilter = { JSONArray() },
            toolExecutor = { error("No tool call") })
        assertEquals(0, reads)
        val original = JSONArray().put(JSONObject().put("role", "user").put("_eta_message_id", "turn")
            .put("content", JSONArray().put(JSONObject().put("type", "image_url"))))
        val before = original.toString()
        references.bind("turn", "ignore[skill:example]")
        assertSame(original, references.project(original))
        references.bind("turn", "[skill:example]")
        val parts = references.project(original).getJSONObject(0).getJSONArray("content")
        assertEquals("image_url", parts.getJSONObject(0).getString("type"))
        assertTrue("skills_read" in parts.getJSONObject(1).getString("text"))
        assertEquals(before, original.toString())
        assertEquals(1, reads)
    }

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private fun ProviderRequest.toolNames() = tools.objects().map { it.getJSONObject("function").getString("name") }.toSet()

    private fun ProviderRequest.systemText() = messages.objects().filter { it.getString("role") == "system" }
        .joinToString("\n") { it.getString("content") }

    private fun androidShellTool() = JSONArray().put(
        AgentToolSchema.function("android_shell", "Android Shell", JSONObject().put("type", "object")),
    )

    private class CapturingProvider(
        private val firstCall: String? = null,
        private val firstArguments: String = "{}",
        private val beforeResponse: (Int) -> Unit = {},
    ) : AgentProviderClient {
        override val id = "prompt-projection"
        override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
        val requests = mutableListOf<ProviderRequest>()

        override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse {
            requests += request.copy(messages = JSONArray(request.messages.toString()), tools = JSONArray(request.tools.toString()))
            beforeResponse(requests.size)
            val message = JSONObject().put("role", "assistant")
            if (requests.size == 1 && firstCall != null) {
                val call = JSONObject().put("id", "context-id").put("type", "function")
                    .put("function", JSONObject().put("name", firstCall).put("arguments", firstArguments))
                message.put("finish_reason", "tool_calls").put("content", "").put("tool_calls", JSONArray().put(call))
            } else {
                message.put("finish_reason", "stop").put("content", "done")
            }
            return ProviderResponse(message)
        }
    }
}
