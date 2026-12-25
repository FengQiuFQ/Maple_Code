package io.github.mangi.eta.ui.components.chat

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.github.mangi.eta.agent.phone.connectMapleDiveAccessibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MapleDiveReadinessTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun readinessRequiresBothTheLiveServiceAndOverlayPermission() {
        assertFalse(MapleDiveReadiness.ready(context))
        ShadowSettings.setCanDrawOverlays(true)
        assertFalse(MapleDiveReadiness.ready(context))
        val accessibility = connectMapleDiveAccessibility()
        try {
            assertTrue(MapleDiveReadiness.ready(context))
            ShadowSettings.setCanDrawOverlays(false)
            assertFalse(MapleDiveReadiness.ready(context))
            ShadowSettings.setCanDrawOverlays(true)
        } finally {
            accessibility.destroy()
        }
        assertFalse(MapleDiveReadiness.ready(context))
    }

    @Test
    fun permissionActionOpensThisApplicationsOverlaySettings() {
        val intent = MapleDiveReadiness.permissionIntent(context)

        assertEquals(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, intent.action)
        assertEquals(Uri.parse("package:${context.packageName}"), intent.data)
        assertTrue(intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
