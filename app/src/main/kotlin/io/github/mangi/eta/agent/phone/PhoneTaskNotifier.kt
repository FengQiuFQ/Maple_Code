package io.github.mangi.eta.agent.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.approval.ApprovalActionReceiver
import io.github.mangi.eta.agent.approval.ApprovalNotifier
import io.github.mangi.eta.agent.approval.PhoneTexts
import io.github.mangi.eta.ui.app.MainActivity

/**
 * 手机任务的两类通知：
 * - 进行中：系统支持实时活动（Android 16 的 Live Update，部分系统显示为灵动岛/流体云）且用户打开了该选项时，
 *   进度放进系统胶囊，带暂停/继续与停止；此时屏幕上不再显示悬浮胶囊，只保留边缘光。
 * - 结束：“任务已完成 · 查看结果”，点开回到这段对话。
 */
internal object PhoneTaskNotifier {
    private const val LIVE_KIND = "maple_phone_live"
    private const val DONE_KIND = "maple_phone_done"
    private const val LIVE_ID = 4_301
    private const val DONE_ID = 4_302

    /** 当前设置与系统能力下是否用系统的实时活动显示进度。 */
    fun liveUpdateAvailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return false
        if (!PhoneControlSettingsStore.current(context).useLiveUpdate) return false
        if (!ApprovalNotifier.canPost(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return runCatching { manager.canPostPromotedNotifications() }.getOrDefault(false)
    }

    fun updateLive(context: Context, task: PhoneTaskState, actionText: String, paused: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureKind(manager, LIVE_KIND, context.getString(R.string.maple_phone_notify_live_kind), NotificationManager.IMPORTANCE_DEFAULT)
        val app = task.appLabel ?: context.getString(R.string.maple_phone_unknown_app)
        val title = context.getString(R.string.maple_phone_live_title, app, task.stepCount)
        fun action(action: String, label: Int, request: Int): Notification.Action {
            val intent = Intent(context, ApprovalActionReceiver::class.java)
                .setAction(action)
                .putExtra(ApprovalActionReceiver.EXTRA_ID, task.runId)
            val pi = PendingIntent.getBroadcast(
                context, LIVE_ID * 4 + request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(null, context.getString(label), pi).build()
        }
        val builder = Notification.Builder(context, LIVE_KIND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(actionText)
            .setStyle(Notification.BigTextStyle().bigText(actionText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(context, ""))
            .setWhen(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - task.startedAtElapsedMs))
            .setShowWhen(true)
            .setUsesChronometer(!paused)
            .addAction(
                if (paused) action(ApprovalActionReceiver.ACTION_TASK_RESUME, R.string.maple_phone_live_resume, 0)
                else action(ApprovalActionReceiver.ACTION_TASK_PAUSE, R.string.maple_phone_live_pause, 0),
            )
            .addAction(action(ApprovalActionReceiver.ACTION_TASK_STOP, R.string.maple_phone_live_stop, 1))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            builder.setShortCriticalText(
                if (paused) context.getString(R.string.maple_phone_live_paused_short) else "${task.stepCount}",
            )
            builder.extras.putBoolean("android.requestPromotedOngoing", true)
        }
        runCatching { manager.notify(LIVE_ID, builder.build()) }
    }

    fun cancelLive(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(LIVE_ID) }
    }

    fun postFinished(context: Context, conversationId: String, end: PhoneTaskEnd) {
        cancelLive(context)
        if (!ApprovalNotifier.canPost(context)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureKind(manager, DONE_KIND, context.getString(R.string.maple_phone_notify_done_kind), NotificationManager.IMPORTANCE_DEFAULT)
        val title = if (end == PhoneTaskEnd.FINISHED) {
            context.getString(R.string.maple_phone_done_title)
        } else {
            context.getString(PhoneTexts.endLabel(end))
        }
        val notification = Notification.Builder(context, DONE_KIND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.maple_phone_done_view))
            .setAutoCancel(true)
            .setContentIntent(openIntent(context, conversationId))
            .build()
        runCatching { manager.notify(DONE_ID, notification) }
    }

    private fun ensureKind(manager: NotificationManager, id: String, name: String, importance: Int) {
        if (manager.getNotificationChannel(id) != null) return
        manager.createNotificationChannel(NotificationChannel(id, name, importance))
    }

    private fun openIntent(context: Context, conversationId: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply {
                if (conversationId.isNotBlank()) {
                    action = MainActivity.ACTION_OPEN_CONVERSATION_ID
                    putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId)
                }
            }
        return PendingIntent.getActivity(
            context, DONE_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
