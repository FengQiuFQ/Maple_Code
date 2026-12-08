package io.github.mangi.eta.data.repository

import io.github.mangi.eta.data.db.toDomain
import io.github.mangi.eta.data.db.toEntity
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.model.McpStdioConfig
import io.github.mangi.eta.data.model.McpTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpStdioEnvSecretsTest {
    private class MemoryVault : McpStdioEnvVault {
        val slots = mutableMapOf<String, Map<String, String>>()
        override fun read(serverId: String): Map<String, String>? = slots[serverId]
        override fun write(serverId: String, env: Map<String, String>) {
            slots[serverId] = env
        }
        override fun clear(serverId: String) {
            slots.remove(serverId)
        }
    }

    private val env = linkedMapOf("API_KEY" to "sk-secret", "REGION" to "eu")

    private fun stdioServer(env: Map<String, String>) = McpServerSetting(
        id = "stdio-1",
        name = "Local",
        url = "",
        transport = McpTransport.STDIO,
        stdio = McpStdioConfig(command = "npx", args = listOf("server"), env = env),
    )

    @Test
    fun storedRowCarriesNoEnvValues() {
        val entity = McpStdioEnvSecrets.stripped(stdioServer(env)).toEntity()

        assertFalse(entity.stdioConfigJson.orEmpty().contains("sk-secret"))
        assertFalse(entity.stdioConfigJson.orEmpty().contains("API_KEY"))
        assertEquals(emptyMap<String, String>(), entity.toDomain().stdio?.env)
    }

    @Test
    fun persistedEnvIsRestoredOnLoad() {
        val vault = MemoryVault()
        val server = stdioServer(env)
        McpStdioEnvSecrets.persist(server, vault)

        val stored = McpStdioEnvSecrets.stripped(server).toEntity().toDomain()
        val loaded = McpStdioEnvSecrets.load(stored, vault)

        assertFalse(loaded.migrated)
        assertEquals(env, loaded.server.stdio?.env)
        assertEquals(server, loaded.server)
    }

    @Test
    fun legacyPlaintextEnvMovesIntoVaultOnFirstRead() {
        val vault = MemoryVault()
        val legacy = stdioServer(env).toEntity().toDomain()

        val loaded = McpStdioEnvSecrets.load(legacy, vault)

        assertTrue(loaded.migrated)
        assertEquals(env, loaded.server.stdio?.env)
        assertEquals(env, vault.slots["stdio-1"])
        // 回写后的行不再带明文，再次读取从密文补回。
        val rewritten = McpStdioEnvSecrets.stripped(loaded.server).toEntity().toDomain()
        val reloaded = McpStdioEnvSecrets.load(rewritten, vault)
        assertFalse(reloaded.migrated)
        assertEquals(env, reloaded.server.stdio?.env)
    }

    @Test
    fun clearingEnvOrSwitchingToHttpRemovesSecret() {
        val vault = MemoryVault()
        McpStdioEnvSecrets.persist(stdioServer(env), vault)

        McpStdioEnvSecrets.persist(stdioServer(emptyMap()), vault)
        assertNull(vault.slots["stdio-1"])

        McpStdioEnvSecrets.persist(stdioServer(env), vault)
        McpStdioEnvSecrets.persist(stdioServer(env).copy(transport = McpTransport.HTTP), vault)
        assertNull(vault.slots["stdio-1"])
    }
}
