package io.github.mangi.eta.agent.model.catalog

import io.github.mangi.eta.agent.question.UserQuestion
import org.json.JSONArray
import org.json.JSONObject

internal object AgentQuestionToolCatalog {
    fun schema(): JSONObject = AgentToolSchema.function(
        name = UserQuestion.TOOL_NAME,
        description = "Ask the user a question with clickable options inside the current conversation and wait for their confirmed answer. " +
            "Use for meaningful preferences, missing requirements or choices, not ordinary progress updates. " +
            "Set multi_select=true for multiple choices. Give each option a short label, optional explanation and the exact reply message " +
            "to send when selected; recommended only adds a badge and never selects or sends an answer automatically. " +
            "The user can add their own answer unless allow_custom_answer=false. " +
            "Clicking an option does not submit it: only the user's confirmation returns the selected IDs, messages and custom text. " +
            "Ask one focused question per call; do not repeat the question in Markdown or invent the user's answer. " +
            "This releases phone GUI control while waiting; observe the screen again before subsequent phone actions.",
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("question", text(1_000))
            .put("multi_select", JSONObject().put("type", "boolean"))
            .put("allow_custom_answer", JSONObject().put("type", "boolean"))
            .put("options", JSONObject().put("type", "array").put("minItems", 2).put("maxItems", 8)
                .put("items", JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("id", text(64).put("pattern", "^[A-Za-z0-9_-]+$"))
                    .put("label", text(160))
                    .put("message", text(4_000).put("description", "Exact reply text for this option; shown before confirmation."))
                    .put("description", JSONObject().put("type", "string").put("maxLength", 1_000))
                    .put("recommended", JSONObject().put("type", "boolean")))
                    .put("required", JSONArray().put("id").put("label").put("message")))))
            .put("required", JSONArray().put("question").put("options")),
    )

    private fun text(maxLength: Int): JSONObject = JSONObject().put("type", "string").put("minLength", 1).put("maxLength", maxLength)
}
