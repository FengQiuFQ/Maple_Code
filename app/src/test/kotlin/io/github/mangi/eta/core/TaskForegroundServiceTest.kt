package io.github.mangi.eta.core

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 34, 36], application = Application::class)
class TaskForegroundServiceTest {
    @Test
    fun taskRemainsForegroundWithTheServiceTypeSupportedByTheSystem() {
        val owner = Robolectric.buildService(TestService::class.java).create()
        try {
            val service = owner.get()
            service.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("task-test", "Task", NotificationManager.IMPORTANCE_LOW),
            )
            val notification = Notification.Builder(service, "task-test")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("Running").build()

            service.startTaskForeground(42, notification)

            assertSame(notification, shadowOf(service).lastForegroundNotification)
            assertEquals(
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
                service.foregroundServiceType,
            )
        } finally {
            owner.destroy()
        }
    }

    class TestService : Service() {
        override fun onBind(intent: Intent?): IBinder? = null
    }
}
