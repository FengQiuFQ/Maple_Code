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
