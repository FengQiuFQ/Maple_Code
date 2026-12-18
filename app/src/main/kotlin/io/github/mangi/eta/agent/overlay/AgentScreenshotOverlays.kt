package io.github.mangi.eta.agent.overlay

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.View
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** API 33 screenshots are display-wide: hide our windows for the capture, then restore their alpha. */
internal object AgentScreenshotOverlays {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val captureLock = ReentrantLock()
    private val views = WeakHashMap<View, Float?>()
    private var hiding = false

    fun <T : View> register(view: T): T {
        if (Build.VERSION.SDK_INT >= 34 || views.containsKey(view)) return view
        views[view] = if (hiding) view.alpha.also { view.alpha = 0f } else null
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) {
                views.remove(view)?.let { view.alpha = it }
                view.removeOnAttachStateChangeListener(this)
            }
        })
        return view
    }

    fun <T> withoutOverlays(capture: () -> T): T {
        if (Build.VERSION.SDK_INT >= 34) return capture()
        check(Looper.myLooper() != Looper.getMainLooper()) { "Screenshot capture must run off the main thread" }
        return captureLock.withLock {
            val ready = CountDownLatch(1)
            mainHandler.post {
                hiding = true
                views.keys.toList().forEach { view ->
                    views[view] = view.alpha
                    view.alpha = 0f
                }
                if (views.isEmpty()) {
                    ready.countDown()
                } else {
                    // Wait for the transparent layers to reach SurfaceFlinger before display capture.
                    Choreographer.getInstance().postFrameCallback {
                        Choreographer.getInstance().postFrameCallback { ready.countDown() }
                    }
                }
            }
            try {
                if (!ready.await(1, TimeUnit.SECONDS)) throw TimeoutException("Screenshot overlays did not settle")
                capture()
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                throw interrupted
            } finally {
                mainHandler.post {
                    hiding = false
                    views.keys.toList().forEach { view ->
                        views[view]?.let { view.alpha = it }
                        views[view] = null
                    }
                }
            }
        }
    }
}
