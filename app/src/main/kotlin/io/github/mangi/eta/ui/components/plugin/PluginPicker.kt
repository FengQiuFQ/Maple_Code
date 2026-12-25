package io.github.mangi.eta.ui.components.plugin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.plugin.PluginStore
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal data class PluginPickerPromptRequest(val prompt: PluginPickerPrompt, val reply: CompletableDeferred<JSONObject>)
internal data class PluginPickerProgress(val name: String, val bytes: Long, val total: Long?, val job: Job)

/** Each host owns one launcher. Late results stay bound to their original waiter. */
@Composable
internal fun rememberPluginPicker(): PluginPicker {
    val context = LocalContext.current
    var outstanding by rememberSaveable { mutableStateOf(false) }
    var selection by remember { mutableStateOf<CompletableDeferred<List<Uri>?>?>(null) }
    var prompt by remember { mutableStateOf<PluginPickerPromptRequest?>(null) }
    var progress by remember { mutableStateOf<PluginPickerProgress?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        outstanding = false
        val waiter = selection
        selection = null
        if (waiter?.isActive == true) {
            val selected = if (result.resultCode == Activity.RESULT_OK) {
                buildList {
                    result.data?.data?.let(::add)
                    result.data?.clipData?.let { clip ->
                        // A fifth item is enough to reject an over-budget selection.
                        for (index in 0 until clip.itemCount.coerceAtMost(5)) add(clip.getItemAt(index).uri)
                    }
                }.distinct().takeIf { it.isNotEmpty() }
            } else null
            waiter.complete(selected)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            selection?.cancel()
            prompt?.reply?.cancel()
        }
    }
    PluginPickerPromptDialog(request = prompt)
    PluginPickerProgressDialog(progress = progress)
    val busyMessage = stringResource(R.string.maple_plugin_picker_busy)
    return remember(context, launcher, busyMessage) {
        PluginPicker(
            context = context,
            select = { images, maxFiles ->
                if (outstanding) error(busyMessage)
                val waiter = CompletableDeferred<List<Uri>?>()
                selection = waiter
                outstanding = true
                try {
                    launcher.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = if (images) "image/*" else "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, maxFiles > 1)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                } catch (error: Exception) {
                    outstanding = false
                    if (selection === waiter) selection = null
                    throw error
                }
                try { waiter.await() }
                finally {
                    // Keep the outstanding marker until Android returns that exact launch.
                    if (selection === waiter) selection = null
                }
            },
            ask = { model ->
                val request = PluginPickerPromptRequest(model, CompletableDeferred())
                prompt = request
                try { request.reply.await() }
                finally { if (prompt === request) prompt = null }
            },
            onProgress = { progress = it },
        )
    }
}

