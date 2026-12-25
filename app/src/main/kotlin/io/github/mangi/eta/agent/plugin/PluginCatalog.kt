package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun matchesCatalogPackage(dir: File, manifest: JSONObject): Boolean =
    manifest.opt("name") == "dsh-go-plugin-alias" && manifest.opt("version") == "1.0.2" &&
        manifest.opt("main") == "lib/index.js" && !manifest.has("exports") &&
        matchesPinnedPluginEntry(dir, "lib/index.js", 31_112L,
            "eb34e19b23a82c3c4a4e114e1370d9eb8c98feb636a846052d39d45996884452")

/** Project only live enablement, never registry settings, versions, paths or credentials. */
internal suspend fun runPluginCatalog(
    entry: PluginEntry,
    request: JSONObject,
    installed: StateFlow<List<PluginEntry>>,
    invoke: suspend () -> JSONObject,
): JSONObject = coroutineScope {
    request.remove("pluginCatalog")
    fun allowed(entries: List<PluginEntry>) =
        entries.singleOrNull { it.name == entry.name }?.matchesPluginCatalog(entry) == true
    val snapshot = installed.value
    if (!allowed(snapshot)) return@coroutineScope invoke()
    if (snapshot.size > 512) packageFailure(R.string.maple_plugin_process_message_large,
        "The plugin message exceeds the size limit.")
    fun stale(): Nothing = packageFailure(R.string.maple_plugin_store_stale,
        "The plugin has stopped or restarted. Open the action again.")
    val catalog = JSONArray()
    for (plugin in snapshot) {
        catalog.put(JSONObject().put("name", plugin.name)
            .put("enabled", plugin.enabled && plugin.generation > 0 && plugin.error == null))
    }
    val revoked = launch(start = CoroutineStart.UNDISPATCHED) {
        installed.first { !allowed(it) }
        stale()
    }
    try {
        ensureActive()
        request.put("pluginCatalog", catalog)
        invoke().also { if (!allowed(installed.value)) stale() }
    } finally {
        revoked.cancel()
        request.remove("pluginCatalog")
    }
}
