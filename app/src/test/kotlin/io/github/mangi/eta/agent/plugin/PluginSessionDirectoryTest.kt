package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.data.db.StoredConversationIds
import java.io.File
import java.io.IOException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginSessionDirectoryTest {
    @get:Rule val folder = TemporaryFolder()
    private val entry = PluginEntry("dshgo-session-admin", "0.2.1", "Directory", enabled = true, generation = 4,
        installedFrom = "", sessionDirectoryEnabled = true, tools = listOf(
            JSONObject("""{"type":"function","function":{"name":"session_list","parameters":{"type":"object"}}}""")))
    private val installed = MutableStateFlow(listOf(entry))
    private fun request(args: String = "{}") = JSONObject().put("name", "session_list").put("arguments", JSONObject(args))
    private val page = StoredConversationIds(2, listOf("conv-123", "assistant-456"))

    @Test
    fun officialEntryAndBothManifestPathsArePinned() = runBlocking {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val tgz = File(root, "work/dsh-go-audit-233/packages/dshgo-session-admin-0.2.1.tgz")
        assumeTrue(tgz.isFile)
        val dir = folder.newFolder()
        val manifest = PluginPackageArchive.extract(tgz, dir)
        assertTrue(matchesSessionPackage(dir, manifest))
        assertFalse(matchesSessionPackage(dir, JSONObject(manifest.toString()).put("main", "other.js")))
        assertFalse(matchesSessionPackage(dir, JSONObject(manifest.toString()).put("exports", JSONObject())))
        val file = File(dir, "lib/plugin.js")
        file.writeBytes(file.readBytes().apply { this[0] = 0 })
        assertFalse(matchesSessionPackage(dir, manifest))
    }

    @Test
    fun oneReadPerToolWithUpstreamLimitsAndNoCachedResults() = runBlocking {
        for ((input, expected) in listOf(null to 500, 0 to 500, -1 to 500, 0.2 to 0, 1.9 to 1, 2001 to 2000)) {
            val params = request("""{"withTitles":false,"includeSubagents":false}""").put("sessionDirectory", "forged")
            if (input != null) params.getJSONObject("arguments").put("limit", input)
            var reads = 0
            val result = runPluginSessionDirectory(entry, params, installed, { limit ->
                reads++
                assertEquals(expected, limit)
                page.copy(ids = page.ids.take(limit))
            }) {
                val wire = params.getJSONObject("sessionDirectory")
                assertEquals(setOf("ids", "total"), wire.keys().asSequence().toSet())
                assertEquals(2, wire.getInt("total"))
                assertEquals(page.ids.take(expected), wire.getJSONArray("ids").strings())
                JSONObject().put("text", "ok")
            }
            assertEquals(1, reads)
            assertEquals("ok", result.getString("text"))
            assertFalse(params.has("sessionDirectory"))
        }
    }

    @Test
    fun badOptionsAndStaleOrMissingConsentNeverReachTheDatabase() = runBlocking {
        suspend fun rejects(params: JSONObject, owner: PluginEntry = entry) {
            val error = runCatching {
                runPluginSessionDirectory(owner, params, installed, { error("unexpected read") }) { error("unexpected tool") }
            }.exceptionOrNull()
            assertTrue(error is IOException)
        }
        rejects(request().put("name", "session_delete"))
        rejects(request().put("arguments", "data"))
        for (args in listOf("""{"withTitles":true}""", """{"includeSubagents":"false"}""",
            """{"includeSubagents":true}""", """{"withTitles":null}""", """{"limit":"10"}""",
            """{"limit":null}""", """{"sessionDirectory":{"total":0,"ids":[]}}""")) rejects(request(args))
        rejects(request(), entry.copy(sessionDirectoryEnabled = false))
        for (current in listOf(emptyList(), listOf(entry, entry), listOf(entry.copy(generation = 5)),
            listOf(entry.copy(sessionDirectoryEnabled = false)), listOf(entry.copy(installedFrom = null)))) {
            installed.value = current
            rejects(request())
        }
    }

    @Test
    fun malformedPagesFailClosedBeforeDispatch() = runBlocking {
        for (bad in listOf(page.copy(total = -1), page.copy(total = 3), page.copy(ids = listOf("a", "a")),
            page.copy(ids = listOf("valid", "a\nb")), page.copy(ids = listOf(" ", "id")),
            page.copy(ids = listOf("a".repeat(129), "id")))) {
            assertTrue(runCatching {
                runPluginSessionDirectory(entry, request(), installed, { bad }) { error("unexpected tool") }
            }.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun revokingDuringReadOrDispatchCancelsWorkAndClearsTheProjection() = runBlocking {
        for (duringRead in listOf(true, false)) {
            installed.value = listOf(entry)
            val params = request()
            var dispatched = false
            suspend fun revoke(): Nothing {
                installed.value = listOf(entry.copy(sessionDirectoryEnabled = false))
                awaitCancellation()
            }
            val error = runCatching {
                withTimeout(3_000) {
                    runPluginSessionDirectory(entry, params, installed, { if (duringRead) revoke() else page }) {
                        dispatched = true
                        revoke()
                    }
                }
            }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals(!duringRead, dispatched)
            assertFalse(params.has("sessionDirectory"))
        }
    }
}
