package io.github.mangi.eta.ui.components.plugin

import io.github.mangi.eta.agent.plugin.PluginEntry
import java.net.URI
import org.json.JSONArray
import org.json.JSONObject

internal class PluginEffectFailure(val code: String, val detail: String = "") : Exception(code)

internal fun pluginEffectCurrent(target: PluginTarget, installed: List<PluginEntry>, sessionId: String): Boolean =
    (target.sessionId.isEmpty() || target.sessionId == sessionId) && installed.any {
        it.name == target.entry.name && it.version == target.entry.version &&
            it.generation == target.entry.generation && it.generation > 0 && it.enabled && it.error == null &&
            it.native.optString("state", "ok") == "ok" && it.isSurfaceEnabled(target.surface) &&
            it.pluginCatalogEnabled == target.entry.pluginCatalogEnabled
    }

internal fun pluginEffectScope(target: PluginTarget): JSONObject = JSONObject().apply {
    if (target.sessionId.isNotEmpty()) put("sessionId", target.sessionId)
    if (target.messageId.isNotEmpty()) put("messageId", target.messageId)
    if (target.turnId.isNotEmpty()) put("turnId", target.turnId)
    val extraScope = target.extra.optJSONObject("scope") ?: target.extra
    listOf("callId", "path", "artifactId", "hunk", "cwd", "backend").forEach { key ->
        val value = extraScope.opt(key)
        if (value is String && value.isNotEmpty()) put(key, value)
    }
}

internal fun pluginEffectWants(target: PluginTarget): List<String> {
    val allowed = when (target.surface) {
        "composer.actions", "composer.tools", "composer.commands" -> listOf("draft", "clipboard")
        "message.actions" -> listOf("message")
        "diff.actions" -> listOf("diff")
        else -> emptyList()
    }
    val wants = target.entry.native.optJSONArray("wants") ?: return emptyList()
    val declared = (0 until wants.length()).mapNotNull { wants.opt(it) as? String }.toSet()
    return allowed.filter(declared::contains)
}

/** Cap context by UTF-8 bytes without splitting a surrogate pair or encoded character. */
internal fun pluginEffectContextText(text: String, maxBytes: Int = 16_384): String {
    if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
    var end = 0
    var bytes = 0
    while (end < text.length) {
        val point = text.codePointAt(end)
        val width = when {
            point <= 0x7f -> 1
            point <= 0x7ff -> 2
            point <= 0xffff -> 3
            else -> 4
        }
        if (bytes + width > maxBytes) break
        bytes += width
        end += Character.charCount(point)
    }
    return text.substring(0, end)
}

internal fun pluginEffectList(value: Any?): List<JSONObject> {
    val raw = when (value) {
        is JSONArray -> (0 until value.length()).map(value::opt)
        is JSONObject -> listOf(value)
        null, JSONObject.NULL -> emptyList()
        else -> throw PluginEffectFailure("invalid-effect")
    }
    if (raw.size > 4) throw PluginEffectFailure("too-many-effects")
    return raw.map { item ->
        val effect = item as? JSONObject ?: throw PluginEffectFailure("invalid-effect")
        val explicitType = effect.opt("type") as? String
        val normalized = if (explicitType != null) JSONObject(effect.toString()) else {
            if (effect.length() != 1) throw PluginEffectFailure("invalid-effect")
            val type = effect.keys().next()
            val body = effect.opt(type)
            when (type) {
                "insert", "copy", "toast" -> JSONObject().put("text", body)
                "link" -> JSONObject().put("url", body)
                "open" -> (body as? JSONObject)?.let { JSONObject(it.toString()) }
                    ?: JSONObject().put("page", body)
                "command" -> (body as? JSONObject)?.let { JSONObject(it.toString()) }
                    ?: JSONObject().put("name", body)
                "refresh" -> JSONObject().apply { if (body is String) put("id", body) }
                "patch" -> JSONObject().put("data", body)
                else -> throw PluginEffectFailure("unsupported-effect", type)
            }.put("type", type)
        }
        validatePluginEffect(normalized)
        normalized
    }
}

