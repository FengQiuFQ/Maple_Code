package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.agent.approval.ApprovalAction
import io.github.mangi.eta.agent.approval.ApprovalCategory
import io.github.mangi.eta.agent.approval.ApprovalClassifier
import io.github.mangi.eta.agent.approval.ApprovalPolicy
import io.github.mangi.eta.agent.approval.ApprovalSettings
import io.github.mangi.eta.agent.approval.ApprovalVerdict
import io.github.mangi.eta.agent.approval.RoundGrants
import io.github.mangi.eta.agent.mcp.server.McpServerToolPolicy
import io.github.mangi.eta.agent.model.AgentToolDiscovery
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.agent.subagent.SubagentProfile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginToolPolicyTest {
    @Test
    fun pluginToolsUseExistingExternalToolConfirmationAndStayOutOfSubagentsAndServer() {
        val name = PluginToolRunSnapshot.modelToolName("@maple/toolbox", "read")
        assertEquals(ApprovalCategory.MCP, ApprovalClassifier.classify(name, JSONObject())?.category)
        assertTrue(ApprovalPolicy.evaluate(ApprovalAction(ApprovalCategory.MCP, name), ApprovalSettings(), RoundGrants(), "dev.mapleai.code") is ApprovalVerdict.Ask)
        assertEquals(ApprovalVerdict.Allow, ApprovalPolicy.evaluate(ApprovalAction(ApprovalCategory.MCP, name), ApprovalSettings(confirmMcp = false), RoundGrants(), "dev.mapleai.code"))
        SubagentProfile.BUILTIN_PROFILES.forEach { assertFalse(it.isToolAllowed(name)) }
        assertFalse(SubagentProfile.CODER.copy(explicitTools = setOf("*")).isToolAllowed(name))
        assertFalse(SubagentProfile.CODER.copy(explicitTools = setOf(name)).isToolAllowed(name))
        assertNull(McpServerToolPolicy.tierOf(name))
    }

    @Test
    fun normalToolSearchAndInvokeKeepPluginSchemaCallIdAndRound() {
        val definition = JSONObject("""{"type":"function","function":{"name":"original","description":"Count characters","parameters":{"type":"object","properties":{"text":{"type":"string"}},"required":["text"]}}}""")
        val snapshot = PluginToolRunSnapshot.capture(listOf(PluginEntry("counter", "1.0", "Counter", enabled = true, generation = 1, tools = listOf(definition))))
        val tools = JSONArray().also(snapshot::appendModelTools)
        val name = snapshot.tools.single().modelName
        val discovery = AgentToolDiscovery(tools)
        val found = JSONObject(discovery.search("""{"category":"mcp","query":"Count"}""").content).getJSONArray("tools").getJSONObject(0)
        assertEquals(name, found.getString("name"))
        assertEquals(definition.getJSONObject("function").getJSONObject("parameters").toString(), found.getJSONObject("parameters").toString())
        val resolved = discovery.resolve(AgentModelClient.ToolCall("call-id", AgentToolDiscovery.INVOKE,
            JSONObject().put("name", name).put("arguments", JSONObject().put("text", "中文😀")).toString(), 8))
        assertEquals("call-id", resolved.id)
        assertEquals(8, resolved.round)
        assertEquals(name, resolved.name)
        assertEquals("中文😀", JSONObject(resolved.argumentsJson).getString("text"))
    }
}
