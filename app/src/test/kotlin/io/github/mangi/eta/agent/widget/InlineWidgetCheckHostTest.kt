package io.github.mangi.eta.agent.widget

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Looper
import android.util.DisplayMetrics
import io.github.mangi.eta.EtaApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(application = EtaApp::class, sdk = [33, 36])
@LooperMode(LooperMode.Mode.PAUSED)
class InlineWidgetCheckHostTest {
    @Test
    fun verifierUsesAnAttachedMdpiWindowAndReleasesItsPrivateDisplay() {
        val context: Context = RuntimeEnvironment.getApplication()
        val displays = context.getSystemService(DisplayManager::class.java)
        val before = displays.displays.map { it.displayId }.toSet()
        val host = InlineWidgetCheckHost(context, 344f)
        val view = host.view
        try {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(view.isAttachedToWindow)
            assertTrue(shadowOf(view).wasOnResumeCalled())
            assertEquals(DisplayMetrics.DENSITY_DEFAULT, view.resources.displayMetrics.densityDpi)
            assertTrue(view.settings.javaScriptEnabled)
            assertTrue(view.settings.blockNetworkLoads)
            assertEquals(1, displays.displays.count { it.displayId !in before })
        } finally {
            host.close()
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertFalse(view.isAttachedToWindow)
        assertNull(view.parent)
        assertEquals(before, displays.displays.map { it.displayId }.toSet())
    }
}
