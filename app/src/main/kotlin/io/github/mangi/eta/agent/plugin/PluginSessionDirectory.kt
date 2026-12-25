package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.data.db.StoredConversationIds
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val directoryId = Regex("[A-Za-z0-9_.:-]{1,128}")

internal fun matchesSessionPackage(dir: File, manifest: JSONObject): Boolean {
    val main = "./lib/plugin.js"
    if (manifest.opt("main") != main || manifest.optJSONObject("exports")?.opt(".") != main) return false
    val (size, expected) = when ("${manifest.optString("name")}@${manifest.optString("version")}") {
        "dshgo-session-admin@0.2.1" -> 19_703L to "2fe460de42f092cd7e37c253df220155e9fe695a0903c2fad608001454d4142b"
        "dsh-transcript-import@0.1.0" -> 44_418L to "1590ad719f526f70f3237add9a8482e735996a989b9a9b228afcbf2101775889"
        "dshgo-transcript-import@0.1.11" -> 57_924L to "d6d9b83c61cee8faaa062c505b9054cd480275085e13153fcbf260e1fd20f91d"
        else -> return false
    }
    return matchesPinnedPluginEntry(dir, "lib/plugin.js", size, expected)
}

internal fun matchesPinnedPluginEntry(dir: File, relative: String, size: Long, expected: String): Boolean {
    val file = File(dir, relative)
    if (file.canonicalFile != File(dir.canonicalFile, relative) || !file.isFile || file.length() != size) return false
    val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    return hash == expected
}

/** A single approved session_list gets a bounded ID projection, never a session store. */
internal suspend fun runPluginSessionDirectory(
    entry: PluginEntry,
    request: JSONObject,
    installed: StateFlow<List<PluginEntry>>,
    read: suspend (Int) -> StoredConversationIds,
    invoke: suspend () -> JSONObject,
): JSONObject = coroutineScope {
    fun allowed(entries: List<PluginEntry>) =
        entries.singleOrNull { it.name == entry.name }?.matchesSessionDirectory(entry) == true
    fun denied(): Nothing = throw IOException(AppStrings.get(R.string.maple_plugin_session_directory_required,
        "Conversation directory access is off. Enable it in plugin details, then try again."))
    fun invalid(): Nothing = throw IOException(AppStrings.get(R.string.maple_plugin_session_directory_invalid,
        "The conversation directory request parameters are invalid."))
    if (!allowed(installed.value)) denied()
    val args = request.optJSONObject("arguments") ?: invalid()
    if (request.opt("name") != "session_list" ||
        args.keys().asSequence().any { it !in setOf("limit", "withTitles", "includeSubagents") } ||
        args.has("withTitles") && args.opt("withTitles") != false ||
        args.has("includeSubagents") && args.opt("includeSubagents") != false
    ) invalid()
    // Upstream applies floor *after* testing positivity, so 0.2 asks for just the count.
    val number = if (args.has("limit")) {
        (args.opt("limit") as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: invalid()
    } else 500.0
    val limit = if (number > 0) number.toInt().coerceAtMost(2000) else 500
    val revoked = launch(start = CoroutineStart.UNDISPATCHED) {
        installed.first { !allowed(it) }
        denied()
    }
    try {
        val page = read(limit)
        ensureActive()
        if (!allowed(installed.value)) denied()
        if (page.ids.size != minOf(limit, page.total) || page.ids.distinct().size != page.ids.size ||
            page.ids.any { !directoryId.matches(it) }
        ) throw IOException(AppStrings.get(R.string.maple_plugin_session_directory_failed,
            "The saved conversation directory data does not match the required format."))
        request.put("sessionDirectory", JSONObject().put("total", page.total).put("ids", JSONArray(page.ids)))
        val result = invoke()
        if (!allowed(installed.value)) denied()
        result
    } finally {
        revoked.cancel()
        request.remove("sessionDirectory")
    }
}
