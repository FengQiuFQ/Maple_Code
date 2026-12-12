package io.github.mangi.eta.ui

import android.content.ComponentName
import android.content.pm.ActivityInfo
import io.github.mangi.eta.ui.app.LauncherActivity
import io.github.mangi.eta.ui.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MainActivityTaskPolicyTest {
    @Suppress("DEPRECATION")
    @Test
    fun `主入口复用唯一任务实例`() {
        val context = RuntimeEnvironment.getApplication()
        val activityInfo = context.packageManager.getActivityInfo(
            ComponentName(context, MainActivity::class.java),
            0,
        )

        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, activityInfo.launchMode)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `覆盖安装后主界面不会按旧包默认亲和性复用图标任务`() {
        val app = RuntimeEnvironment.getApplication()
        val main = app.packageManager.getActivityInfo(ComponentName(app, MainActivity::class.java), 0)
        val launcher = app.packageManager.getActivityInfo(ComponentName(app, LauncherActivity::class.java), 0)
        assertEquals("${app.packageName}.main", main.taskAffinity)
        assertNotEquals(app.applicationInfo.taskAffinity, main.taskAffinity)
        assertNotEquals(launcher.taskAffinity, main.taskAffinity)
    }
}
