package io.github.mangi.eta.agent.goal

import io.github.mangi.eta.agent.model.provider.AgentModelClient
import java.util.UUID
import org.json.JSONObject

/**
 * 执行任务列表与目标工具。所有读写都经过 [ConversationTaskStore]，状态冲突以错误码返回给模型，
 * 不抛给 Agent loop。
 */
internal class AgentTaskToolExecutor(
    private val store: ConversationTaskStore,
    private val goalToolsEnabled: Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newGoalId: () -> String = { UUID.randomUUID().toString() },
) {
    fun handles(name: String): Boolean =
        name == AgentTaskToolCatalog.UPDATE_PLAN || (goalToolsEnabled && name in AgentTaskToolCatalog.goalNames)

    fun execute(call: AgentModelClient.ToolCall): AgentModelClient.ToolResult {
        if (!handles(call.name)) {
            return failure("TOOL_NOT_AVAILABLE", "工具 ${call.name} 在当前会话中不可用")
        }
        val args = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrElse {
            return failure("INVALID_ARGUMENTS", "工具参数不是合法的 JSON 对象")
        }
        return try {
            when (call.name) {
                AgentTaskToolCatalog.UPDATE_PLAN -> updatePlan(args)
                AgentTaskToolCatalog.GET_GOAL -> getGoal()
                AgentTaskToolCatalog.CREATE_GOAL -> createGoal(args)
                else -> updateGoal(args)
            }
        } catch (invalid: IllegalArgumentException) {
            failure("INVALID_ARGUMENTS", invalid.message ?: "工具参数无效")
        }
    }

    private fun updatePlan(args: JSONObject): AgentModelClient.ToolResult {
        val items = args.optJSONArray("plan")
            ?: throw IllegalArgumentException("缺少 plan 数组；清除任务列表请传空数组")
        require(items.length() <= AgentTaskToolCatalog.MAX_PLAN_STEPS) {
            "任务列表最多 ${AgentTaskToolCatalog.MAX_PLAN_STEPS} 步，请合并相近的步骤"
        }
        val steps = (0 until items.length()).map { index ->
            val item = items.optJSONObject(index)
                ?: throw IllegalArgumentException("第 ${index + 1} 步不是对象")
            val text = item.optString("step").trim()
            require(text.isNotEmpty()) { "第 ${index + 1} 步缺少 step 描述" }
            val status = AgentPlanStepStatus.fromWire(item.optString("status").trim())
                ?: throw IllegalArgumentException("第 ${index + 1} 步的 status 只能是 pending、in_progress 或 completed")
            AgentPlanStep(text.take(AgentTaskToolCatalog.MAX_STEP_CHARS), status)
        }
        require(steps.count { it.status == AgentPlanStepStatus.IN_PROGRESS } <= 1) {
            "同一时刻最多一个步骤处于 in_progress"
        }
        val explanation = args.optString("explanation").trim().take(AgentTaskToolCatalog.MAX_EXPLANATION_CHARS)
        val plan = steps.takeIf { it.isNotEmpty() }?.let { AgentTaskPlan(it, explanation, clock()) }
        store.update { it.copy(plan = plan) }
        return success(
            JSONObject()
                .put("ok", true)
                .put("total", steps.size)
                .put("completed", plan?.completedCount ?: 0)
                .put("in_progress", plan?.currentStep?.text ?: JSONObject.NULL)
                .put("message", if (plan == null) "任务列表已清除" else "任务列表已更新，用户可在输入栏上方看到"),
        )
    }

    private fun getGoal(): AgentModelClient.ToolResult {
        val goal = store.read().goal
        return success(
            JSONObject()
                .put("ok", true)
                .put("goal", goal?.let(AgentTaskCodec::goalJson) ?: JSONObject.NULL),
        )
    }

    private fun createGoal(args: JSONObject): AgentModelClient.ToolResult {
        val objective = args.optString("objective").trim()
        require(objective.isNotEmpty()) { "objective 不能为空" }
        require(objective.length <= AgentTaskToolCatalog.MAX_OBJECTIVE_CHARS) {
            "objective 超过 ${AgentTaskToolCatalog.MAX_OBJECTIVE_CHARS} 字，请精简"
        }
        val now = clock()
        var conflict: AgentGoal? = null
        val state = store.update { current ->
            val existing = current.goal
            if (existing != null && existing.isOpen) {
                conflict = existing
                current
            } else {
                // 当前这一轮就是新目标的第一个目标回合。
                current.copy(
                    goal = AgentGoal(
                        id = newGoalId(),
                        objective = objective,
                        status = AgentGoalStatus.ACTIVE,
                        createdAtMs = now,
                        updatedAtMs = now,
                        turnsSinceActivation = 1,
                    ),
                )
            }
        }
        conflict?.let { existing ->
            return failure(
                "GOAL_EXISTS",
                "当前会话已有未完成的目标（${existing.status.wireValue}），不能再创建；需要调整请询问用户或使用 update_goal",
            )
        }
        val goal = checkNotNull(state.goal)
        return success(
            JSONObject()
                .put("ok", true)
                .put("goal", AgentTaskCodec.goalJson(goal))
                .put("message", "目标已创建并进入进行中；结束回答后系统会自动让你继续推进，核对完成后再标记 complete"),
        )
    }

    private fun updateGoal(args: JSONObject): AgentModelClient.ToolResult {
        val target = when (args.optString("status").trim()) {
            AgentGoalStatus.COMPLETE.wireValue -> AgentGoalStatus.COMPLETE
            AgentGoalStatus.BLOCKED.wireValue -> AgentGoalStatus.BLOCKED
            AgentGoalStatus.PAUSED.wireValue -> AgentGoalStatus.PAUSED
            else -> throw IllegalArgumentException("status 只能是 complete、blocked 或 paused")
        }
        val summary = args.optString("summary").trim().take(AgentTaskToolCatalog.MAX_NOTE_CHARS)
        if (target == AgentGoalStatus.COMPLETE) require(summary.isNotEmpty()) { "标记完成时 summary 要写核对依据" }
        if (target == AgentGoalStatus.BLOCKED) require(summary.isNotEmpty()) { "标记受阻时 summary 要写明需要用户做什么" }
        val now = clock()
        var rejection: AgentModelClient.ToolResult? = null
        val state = store.update { current ->
            val goal = current.goal
            val error = when {
                goal == null -> failure("NO_GOAL", "当前会话没有目标")
                goal.status == AgentGoalStatus.COMPLETE -> failure("GOAL_ALREADY_COMPLETE", "目标已经完成，不能再修改状态")
                target == AgentGoalStatus.BLOCKED && goal.status != AgentGoalStatus.ACTIVE ->
                    failure("GOAL_NOT_ACTIVE", "只有进行中的目标可以标记受阻")
                target == AgentGoalStatus.BLOCKED && goal.turnsSinceActivation < BLOCKED_MIN_TURNS ->
                    failure(
                        "BLOCKED_TOO_EARLY",
                        "同一个阻碍连续出现 $BLOCKED_MIN_TURNS 轮目标回合后才能标记受阻，当前是第 ${goal.turnsSinceActivation} 轮；" +
                            "先换一种可行的做法继续推进，确实无法继续时在回答里说明需要用户做什么",
                    )
                else -> null
            }
            if (error != null || goal == null) {
                rejection = error
                current
            } else {
                current.copy(
                    goal = goal.copy(
                        status = target,
                        statusNote = if (target == AgentGoalStatus.PAUSED) goal.statusNote else summary,
                        updatedAtMs = now,
                    ),
                )
            }
        }
        rejection?.let { return it }
        val goal = checkNotNull(state.goal)
        return success(
            JSONObject()
                .put("ok", true)
                .put("goal", AgentTaskCodec.goalJson(goal))
                .put(
                    "message",
                    when (target) {
                        AgentGoalStatus.COMPLETE -> "目标已标记完成，向用户简要说明结果与核对依据"
                        AgentGoalStatus.BLOCKED -> "目标已标记受阻，向用户说明需要他们做什么"
                        else -> "目标已暂停，不再自动推进"
                    },
                ),
        )
    }

    private fun success(json: JSONObject) = AgentModelClient.ToolResult(json.toString())

    private fun failure(code: String, message: String) = AgentModelClient.ToolResult(
        JSONObject().put("ok", false).put("code", code).put("message", message).toString(),
    )

    companion object {
        /** 用户触发的一轮加两次自动续跑：同一阻碍至少连续三轮才允许标记受阻。 */
        const val BLOCKED_MIN_TURNS = 3
    }
}
