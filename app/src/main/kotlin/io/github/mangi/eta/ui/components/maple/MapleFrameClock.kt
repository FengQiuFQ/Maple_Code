package io.github.mangi.eta.ui.components.maple

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/**
 * 循环型指示（扫光、呼吸）与逐字显现的帧节拍：最多约 60 帧/秒。
 *
 * 这些动画都画在消息列表里，而列表又是顶栏、输入器玻璃模糊的取样层：列表每重绘一帧，
 * 玻璃就跟着重新模糊一次。高刷屏上按 120Hz 推进，GPU 负载翻倍却看不出区别；
 * 按 60 帧推进外观不变，耗电与掉帧明显减少。60Hz 屏上每帧照常推进。
 */
internal object MapleFrameClock {
    /** 两次推进之间的最小间隔：略小于 60Hz 的一帧（16.7ms），60Hz 屏不会因此丢帧。 */
    const val MIN_FRAME_NANOS: Long = 14_000_000L

    /** 等到距 [previousFrameNanos] 至少 [MIN_FRAME_NANOS] 的下一帧并返回其时间；传 0 时直接取下一帧。 */
    suspend fun awaitFrame(previousFrameNanos: Long): Long {
        while (true) {
            val frameNanos = withFrameNanos { it }
            if (previousFrameNanos == 0L || frameNanos - previousFrameNanos >= MIN_FRAME_NANOS) {
                return frameNanos
            }
        }
    }
}

/**
 * 匀速循环进度 0..1（周期 [periodMillis]），用于扫光一类循环指示。按 [MapleFrameClock] 推进，
 * 调用方只在绘制阶段读取，帧间不触发重组；页面被覆盖时停钟，恢复时沿原时间基准续接。
 */
@Composable
internal fun rememberMapleLoopProgress(periodMillis: Int): State<Float> {
    val progress = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(periodMillis, lifecycle) {
        val periodNanos = periodMillis.coerceAtLeast(1) * 1_000_000L
        var start = 0L
        var previous = 0L
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (start == 0L) {
                start = withFrameNanos { it }
                previous = start
            }
            while (true) {
                previous = MapleFrameClock.awaitFrame(previous)
                progress.floatValue = ((previous - start) % periodNanos).toFloat() / periodNanos
            }
        }
    }
    return progress
}

/**
 * 往返呼吸：[from] → [to] 用 [halfPeriodMillis]，再原路返回，两段都是 FastOutSlowIn，
 * 与 `infiniteRepeatable(tween(halfPeriodMillis, FastOutSlowInEasing), RepeatMode.Reverse)` 同一曲线。
 * [active] 为 false 时返回 null，不持有帧循环。
 */
@Composable
internal fun rememberMaplePulse(
    active: Boolean,
    halfPeriodMillis: Int,
    from: Float,
    to: Float,
): State<Float>? {
    if (!active) return null
    val value = remember { mutableFloatStateOf(from) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(halfPeriodMillis, from, to, lifecycle) {
        val cycleNanos = halfPeriodMillis.coerceAtLeast(1) * 2_000_000L
        var start = 0L
        var previous = 0L
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (start == 0L) {
                start = withFrameNanos { it }
                previous = start
            }
            while (true) {
                previous = MapleFrameClock.awaitFrame(previous)
                val phase = ((previous - start) % cycleNanos).toFloat() / cycleNanos
                val leg = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f
                value.floatValue = from + (to - from) * FastOutSlowInEasing.transform(leg)
            }
        }
    }
    return value
}
