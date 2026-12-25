package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.share.SharedChatDocument
import io.github.mangi.eta.data.share.SharedChatMessage
import java.io.IOException
import org.json.JSONObject

internal fun transcriptImportDenied(): Nothing = throw IOException(AppStrings.get(
    R.string.maple_plugin_transcript_import_required,
    "Import permission has not been granted. Use dryRun=true to preview without writing a conversation.",
))

internal fun invalidTranscriptImport(): Nothing = throw IOException(AppStrings.get(
    R.string.maple_plugin_transcript_import_invalid,
    "Expected plain text with at most 500 messages and 512 KiB of content.",
))

internal fun transcriptImportUnavailable(): Nothing = throw IOException(AppStrings.get(
    R.string.maple_plugin_transcript_import_unavailable,
    "No host window is available to create the new conversation.",
))

/** Consume the parser's private handoff. Only the native commit receipt goes back to the model. */
internal suspend fun persistPluginTranscript(
    result: JSONObject,
    writer: suspend (SharedChatDocument, () -> Unit) -> String,
    checkGrant: () -> Unit,
): JSONObject {
    val doc = result.optJSONObject("transcriptImport") ?: invalidTranscriptImport()
    val title = doc.opt("title") as? String ?: invalidTranscriptImport()
    val rows = doc.optJSONArray("messages") ?: invalidTranscriptImport()
    val encoder = Charsets.UTF_8.newEncoder()
    if (result.length() != 1 || doc.length() != 2 || rows.length() !in 1..500 ||
        title.length > 256 || !encoder.canEncode(title) || '\u0000' in title
    ) invalidTranscriptImport()
    var remaining = 512 * 1024
    val messages = List(rows.length()) { index ->
        val row = rows.optJSONObject(index) ?: invalidTranscriptImport()
        val role = row.opt("role") as? String ?: invalidTranscriptImport()
        val content = row.opt("content") as? String ?: invalidTranscriptImport()
        if (row.length() != 2 || role != SharedChatMessage.ROLE_USER && role != SharedChatMessage.ROLE_ASSISTANT ||
            content.isBlank() || '\u0000' in content || content.length > remaining || !encoder.canEncode(content)
        ) invalidTranscriptImport()
        remaining -= content.toByteArray(Charsets.UTF_8).size
        if (remaining < 0) invalidTranscriptImport()
        SharedChatMessage(role, content)
    }
    fun ensureAllowed() {
        checkGrant()
        if (PluginHooks.transcriptImporter() !== writer) transcriptImportUnavailable()
    }
    ensureAllowed()
    val id = writer(SharedChatDocument(title = title, messages = messages), ::ensureAllowed)
    return JSONObject().put("text", AppStrings.get(
        R.string.maple_plugin_transcript_import_done, "Created conversation %1\$s with %2\$d messages.", id, messages.size,
    ))
}
