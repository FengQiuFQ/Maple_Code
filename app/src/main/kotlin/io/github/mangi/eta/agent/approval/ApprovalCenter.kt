package io.github.mangi.eta.agent.approval

import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 一张待确认的卡。文字在发起时就已按当前语言生成，界面直接显示。 */
internal data class PendingApproval(
    val id: String,
    val runId: String,
    val category: ApprovalCategory,
    val reason: ApprovalReason,
    val title: String,
    /** 要做的事：Shell 是完整命令，文件是路径，手机动作是动作与应用。 */
    val detail: String,
    val packageName: String? = null,
    val appLabel: String? = null,
    /** 执行身份，例如 shell（uid 2000）或 root（uid 0）；只有 Shell 有。 */
    val identity: String? = null,
    val createdAtElapsedMs: Long,
    val deadlineElapsedMs: Long,
)

/** “需要你来操作”卡：硬规则把这一步交还给用户，用户做完点“继续”。 */
internal data class PendingHandoff(
    val id: String,
    val runId: String,
    val reason: HandbackReason,
    val title: String,
    val detail: String,
    val packageName: String? = null,
    val createdAtElapsedMs: Long,
)

internal enum class HandoffOutcome { CONTINUED, STOPPED, TIMED_OUT, CANCELLED }

/**
 * 全进程唯一的确认中心：Runtime 在工具线程上阻塞等待，悬浮卡、通知与应用内界面渲染同一份 [state]
 * 并通过 [resolve]、[continueHandoff]、[stopHandoff] 回答。
 */
internal object ApprovalCenter {
    const val TIMEOUT_MS = 30_000L
    const val HANDOFF_TIMEOUT_MS = 180_000L

    data class State(
        val approvals: List<PendingApproval> = emptyList(),
        val handoffs: List<PendingHandoff> = emptyList(),
    ) {
        val isEmpty: Boolean get() = approvals.isEmpty() && handoffs.isEmpty()
    }

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    private val approvalAnswers = java.util.concurrent.ConcurrentHashMap<String, Answer<ApprovalChoice>>()
    private val handoffAnswers = java.util.concurrent.ConcurrentHashMap<String, Answer<HandoffOutcome>>()
    private val listeners = CopyOnWriteArraySet<(State) -> Unit>()

    /** 非 Compose 的宿主（系统浮窗、通知）订阅变化；回调可能来自任意线程。 */
    fun addListener(listener: (State) -> Unit) {
        listeners += listener
        listener(mutableState.value)
    }

    fun removeListener(listener: (State) -> Unit) {
        listeners -= listener
    }

    /**
     * 浮窗宿主登记的“能否在屏幕上显示确认卡”。能显示时卡片只出现在浮窗里；
     * 不能显示时，应用在前台用应用内弹窗，在后台用通知。同一张卡不会同时出现在两处。
     */
    @Volatile
    var overlayRenderer: (() -> Boolean)? = null

    fun overlayCanRender(): Boolean = runCatching { overlayRenderer?.invoke() == true }.getOrDefault(false)

    fun newApprovalId(): String = "a" + UUID.randomUUID().toString().take(12)

    fun newHandoffId(): String = "h" + UUID.randomUUID().toString().take(12)

    /**
     * 显示一张确认卡并阻塞等待回答。30 秒没有回答、run 被停止或线程被中断时按取消处理。
     * 返回 null 表示超时（界面上等同取消，结果里单独说明是超时）。
     */
    fun ask(request: PendingApproval, isCancelled: () -> Boolean): ApprovalChoice? {
        val answer = Answer<ApprovalChoice>()
        approvalAnswers[request.id] = answer
        publish { it.copy(approvals = it.approvals + request) }
        try {
            val choice = answer.await(TIMEOUT_MS, isCancelled)
            return when {
                choice != null -> choice
                isCancelled() -> ApprovalChoice.CANCEL
                else -> null
            }
        } finally {
            approvalAnswers.remove(request.id)
            publish { it.copy(approvals = it.approvals.filterNot { item -> item.id == request.id }) }
        }
    }

    fun resolve(id: String, choice: ApprovalChoice): Boolean = approvalAnswers[id]?.offer(choice) == true

    /** 显示“需要你来操作”卡并等待用户继续、停止，或超过 3 分钟。 */
    fun awaitHandoff(handoff: PendingHandoff, isCancelled: () -> Boolean): HandoffOutcome {
        val answer = Answer<HandoffOutcome>()
        handoffAnswers[handoff.id] = answer
        publish { it.copy(handoffs = it.handoffs + handoff) }
        try {
            return answer.await(HANDOFF_TIMEOUT_MS, isCancelled)
                ?: if (isCancelled()) HandoffOutcome.CANCELLED else HandoffOutcome.TIMED_OUT
        } finally {
            handoffAnswers.remove(handoff.id)
            publish { it.copy(handoffs = it.handoffs.filterNot { item -> item.id == handoff.id }) }
        }
    }

    fun continueHandoff(id: String): Boolean = handoffAnswers[id]?.offer(HandoffOutcome.CONTINUED) == true

    fun stopHandoff(id: String): Boolean = handoffAnswers[id]?.offer(HandoffOutcome.STOPPED) == true

    /** 某一轮结束时撤掉它所有还没回答的卡。 */
    fun cancelRun(runId: String) {
        mutableState.value.approvals.filter { it.runId == runId }.forEach { approvalAnswers[it.id]?.offer(ApprovalChoice.CANCEL) }
        mutableState.value.handoffs.filter { it.runId == runId }.forEach { handoffAnswers[it.id]?.offer(HandoffOutcome.CANCELLED) }
    }

    fun hasPendingFor(runId: String): Boolean =
        mutableState.value.approvals.any { it.runId == runId } || mutableState.value.handoffs.any { it.runId == runId }

    private fun publish(transform: (State) -> State) {
        mutableState.update(transform)
        val snapshot = mutableState.value
        listeners.forEach { listener -> runCatching { listener(snapshot) } }
    }

    /** 单次回答：先到先得，之后的回答被忽略。 */
    private class Answer<T : Any> {
        private val latch = CountDownLatch(1)

        @Volatile
        private var value: T? = null

        @Synchronized
        fun offer(answer: T): Boolean {
            if (value != null) return false
            value = answer
            latch.countDown()
            return true
        }

        fun await(timeoutMs: Long, isCancelled: () -> Boolean): T? {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (true) {
                value?.let { return it }
                if (isCancelled() || Thread.currentThread().isInterrupted) return null
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) return value
                try {
                    latch.await(minOf(remaining, POLL_MS), TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return value
                }
            }
        }
    }

    private const val POLL_MS = 250L
}
