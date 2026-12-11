package io.github.mangi.eta.ui.app

import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

internal fun ComponentActivity.installStartupSplash(
    onFirstDraw: () -> Unit = {},
    isContentReady: () -> Boolean,
) {
    StartupSplash(this, isContentReady, onFirstDraw).install()
}

private class StartupSplash(
    private val activity: ComponentActivity,
    private val isContentReady: () -> Boolean,
    private val onFirstDraw: () -> Unit,
) : DefaultLifecycleObserver, ViewTreeObserver.OnPreDrawListener, ViewTreeObserver.OnDrawListener {
    private val content = activity.findViewById<View>(android.R.id.content)
    private var firstDrawPosted = false
    private val afterFirstDraw = Runnable {
        removeListeners()
        onFirstDraw()
    }

    fun install() {
        activity.lifecycle.addObserver(this)
        // 外观配置异步读取完成后才允许首帧，避免系统启动画面先退到空白窗口。
        content.viewTreeObserver.addOnPreDrawListener(this)
    }

    override fun onPreDraw(): Boolean {
        if (!isContentReady()) return false
        content.viewTreeObserver.removeOnPreDrawListener(this)
        content.viewTreeObserver.addOnDrawListener(this)
        return true
    }

    override fun onDraw() {
        if (firstDrawPosted) return
        firstDrawPosted = true
        // 绘制监听中禁止移除监听器；post 也确保预热不会插入当前帧的绘制遍历。
        content.post(afterFirstDraw)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        content.removeCallbacks(afterFirstDraw)
        removeListeners()
    }

    private fun removeListeners() {
        if (content.viewTreeObserver.isAlive) {
            content.viewTreeObserver.removeOnPreDrawListener(this)
            content.viewTreeObserver.removeOnDrawListener(this)
        }
        activity.lifecycle.removeObserver(this)
    }
}
