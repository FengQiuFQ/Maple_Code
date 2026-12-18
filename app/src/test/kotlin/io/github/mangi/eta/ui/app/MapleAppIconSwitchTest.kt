package io.github.mangi.eta.ui.app

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34, 36])
class MapleAppIconSwitchTest {
    @Test
    fun launcherForwardsToStableTaskAndDoesNotKeepAliasAlive() {
        val activity = Robolectric.buildActivity(LauncherActivity::class.java).create().get()
        val start = shadowOf(activity).nextStartedActivity
        assertEquals(ComponentName(activity, MainActivity::class.java), start.component)
        assertEquals(Intent.ACTION_MAIN, start.action)
        assertTrue(start.hasCategory(Intent.CATEGORY_LAUNCHER))
        assertTrue(start.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertFalse(start.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun switchingAllIconsKeepsASingleLauncherAndNeverRestartsTheUi() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val pm = app.packageManager
        assertEquals(MapleAppIcon.Initial, MapleAppIcons.current(app))
        for (icon in MapleAppIcon.entries.drop(1) + MapleAppIcon.Initial) {
            assertEquals(AppIconSwitch.Applied, MapleAppIcons.switchTo(app, icon))
            val enabled = MapleAppIcon.entries.filter {
                pm.getComponentEnabledSetting(ComponentName(app, it.componentClass)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            }
            assertEquals(listOf(icon), enabled)
            assertEquals(icon, MapleAppIcons.current(app))
            assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                pm.getComponentEnabledSetting(ComponentName(app, MainActivity::class.java)))
            assertNull(shadowOf(app).nextStartedActivity)
        }
    }
}
