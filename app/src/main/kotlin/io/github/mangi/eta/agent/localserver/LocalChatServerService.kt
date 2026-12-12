package io.github.mangi.eta.agent.localserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 本机对话服务运行期间的前台服务：保持监听端口，通知里显示地址。 */
class LocalChatServerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LocalChatServer.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(getString(R.string.data_local_server_starting)), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        scope.launch {
            val config = LocalServerSettings.load(this@LocalChatServerService)
            LocalChatServer.start(config)
            when (val status = LocalChatServer.state.value.status) {
                is LocalServerStatus.Running -> {
                    val text = getString(
                        R.string.data_local_server_notification,
                        status.addresses.joinToString { "$it:${status.port}" },
                    )
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
                }
                else -> {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        LocalChatServer.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(NOTIFICATION_KIND_ID, getString(R.string.data_local_server_title), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, LocalChatServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, NOTIFICATION_KIND_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.data_local_server_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.data_local_server_stop), stop).build())
            .build()
    }

    companion object {
        private const val NOTIFICATION_KIND_ID = "maple_local_server"
        private const val NOTIFICATION_ID = 4107
        private const val ACTION_STOP = "dev.mapleai.code.localserver.STOP"

        fun start(context: Context) {
            context.startForegroundService(Intent(context, LocalChatServerService::class.java))
        }

        fun stop(context: Context) {
            LocalChatServer.stop()
            context.stopService(Intent(context, LocalChatServerService::class.java))
        }
    }
}
