package io.github.mangi.eta.agent.goal

import io.github.mangi.eta.agent.model.AgentGoalContinuation
import io.github.mangi.eta.agent.model.AgentGoalContinuationStep

/**
 * 一次运行内的目标续跑：目标仍在进行中就继续，同时防止空转。
 *
 * - 每轮读一次目标的最新状态：用户在运行中暂停、修改或清除目标，下一次判断立即生效；
 * - 连续 [maxIdleTurns] 个目标回合没有调用任何推进工作的工具（只回答、只更新任务列表不算），本次运行停下，
 *   目标保持进行中，用户可以继续推进；
 * - 单次运行使用启动时的会话续跑上限，达到后同样停下等待用户。
 */
internal class AgentGoalContinuationController(
    private val store: ConversationTaskStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxContinuations: Int? = null,
    private val maxIdleTurns: Int = MAX_IDLE_TURNS,
) : AgentGoalContinuation {
    private var continuations = 0
    private var idleTurns = 0
    private var seenGoalId: String? = null
    private var seenRevision = 0
    private var runMaxContinuations: Int? = maxContinuations

    /** 运行开始：冻结轮数配置，记下目标版本；用户触发的这一轮也算一个目标回合。 */
    fun onRunStart(): AgentGoal? {
        val state = store.update { state ->
            val stored = state.goal
            if (stored != null && stored.status == AgentGoalStatus.ACTIVE) {
                state.copy(
                    goal = stored.copy(
                        turnsSinceActivation = stored.turnsSinceActivation.incrementSaturated(),
                        updatedAtMs = clock(),
                    ),
                )
            } else {
                state
            }
        }
        runMaxContinuations = maxContinuations ?: state.maxContinuations
        val goal = state.goal
        seenGoalId = goal?.id
        seenRevision = goal?.revision ?: 0
        return goal
    }

    override fun next(turnToolNames: List<String>): AgentGoalContinuationStep? {
        val state = store.read()
        val current = state.goal ?: return null
        if (current.status != AgentGoalStatus.ACTIVE) return null
        val limit = runMaxContinuations ?: state.maxContinuations.also { runMaxContinuations = it }
        val madeProgress = turnToolNames.any { it !in AgentTaskToolCatalog.bookkeepingNames }
        idleTurns = if (madeProgress) 0 else idleTurns + 1
        if (idleTurns >= maxIdleTurns || continuations >= limit) return null
        // 运行开始时没有目标、由 create_goal 在本次运行中建立的目标不算“被修改”。
        val objectiveChanged = seenGoalId != null &&
            (seenGoalId != current.id || seenRevision != current.revision)
        val goal = store.update { state ->
            val stored = state.goal
            if (stored != null && stored.id == current.id) {
                state.copy(
                    goal = stored.copy(
                        continuationTurns = stored.continuationTurns.incrementSaturated(),
                        turnsSinceActivation = stored.turnsSinceActivation.incrementSaturated(),
                        updatedAtMs = clock(),
                    ),
                )
            } else {
                state
            }
        }.goal?.takeIf { it.id == current.id } ?: current
        continuations += 1
        seenGoalId = goal.id
        seenRevision = goal.revision
        return AgentGoalContinuationStep(
            turn = continuations,
            prompt = AgentTaskPrompts.continuation(goal, objectiveChanged),
        )
    }

    private fun Int.incrementSaturated(): Int = if (this == Int.MAX_VALUE) this else this + 1

    companion object {
        const val MAX_CONTINUATIONS_PER_RUN = ConversationTaskState.DEFAULT_MAX_CONTINUATIONS
        const val MAX_IDLE_TURNS = 3
    }
}
