package io.github.mangi.eta.agent.accessibility

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 界面事件静默后提前结束等待；持续动画受 [maxWaitMs] 封顶。 */
internal data class UiSettleProfile(
    val minWaitMs: Long,
    val firstEventWaitMs: Long,
    val quietWindowMs: Long,
    val maxWaitMs: Long,
) {
    companion object {
        val TAP = UiSettleProfile(60L, 180L, 110L, 480L)
        val SWIPE = UiSettleProfile(140L, 260L, 140L, 650L)
        val INPUT = UiSettleProfile(60L, 200L, 100L, 420L)
        val DEFAULT = UiSettleProfile(60L, 160L, 90L, 300L)

        fun forTool(tool: String): UiSettleProfile = when (tool) {
            "tap", "long_press", "press_key", "open_system_panel" -> TAP
            "swipe" -> SWIPE
            "input_text", "replace_text", "clear_text", "paste_text" -> INPUT
            else -> DEFAULT
        }
    }
}

/** 仅记录事件元数据，不读取节点；按显示屏隔离静默期与查询唤醒。 */
internal class UiSettleGate(
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Activity(val sequence: Long, val atMs: Long)

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val activityByDisplay = mutableMapOf<Int, Activity>()
    private var sequence = 0L
    private var generation = 0L

    fun currentSequence(displayId: Int = 0): Long = lock.withLock {
        activityByDisplay[displayId]?.sequence ?: 0L
    }

    fun recordActivity(displayId: Int = 0, nowMs: Long = clockMs()) {
        lock.withLock {
            activityByDisplay[displayId] = Activity(++sequence, nowMs)
            changed.signalAll()
        }
    }

    fun clear() {
        lock.withLock {
            activityByDisplay.clear()
            generation++
            changed.signalAll()
        }
    }

    /** 查询前取序列，避免查询期间发生的变化丢在查询与等待之间。 */
    fun awaitActivity(
        sinceSequence: Long,
        timeoutMs: Long,
        displayId: Int = 0,
        isActive: () -> Boolean = { true },
    ): Boolean {
        val deadline = clockMs() + timeoutMs.coerceAtLeast(0L)
        lock.withLock {
            val connectionGeneration = generation
            while (!Thread.currentThread().isInterrupted && generation == connectionGeneration && isActive()) {
                if ((activityByDisplay[displayId]?.sequence ?: 0L) > sinceSequence) return true
                val remaining = deadline - clockMs()
                if (remaining <= 0L || !awaitSignal(remaining)) return false
            }
            return false
        }
    }

    fun awaitSettled(
        sinceSequence: Long,
        profile: UiSettleProfile,
        displayId: Int = 0,
        isActive: () -> Boolean = { true },
    ): Long {
        val startedAt = clockMs()
        // 长手势中段的旧刷新不应绕过动作完成后的首次事件等待。
        val recentThreshold = startedAt - RECENT_EVENT_WINDOW_MS
        val minDeadline = startedAt + profile.minWaitMs
        val firstEventDeadline = startedAt + profile.firstEventWaitMs
        val maxDeadline = startedAt + profile.maxWaitMs
        lock.withLock {
            val connectionGeneration = generation
            while (!Thread.currentThread().isInterrupted && generation == connectionGeneration && isActive()) {
                val now = clockMs()
                if (now >= maxDeadline) break
                val activity = activityByDisplay[displayId]
                val target = if (
                    activity != null && activity.sequence > sinceSequence && activity.atMs >= recentThreshold
                ) {
                    maxOf(minDeadline, activity.atMs + profile.quietWindowMs)
                } else {
                    maxOf(minDeadline, firstEventDeadline)
                }
                val remaining = minOf(target, maxDeadline) - now
                if (remaining <= 0L || !awaitSignal(remaining)) break
            }
        }
        return (clockMs() - startedAt).coerceAtLeast(0L)
    }

    private fun awaitSignal(timeoutMs: Long): Boolean = try {
        changed.await(timeoutMs, TimeUnit.MILLISECONDS)
        true
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    companion object {
        private const val RECENT_EVENT_WINDOW_MS = 80L
    }
}
