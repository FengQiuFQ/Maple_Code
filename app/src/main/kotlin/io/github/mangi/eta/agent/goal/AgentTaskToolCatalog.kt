package io.github.mangi.eta.agent.goal

import io.github.mangi.eta.agent.model.catalog.AgentToolSchema
import org.json.JSONArray
import org.json.JSONObject

/** 任务列表与会话目标工具。只作用于当前会话，模型不能指定其他会话。 */
internal object AgentTaskToolCatalog {
    const val UPDATE_PLAN = "update_plan"
    const val GET_GOAL = "get_goal"
    const val CREATE_GOAL = "create_goal"
    const val UPDATE_GOAL = "update_goal"

    val goalNames: Set<String> = setOf(GET_GOAL, CREATE_GOAL, UPDATE_GOAL)
    val names: Set<String> = goalNames + UPDATE_PLAN

    /** 只读写任务状态、不推进实际工作的工具；续跑判断进展时不计入。 */
    val bookkeepingNames: Set<String> = setOf(UPDATE_PLAN, GET_GOAL)

    const val MAX_PLAN_STEPS = 20
    const val MAX_STEP_CHARS = 200
    const val MAX_EXPLANATION_CHARS = 500
    const val MAX_OBJECTIVE_CHARS = 4_000
    const val MAX_NOTE_CHARS = 2_000

    fun appendPlanTool(tools: JSONArray) {
        tools.put(planSchema())
    }

    fun appendGoalTools(tools: JSONArray) {
        tools.put(getGoalSchema())
        tools.put(createGoalSchema())
        tools.put(updateGoalSchema())
    }

    private fun planSchema(): JSONObject = AgentToolSchema.function(
        name = UPDATE_PLAN,
        description = "更新当前会话的任务列表，用户会在输入栏上方看到它。多步骤任务开始前列出步骤，每完成一步立即更新。" +
            "每次都传完整列表，不只传变化的步骤；status 取 pending（未开始）、in_progress（进行中，同一时刻最多一个）、" +
            "completed（已完成）。传空列表清除任务列表。更新列表不代替实际执行。",
        parameters = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("explanation", JSONObject()
                    .put("type", "string")
                    .put("maxLength", MAX_EXPLANATION_CHARS)
                    .put("description", "可选，一句话说明这次调整的原因。"))
                .put("plan", JSONObject()
                    .put("type", "array")
                    .put("maxItems", MAX_PLAN_STEPS)
                    .put("items", JSONObject()
                        .put("type", "object")
                        .put("properties", JSONObject()
                            .put("step", JSONObject()
                                .put("type", "string")
                                .put("maxLength", MAX_STEP_CHARS)
                                .put("description", "简短的步骤描述。"))
                            .put("status", JSONObject()
                                .put("type", "string")
                                .put("enum", JSONArray().put("pending").put("in_progress").put("completed"))))
                        .put("required", JSONArray().put("step").put("status")))))
            .put("required", JSONArray().put("plan")),
    )

    private fun getGoalSchema(): JSONObject = AgentToolSchema.function(
        name = GET_GOAL,
        description = "读取当前会话目标的完整内容与状态：active 进行中、paused 已由用户暂停、blocked 受阻、complete 已完成；没有目标时返回 null。",
        parameters = JSONObject().put("type", "object").put("properties", JSONObject()),
    )

    private fun createGoalSchema(): JSONObject = AgentToolSchema.function(
        name = CREATE_GOAL,
        description = "仅在用户明确要求把某件事设为持续目标时创建会话目标。已有未完成的目标时会失败，此时改用 update_goal 或询问用户。" +
            "创建后目标立即进入进行中：你每次结束回答后系统会自动让你继续推进，直到核对完成后用 update_goal 标记 complete。",
        parameters = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("objective", JSONObject()
                    .put("type", "string")
                    .put("maxLength", MAX_OBJECTIVE_CHARS)
                    .put("description", "完整的目标与验收要求，尽量保留用户的原话。")))
            .put("required", JSONArray().put("objective")),
    )

    private fun updateGoalSchema(): JSONObject = AgentToolSchema.function(
        name = UPDATE_GOAL,
        description = "更新会话目标状态。complete：逐条核对目标里的每项要求都已有直接证据证明达成后才使用，summary 写核对依据；" +
            "blocked：同一个阻碍连续三轮目标回合都无法解决、必须由用户提供信息或操作时使用，summary 写明需要用户做什么；" +
            "paused：只在用户明确要求暂停目标时使用。不要因为任务难、慢或快要停下来就改状态。",
        parameters = JSONObject()
            .put("type", "object")
            .put("properties", JSONObject()
                .put("status", JSONObject()
                    .put("type", "string")
                    .put("enum", JSONArray().put("complete").put("blocked").put("paused")))
                .put("summary", JSONObject()
                    .put("type", "string")
                    .put("maxLength", MAX_NOTE_CHARS)
                    .put("description", "complete 时写核对依据，blocked 时写需要用户做什么；paused 可省略。")))
            .put("required", JSONArray().put("status")),
    )
}
