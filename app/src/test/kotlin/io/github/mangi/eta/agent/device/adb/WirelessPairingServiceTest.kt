package io.github.mangi.eta.agent.device.adb

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Looper
import io.github.mangi.eta.R
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 36], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class WirelessPairingServiceTest {
    private val context = RuntimeEnvironment.getApplication()
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val nsd = shadowOf(context.getSystemService(NsdManager::class.java))
    private val main = shadowOf(Looper.getMainLooper())
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Suppress("DEPRECATION")
    private fun record(name: String, portNumber: Int, address: InetAddress = loopback) = NsdServiceInfo().apply {
        serviceName = name
        serviceType = AdbServiceTypes.PAIRING + "."
        port = portNumber
        if (Build.VERSION.SDK_INT >= 34) hostAddresses = listOf(address) else host = address
    }

    private fun enableNotifications() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(true)
    }

    private fun currentNotification() = notifications.activeNotifications.single().notification

    @Test
    fun discoveryShowsDirectReplyOnlyForAnActiveLocalServiceAndDropsStaleReplies() {
        enableNotifications()
        val owner = Robolectric.buildService(WirelessPairingService::class.java).create()
        val service = owner.get()
        try {
            service.onStartCommand(WirelessPairingService.startIntent(context), 0, 1)
            main.idle()
            assertEquals(WirelessDebugging.Phase.SEARCHING, WirelessDebugging.state.value.phase)
            assertEquals(if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0,
                service.foregroundServiceType)
            val search = nsd.getDiscoveryListeners(AdbServiceTypes.PAIRING).orEmpty().single()
            assertTrue(nsd.getDiscoveryListeners(AdbServiceTypes.CONNECT).orEmpty().isEmpty())
            assertTrue(currentNotification().actions.all { it.remoteInputs == null })
            ServerSocket(0, 1, loopback).use { socket ->
                val wrongType = record("connect", socket.localPort).apply { serviceType = AdbServiceTypes.CONNECT }
                search.onServiceFound(wrongType)
                assertTrue(nsd.getResolveListeners(wrongType).orEmpty().isEmpty())

                val gone = record("gone", socket.localPort)
                val local = record("local", socket.localPort)
                search.onServiceFound(gone)
                search.onServiceFound(local)
                assertTrue(nsd.getResolveListeners(local).orEmpty().isEmpty())
                search.onServiceLost(gone)
                nsd.getResolveListeners(gone).orEmpty().single().onServiceResolved(gone)
                main.idle()
                assertEquals(WirelessDebugging.Phase.SEARCHING, WirelessDebugging.state.value.phase)
                nsd.getResolveListeners(local).orEmpty().single().onServiceResolved(local)
                main.idle()
                assertEquals(WirelessDebugging.Phase.CODE_REQUIRED, WirelessDebugging.state.value.phase)
                val notification = currentNotification()
                assertEquals(Notification.VISIBILITY_SECRET, notification.visibility)
                val action = notification.actions.single { it.remoteInputs != null }
                assertFalse(action.allowGeneratedReplies)
                assertTrue(action.isAuthenticationRequired)
                val reply = shadowOf(action.actionIntent)
                assertTrue(reply.flags and PendingIntent.FLAG_MUTABLE != 0)
                val intent = Intent(reply.savedIntent)
                assertEquals(WirelessPairingService::class.java.name, intent.component?.className)
                assertNull(intent.extras)
                val input = action.remoteInputs.single()
                assertTrue(input.allowFreeFormInput)
                RemoteInput.addResultsToIntent(arrayOf(input), intent, Bundle().apply { putCharSequence(input.resultKey, "123") })
                service.onStartCommand(intent, 0, 2)
                assertEquals(context.getString(R.string.maple_virtual_invalid_code), WirelessDebugging.state.value.error)
                assertEquals(WirelessDebugging.Phase.CODE_REQUIRED, WirelessDebugging.state.value.phase)

                search.onServiceLost(local)
                main.idle()
                assertEquals(WirelessDebugging.Phase.SEARCHING, WirelessDebugging.state.value.phase)
                assertTrue(currentNotification().actions.all { it.remoteInputs == null })
                val replacement = record("second", socket.localPort)
                search.onServiceFound(replacement)
                nsd.getResolveListeners(replacement).orEmpty().single().onServiceResolved(replacement)
                main.idle()
                assertEquals(WirelessDebugging.Phase.CODE_REQUIRED, WirelessDebugging.state.value.phase)
                service.onStartCommand(intent, 0, 3)
                assertNull(WirelessDebugging.state.value.error)
                val cancel = currentNotification().actions.single { it.remoteInputs == null }
                assertTrue(cancel.actionIntent.isImmutable)
                service.onStartCommand(shadowOf(cancel.actionIntent).savedIntent, 0, 4)
                main.idle()
                assertFalse(WirelessDebugging.state.value.busy)
                assertTrue(nsd.getDiscoveryListeners(AdbServiceTypes.PAIRING).orEmpty().isEmpty())
            }
        } finally {
            owner.destroy()
        }
    }

    @Test
    fun timeoutReleasesDiscoveryAndOffersRetry() {
        enableNotifications()
        val owner = Robolectric.buildService(WirelessPairingService::class.java).create()
        try {
            owner.get().onStartCommand(WirelessPairingService.startIntent(context), 0, 1)
            main.idleFor(Duration.ofSeconds(111))
            assertTrue(nsd.getDiscoveryListeners(AdbServiceTypes.PAIRING).orEmpty().isEmpty())
            assertEquals(context.getString(R.string.maple_virtual_search_timeout), WirelessDebugging.state.value.error)
            assertEquals(context.getString(R.string.action_retry), currentNotification().actions.single().title)
        } finally {
            owner.destroy()
        }
    }

    @Test
    fun disabledNotificationsDoNotLeaveInvisibleSearchRunning() {
        shadowOf(notifications).setNotificationsEnabled(false)
        val owner = Robolectric.buildService(WirelessPairingService::class.java).create()
        try {
            owner.get().onStartCommand(WirelessPairingService.startIntent(context), 0, 1)
            main.idle()
            assertFalse(WirelessDebugging.state.value.busy)
            assertTrue(nsd.getDiscoveryListeners(AdbServiceTypes.PAIRING).orEmpty().isEmpty())
            assertEquals(context.getString(R.string.maple_virtual_allow_notifications), WirelessDebugging.state.value.error)
        } finally {
            owner.destroy()
        }
    }

    @Test
    fun rejectsRemoteOrExpiredRecordsAndChecksAllAddressesOnNewerSystems() {
        val remote = InetAddress.getByName("192.0.2.1")
        val expired = ServerSocket(0, 1, loopback).use { socket ->
            val local = record("local", socket.localPort)
            assertTrue(record("remote", socket.localPort, remote).localEndpoints().isEmpty())
            if (Build.VERSION.SDK_INT >= 34) local.hostAddresses = listOf(remote, loopback)
            assertEquals(listOf(WirelessEndpoint("127.0.0.1", socket.localPort)), local.localEndpoints())
            local
        }
        assertTrue(expired.localEndpoints().isEmpty())
    }
}
