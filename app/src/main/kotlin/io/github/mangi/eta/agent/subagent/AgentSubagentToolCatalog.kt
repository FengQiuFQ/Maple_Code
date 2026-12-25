package io.github.mangi.eta.agent.subagent

import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import io.github.mangi.eta.data.model.ProviderModel
import io.github.mangi.eta.data.model.SubagentModelChoice
import org.json.JSONArray
import org.json.JSONObject

/**
 * 声明给主 Agent 的 `subagent` 与 `subagent_profile` 工具 Schema。
 */
internal object AgentSubagentToolCatalog {
    const val TOOL_NAME = "subagent"
    const val PROFILE_TOOL_NAME = "subagent_profile"

    val names = setOf(TOOL_NAME, PROFILE_TOOL_NAME)
    private const val MODEL_PAGE_SIZE = 50

    fun modelChoice(args: JSONObject): SubagentModelChoice? {
        if (args.isNull("provider_id") && args.isNull("model_id")) return null
        require(args.optString("resume").isBlank()) { "resume reuses its model; omit provider_id and model_id." }
        val provider = (args.opt("provider_id") as? String)?.trim()
        val model = (args.opt("model_id") as? String)?.trim()
        require(!provider.isNullOrBlank() && !model.isNullOrBlank()) {
            "Pass both provider_id and model_id from subagent_profile(action=list_models), or omit both."
        }
        return SubagentModelChoice(provider, model)
    }

    /** 按需列出可选组合；只投影模型元数据，不把服务商配置写进工具或提示词。 */
    fun modelPage(models: List<ProviderModel>, offset: Int): JSONObject {
        val page = models.drop(offset).take(MODEL_PAGE_SIZE)
        val items = JSONArray()
        for ((provider, model) in page) {
            items.put(JSONObject()
                .put("provider_id", provider.id)
                .put("provider", provider.name)
                .put("model_id", model.id)
                .put("model", model.modelId)
                .apply {
                    if (model.displayName != model.modelId) put("name", model.displayName)
                    model.toolCall?.let { put("tools", it) }
                    model.effectiveReasoning?.let { put("reasoning", it) }
                    model.effectiveContextWindow?.let { put("context_window", it) }
                })
        }
        val end = offset + page.size
        return JSONObject().put("ok", true).put("action", "list_models")
            .put("models", items).put("total", models.size)
            .apply { if (end < models.size) put("next_offset", end) }
    }

    fun appendSchemas(
        tools: JSONArray,
        profiles: List<SubagentProfile> = SubagentProfileCatalog.listAll(),
    ) {
        tools.put(schema(profiles))
        tools.put(profileToolSchema())
    }

