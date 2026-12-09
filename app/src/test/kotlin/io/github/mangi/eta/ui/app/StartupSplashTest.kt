package io.github.mangi.eta.ui.app

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class StartupSplashTest {
    @Test
    fun `仅在首帧必要配置未就绪时阻止绘制`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        try {
            val activity = controller.get()
            var ready = false
            var checks = 0
            activity.installStartupSplash {
                checks++
                ready
            }
            val observer = activity.findViewById<View>(android.R.id.content).viewTreeObserver

            assertTrue(observer.dispatchOnPreDraw())
            ready = true
            assertFalse(observer.dispatchOnPreDraw())

            ready = false
            assertFalse(observer.dispatchOnPreDraw())
            assertEquals(2, checks)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `准备期间销毁页面会移除绘制拦截`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        val activity = controller.get()
        var checks = 0
        activity.installStartupSplash {
            checks++
            false
        }
        val observer = activity.findViewById<View>(android.R.id.content).viewTreeObserver
        assertTrue(observer.dispatchOnPreDraw())

        controller.destroy()

        assertFalse(observer.dispatchOnPreDraw())
        assertEquals(1, checks)
    }

    @Test
    fun `预热只在内容首帧绘制结束后触发一次`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            shadowOf(Looper.getMainLooper()).idle()
            var ready = false
            var draws = 0
            activity.installStartupSplash(onFirstDraw = { draws++ }) { ready }
            val observer = activity.findViewById<View>(android.R.id.content).viewTreeObserver

            observer.dispatchOnPreDraw()
            observer.dispatchOnDraw()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, draws)

            ready = true
            observer.dispatchOnPreDraw()
            assertEquals(0, draws)
            observer.dispatchOnDraw()
            observer.dispatchOnDraw()
            assertEquals(0, draws)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, draws)

            observer.dispatchOnDraw()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, draws)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `首帧后的回调在页面销毁时取消`() {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val activity = controller.get()
        shadowOf(Looper.getMainLooper()).idle()
        var draws = 0
        activity.installStartupSplash(onFirstDraw = { draws++ }) { true }
        val observer = activity.findViewById<View>(android.R.id.content).viewTreeObserver
        observer.dispatchOnPreDraw()
        observer.dispatchOnDraw()

        controller.destroy()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(0, draws)
    }
}
