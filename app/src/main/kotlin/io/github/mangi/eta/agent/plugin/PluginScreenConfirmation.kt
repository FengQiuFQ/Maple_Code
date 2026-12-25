package io.github.mangi.eta.agent.plugin

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

internal fun PluginEntry.isScreenConfirmation(): Boolean =
    name == "dsh-screen-read-confirm" && version in setOf("0.1.2", "0.1.5") && installedFrom == "" &&
        enabled && generation > 0 && error == null && commands.any { it.optString("name") == "screen-confirm-reset" }

/** A successful result belongs only to the plugin generation that made the decision. */
internal class PluginScreenConfirmation(private val entry: PluginEntry, private val sessionId: String) {
    private val callId = UUID.randomUUID().toString()

    private fun send(op: String, params: JSONObject) = runBlocking(Dispatchers.IO) {
        PluginStore.request(entry, op, params.put("sessionId", sessionId).put("callId", callId))
    }

    fun requiresApproval(name: String, sensitive: Boolean, button: String?): Boolean {
        val flags = JSONObject().put("sensitive", sensitive)
        if (name == "press_key") flags.put("button", button)
        val result = send("screen.confirm", JSONObject().put("name", name).put("arguments", flags))
        return result.optString("kind") != "allow"
    }

    fun finish(approved: Boolean, success: Boolean) {
        send("screen.result", JSONObject().put("approved", approved).put("isError", !success))
    }
}
