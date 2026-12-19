package io.github.mangi.eta.agent.device.adb

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Lives only while the user pairs from Android Settings. The ADB session belongs to WirelessDebugging. */
internal class WirelessPairingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var discovery: Job? = null
    private var endpoint: WirelessEndpoint? = null
    private var replyId: String? = null
    private var active = false
    private val session = UUID.randomUUID().toString()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (!active) begin()
            CANCEL -> if (intent.identifier == session && discovery != null) finish()
            REPLY -> if (replyId != null && intent.identifier == replyId) {
                val code = pairingCode(RemoteInput.getResultsFromIntent(intent)?.getCharSequence(CODE))
                if (code == null) render(getString(R.string.maple_virtual_invalid_code))
                else endpoint?.let { submit(it, code) }
            }
        }
        if (!active) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun begin() {
        if (!WirelessDebugging.beginSearch(this)) return
        active = true
        val manager = getSystemService(NotificationManager::class.java)
        manager.cancel(RESULT_ID)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.maple_virtual_pair_channel), NotificationManager.IMPORTANCE_HIGH)
                .apply { setSound(null, null); setShowBadge(false) },
        )
        if (!notificationsEnabled(this)) {
            finish(getString(R.string.maple_virtual_allow_notifications))
            return
        }
        if (LocalNetworkPermission.accessState(this) == LocalNetworkPermission.AccessState.DENIED) {
            finish(getString(R.string.maple_virtual_local_network))
            return
        }
        try {
            val initial = progressNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE)
            } else {
                startForeground(ID, initial)
            }
        } catch (_: RuntimeException) {
            finish(getString(R.string.maple_virtual_search_failed))
            return
        }
        discovery = scope.launch {
            val ended = withTimeoutOrNull(110_000) {
                wirelessEndpoints(applicationContext, AdbServiceTypes.PAIRING)
                    .catch {
                        finish(getString(if (it is SecurityException) R.string.maple_virtual_local_network
                            else R.string.maple_virtual_search_failed))
                    }
                    .collect { records ->
                        val next = records.firstOrNull()
                        if (endpoint != next) {
                            endpoint = next
                            render()
                        }
                    }
            }
            if (active) finish(getString(if (ended == null) R.string.maple_virtual_search_timeout
                else R.string.maple_virtual_search_failed))
        }
    }

    private fun render(error: String? = null) {
        WirelessDebugging.showPairingInput(endpoint != null, error)
        if (!post(ID, progressNotification(error))) finish(getString(R.string.maple_virtual_allow_notifications))
    }

    private fun progressNotification(error: String? = null): Notification {
        val found = endpoint != null
        // A reply belongs to exactly one discovery result, never a replacement port or a later session.
        replyId = if (found) UUID.randomUUID().toString() else null
        val builder = notification(
            getString(if (found) R.string.maple_virtual_service_found else R.string.maple_virtual_searching),
            error ?: getString(if (found) R.string.maple_virtual_reply_guide else R.string.maple_virtual_pair_guide),
        ).setOnlyAlertOnce(!found).setOngoing(true).setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        replyId?.let { builder.addAction(replyAction(this, it)) }
        val cancel = PendingIntent.getService(
            this, 0, Intent(this, javaClass).setAction(CANCEL).setIdentifier(session), PendingIntent.FLAG_IMMUTABLE,
        )
        return builder.addAction(Notification.Action.Builder(null, getString(R.string.action_cancel), cancel).build())
            .setDeleteIntent(cancel).build()
    }

    private fun submit(target: WirelessEndpoint, code: String) {
        replyId = null
        endpoint = null
        val search = discovery ?: return
        discovery = null
        search.cancel()
        post(ID, notification(getString(R.string.maple_virtual_pairing), getString(R.string.maple_virtual_wireless))
            .setOngoing(true).build())
        scope.launch {
            search.join()
            val connectionProgress = launch {
                WirelessDebugging.state.collect { state ->
                    if (state.phase == WirelessDebugging.Phase.CONNECTING) {
                        post(ID, notification(getString(R.string.maple_virtual_connecting),
                            getString(R.string.maple_virtual_paired)).setOngoing(true).build())
                    }
                }
            }
            withContext(Dispatchers.IO) {
                WirelessDebugging.pair(applicationContext, target.address, code, fromNotification = true)
            }
            connectionProgress.cancel()
            val result = WirelessDebugging.state.value
            finish(result.error, connected = result.phase == WirelessDebugging.Phase.CONNECTED,
                paired = result.paired && result.phase != WirelessDebugging.Phase.PAIR_FAILED)
        }
    }

    private fun notification(title: String, text: String) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title).setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setLocalOnly(true).setVisibility(Notification.VISIBILITY_SECRET)
        .setOnlyAlertOnce(true)

    private fun post(id: Int, notification: Notification): Boolean {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        return runCatching { getSystemService(NotificationManager::class.java).notify(id, notification) }.isSuccess
    }

    private fun finish(error: String? = null, connected: Boolean = false, paired: Boolean = false) {
        if (!active) return
        active = false
        replyId = null
        discovery?.cancel()
        discovery = null
        WirelessDebugging.endSearch(error)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (error != null || connected) {
            val title = when {
                connected -> R.string.maple_virtual_pair_connected
                paired -> R.string.maple_virtual_paired
                else -> R.string.maple_virtual_pair_failed
            }
            val result = notification(getString(title), error ?: getString(R.string.maple_virtual_wireless))
                .setTimeoutAfter(60_000)
            if (!connected && !paired) {
                val retry = PendingIntent.getForegroundService(this, 0, startIntent(this), PendingIntent.FLAG_IMMUTABLE)
                result.addAction(Notification.Action.Builder(null, getString(R.string.action_retry), retry).build())
            }
            post(RESULT_ID, result.build())
        }
        stopSelf()
    }

    override fun onTimeout(startId: Int) = finish(getString(R.string.maple_virtual_search_timeout))

    override fun onDestroy() {
        scope.cancel()
        if (active) WirelessDebugging.endSearch()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "maple_wireless_pairing"
        private const val ID = 47312
        private const val RESULT_ID = 47313
        private const val START = "maple.wireless.START"
        private const val CANCEL = "maple.wireless.CANCEL"
        private const val REPLY = "maple.wireless.REPLY"
        private const val CODE = "pair_code"

        fun notificationsEnabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun startIntent(context: Context) = Intent(context, WirelessPairingService::class.java).setAction(START)

        private fun replyAction(context: Context, id: String): Notification.Action {
            val intent = Intent(context, WirelessPairingService::class.java).setAction(REPLY).setIdentifier(id)
            val reply = PendingIntent.getService(context, 1, intent, PendingIntent.FLAG_MUTABLE)
            val input = RemoteInput.Builder(CODE).setLabel(context.getString(R.string.maple_virtual_pair_code)).build()
            return Notification.Action.Builder(null, context.getString(R.string.maple_virtual_input_code), reply)
                .setAuthenticationRequired(true).setAllowGeneratedReplies(false).addRemoteInput(input).build()
        }
    }
}
