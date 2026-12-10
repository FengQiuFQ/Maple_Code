package io.github.mangi.eta.data.repository

import android.content.Context
import android.util.AtomicFile
import io.github.mangi.eta.agent.goal.AgentGoal
import io.github.mangi.eta.agent.goal.AgentGoalStatus
import io.github.mangi.eta.agent.goal.AgentTaskCodec
import io.github.mangi.eta.agent.goal.AgentTaskToolCatalog
import io.github.mangi.eta.agent.goal.ConversationTaskState
import io.github.mangi.eta.agent.goal.ConversationTaskStore
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * 每个会话的目标与任务列表。Runtime（工具与续跑）和界面（目标面板）读写同一份状态：
 * 文件在 `filesDir/conversation_tasks/<sha256(会话 id)>.json`，进程内缓存并通过 [observe] 推给界面。
 * 所有方法都会读写磁盘，界面调用时放在 IO 线程。
 */
internal object ConversationTaskRepository {
    private const val DIRECTORY = "conversation_tasks"
    private val lock = Any()
    private val cache = HashMap<String, ConversationTaskState>()
    private val states = MutableStateFlow<Map<String, ConversationTaskState>>(emptyMap())

    fun observe(context: Context, conversationId: String): Flow<ConversationTaskState> {
        val appContext = context.applicationContext
        return states
            .onStart { get(appContext, conversationId) }
            .map { it[conversationId] ?: ConversationTaskState.EMPTY }
            .distinctUntilChanged()
            .flowOn(Dispatchers.IO)
    }

    fun get(context: Context, conversationId: String): ConversationTaskState = synchronized(lock) {
        loadLocked(context.applicationContext, conversationId)
    }

    fun update(
        context: Context,
        conversationId: String,
        transform: (ConversationTaskState) -> ConversationTaskState,
    ): ConversationTaskState = synchronized(lock) {
        val appContext = context.applicationContext
        val current = loadLocked(appContext, conversationId)
        val next = transform(current)
        if (next != current) {
            writeLocked(appContext, conversationId, next)
            cache[conversationId] = next
            publishLocked()
        }
        next
    }

    /** 会话删除时一并删除。 */
    fun delete(context: Context, conversationId: String) {
        synchronized(lock) {
            val file = fileFor(context.applicationContext, conversationId)
            if (file.exists() && !file.delete()) {
                AndroidAgentLogger.warnThrottled("conversation_task_delete_failed") {
                    "Conversation task state could not be deleted"
                }
            }
            cache.remove(conversationId)
            publishLocked()
        }
    }

    fun storeFor(context: Context, conversationId: String): ConversationTaskStore {
        val appContext = context.applicationContext
        return object : ConversationTaskStore {
            override fun read(): ConversationTaskState =
                ConversationTaskRepository.get(appContext, conversationId)

            override fun update(transform: (ConversationTaskState) -> ConversationTaskState): ConversationTaskState =
                ConversationTaskRepository.update(appContext, conversationId, transform)
        }
    }

    /** 目标模式下发送的消息成为新目标，替换已完成或尚未完成的旧目标；旧任务列表属于旧目标，一并清空。 */
    fun startGoal(context: Context, conversationId: String, objective: String): AgentGoal {
        val text = objective.trim().take(AgentTaskToolCatalog.MAX_OBJECTIVE_CHARS)
        require(text.isNotEmpty()) { "goal objective is blank" }
        val now = System.currentTimeMillis()
        val goal = AgentGoal(
            id = UUID.randomUUID().toString(),
            objective = text,
            status = AgentGoalStatus.ACTIVE,
            createdAtMs = now,
            updatedAtMs = now,
        )
        update(context, conversationId) { it.copy(goal = goal, plan = null) }
        return goal
    }