    fun schema(
        profiles: List<SubagentProfile> = SubagentProfileCatalog.listAll(),
    ): JSONObject {
        val profileLines = profiles.joinToString("\n") { profile ->
            val tag = if (profile.builtin) "" else " [custom]"
            "- ${profile.name}$tag: ${profile.whenToUse} (Tools: ${profile.toolHighlights.joinToString(", ")})"
        }
        val description = buildString {
            append("Delegate a self-contained subtask. A fresh subagent has no parent chat history but shares the workspace. ")
            append("Include the goal, relevant facts and paths, scope, constraints and expected evidence.\n")
            append("- Group independent `subagent` calls consecutively in one turn for parallel execution. Assign disjoint write scopes. Keep dependent steps in order.\n")
            append("- Use `run_in_background` when you can continue other work. The user can also background a call. Status `background` is not completion: the result arrives automatically. Do not duplicate or resume pending work.\n")
            append("- For new tasks you may choose a suitable model per call. Discover subagent_profile(action=list_models) via tool_search if needed. Copy both IDs from one entry, or omit both for the user's default. Resume keeps the original choice.\n")
            append("- To follow up, pass the returned `subagent_id` as `resume` with a new prompt and description, omitting `subagent_type`, `role` and `tools`. Verify and integrate findings before replying.\n\n")
            append("Presets (or use a new kebab-case `subagent_type` for an ephemeral role):\n")
            append(profileLines)
        }
        val properties = JSONObject()
            .put(
                "prompt",
                JSONObject()
                    .put("type", "string")
                    .put("minLength", 1)
                    .put("maxLength", 16_000)
                    .put("description", "Complete task instructions and necessary context for the subagent."),
            )
            .put(
                "description",
                JSONObject()
                    .put("type", "string")
                    .put("minLength", 1)
                    .put("maxLength", 120)
                    .put("description", "Short task label (3-5 words) displayed in the timeline UI."),
            )
            .put(
                "subagent_type",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 48)
                    .put(
                        "description",
                        "Preset type (\"explore\", \"coder\", \"plan\", or a saved custom profile) OR any ad-hoc kebab-case role name (e.g. \"bill-analyzer\", \"apk-inspector\") to spawn an ephemeral specialized subagent on the fly. Defaults to \"explore\" when omitted. Do not set when `resume` is provided.",
                    ),
            )
            .put(
                "role",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 2_000)
                    .put(
                        "description",
                        "Optional system role or persona instructions for an ad-hoc ephemeral subagent (only used for this subagent instance, not saved to disk).",
                    ),
            )
            .put(
                "tools",
                JSONObject()
                    .put("type", "array")
                    .put("items", JSONObject().put("type", "string").put("maxLength", 80))
                    .put("maxItems", 48)
                    .put(
                        "description",
                        "Optional tool allowlist for an ad-hoc subagent (e.g. [\"summarize_bills\", \"search_bills\"]). For built-in presets, this only narrows allowed tools. Omit to use the preset's tools or all non-GUI read/file/terminal/MCP tools (device-state write tools require explicit naming).",
                    ),
            )
            .put(
                "provider_id",
                JSONObject().put("type", "string").put("description", "Optional provider_id from list_models; requires model_id."),
            )
            .put(
                "model_id",
                JSONObject().put("type", "string").put("description", "Exact model_id from the same entry, not the display name."),
            )
            .put(
                "run_in_background",
                JSONObject()
                    .put("type", "boolean")
                    .put(
                        "description",
                        "Run the subagent in the background. The call returns immediately with its subagent_id; the final result is delivered to you as a message when the subagent finishes. Defaults to false (wait for the result).",
                    ),
            )
            .put(
                "resume",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 64)
                    .put(
                        "description",
                        "Optional subagent_id from a previous `subagent` result in this conversation to continue its existing context.",
                    ),
            )
        val parameters = JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(listOf("prompt", "description")))
            .put("additionalProperties", false)
        return AgentToolSchema.function(
            name = TOOL_NAME,
            description = description,
            parameters = parameters,
        )
    }

    fun profileToolSchema(): JSONObject {
        val properties = JSONObject()
            .put(
                "action",
                JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray(listOf("list", "list_models", "get", "save", "delete")))
                    .put("description", "list_models: available provider/model pairs for delegation. Otherwise list, get, save or delete profiles."),
            )
            .put(
                "offset",
                JSONObject().put("type", "integer").put("minimum", 0)
                    .put("description", "For list_models only: pass next_offset for the next page."),
            )
            .put(
                "name",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 48)
                    .put("description", "Subagent profile name in kebab-case (e.g. \"bill-analyzer\", \"log-auditor\"). Required for get, save, and delete."),
            )
            .put(
                "description",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 240)
                    .put("description", "Required for save: concise one-line summary of what this custom subagent does."),
            )
            .put(
                "when_to_use",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 500)
                    .put("description", "Optional for save: guidance on when the main agent should delegate to this subagent."),
            )
            .put(
                "tools",
                JSONObject()
                    .put("type", "array")
                    .put("items", JSONObject().put("type", "string").put("maxLength", 80))
                    .put("maxItems", 64)
                    .put("description", "Optional for save: list of allowed tool names for this subagent (e.g. [\"summarize_bills\", \"search_bills\", \"search_personal_orders\"]). Omit or pass [\"*\"] to allow all non-GUI tools."),
            )
            .put(
                "disallowed_tools",
                JSONObject()
                    .put("type", "array")
                    .put("items", JSONObject().put("type", "string").put("maxLength", 80))
                    .put("maxItems", 64)
                    .put("description", "Optional for save: list of tool names to explicitly disallow."),
            )
            .put(
                "prompt",
                JSONObject()
                    .put("type", "string")
                    .put("maxLength", 16_000)
                    .put("description", "Required for save: system instructions / role prompt for the custom subagent."),
            )
        val parameters = JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("required", JSONArray(listOf("action")))
            .put("additionalProperties", false)
        return AgentToolSchema.function(
            name = PROFILE_TOOL_NAME,
            description = "Discover available subagent providers and models (list_models) or manage templates (`agents/<name>.md`). Use `save` or `delete` only when the user explicitly requests that action. For a one-off role, call `subagent` with a new `subagent_type` instead.",
            parameters = parameters,
        )
    }
}