internal class PluginPicker internal constructor(
    private val context: Context,
    private val select: suspend (images: Boolean, maxFiles: Int) -> List<Uri>?,
    private val ask: suspend (PluginPickerPrompt) -> JSONObject,
    private val onProgress: (PluginPickerProgress?) -> Unit,
) {
    private val mutex = Mutex()

    suspend fun execute(target: PluginTarget, effect: JSONObject): JSONObject? {
        if (!mutex.tryLock()) error(context.getString(R.string.maple_plugin_picker_busy))
        val isPrompt = effect.optString("type") == "prompt"
        val request = effect.optString(if (isPrompt) "promptId" else "request")
        var delivered = false
        var abandonedStatus = "error"
        try {
            if (!PluginPickerToken.matches(request)) error(context.getString(R.string.maple_plugin_picker_expired))
            return withTimeout(299_000) {
                if (isPrompt) {
                    val model = parsePluginPickerPrompt(effect)
                        ?: error(context.getString(R.string.maple_plugin_picker_invalid_prompt))
                    val value = ask(model)
                    delivered = true
                    PluginStore.request(target.entry, "invoke", promptBody(target, effect, value))
                } else {
                    if (effect.optString("type") !in setOf("pickFile", "pickImage")) {
                        error(context.getString(R.string.maple_plugin_picker_invalid_selection))
                    }
                    val maxFiles = effect.optInt("maxFiles", 1)
                    if (maxFiles !in 1..4) error(context.getString(R.string.maple_plugin_picker_invalid_selection))
                    val images = effect.optString("type") == "pickImage"
                    val uris = select(images, maxFiles)
                    if (uris == null) {
                        delivered = true
                        complete(target, request, "cancelled")
                    } else {
                        if (uris.size > maxFiles) error(context.getString(R.string.maple_plugin_picker_too_many, maxFiles))
                        val perFile = effect.optLong("maxBytes", PluginPickerFileBytes).coerceAtMost(PluginPickerFileBytes)
                        val total = effect.optLong("maxTotalBytes", PluginPickerTotalBytes).coerceAtMost(PluginPickerTotalBytes)
                        if (perFile <= 0 || total <= 0) error(context.getString(R.string.maple_plugin_picker_invalid_selection))
                        var bytes = 0L
                        val job = currentCoroutineContext().job
                        uris.forEach { uri -> bytes += transfer(target, request, uri, images, perFile, total - bytes, job) }
                        delivered = true
                        complete(target, request, "selected")
                    }
                }
            }
        } catch (error: TimeoutCancellationException) {
            abandonedStatus = "cancelled"
            throw IllegalStateException(context.getString(R.string.maple_plugin_picker_expired), error)
        } catch (error: CancellationException) {
            abandonedStatus = "cancelled"
            throw error
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { onProgress(null) }
            if (!delivered && PluginPickerToken.matches(request)) {
                withContext(NonCancellable) {
                    withTimeoutOrNull(3_000) {
                        runCatching {
                            if (isPrompt) PluginStore.request(target.entry, "invoke", promptBody(target, effect, JSONObject().put("submitted", false)))
                            else complete(target, request, abandonedStatus)
                        }
                    }
                }
            }
            mutex.unlock()
        }
    }

    private fun promptBody(target: PluginTarget, effect: JSONObject, value: JSONObject): JSONObject = JSONObject()
        .put("v", 1).put("pkg", target.entry.name).put("id", target.item.optString("id"))
        .put("surface", if (target.surface == "panels") "panel" else target.surface)
        .put("scope", pluginEffectScope(target)).put("action", effect.getString("action"))
        .put("promptId", effect.getString("promptId")).put("value", value).put("userGesture", true)

    private suspend fun complete(target: PluginTarget, request: String, status: String): JSONObject =
        PluginStore.request(target.entry, "picker.complete", JSONObject().put("request", request).put("status", status))

    private suspend fun transfer(
        target: PluginTarget,
        request: String,
        uri: Uri,
        images: Boolean,
        perFile: Long,
        remaining: Long,
        job: Job,
    ): Long = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        var name = ""
        var size: Long? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIndex >= 0 && !cursor.isNull(nameIndex)) name = pluginPickerFileName(cursor.getString(nameIndex))
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex).takeIf { it >= 0 }
                }
            }
            if (name.isEmpty()) name = context.getString(R.string.maple_plugin_picker_file_name)
            if (size?.let { it > perFile || it > remaining } == true) error(context.getString(R.string.maple_plugin_picker_too_large))
            val mediaType = resolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            if (images && !mediaType.startsWith("image/")) error(context.getString(R.string.maple_plugin_picker_not_image))
            val mime = mediaType.takeIf { Regex("[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,63}/[a-zA-Z0-9][a-zA-Z0-9!#$&^_.+-]{0,63}").matches(it) }
                ?: "application/octet-stream"
            withContext(Dispatchers.Main.immediate) { onProgress(PluginPickerProgress(name, 0, size, job)) }
            val begin = JSONObject().put("request", request).put("name", name).put("mediaType", mime)
            size?.let { begin.put("bytes", it) }
            val upload = PluginStore.request(target.entry, "picker.begin", begin).getString("upload")
            var sent = 0L
            val input = resolver.openInputStream(uri) ?: error(context.getString(R.string.maple_plugin_picker_open_failed))
            input.use {
                val buffer = ByteArray(PluginPickerChunkBytes)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = it.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    if (sent + count > perFile || sent + count > remaining) error(context.getString(R.string.maple_plugin_picker_too_large))
                    PluginStore.request(target.entry, "picker.chunk", JSONObject().put("upload", upload)
                        .put("data", Base64.encodeToString(buffer, 0, count, Base64.NO_WRAP)))
                    sent += count
                    withContext(Dispatchers.Main.immediate) { onProgress(PluginPickerProgress(name, sent, size, job)) }
                }
            }
            val file = PluginStore.request(target.entry, "picker.end", JSONObject().put("upload", upload)).getJSONObject("file")
            if (file.getLong("bytes") != sent) error(context.getString(R.string.maple_plugin_picker_incomplete))
            sent
        } catch (error: SecurityException) {
            throw IllegalStateException(context.getString(R.string.maple_plugin_picker_permission_expired), error)
        } catch (error: IOException) {
            throw IllegalStateException(error.localizedMessage ?: context.getString(R.string.maple_plugin_picker_open_failed), error)
        }
    }
}
