package io.github.mangi.eta.agent.model

import io.github.mangi.eta.agent.memory.AgentMemoryContext
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.model.provider.AgentProviderClient
import io.github.mangi.eta.agent.model.provider.EndpointKind
import io.github.mangi.eta.agent.model.provider.ProviderCapabilities
import io.github.mangi.eta.agent.model.provider.ProviderEvent
import io.github.mangi.eta.agent.model.provider.ProviderRequest
import io.github.mangi.eta.agent.model.provider.ProviderResponse
import io.github.mangi.eta.agent.runtime.AgentRunController
import io.github.mangi.eta.agent.skill.SkillContext
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.agent.subagent.SubagentProfile
import io.github.mangi.eta.agent.tool.AgentToolCapabilities
import io.github.mangi.eta.agent.tool.AgentToolRequirements
import io.github.mangi.eta.data.model.OpenAiEndpointMode
import io.github.mangi.eta.data.model.ProviderTypes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPromptProjectionTest {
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

    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)

    private fun ProviderRequest.toolNames() = tools.objects().map { it.getJSONObject("function").getString("name") }.toSet()

    private fun ProviderRequest.systemText() = messages.objects().filter { it.getString("role") == "system" }
        .joinToString("\n") { it.getString("content") }

    private class CapturingProvider(private val firstCall: String? = null) : AgentProviderClient {
        override val id = "prompt-projection"
        override val capabilities = ProviderCapabilities(EndpointKind.CHAT_COMPLETIONS, true, true, true, false, false, false)
        val requests = mutableListOf<ProviderRequest>()

        override fun complete(request: ProviderRequest, runController: AgentRunController, onEvent: (ProviderEvent) -> Unit): ProviderResponse {
            requests += request.copy(messages = JSONArray(request.messages.toString()), tools = JSONArray(request.tools.toString()))
            val message = JSONObject().put("role", "assistant")
            if (requests.size == 1 && firstCall != null) {
                val call = JSONObject().put("id", "context-id").put("type", "function")
                    .put("function", JSONObject().put("name", firstCall).put("arguments", "{}"))
                message.put("finish_reason", "tool_calls").put("content", "").put("tool_calls", JSONArray().put(call))
            } else {
                message.put("finish_reason", "stop").put("content", "done")
            }
            return ProviderResponse(message)
        }
    }
}
