package io.github.mangi.eta.agent.approval

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.phone.PhoneTaskEnd
import io.github.mangi.eta.agent.phone.PhoneTaskMonitor
import io.github.mangi.eta.ui.app.MainActivity

/**
 * 确认卡的通知形态：Maple_Code 在后台、或悬浮卡无法显示时，用高优先级通知给出同样的三个选择。
 * 回答后由 [ApprovalCenter] 的变化撤掉通知。
 */
internal object ApprovalNotifier {
    private const val NOTIFY_KIND = "maple_confirm"
    private const val BASE_ID = 4_210

    fun canPost(context: Context): Boolean {
        val granted = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val enabled = context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() == true
        return granted && enabled
    }

    private fun ensureKind(context: Context, manager: NotificationManager) {
        if (manager.getNotificationChannel(NOTIFY_KIND) != null) return
        manager.createNotificationChannel(
            android.app.NotificationChannel(
                NOTIFY_KIND,
                context.getString(R.string.maple_phone_notify_confirm_kind),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
    }

    fun postApproval(context: Context, pending: PendingApproval): Boolean {
        if (!canPost(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureKind(context, manager)
        val notificationId = idFor(pending.id)
        fun action(choice: ApprovalChoice, label: Int, request: Int): Notification.Action {
            val intent = Intent(context, ApprovalActionReceiver::class.java)
                .setAction(ApprovalActionReceiver.ACTION_APPROVAL)
                .putExtra(ApprovalActionReceiver.EXTRA_ID, pending.id)
                .putExtra(ApprovalActionReceiver.EXTRA_CHOICE, choice.name)
            val pi = PendingIntent.getBroadcast(
                context, notificationId * 4 + request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(null, context.getString(label), pi).build()
        }
        val text = listOfNotNull(pending.detail.take(400), pending.identity).joinToString("\n")
        val notification = Notification.Builder(context, NOTIFY_KIND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(pending.title)
            .setContentText(pending.detail.take(120))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(ApprovalCenter.TIMEOUT_MS)
            .setContentIntent(openAppIntent(context))
            .addAction(action(ApprovalChoice.ALLOW_ONCE, R.string.maple_phone_confirm_allow_once, 0))
            .addAction(action(ApprovalChoice.ALLOW_ROUND, R.string.maple_phone_confirm_allow_round, 1))
            .addAction(action(ApprovalChoice.CANCEL, R.string.maple_phone_confirm_cancel, 2))
            .build()
        return runCatching { manager.notify(notificationId, notification) }.isSuccess
    }

    fun postHandoff(context: Context, handoff: PendingHandoff): Boolean {
        if (!canPost(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureKind(context, manager)
        val notificationId = idFor(handoff.id)
        fun action(action: String, label: Int, request: Int): Notification.Action {
            val intent = Intent(context, ApprovalActionReceiver::class.java)
                .setAction(action)
                .putExtra(ApprovalActionReceiver.EXTRA_ID, handoff.id)
            val pi = PendingIntent.getBroadcast(
                context, notificationId * 4 + request, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return Notification.Action.Builder(null, context.getString(label), pi).build()
        }
        val notification = Notification.Builder(context, NOTIFY_KIND)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(handoff.title)
            .setContentText(handoff.detail)
            .setStyle(Notification.BigTextStyle().bigText(handoff.detail))
            .setOngoing(true)
            .setContentIntent(openAppIntent(context))
            .addAction(action(ApprovalActionReceiver.ACTION_HANDOFF_CONTINUE, R.string.maple_phone_handoff_continue, 0))
            .addAction(action(ApprovalActionReceiver.ACTION_HANDOFF_STOP, R.string.maple_phone_handoff_stop, 1))
            .build()
        return runCatching { manager.notify(notificationId, notification) }.isSuccess
    }

    fun cancel(context: Context, id: String) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(idFor(id)) }
    }

    private fun idFor(id: String): Int = BASE_ID + (id.hashCode() and 0x3fff)

    private fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, BASE_ID,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}

/** 通知按钮的回答入口；只接受本应用发出的显式 Intent（未导出）。 */
internal class ApprovalActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        if (id.isBlank()) return
        when (intent.action) {
            ACTION_APPROVAL -> {
                val choice = runCatching { ApprovalChoice.valueOf(intent.getStringExtra(EXTRA_CHOICE).orEmpty()) }
                    .getOrDefault(ApprovalChoice.CANCEL)
                ApprovalCenter.resolve(id, choice)
            }
            ACTION_HANDOFF_CONTINUE -> ApprovalCenter.continueHandoff(id)
            ACTION_HANDOFF_STOP -> ApprovalCenter.stopHandoff(id)
            // 实时活动通知上的暂停、继续与停止；id 是 runId。
            ACTION_TASK_PAUSE -> {
                PhoneTaskMonitor.host?.pause(id)
                return
            }
            ACTION_TASK_RESUME -> {
                PhoneTaskMonitor.host?.resume()
                return
            }
            ACTION_TASK_STOP -> {
                PhoneTaskMonitor.stop(id, PhoneTaskEnd.USER_STOPPED)
                return
            }
        }
        ApprovalNotifier.cancel(context, id)
    }

    companion object {
        const val ACTION_APPROVAL = "dev.mapleai.code.action.APPROVAL_ANSWER"
        const val ACTION_HANDOFF_CONTINUE = "dev.mapleai.code.action.HANDOFF_CONTINUE"
        const val ACTION_HANDOFF_STOP = "dev.mapleai.code.action.HANDOFF_STOP"
        const val ACTION_TASK_PAUSE = "dev.mapleai.code.action.PHONE_TASK_PAUSE"
        const val ACTION_TASK_RESUME = "dev.mapleai.code.action.PHONE_TASK_RESUME"
        const val ACTION_TASK_STOP = "dev.mapleai.code.action.PHONE_TASK_STOP"
        const val EXTRA_ID = "id"
        const val EXTRA_CHOICE = "choice"
    }
}
