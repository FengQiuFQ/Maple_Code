package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.data.workspace.WorkspaceFolder
import io.github.mangi.eta.data.workspace.WorkspaceSelection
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginTranscriptPreviewTest {
    @get:Rule val folder = TemporaryFolder()
    private val root by lazy { File(folder.newFolder("runtime", "host"), "project") }
    private val source by lazy {
        folder.newFolder("workspace").apply {
            val dir = resolve("transcripts").apply { mkdir() }
            dir.resolve("one.json").writeText("first")
            dir.resolve("two.md").writeText("second")
        }
    }
    private val entry by lazy {
        PluginEntry("dshgo-transcript-import", "0.1.11", "Preview", enabled = true, generation = 3,
            installedFrom = "", projectPath = source.absolutePath)
    }
    private val installed by lazy { MutableStateFlow(listOf(entry)) }
    private val selection by lazy { MutableStateFlow(WorkspaceSelection(WorkspaceFolder(source.absolutePath, "A"), false, emptyList())) }
    private fun single() = JSONObject("""{"name":"transcript_import","arguments":{"path":"transcripts/one.json","dryRun":true}}""")
    private fun batch() = JSONObject("""{"name":"transcript_batch_import","arguments":{"dir":"transcripts","dryRun":true}}""")
    private suspend fun preview(request: JSONObject, invoke: suspend () -> JSONObject): JSONObject =
        runPluginTranscriptPreview(entry, request, installed, selection, root, { false }, invoke)

    private val writable by lazy {
        entry.copy(transcriptImportEnabled = true, tools = listOf("transcript_import", "transcript_batch_import").map {
            JSONObject("""{"type":"function","function":{"name":"$it","parameters":{"type":"object","properties":{"dryRun":{"type":"boolean","enum":[true]}}}}}""")
        })
    }
    private fun writeRequest() = single().put("sessionId", "old").put("callId", "call")
        .apply { getJSONObject("arguments").put("dryRun", false) }
    private fun prepared() = JSONObject("""{"transcriptImport":{"title":"private title","messages":[{"role":"user","content":"private text"}]}}""")
    private suspend fun write(request: JSONObject = writeRequest(), invoke: suspend () -> JSONObject): JSONObject =
        runPluginTranscriptPreview(writable, request, installed, selection, root, { false }, invoke)

    @Test
    fun onlyTheApprovedWorkspaceAdvertisesSingleImportWithoutChangingTheOriginalSchemas() {
        fun schemas(owner: PluginEntry, workspace: WorkspaceSelection) =
            PluginToolRunSnapshot.capture(listOf(owner), workspace).tools.associate { tool ->
                val params = JSONObject(tool.schemaJson).getJSONObject("function").getJSONObject("parameters")
                tool.originalName to params.getJSONObject("properties").getJSONObject("dryRun").has("enum")
            }
        val initial = selection.value
        val previewOnly = mapOf("transcript_import" to true, "transcript_batch_import" to true)
        assertEquals(previewOnly + ("transcript_import" to false), schemas(writable, initial))
        assertEquals(previewOnly, schemas(writable.copy(transcriptImportEnabled = false), initial))
        assertEquals(previewOnly, schemas(writable.copy(installedFrom = null), initial))
        assertEquals(previewOnly, schemas(writable, initial.copy(current = WorkspaceFolder(folder.root.absolutePath, "B"))))
        assertTrue(writable.tools.first().toString().contains("enum"))
    }

    @Test
    fun forgedWriteFlagsMissingContextAndBatchNeverStartImport() = runBlocking {
        val unbind = PluginHooks.bindTranscriptImporter { _, _ -> error("unexpected writer") }
        try {
            assertTrue(runCatching { write(writeRequest().put("transcriptImport", true)) { error("ungranted") } }
                .exceptionOrNull() is IOException)
            installed.value = listOf(writable)
            for (params in listOf(writeRequest().put("callId", ""), writeRequest().put("sessionId", ""),
                writeRequest().put("name", "transcript_batch_import"),
                writeRequest().apply { getJSONObject("arguments").put("files", "file") },
                writeRequest().apply { getJSONObject("arguments").put("title", 7) })) {
                assertTrue(runCatching { write(params) { error("unexpected tool") } }.exceptionOrNull() is IOException)
            }
            val params = single().put("transcriptImport", true)
            preview(params) {
                assertFalse(params.has("transcriptImport"))
                JSONObject()
            }
        } finally {
            unbind()
        }
        assertTrue(runCatching { write { error("no binding") } }.exceptionOrNull() is IOException)
    }

    @Test
    fun unexpectedPayloadsNeverReachAWriterOrReturnSourceText() = runBlocking {
        installed.value = listOf(writable)
        val unbind = PluginHooks.bindTranscriptImporter { _, _ -> error("unexpected writer") }
        fun malformed(key: String, value: Any) = prepared().apply {
            getJSONObject("transcriptImport").getJSONArray("messages").getJSONObject(0).put(key, value)
        }
        try {
            for (wire in listOf(prepared().put("text", "private text"), JSONObject(),
                malformed("role", "system"), malformed("tool", "action"), malformed("content", ""),
                malformed("content", "界".repeat(175_000)), malformed("content", "\uD800"),
                prepared().apply { getJSONObject("transcriptImport").put("title", "t".repeat(257)) },
                prepared().apply { getJSONObject("transcriptImport").put("messages", org.json.JSONArray(List(501) {
                    JSONObject().put("role", "user").put("content", "x")
                })) })) {
                assertTrue(runCatching { write { wire } }.exceptionOrNull() is IOException)
                assertFalse(root.exists())
            }
            val failure = runCatching { write { throw IOException("private text") } }.exceptionOrNull()
            assertTrue(failure is IOException && !failure.message.orEmpty().contains("private text"))
            source.resolve("transcripts/one.json").writeBytes(byteArrayOf(0x80.toByte()))
            assertTrue(runCatching { write { error("invalid encoding") } }.exceptionOrNull() is IOException)
        } finally {
            unbind()
        }
    }

    @Test
    fun rebindingOrRevokingAtCommitDiscardsTheReceipt() = runBlocking {
        for (replace in listOf(true, false)) {
            installed.value = listOf(writable)
            var next: (() -> Unit)? = null
            var called = false
            val unbind = PluginHooks.bindTranscriptImporter { _, ensureAllowed ->
                called = true
                if (replace) next = PluginHooks.bindTranscriptImporter { _, _ -> error("wrong owner") }
                else installed.value = listOf(writable.copy(transcriptImportEnabled = false))
                ensureAllowed()
                error("commit after revocation")
            }
            try {
                assertTrue(runCatching { write { prepared() } }.exceptionOrNull() is IOException)
                assertTrue(called)
                assertFalse(root.exists())
            } finally {
                unbind()
                next?.invoke()
            }
        }
    }

    @Test
    fun publishesOnlyForOneRequestAndAlwaysCleansUp() = runBlocking {
        val request = single()
        val result = preview(request) {
            assertEquals(true, request.opt("transcriptPreview"))
            assertEquals(listOf("one.json"), root.resolve("transcripts").list()!!.toList())
            assertEquals("first", root.resolve("transcripts/one.json").readText())
            JSONObject().put("text", "preview")
        }
        assertEquals("preview", result.getString("text"))
        assertFalse(root.exists())
        assertTrue(runCatching {
            preview(batch()) {
                assertEquals(setOf("one.json", "two.md"), root.resolve("transcripts").list()!!.toSet())
                throw IOException("plugin stopped")
            }
        }.exceptionOrNull() is IOException)
        assertFalse(root.exists())
        assertEquals("first", source.resolve("transcripts/one.json").readText())
    }

    @Test
    fun requiresTheCurrentGrantAndExactToolArguments() = runBlocking {
        for (request in listOf(single().put("name", "other"), single().apply { getJSONObject("arguments").put("dryRun", "true") },
            single().apply { getJSONObject("arguments").put("path", "transcripts/../one.json") },
            batch().apply { getJSONObject("arguments").put("dir", ".") })) {
            assertTrue(runCatching { preview(request) { error("unexpected tool") } }.exceptionOrNull() is IOException)
        }
        for (changed in listOf(entry.copy(projectPath = null), entry.copy(generation = 4), entry.copy(installedFrom = null))) {
            installed.value = listOf(changed)
            assertTrue(runCatching {
                preview(single().put("transcriptPreview", true)) { error("unexpected tool") }
            }.exceptionOrNull() is IOException)
        }
        assertFalse(root.exists())
    }

    @Test
    fun revocationAndWorkspaceChangesCancelAnActivePreview() = runBlocking {
        val start = selection.value
        for (switch in listOf(true, false)) {
            installed.value = listOf(entry)
            selection.value = start
            var started = false
            val failure = runCatching {
                withTimeout(3_000) {
                    preview(single()) {
                        started = true
                        if (switch) selection.value = start.copy(current = WorkspaceFolder(folder.root.absolutePath, "B"))
                        else installed.value = listOf(entry.copy(projectPath = null))
                        awaitCancellation()
                    }
                }
            }.exceptionOrNull()
            assertTrue(started && failure is IOException)
            assertFalse(root.exists())
        }
    }
}
