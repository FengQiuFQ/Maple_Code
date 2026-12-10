package io.github.mangi.eta.data.repository

import android.app.Application
import android.content.Context
import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.mcp.McpRunSnapshot
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.data.db.EtaDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class BuiltinReaRepositoryTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        context.getSharedPreferences("maple_builtin_mcp", Context.MODE_PRIVATE).edit().clear().commit()
        McpServerRepository.init(context)
    }

    @After
    fun tearDown() {
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
    }

    @Test
    fun firstReadSeedsACatalogOnlyAndKeepsUserDisablingAndDeletion() = runBlocking {
        val initial = McpServerRepository.serversFlow().first().single { it.id == BuiltinReaMcp.SERVER_ID }
        assertTrue(BuiltinReaMcp.isVirtual(initial))
        assertEquals(263, initial.tools.size)
        assertFalse(McpRunSnapshot.needsDiscovery(initial, System.currentTimeMillis()))
        assertEquals(listOf("rea_search_tools", "rea_call_tool"), McpRunSnapshot.load().tools.map { it.modelName })
        assertFalse(McpStdioProcessPool.isRunning(initial.id))

        McpServerRepository.update(initial.copy(enabled = false))
        assertTrue(McpServerRepository.enabledServers().none { it.id == initial.id })
        McpServerRepository.refreshBuiltinCatalog()
        assertFalse(checkNotNull(McpServerRepository.serverById(initial.id)).enabled)

        McpServerRepository.setAllToolsEnabled(initial.id, false)
        McpServerRepository.setToolEnabled(initial.id, "inspect_byte_entropy", true)
        val refreshed = McpServerRepository.refreshBuiltinCatalog()
        assertEquals(setOf("inspect_byte_entropy"), refreshed.enabledToolNames)
        assertFalse(refreshed.enabled)
        assertFalse(McpStdioProcessPool.isRunning(initial.id))

        McpServerRepository.delete(initial.id)
        assertNull(McpServerRepository.serverById(initial.id))
        assertTrue(McpServerRepository.servers().none { it.id == initial.id })
    }
}
