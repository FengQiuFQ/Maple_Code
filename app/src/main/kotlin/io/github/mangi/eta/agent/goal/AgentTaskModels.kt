package io.github.mangi.eta.agent.goal

import org.json.JSONArray
import org.json.JSONObject

/** 会话目标的状态；[wireValue] 同时用于持久化与工具参数。 */
internal enum class AgentGoalStatus(val wireValue: String) {
    ACTIVE("active"),
    PAUSED("paused"),
    BLOCKED("blocked"),
    COMPLETE("complete");

    companion object {
        fun fromWire(value: String?): AgentGoalStatus? = entries.firstOrNull { it.wireValue == value }
    }
}

/**
 * 一个会话的持续目标。目标处于 [AgentGoalStatus.ACTIVE] 时，模型每次自然结束回答后由 Runtime
 * 自动续跑，直到模型核对完成后标记 complete、标记 blocked，或用户暂停。
 */
internal data class AgentGoal(
    val id: String,
    val objective: String,
    val status: AgentGoalStatus,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    /** 用户每次修改目标内容加一；续跑提示据此告诉模型目标已经变了。 */
    val revision: Int = 1,
    /** 自动续跑的累计轮数（跨运行累计）。 */
    val continuationTurns: Int = 0,
    /** 最近一次进入进行中以来的目标轮数：用户触发的一轮与每次自动续跑各算一轮，用于受阻判定。 */
    val turnsSinceActivation: Int = 0,
    /** 模型标记完成或受阻时写的说明。 */
    val statusNote: String = "",
) {
    val isOpen: Boolean get() = status != AgentGoalStatus.COMPLETE
}

internal enum class AgentPlanStepStatus(val wireValue: String) {
    PENDING("pending"),
    IN_PROGRESS("in_progress"),
    COMPLETED("completed");

    companion object {
        fun fromWire(value: String?): AgentPlanStepStatus? = entries.firstOrNull { it.wireValue == value }
    }
}

internal data class AgentPlanStep(
    val text: String,
    val status: AgentPlanStepStatus,
)

/** 模型用 update_plan 维护的任务列表；每次更新都是完整列表。 */
internal data class AgentTaskPlan(
    val steps: List<AgentPlanStep>,
    val explanation: String = "",
    val updatedAtMs: Long = 0L,
) {
    val completedCount: Int get() = steps.count { it.status == AgentPlanStepStatus.COMPLETED }
    val isFinished: Boolean get() = steps.isNotEmpty() && completedCount == steps.size
    val currentStep: AgentPlanStep? get() = steps.firstOrNull { it.status == AgentPlanStepStatus.IN_PROGRESS }
}

/** 一个会话的目标、任务列表与自动续跑设置，按会话持久化。 */
internal data class ConversationTaskState(
    val goal: AgentGoal? = null,
    val plan: AgentTaskPlan? = null,
    /** 每次运行的自动续跑上限，不含用户触发的首轮；运行开始时冻结。 */
    val maxContinuations: Int = DEFAULT_MAX_CONTINUATIONS,
) {
    init {
        require(maxContinuations > 0) { "maxContinuations must be positive" }
    }

    companion object {
        const val DEFAULT_MAX_CONTINUATIONS = 40
        val EMPTY = ConversationTaskState()
    }
}

/** 输入与持久化共用的正整数解析；避免截断超出 Int 范围的配置。 */
internal fun parseGoalContinuationLimit(value: String): Int? = value.trim()
    .takeIf { text -> text.all { it in '0'..'9' } }
    ?.toIntOrNull()
    ?.takeIf { it > 0 }

/** 持久化与工具结果共用的 JSON 形状。解码对缺字段宽容，无法识别的状态按缺失处理。 */
internal object AgentTaskCodec {
    private const val VERSION = 1

    fun encode(state: ConversationTaskState): String = JSONObject()
        .put("version", VERSION)
        .put("max_continuations", state.maxContinuations)
        .apply {
            state.goal?.let { put("goal", goalJson(it)) }
            state.plan?.let { put("plan", planJson(it)) }
        }
        .toString()

    fun decode(raw: String?): ConversationTaskState {
        if (raw.isNullOrBlank()) return ConversationTaskState.EMPTY
        val json = JSONObject(raw)
        return ConversationTaskState(
            goal = json.optJSONObject("goal")?.let(::decodeGoal),
            plan = json.optJSONObject("plan")?.let(::decodePlan),
            maxContinuations = json.opt("max_continuations")?.toString()
                ?.let(::parseGoalContinuationLimit) ?: ConversationTaskState.DEFAULT_MAX_CONTINUATIONS,
        )
    }

    fun goalJson(goal: AgentGoal): JSONObject = JSONObject()
        .put("id", goal.id)
        .put("objective", goal.objective)
        .put("status", goal.status.wireValue)
        .put("created_at_ms", goal.createdAtMs)
        .put("updated_at_ms", goal.updatedAtMs)
        .put("revision", goal.revision)
        .put("continuation_turns", goal.continuationTurns)
        .put("turns_since_activation", goal.turnsSinceActivation)
        .put("status_note", goal.statusNote)

    fun planJson(plan: AgentTaskPlan): JSONObject = JSONObject()
        .put("explanation", plan.explanation)
        .put("updated_at_ms", plan.updatedAtMs)
        .put("steps", JSONArray().also { steps ->
            plan.steps.forEach { step ->
                steps.put(JSONObject().put("step", step.text).put("status", step.status.wireValue))
            }
        })

    private fun decodeGoal(json: JSONObject): AgentGoal? {
        val id = json.optString("id").takeIf { it.isNotBlank() } ?: return null
        val objective = json.optString("objective").takeIf { it.isNotBlank() } ?: return null
        val status = AgentGoalStatus.fromWire(json.optString("status")) ?: return null
        return AgentGoal(
            id = id,
            objective = objective,
            status = status,
            createdAtMs = json.optLong("created_at_ms"),
            updatedAtMs = json.optLong("updated_at_ms"),
            revision = json.optInt("revision", 1).coerceAtLeast(1),
            continuationTurns = json.optInt("continuation_turns").coerceAtLeast(0),
            turnsSinceActivation = json.optInt("turns_since_activation").coerceAtLeast(0),
            statusNote = json.optString("status_note"),
        )
    }

    private fun decodePlan(json: JSONObject): AgentTaskPlan? {
        val items = json.optJSONArray("steps") ?: return null
        val steps = (0 until items.length()).mapNotNull { index ->
            val item = items.optJSONObject(index) ?: return@mapNotNull null
            val text = item.optString("step").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val status = AgentPlanStepStatus.fromWire(item.optString("status")) ?: return@mapNotNull null
            AgentPlanStep(text, status)
        }
        if (steps.isEmpty()) return null
        return AgentTaskPlan(
            steps = steps,
            explanation = json.optString("explanation"),
            updatedAtMs = json.optLong("updated_at_ms"),
        )
    }
}
