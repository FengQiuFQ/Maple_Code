package io.github.mangi.eta.agent.model.catalog

import io.github.mangi.eta.agent.question.UserQuestion
import io.github.mangi.eta.agent.question.UserQuestionnaire
import org.json.JSONArray
import org.json.JSONObject

internal object AgentQuestionToolCatalog {
    fun schema(): JSONObject = AgentToolSchema.function(
        name = UserQuestion.TOOL_NAME,
        description = "Ask the user 1..8 questions with clickable options inline at this point in the conversation, and wait for one confirmed reply. " +
            "Use only when a real user choice or missing requirement is needed to continue, not for progress updates or rhetorical questions. " +
            "Batch related questions in the questions array with unique, short IDs; each question has 2..8 options and its own multi_select flag. " +
            "Give each option a short label, optional description and the exact reply message to send when selected. " +
            "recommended only adds a badge: no option is selected automatically. The user can write an answer unless allow_custom_answer=false. " +
            "The user can switch questions and edit drafts without sending anything. Only after every question is answered and the user " +
            "explicitly confirms will this return all answers in question order and one combined message. " +
            "Do not duplicate these questions in Markdown, call this for already supplied answers, or invent user replies. " +
            "Keep all arguments within 48000 characters. " +
            "This releases phone GUI control while waiting; observe the screen again before subsequent phone actions.",
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()
            .put("questions", JSONObject().put("type", "array").put("minItems", 1).put("maxItems", UserQuestionnaire.MAX_QUESTIONS)
                .put("items", JSONObject().put("type", "object").put("properties", JSONObject()
                    .put("id", identifier())
                    .put("question", text(1_000))
                    .put("multi_select", JSONObject().put("type", "boolean").put("default", false))
                    .put("allow_custom_answer", JSONObject().put("type", "boolean").put("default", true))
                    .put("options", JSONObject().put("type", "array").put("minItems", 2).put("maxItems", 8)
                        .put("items", JSONObject().put("type", "object").put("properties", JSONObject()
                            .put("id", identifier())
                            .put("label", text(160))
                            .put("message", text(4_000).put("description", "Exact reply text for this option; shown before confirmation."))
                            .put("description", JSONObject().put("type", "string").put("maxLength", 1_000))
                            .put("recommended", JSONObject().put("type", "boolean")))
                            .put("required", JSONArray().put("id").put("label").put("message")))))
                    .put("required", JSONArray().put("id").put("question").put("options")))))
            .put("required", JSONArray().put("questions")),
    )

    private fun identifier(): JSONObject = text(64).put("pattern", "^[A-Za-z0-9_-]+$")

    private fun text(maxLength: Int): JSONObject = JSONObject().put("type", "string").put("minLength", 1).put("maxLength", maxLength)
}
