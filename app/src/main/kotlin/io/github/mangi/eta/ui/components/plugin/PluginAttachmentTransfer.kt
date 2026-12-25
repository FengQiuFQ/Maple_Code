package io.github.mangi.eta.ui.components.plugin

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.BoundedFileCopy
import io.github.mangi.eta.agent.device.AgentFileReferenceGateway
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.terminal.TerminalPrivateStorage
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Adds a verified private file through the current chat's existing attachment controller. */
internal val LocalPluginAttach = staticCompositionLocalOf<(suspend (File, String, () -> Boolean) -> Unit)?> { null }

internal suspend fun pluginTransferAttachment(
    context: Context,
    target: PluginTarget,
    effect: JSONObject,
    current: () -> Boolean,
    attach: suspend (File, String, () -> Boolean) -> Unit,
) {
    val spec = pluginAttachmentSpec(effect)
    val directory = File(TerminalPrivateStorage.workspace(context.filesDir), "imports/${UUID.randomUUID()}")
    val file = File(directory, AgentFileReferenceGateway.safeImportName(spec.name))
    var handedOff = false
    try {
        withContext(Dispatchers.IO) {
            if (!directory.mkdirs()) error(context.getString(R.string.capability_import_failed))
            var mime: String? = null
            file.outputStream().use { output ->
                var offset = 0L
                var total: Long? = null
                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (!withContext(Dispatchers.Main.immediate) { current() }) throw CancellationException("Plugin action changed")
                    val reply = PluginStore.request(target.entry, "attachment.read", JSONObject()
                        .put("src", spec.src).put("offset", offset).put("maxBytes", PluginAttachmentChunkBytes))
                    val chunk = pluginAttachmentChunk(reply, spec, offset, total)
                    if (mime != null && mime != chunk.mediaType) throw PluginEffectFailure("attachment-data")
                    total = chunk.bytes
                    mime = chunk.mediaType
                    val allowance = BoundedFileCopy.availableWriteAllowance(directory)
                    if (allowance != null && allowance < chunk.bytes - offset) {
                        error(context.getString(R.string.capability_import_insufficient_storage))
                    }
                    output.write(chunk.data)
                    offset += chunk.data.size
                    if (chunk.eof) break
                }
            }
            withContext(Dispatchers.Main.immediate) {
                if (!current()) throw CancellationException("Plugin action changed")
                // The controller now owns cleanup, including cancellation after its state update.
                handedOff = true
                attach(file, mime ?: "application/octet-stream", current)
            }
        }
    } finally {
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            if (!handedOff) file.delete()
            if (directory.list()?.isEmpty() == true) directory.delete()
        }
    }
}
