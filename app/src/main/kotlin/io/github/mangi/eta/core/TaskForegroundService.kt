package io.github.mangi.eta.core

import android.app.Notification
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build

/** Android 13 uses an untyped foreground task; Android 14+ retains the declared special-use type. */
internal fun Service.startTaskForeground(id: Int, notification: Notification) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
        startForeground(id, notification)
    }
}
