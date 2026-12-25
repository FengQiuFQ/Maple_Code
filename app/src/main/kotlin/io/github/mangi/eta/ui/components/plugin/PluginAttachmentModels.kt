package io.github.mangi.eta.ui.components.plugin

import java.util.Base64
import org.json.JSONObject

internal const val PluginAttachmentChunkBytes = 24 * 1024
internal const val PluginAttachmentMaxBytes = 8L * 1024 * 1024
private const val PluginAttachmentAssetBytes = 1024L * 1024
private val PluginAttachmentMime = Regex("[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,63}/[A-Za-z0-9][A-Za-z0-9!#$&^_.+-]{0,63}")

internal data class PluginAttachmentSpec(val src: String, val name: String, val mediaType: String?, val bytes: Long?) {
    val maxBytes: Long get() = if (src.startsWith("asset:")) PluginAttachmentAssetBytes else PluginAttachmentMaxBytes
}

internal fun pluginAttachmentSpec(effect: JSONObject): PluginAttachmentSpec {
    fun invalid(): Nothing = throw PluginEffectFailure("invalid-effect", "attach")
    val src = effect.opt("src") as? String ?: invalid()
    val validSource = when {
        src.startsWith("stage:") -> Regex("[A-Za-z0-9_-]{32}").matches(src.removePrefix("stage:"))
        src.startsWith("asset:") -> src.removePrefix("asset:").let { path ->
            path.isNotEmpty() && path.length <= 512 && !path.contains('\\') && !path.contains(':') &&
                path.none { it.isISOControl() } &&
                path.split('/').all { it.isNotEmpty() && it != "." && it != ".." } &&
                Regex(".*\\.(png|jpe?g|webp|gif)", RegexOption.IGNORE_CASE).matches(path)
        }
        else -> false
    }
    if (!validSource) invalid()
    val name = effect.opt("name") as? String ?: invalid()
    if (name.isBlank() || name == "." || name == ".." || name.any { it == '/' || it == '\\' || it.isISOControl() } ||
        name.codePointCount(0, name.length) > 128) invalid()
    val mediaType = if (effect.has("mediaType")) effect.opt("mediaType") as? String ?: invalid() else null
    if (mediaType != null && !PluginAttachmentMime.matches(mediaType)) invalid()
    val bytes = if (effect.has("bytes")) pluginAttachmentInteger(effect.opt("bytes")) ?: invalid() else null
    val spec = PluginAttachmentSpec(src, name, mediaType, bytes)
    if (bytes != null && bytes !in 1..spec.maxBytes) invalid()
    return spec
}

internal data class PluginAttachmentChunk(val data: ByteArray, val bytes: Long, val mediaType: String, val eof: Boolean)

/** Validate each response before writing it; no path from a plugin is opened on Android. */
internal fun pluginAttachmentChunk(reply: JSONObject, spec: PluginAttachmentSpec, offset: Long, total: Long?): PluginAttachmentChunk {
    fun invalid(): Nothing = throw PluginEffectFailure("attachment-data")
    val bytes = pluginAttachmentInteger(reply.opt("bytes")) ?: invalid()
    if (bytes !in 1..spec.maxBytes || (total != null && total != bytes) || (spec.bytes != null && spec.bytes != bytes) ||
        pluginAttachmentInteger(reply.opt("offset")) != offset) invalid()
    val encoded = reply.opt("data") as? String ?: invalid()
    if (encoded.length > (PluginAttachmentChunkBytes + 2) / 3 * 4) invalid()
    val data = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: invalid()
    if (data.isEmpty() || data.size > PluginAttachmentChunkBytes || Base64.getEncoder().encodeToString(data) != encoded ||
        offset + data.size > bytes) invalid()
    val eof = reply.opt("eof") as? Boolean ?: invalid()
    if (eof != (offset + data.size == bytes)) invalid()
    val mediaType = if (reply.has("mediaType")) reply.opt("mediaType") as? String ?: invalid()
        else spec.mediaType ?: "application/octet-stream"
    if (!PluginAttachmentMime.matches(mediaType)) invalid()
    return PluginAttachmentChunk(data, bytes, mediaType, eof)
}

private fun pluginAttachmentInteger(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}