    fun pauseGoal(context: Context, conversationId: String): ConversationTaskState =
        update(context, conversationId) { state ->
            val goal = state.goal
            if (goal != null && (goal.status == AgentGoalStatus.ACTIVE || goal.status == AgentGoalStatus.BLOCKED)) {
                state.copy(goal = goal.copy(status = AgentGoalStatus.PAUSED, updatedAtMs = System.currentTimeMillis()))
            } else {
                state
            }
        }

    /** 恢复暂停或受阻的目标；受阻判定从这次恢复重新计数。 */
    fun resumeGoal(context: Context, conversationId: String): ConversationTaskState =
        update(context, conversationId) { state ->
            val goal = state.goal
            if (goal != null && (goal.status == AgentGoalStatus.PAUSED || goal.status == AgentGoalStatus.BLOCKED)) {
                state.copy(
                    goal = goal.copy(
                        status = AgentGoalStatus.ACTIVE,
                        turnsSinceActivation = 0,
                        statusNote = "",
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            } else {
                state
            }
        }

    /** 修改目标内容。已完成的目标改了内容即重新进入进行中。 */
    fun editGoal(context: Context, conversationId: String, objective: String): ConversationTaskState {
        val text = objective.trim().take(AgentTaskToolCatalog.MAX_OBJECTIVE_CHARS)
        require(text.isNotEmpty()) { "goal objective is blank" }
        return update(context, conversationId) { state ->
            val goal = state.goal
            if (goal == null || goal.objective == text) {
                state
            } else {
                val reopened = goal.status == AgentGoalStatus.COMPLETE
                state.copy(
                    goal = goal.copy(
                        objective = text,
                        revision = goal.revision + 1,
                        status = if (reopened) AgentGoalStatus.ACTIVE else goal.status,
                        turnsSinceActivation = if (reopened) 0 else goal.turnsSinceActivation,
                        statusNote = if (reopened) "" else goal.statusNote,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    fun clearGoal(context: Context, conversationId: String): ConversationTaskState =
        update(context, conversationId) { it.copy(goal = null) }

    fun clearPlan(context: Context, conversationId: String): ConversationTaskState =
        update(context, conversationId) { it.copy(plan = null) }

    /** 仅更新下次运行使用的配置；当前运行持有自己的冻结值。 */
    fun setMaxContinuations(context: Context, conversationId: String, maxContinuations: Int): ConversationTaskState {
        require(maxContinuations > 0) { "maxContinuations must be positive" }
        return update(context, conversationId) { it.copy(maxContinuations = maxContinuations) }
    }

    private fun loadLocked(context: Context, conversationId: String): ConversationTaskState {
        cache[conversationId]?.let { return it }
        val file = fileFor(context, conversationId)
        val state = if (!file.isFile) {
            ConversationTaskState.EMPTY
        } else {
            runCatching { AgentTaskCodec.decode(AtomicFile(file).readFully().toString(Charsets.UTF_8)) }
                .getOrElse { failure ->
                    AndroidAgentLogger.warnThrottled("conversation_task_read_failed") {
                        "Conversation task state unreadable: type=${failure.safeLogType()}"
                    }
                    ConversationTaskState.EMPTY
                }
        }
        cache[conversationId] = state
        publishLocked()
        return state
    }

    private fun writeLocked(context: Context, conversationId: String, state: ConversationTaskState) {
        val file = fileFor(context, conversationId)
        if (state == ConversationTaskState.EMPTY) {
            if (file.exists()) check(file.delete()) { "Unable to delete conversation task state" }
            return
        }
        val directory = file.parentFile
        check(directory != null && (directory.isDirectory || directory.mkdirs())) {
            "Unable to create conversation task directory"
        }
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(AgentTaskCodec.encode(state).toByteArray(Charsets.UTF_8))
            atomic.finishWrite(output)
        } catch (failure: Throwable) {
            atomic.failWrite(output)
            throw failure
        }
    }

    private fun publishLocked() {
        states.value = HashMap(cache)
    }

    private fun fileFor(context: Context, conversationId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(conversationId.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { byte -> "%02x".format(byte) }
        return File(File(context.filesDir, DIRECTORY), "$name.json")
    }
}
