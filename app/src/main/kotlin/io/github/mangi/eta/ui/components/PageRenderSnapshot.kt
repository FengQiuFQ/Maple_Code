package io.github.mangi.eta.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * 导航保留的隐藏页面只保留上一帧的展示值，不继续订阅高频状态。
 * 恢复时直接读取最新值；不暂停业务、不复制 Store，也不移除页面中的输入或滚动状态。
 */
@Composable
internal fun <T : Any> rememberPageRenderSnapshot(read: () -> T): T {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateFlow.collectAsState()
    val retained = remember { RetainedPageValue<T>() }
    val value = if (state.isAtLeast(Lifecycle.State.RESUMED) || retained.value == null) {
        read()
    } else {
        requireNotNull(retained.value)
    }
    SideEffect { retained.value = value }
    return value
}

private class RetainedPageValue<T> {
    var value: T? = null
}