private fun validatePluginEffect(effect: JSONObject) {
    val type = effect.optString("type")
    fun text(key: String, max: Int) {
        val value = effect.opt(key) as? String ?: throw PluginEffectFailure("invalid-effect", type)
        if (value.isBlank() || value.codePointCount(0, value.length) > max) {
            throw PluginEffectFailure("invalid-effect", type)
        }
    }
    when (type) {
        "insert" -> text("text", 2_000)
        "copy" -> text("text", 8_000)
        "toast" -> text("text", 120)
        "command" -> {
            val name = effect.optString("name")
            if (!Regex("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}").matches(name) || name == "permission") {
                throw PluginEffectFailure("invalid-effect", type)
            }
            if (effect.has("args")) {
                val args = effect.opt("args") as? String ?: throw PluginEffectFailure("invalid-effect", type)
                if (args.codePointCount(0, args.length) > 500) throw PluginEffectFailure("invalid-effect", type)
            }
        }
        "link" -> {
            text("url", 2_048)
            val uri = runCatching { URI(effect.getString("url")) }.getOrNull()
            if (uri?.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null) {
                throw PluginEffectFailure("invalid-effect", type)
            }
        }
        "open" -> {
            text("page", 100)
            if (effect.has("params") && effect.opt("params") !is JSONObject) {
                throw PluginEffectFailure("invalid-effect", type)
            }
        }
        "patch" -> {
            val patch = effect.optJSONObject("data") ?: throw PluginEffectFailure("invalid-effect", type)
            if (patch.toString().toByteArray(Charsets.UTF_8).size > 16_384) {
                throw PluginEffectFailure("invalid-effect", type)
            }
        }
        "refresh" -> Unit
        "attach" -> pluginAttachmentSpec(effect)
        // The picker validates bridge-issued tokens and field schemas immediately before use.
        "pickFile", "pickImage", "prompt" -> Unit
        "overlay" -> {
            val id = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,39}")
            if (effect.optString("op") !in setOf("show", "hide") ||
                !id.matches(effect.optString("id")) || !id.matches(effect.optString("instance")) ||
                !Regex("[A-Za-z0-9_-]{32}").matches(effect.optString("lease"))) {
                throw PluginEffectFailure("invalid-effect", type)
            }
        }
        else -> throw PluginEffectFailure("unsupported-effect", type)
    }
}

internal fun pluginEffectTerminalText(text: String): String {
    val command = when {
        text.endsWith("\r\n") -> text.dropLast(2)
        text.endsWith('\r') || text.endsWith('\n') -> text.dropLast(1)
        else -> text
    }.trim(' ')
    if (command.isBlank() || command.codePointCount(0, command.length) > 512 || command.any {
            it.code < 0x20 || it.code in 0x7f..0x9f || it == '\u2028' || it == '\u2029'
        }) {
        throw PluginEffectFailure("terminal-input")
    }
    return command
}

/** RFC 7386: null deletes a member, objects merge, arrays replace in full. */
internal fun pluginEffectMerge(target: JSONObject, patch: JSONObject): JSONObject =
    JSONObject(target.toString()).apply {
        patch.keys().forEach { key ->
            val value = patch.opt(key)
            when (value) {
                JSONObject.NULL, null -> remove(key)
                is JSONObject -> put(key, pluginEffectMerge(optJSONObject(key) ?: JSONObject(), value))
                is JSONArray -> put(key, JSONArray(value.toString()))
                else -> put(key, value)
            }
        }
    }

internal data class PluginPanelSnapshot(
    val view: JSONObject,
    val data: JSONObject,
    val rev: String?,
    val live: Boolean,
    val awaitingPatch: Boolean = false,
) {
    fun patch(patch: JSONObject): PluginPanelSnapshot =
        copy(data = pluginEffectMerge(data, patch), awaitingPatch = true)

    /** Null asks the caller to fetch a full snapshot after a mismatched delta base. */
    fun update(response: JSONObject): PluginPanelSnapshot? {
        val nextRev = response.opt("rev") as? String
        if (response.optString("t") == "patch") {
            if (response.opt("base") != rev) return null
            val merge = response.optJSONObject("merge") ?: return null
            return copy(data = pluginEffectMerge(data, merge), rev = nextRev, awaitingPatch = false)
        }
        // A feed flush is limited to 4 Hz. A just-read old snapshot must not undo an invoke's patch.
        if (awaitingPatch && nextRev == rev) return this
        if (pluginPanelOlderRevision(nextRev, rev)) return this
        return copy(
            view = response.optJSONObject("view") ?: view,
            data = if (response.has("data")) response.optJSONObject("data") ?: JSONObject() else data,
            rev = nextRev ?: rev,
            live = response.optBoolean("live", live),
            awaitingPatch = false,
        )
    }
}

private fun pluginPanelOlderRevision(candidate: String?, current: String?): Boolean {
    if (candidate == null || current == null) return false
    val nextEpoch = candidate.substringBeforeLast('.', "")
    val currentEpoch = current.substringBeforeLast('.', "")
    if (nextEpoch.isEmpty() || nextEpoch != currentEpoch) return false
    val nextSequence = candidate.substringAfterLast('.').toLongOrNull() ?: return false
    val currentSequence = current.substringAfterLast('.').toLongOrNull() ?: return false
    return nextSequence < currentSequence
}
