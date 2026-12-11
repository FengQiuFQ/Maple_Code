package io.github.mangi.eta.ui.components.chat

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.ui.model.ThinkingMessageUi
import kotlinx.coroutines.delay

/** 没有传回思考文字时，从这一秒起才在“正在思考”后面显示秒数；之前多半还在排队与预填充。 */
internal const val HIDDEN_REASONING_SECONDS_FROM = 5

/** 思考进行中是否显示秒数：有思考文字时从第 1 秒起显示，没有时从第 [HIDDEN_REASONING_SECONDS_FROM] 秒起显示。 */
internal fun thinkingSecondsVisible(message: ThinkingMessageUi, seconds: Int): Boolean =
    thinkingSecondsVisible(reasoningShown = message.content.isNotEmpty(), seconds = seconds)

internal fun thinkingSecondsVisible(reasoningShown: Boolean, seconds: Int): Boolean =
    if (reasoningShown) seconds > 0 else seconds >= HIDDEN_REASONING_SECONDS_FROM

/** 隐藏页面不走表；恢复时按真实经过时间补齐，首段思考内容到达仍重新计时。 */
@Composable
internal fun rememberThinkingSeconds(message: ThinkingMessageUi): State<Int> {
    val reasoningShown = message.content.isNotEmpty()
    val fallbackStart = remember(message.id, reasoningShown) {
        SystemClock.elapsedRealtime() - (message.elapsedSeconds ?: 0) * 1000L
    }
    val startedAt = message.startedAtElapsedMs ?: fallbackStart
    val seconds = remember(message.id, startedAt, message.isStreaming) {
        mutableIntStateOf(
            if (message.isStreaming) {
                ((SystemClock.elapsedRealtime() - startedAt) / 1000L).toInt().coerceAtLeast(0)
            } else {
                message.elapsedSeconds ?: 0
            },
        )
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(message.id, startedAt, message.isStreaming, lifecycle) {
        if (!message.isStreaming) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
                seconds.intValue = (elapsed / 1000L).toInt()
                delay(1000L - elapsed % 1000L)
            }
        }
    }
    return seconds
}
