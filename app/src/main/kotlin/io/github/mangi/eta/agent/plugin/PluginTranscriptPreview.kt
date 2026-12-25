package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.files.BlockedPaths
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.workspace.WorkspaceSelection
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One approved tool call owns this read-only snapshot. Never mount the source workspace. */
internal suspend fun runPluginTranscriptPreview(
    entry: PluginEntry,
    request: JSONObject,
    installed: StateFlow<List<PluginEntry>>,
    workspace: StateFlow<WorkspaceSelection>,
    root: File,
    isBlocked: (File) -> Boolean = BlockedPaths.policy().let { policy -> { policy.match(it.absolutePath) != null } },
    invoke: suspend () -> JSONObject,
): JSONObject = coroutineScope {
    fun denied(): Nothing = throw IOException(AppStrings.get(R.string.maple_plugin_transcript_required,
        "Allow transcript preview for this workspace in plugin details."))
    fun invalid(): Nothing = throw IOException(AppStrings.get(R.string.maple_plugin_transcript_path,
        "Choose a file in transcripts/ or the transcripts directory for batch preview."))
    request.remove("transcriptImport")
    val args = request.optJSONObject("arguments") ?: invalid()
    val writing = args.opt("dryRun") == false
    val folder = entry.projectPath?.takeIf { File(it).isAbsolute } ?: denied()
    fun allowed(entries: List<PluginEntry>, selection: WorkspaceSelection): Boolean {
        val current = entries.singleOrNull { it.name == entry.name } ?: return false
        return current.supportsTranscriptPreview && current.version == entry.version && current.enabled &&
            current.error == null && current.generation > 0 && current.generation == entry.generation &&
            current.projectPath == folder && selection.current.path == folder && selection.unavailable == null &&
            (!writing || current.matchesTranscriptImport(entry))
    }
    fun checkGrant() {
        ensureActive()
        if (!entry.supportsTranscriptPreview || !allowed(installed.value, workspace.value)) {
            if (writing) transcriptImportDenied()
            denied()
        }
    }
    checkGrant()
    if (!writing && args.opt("dryRun") != true) throw IOException(AppStrings.get(R.string.maple_plugin_transcript_dry_run,
        "Preview requires dryRun=true. No session was written."))
    if (writing && (request.opt("name") != "transcript_import" ||
        (request.opt("sessionId") as? String).isNullOrBlank() || (request.opt("callId") as? String).isNullOrBlank() ||
        args.keys().asSequence().any { it !in setOf("path", "dryRun", "title") } ||
        args.has("title") && ((args.opt("title") as? String)?.length ?: -1) !in 0..256)
    ) invalidTranscriptImport()
    val file = when (request.opt("name") as? String) {
        "transcript_import" -> (args.opt("path") as? String)?.takeIf { it.startsWith("transcripts/") }
            ?.removePrefix("transcripts/") ?: invalid()
        "transcript_batch_import" -> {
            if (entry.name != "dshgo-transcript-import" || args.opt("dir") != "transcripts") invalid()
            null
        }
        else -> invalid()
    }
    val writer = if (writing) PluginHooks.transcriptImporter() ?: transcriptImportUnavailable() else null
    val staging = Files.createTempDirectory(root.parentFile!!.parentFile!!.toPath(), "transcript-")
    val revoked = launch(start = CoroutineStart.UNDISPATCHED) {
        combine(installed, workspace, ::allowed).first { !it }
        if (writing) transcriptImportDenied()
        denied()
    }
    try {
        val destination = Files.createDirectory(staging.resolve("transcripts"))
        stagePluginTranscripts(File(folder), destination.toFile(), file, isBlocked)
        if (writing) {
            // Node's UTF-8 string decoder replaces invalid bytes. Never persist that lossy conversion.
            try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(destination.resolve(checkNotNull(file)))))
            } catch (_: CharacterCodingException) {
                invalidTranscriptImport()
            }
            request.put("transcriptImport", true)
        }
        checkGrant()
        Files.move(staging, root.toPath(), ATOMIC_MOVE)
        request.put("transcriptPreview", true)
        val result = try {
            invoke()
        } catch (error: IOException) {
            // Parser errors can contain source excerpts. Keep them out of the calling model.
            if (writing) invalidTranscriptImport()
            throw error
        }
        checkGrant()
        if (writer == null) result else persistPluginTranscript(result, writer, ::checkGrant)
    } finally {
        revoked.cancel()
        request.remove("transcriptImport")
        deletePluginDirectory(staging.toFile())
        deletePluginDirectory(root)
    }
}
