package io.github.mangi.eta.agent.plugin

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject

/** The callback lives for one tapped action. Provider access never comes from the plugin's own parameters. */
internal suspend fun runPluginModelAction(
    entry: PluginEntry,
    request: JSONObject,
    installed: StateFlow<List<PluginEntry>>,
    context: suspend (String) -> PluginHostContext?,
    infer: suspend (PluginModelRoute, JSONObject) -> JSONObject = ::runPluginTextInference,
    invoke: suspend (suspend (JSONObject) -> JSONObject) -> JSONObject,
): JSONObject = coroutineScope {
    val rewrite = entry.supportsDraftRewrite
    fun stale(): Nothing = throw IOException(if (rewrite) {
        AppStrings.get(R.string.maple_plugin_rewrite_unavailable, "Reopen the prompt enhancement action.")
    } else AppStrings.get(R.string.maple_plugin_model_text_unavailable, "Reopen the batch panel."))
    fun noRoute(): Nothing = throw IOException(AppStrings.get(
        if (rewrite) R.string.maple_plugin_rewrite_route else R.string.maple_plugin_model_text_route,
        "Select a conversation model.",
    ))
    fun current() = installed.value.singleOrNull { it.name == entry.name }
    val session = (request.optJSONObject("scope")?.opt("sessionId") as? String)?.takeIf { it.isNotBlank() } ?: noRoute()
    if (request.opt("v") != 1 || request.opt("pkg") != entry.name || request.opt("userGesture") != true ||
        request.has("sessionId") || request.has("promptId")
    ) stale()
    val input = if (rewrite) {
        if (request.opt("surface") != "composer.actions" || request.opt("id") != "rewrite-draft" ||
            request.has("action") || request.has("value")
        ) stale()
        (request.optJSONObject("context")?.opt("draft") as? String)?.takeIf { it.isNotBlank() } ?: stale()
    } else {
        if (request.opt("surface") != "panel" || request.opt("id") != "batch" || request.opt("action") != "organize") stale()
        request.optJSONObject("value")?.optJSONObject("values")?.opt("data.input") as? String ?: stale()
    }
    if (current()?.modelTextEnabled == false) {
        if (rewrite) throw IOException(AppStrings.get(R.string.maple_plugin_rewrite_required, "Enable prompt enhancement in plugin details."))
        throw IOException(AppStrings.get(R.string.maple_plugin_model_text_required, "Enable model formatting in plugin details."))
    }
    fun checkGrant() {
        if (current()?.matchesModelText(entry) != true) stale()
    }
    suspend fun currentRoute(): PluginModelRoute {
        checkGrant()
        val state = context(session)?.takeIf { it.sessionId == session } ?: noRoute()
        return PluginModelRoute(state.provider?.takeIf { it.isNotBlank() } ?: noRoute(),
            state.modelId?.takeIf { it.isNotBlank() } ?: noRoute())
    }
    val route = currentRoute()
    val model = request.optJSONObject("hostContext")?.optJSONObject("model") ?: noRoute()
    if (model.opt("provider") != route.provider || model.opt("id") != route.model ||
        request.optJSONObject("hostContext")?.opt("sessionId") != session) noRoute()
    val revoked = launch(start = CoroutineStart.UNDISPATCHED) {
        installed.first { entries -> entries.none { it.matchesModelText(entry) } }
        stale()
    }
    try {
        request.put("modelText", true)
        val result = invoke { call ->
            if (input.isBlank() || currentRoute() != route) noRoute()
            val reply = infer(route, call)
            if (currentRoute() != route) noRoute()
            reply
        }
        if (currentRoute() != route) noRoute()
        result
    } finally {
        revoked.cancel()
    }
}
