package io.github.mangi.eta.agent.mcp

import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.data.model.McpToolDefinition
import io.github.mangi.eta.data.model.McpTransport
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinReaMcpTest {
    @Test
    fun bundledVirtualEntryExposesTheCatalogWithoutChoosingAnEnvironment() {
        val asset = listOf(File("src/main/assets/rea/mcp-catalog.json"), File("app/src/main/assets/rea/mcp-catalog.json"))
            .first(File::isFile)
        val server = BuiltinReaMcp.virtualSetting("REA", asset.readText())

        assertTrue(BuiltinReaMcp.isVirtual(server))
        assertEquals(263, server.tools.size)
        assertEquals(server.tools.size, server.activeTools.size)
        assertEquals(emptyMap<String, String>(), server.stdio?.env)
        assertNull(BuiltinReaMcp.distribution(server))
        assertNull(BuiltinReaMcp.backend(server))
        assertNull(server.lastProtocolVersion)
        assertFalse(McpRunSnapshot.needsDiscovery(server, Long.MAX_VALUE))
        assertEquals(listOf("rea_search_tools", "rea_call_tool"), ReaMcpCatalog.project(server, null).map { it.modelName })
    }

    @Test
    fun preparationTransfersOnlyTheLaunchMetadataAndKeepsFrozenGrants() {
        val installed = installed()
        val frozen = BuiltinReaMcp.virtualSetting("REA", """{"tools":[{"name":"inspect_byte_entropy","inputSchema":{"type":"object"}}]}""")
        val ready = BuiltinReaMcp.withPreparedLaunch(frozen, installed)

        assertFalse(BuiltinReaMcp.isVirtual(ready))
        assertEquals(installed.stdio, ready.stdio)
        assertEquals(frozen.tools, ready.tools)
        assertEquals(setOf("inspect_byte_entropy"), ready.enabledToolNames)
        assertEquals(frozen.enabled, ready.enabled)
    }

    @Test
    fun builtInConfigurationKeepsTheInstalledDistributionAndBackend() {
        val server = BuiltinReaMcp.setting("Local analysis", LinuxDistribution.ALPINE, LinuxExecutionBackend.PROOT)
        val config = requireNotNull(server.stdio)

        assertEquals("maple-builtin-rea", server.id)
        assertEquals(McpTransport.STDIO, server.transport)
        assertEquals("/opt/maple-code/rea/bin/rea", config.command)
        assertEquals(listOf("mcp"), config.args)
        assertEquals("/workspace", config.workingDirectory)
        assertEquals(LinuxDistribution.ALPINE, BuiltinReaMcp.distribution(server))
        assertEquals(LinuxExecutionBackend.PROOT, BuiltinReaMcp.backend(server))
        assertNull(BuiltinReaMcp.distribution(server.copy(id = "custom-server")))
        assertNull(BuiltinReaMcp.backend(server.copy(id = "custom-server")))
    }

    @Test
    fun firstInstallEnablesEveryDiscoveredTool() {
        val installed = installed()
        val registered = BuiltinReaMcp.merge(null, installed)

        assertTrue(registered.enabled)
        assertEquals(setOf("inspect_android_package", "inspect_byte_entropy"), registered.enabledToolNames)
    }

    @Test
    fun reinstallPreservesUserDisablingAndOnlyExistingToolGrants() {
        val installed = installed()
        val previous = installed.copy(
            enabled = false,
            enabledToolNames = setOf("inspect_android_package", "removed_tool"),
            createdAt = 123,
            sortOrder = 7,
        )
        val registered = BuiltinReaMcp.merge(previous, installed)

        assertFalse(registered.enabled)
        assertEquals(setOf("inspect_android_package"), registered.enabledToolNames)
        assertEquals(123L, registered.createdAt)
        assertEquals(7, registered.sortOrder)
        assertEquals(installed.tools, registered.tools)
    }

    @Test
    fun catalogNamesReceiveTheSameMcpClassificationAsDirectTools() {
        assertTrue(isMcpToolName("rea_search_tools"))
        assertTrue(isMcpToolName("rea_call_tool"))
        assertTrue(isMcpToolName("mcp_server_tool_abc"))
        assertFalse(isMcpToolName("rea_other"))
        assertFalse(isMcpToolName("terminal"))
    }

    private fun installed() = BuiltinReaMcp.setting("Local analysis", LinuxDistribution.DEBIAN, LinuxExecutionBackend.CHROOT)
        .copy(tools = listOf(
            McpToolDefinition("inspect_android_package", inputSchemaJson = """{"type":"object"}"""),
            McpToolDefinition("inspect_byte_entropy", inputSchemaJson = """{"type":"object"}"""),
        ))
}
