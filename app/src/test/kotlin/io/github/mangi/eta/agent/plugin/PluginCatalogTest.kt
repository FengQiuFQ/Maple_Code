package io.github.mangi.eta.agent.plugin

import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginCatalogTest {
    private val owner = PluginEntry("dsh-go-plugin-alias", "1.0.2", "Alias",
        installedFrom = "", enabled = true, generation = 11, pluginCatalogEnabled = true,
        commands = listOf(JSONObject().put("name", "alias")),
        native = JSONObject("""{"state":"ok","contributes":{"panels":[{"id":"aliases","ready":true}]}}"""))
    private val installed = MutableStateFlow(listOf(owner))

    @Test
    fun requestStopsWhenAccessIsRemovedOrTheHostIsReplaced() = runBlocking {
        for (next in listOf(owner.copy(pluginCatalogEnabled = false), owner.copy(generation = 12), owner.copy(enabled = false))) {
            installed.value = listOf(owner)
            val request = JSONObject()
            val failure = runCatching {
                withTimeout(3_000) {
                    runPluginCatalog(owner, request, installed) {
                        assertTrue(request.has("pluginCatalog"))
                        installed.value = listOf(next)
                        awaitCancellation()
                    }
                }
            }.exceptionOrNull()
            assertTrue(failure is IOException)
            assertFalse(request.has("pluginCatalog"))
        }
    }

    @Test
    fun staleResultIsDiscardedAndOldCallsCannotAcquireANewGrant() = runBlocking {
        val request = JSONObject().put("pluginCatalog", "forged")
        val beforeGrant = owner.copy(pluginCatalogEnabled = false)
        runPluginCatalog(beforeGrant, request, installed) {
            assertFalse(request.has("pluginCatalog"))
            JSONObject()
        }
        val error = runCatching {
            runPluginCatalog(owner, request, installed) {
                installed.value = emptyList()
                JSONObject().put("text", "stale")
            }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertFalse(request.has("pluginCatalog"))
    }

    @Test
    fun oversizedCatalogIsNotSilentlyTruncated() = runBlocking {
        installed.value = listOf(owner) + List(512) { PluginEntry("sample-$it", "1.0.0", "Example") }
        val error = runCatching {
            runPluginCatalog(owner, JSONObject(), installed) { error("unexpected dispatch") }
        }.exceptionOrNull()
        assertTrue(error is IOException)
    }
}
