package io.github.mangi.eta.agent.model.provider.openai

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import org.json.JSONArray
import org.json.JSONObject

/** Native reasoning is transient and may only be replayed to the provider and model that emitted it. */
internal object ChatReasoningReplay {
    private const val STATE = "_eta_chat_reasoning"
    private val fields = listOf("reasoning_content", "reasoning", "thinking", "reasoning_details")

    fun attach(message: JSONObject, config: AgentModelClient.ModelConfig, field: String?, details: JSONArray, structured: Boolean) {
        if (field == null && details.length() == 0 && !structured) return
        message.put(STATE, JSONObject()
            .put("provider", config.providerId)
            .put("url", config.baseUrl.trim().trimEnd('/'))
            .put("model", config.model)
            .put("field", field)
            .put("details", JSONArray(details.toString()))
            .put("structured", structured && field == null && details.length() == 0))
    }

    fun copy(source: JSONObject, target: JSONObject) {
        source.optJSONObject(STATE)?.let { target.put(STATE, JSONObject(it.toString())) }
    }

    fun project(message: JSONObject, config: AgentModelClient.ModelConfig?, requiresReasoning: Boolean) {
        if (message.optString("role") != "assistant") return
        val reasoning = message.optString("reasoning_content")
        val state = message.optJSONObject(STATE)?.takeIf {
            config != null && it.optString("provider") == config.providerId &&
                it.optString("url") == config.baseUrl.trim().trimEnd('/') && it.optString("model") == config.model
        }
        fields.forEach(message::remove)
        if (state != null) {
            val details = state.optJSONArray("details")
            when {
                state.optBoolean("structured") && reasoning.isNotBlank() -> {
                    val text = message.opt("content") as? String ?: ""
                    val thinking = JSONObject().put("type", "thinking")
                        .put("thinking", JSONArray().put(JSONObject().put("type", "text").put("text", reasoning)))
                    val parts = JSONArray().put(thinking)
                    if (text.isNotEmpty()) parts.put(JSONObject().put("type", "text").put("text", text))
                    message.put("content", parts)
                }
                details != null && details.length() > 0 -> message.put("reasoning_details", JSONArray(details.toString()))
                state.optString("field") in fields && reasoning.isNotBlank() -> message.put(state.getString("field"), reasoning)
            }
        }
        if (requiresReasoning && !message.has("reasoning_content")) message.put("reasoning_content", "")
    }

    fun collectDetails(delta: JSONArray?, target: JSONArray) {
        delta ?: return
        for (index in 0 until delta.length()) {
            val part = delta.optJSONObject(index) ?: continue
            val type = part.optString("type")
            val last = target.optJSONObject(target.length() - 1)
            val textKey = when (type) { "reasoning.text" -> "text"; "reasoning.summary" -> "summary"; else -> null }
            if (textKey != null && last != null && last.optString("type") == type &&
                last.opt("id") == part.opt("id") && last.opt("index") == part.opt("index")) {
                last.put(textKey, last.optString(textKey) + part.optString(textKey))
                part.keys().forEach { key -> if (key != textKey) last.put(key, part.get(key)) }
            } else {
                target.put(JSONObject(part.toString()))
            }
        }
    }
}
