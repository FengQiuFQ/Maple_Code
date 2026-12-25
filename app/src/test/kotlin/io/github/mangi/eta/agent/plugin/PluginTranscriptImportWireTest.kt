package io.github.mangi.eta.agent.plugin

import android.content.Context
import io.github.mangi.eta.agent.model.provider.AgentModelClient
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.workspace.WorkspaceFolder
import io.github.mangi.eta.data.workspace.WorkspaceSelection
import io.github.mangi.eta.ui.model.AgentChatHomeUiState
import io.github.mangi.eta.ui.model.UserMessageUi
import io.github.mangi.eta.ui.state.AgentAppState
import io.github.mangi.eta.ui.state.AgentConversationStore
import io.github.mangi.eta.ui.state.configureUnboundRuntimeForStateTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class PluginTranscriptImportWireTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var context: Context
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.Main.immediate)

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        configureUnboundRuntimeForStateTest(context)
        EtaDatabase.closeForTests()
        context.deleteDatabase("eta.db")
        val history = listOf(AgentModelClient.ConversationMessage("user", "old body", messageId = "old-u"))
        runBlocking {
            AgentConversationStore.save(context, "old", mapOf("old" to AgentChatHomeUiState(
                messages = listOf(UserMessageUi("old-u", "old body")), history = history, journal = history,
                input = "", isStreaming = false, thinkingEnabled = false,
            )), mapOf("old" to "old title"), mapOf("old" to 1L))
        }
    }

    @After
    fun tearDown() {
        scope.cancel()
        try {
            configureUnboundRuntimeForStateTest(context)
            waitFor { job.isCompleted }
        } finally {
            EtaDatabase.closeForTests()
            context.deleteDatabase("eta.db")
        }
    }

    @Test
    fun dsh() = importOriginal("dsh-transcript-import", "0.1.0",
        "sha512-Lz9oQAxC7Op7fzw5rKjSrmZgQJThc1g+s4jkPgq/FiBD680VmHlgdatbOCcub/cmeJVJ9kbRTD0aati9asf4Hg==", false)

    @Test
    fun dshgo() = importOriginal("dshgo-transcript-import", "0.1.11",
        "sha512-nalTIilOJqhYEHN3uWP6wOZ9cPzPZVh6PMAmMPVSCACb6AeagDngc/RHuL4jbjFKrfL1z07sY/aj+Q5ibSfHmQ==", true)

    private fun importOriginal(name: String, version: String, integrity: String, offline: Boolean) {
        val root = generateSequence(File(".").canonicalFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val archive = File(root, "work/dsh-go-audit-233/packages/$name-$version.tgz")
        assumeTrue("Pinned transcript archive is absent", archive.isFile)
        assertEquals(integrity, "sha512-" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-512").digest(archive.readBytes())))
        val pkg = temp.newFolder("package").canonicalFile
        TarArchiveInputStream(GZIPInputStream(archive.inputStream())).use { tar ->
            while (true) {
                @Suppress("DEPRECATION")
                val item = tar.nextTarEntry ?: break
                check(item.isFile && item.name.startsWith("package/") && !item.name.contains(".."))
                val target = File(pkg, item.name.removePrefix("package/"))
                target.parentFile!!.mkdirs()
                target.writeBytes(tar.readBytes())
            }
        }
        val manifest = JSONObject(File(pkg, "package.json").readText())
        assertEquals(name, manifest.getString("name"))
        assertEquals(version, manifest.getString("version"))
        assertTrue(matchesSessionPackage(pkg, manifest))
        val originals = pkg.walkTopDown().filter(File::isFile).associate { it.relativeTo(pkg).path to it.readBytes().toList() }
        val runtime = temp.newFolder("runtime")
        val host = File(runtime, "host")
        assertTrue(File(root, "app/src/main/assets/plugin_host").copyRecursively(host))
        val project = File(host, "project")
        val source = temp.newFolder("source").canonicalFile
        File(source, "transcripts").mkdir()
        val document = """{"title":"Imported source","messages":[{"role":"user","content":"alpha"},{"role":"assistant","content":"beta"}]}"""
        val original = File(source, "transcripts/one.json").apply { writeText(document) }
        val workspaces = temp.newFolder("workspaces-package").canonicalFile
        val preload = File(root, "tools/tests/" + if (offline) "plugin_market_audit.offline.mjs" else "plugin_business.offline.mjs")
        val preloadUrl = preload.toURI().toString() + if (offline) "?business" else ""
        val launch = ProcessBuilder(
            "node", "--permission", "--allow-fs-read=$host", "--allow-fs-read=$pkg", "--allow-fs-write=$pkg",
            "--allow-fs-read=$workspaces", "--allow-fs-write=$workspaces", "--allow-fs-read=$preload",
            "--import", preloadUrl, File(host, "host.mjs").path, pkg.path, workspaces.path,
        ).directory(pkg).redirectError(ProcessBuilder.Redirect.INHERIT)
        launch.environment().apply {
            keys.retainAll { it.equals("SystemRoot", true) || it.equals("WINDIR", true) }
            put("HOME", File(pkg, ".home").path)
            put("USERPROFILE", File(pkg, ".home").path)
            put("TMP", pkg.path)
            put("TEMP", pkg.path)
            put("NO_COLOR", "1")
            if (offline) {
                put("MAPLE_AUDIT_HOST_URL", File(host, "host.mjs").toURI().toString())
                put("MAPLE_AUDIT_OFFLINE_IMPORTS", "1")
            }
        }
        val state = AgentAppState(context, scope)
        assertNotNull("AgentAppState init must bind the importer", PluginHooks.transcriptImporter())
        // Initial provider observation replaces the restored state with the available thinking modes.
        waitFor { state.homeState.availableReasoningEfforts.isNotEmpty() }
        val previous = state.homeState
        val process = launch.start()
        val sent = ByteArrayOutputStream()
        val received = ByteArrayOutputStream()
        try {
            val input = object : FilterInputStream(process.inputStream) {
                override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
                    super.read(bytes, offset, count).also { if (it > 0) received.write(bytes, offset, it) }
            }
            val output = object : OutputStream() {
                override fun write(value: Int) { sent.write(value); process.outputStream.write(value) }
                override fun write(bytes: ByteArray, offset: Int, count: Int) {
                    sent.write(bytes, offset, count)
                    process.outputStream.write(bytes, offset, count)
                }
                override fun flush() = process.outputStream.flush()
                override fun close() = process.outputStream.close()
            }
            PluginProcessConnection(input, output).use { channel ->
                channel.start()
                val init = runBlocking { channel.request("init", JSONObject().put("locale", "zh-Hans"), 10_000) }
                val entry = PluginEntry(name, version, "Transcript", installedFrom = "", enabled = true,
                    generation = 1, projectPath = source.path, transcriptImportEnabled = true,
                    tools = init.getJSONArray("tools").objects())
                assertTrue(entry.matchesTranscriptImport(entry))
                val request = JSONObject().put("sessionId", "old").put("callId", "import-one")
                    .put("name", "transcript_import")
                    .put("arguments", JSONObject().put("path", "transcripts/one.json").put("dryRun", false))
                val result = await(scope.async(Dispatchers.IO) {
                    runPluginTranscriptPreview(entry, request, MutableStateFlow(listOf(entry)),
                        MutableStateFlow(WorkspaceSelection(WorkspaceFolder(source.path, "Source"), false, emptyList())),
                        project, isBlocked = { false }) {
                        channel.request("tool", request, 10_000)
                    }
                })
                assertFalse(project.exists())
                assertFalse(runtime.listFiles().orEmpty().any { it.name.startsWith("transcript-") })
                assertEquals(document, original.readText())
                assertEquals("old", state.conversationPaneState.selectedConversationId)
                assertSame(previous, state.homeState)
                val ids = state.conversationPaneState.conversations.map { it.id }.filter { it != "old" }
                assertEquals(1, ids.size)
                val id = ids.single()
                assertFalse(result.toString().contains("alpha"))
                assertFalse(result.toString().contains("beta"))
                assertFalse(result.has("transcriptImport"))
                val outbound = sent.toString("UTF-8").lineSequence().filter(String::isNotBlank).map(::JSONObject).toList()
                assertEquals(listOf("init", "tool"), outbound.map { it.getString("op") })
                assertEquals("import-one", outbound.last().getJSONObject("params").getString("callId"))
                assertTrue(outbound.last().getJSONObject("params").getBoolean("transcriptPreview"))
                assertTrue(outbound.last().getJSONObject("params").getBoolean("transcriptImport"))
                assertFalse(sent.toString("UTF-8").contains("alpha"))
                assertFalse(sent.toString("UTF-8").contains("beta"))
                val inbound = received.toString("UTF-8").lineSequence().filter(String::isNotBlank).map(::JSONObject).toList()
                assertEquals(outbound.map { it.getLong("id") }, inbound.map { it.getLong("id") })
                val messages = inbound.last().getJSONObject("result").getJSONObject("transcriptImport").getJSONArray("messages")
                assertEquals(listOf("user", "assistant"), messages.objects().map { it.getString("role") })
                assertEquals(listOf("alpha", "beta"), messages.objects().map { it.getString("content") })
                await(scope.async { state.flushConversations() })
                EtaDatabase.closeForTests()
                runBlocking {
                    val dao = EtaDatabase.get(context).conversationDao()
                    assertEquals(setOf("old", id), dao.storedConversationIds(10).ids.toSet())
                    assertEquals("Imported source", dao.conversation(id)?.title)
                    val restored = requireNotNull(AgentConversationStore.loadConversation(context, id))
                    assertEquals(listOf("user", "assistant"), restored.history.map { it.role })
                    assertEquals(listOf("alpha", "beta"), restored.history.map { it.content })
                    assertEquals(restored.history, restored.journal)
                    assertEquals("old body", AgentConversationStore.loadConversation(context, "old")?.history?.single()?.content)
                    assertEquals("old", dao.state()?.selectedConversationId)
                }
            }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS))
            assertEquals(0, process.exitValue())
            originals.forEach { (path, bytes) -> assertEquals(bytes, File(pkg, path).readBytes().toList()) }
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        }
    }

    private fun <T> await(task: Deferred<T>): T {
        waitFor { task.isCompleted }
        return runBlocking { task.await() }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition() && System.nanoTime() < deadline) {
            ShadowLooper.idleMainLooper(10, TimeUnit.MILLISECONDS)
            Thread.sleep(1)
        }
        assertTrue("Transcript import did not finish", condition())
    }
}
