package io.github.mangi.eta.agent.device.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.net.BindException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

/** Only accept records for a listening port on this phone. A successful bind means stale mDNS data. */
@Suppress("DEPRECATION")
internal fun NsdServiceInfo.localEndpoints(): List<WirelessEndpoint> {
    if (port !in 1..65535) return emptyList()
    val addresses = if (Build.VERSION.SDK_INT >= 34) hostAddresses else listOfNotNull(host)
    return addresses.sortedByDescending { it is Inet4Address }.mapNotNull { address ->
        val host = address.hostAddress ?: return@mapNotNull null
        val local = AdbHosts.ownAddress(host) ?: return@mapNotNull null
        try {
            ServerSocket().use {
                it.reuseAddress = false
                it.bind(InetSocketAddress(local, port))
            }
            null
        } catch (_: BindException) {
            WirelessEndpoint(host, port)
        } catch (_: java.io.IOException) {
            null
        }
    }.distinct()
}

/** NSD on Android 13 allows one pending resolution. Lost records invalidate even in-flight results. */
@Suppress("DEPRECATION")
internal fun wirelessEndpoints(context: Context, serviceType: String): Flow<List<WirelessEndpoint>> = callbackFlow<List<WirelessEndpoint>> {
    val manager = checkNotNull(context.getSystemService(NsdManager::class.java))
    val listener = object : NsdManager.DiscoveryListener {
        val queue = ArrayDeque<NsdServiceInfo>()
        val records = linkedMapOf<Pair<String, android.net.Network?>, List<WirelessEndpoint>>()
        var resolving: NsdManager.ResolveListener? = null
        var current: NsdServiceInfo? = null
        var stopped = false

        private fun key(info: NsdServiceInfo) = info.serviceName to info.network

        private fun publish() {
            trySend(records.values.toList().asReversed().flatten().distinct())
        }

        @Synchronized
        override fun onServiceFound(info: NsdServiceInfo) {
            if (stopped || info.serviceType?.trim('.')?.removeSuffix(".local") != serviceType) return
            queue.removeAll { key(it) == key(info) }
            queue.addLast(info)
            resolveNext()
        }

        @Synchronized
        override fun onServiceLost(info: NsdServiceInfo) {
            if (stopped) return
            queue.removeAll { key(it) == key(info) }
            if (current?.let(::key) == key(info)) current = null
            if (records.remove(key(info)) != null) publish()
        }

        private fun resolveNext() {
            while (!stopped && resolving == null && queue.isNotEmpty()) {
                val service = queue.removeFirst()
                current = service
                val callback = object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) = finish(this, emptyList())
                    override fun onServiceResolved(info: NsdServiceInfo) = finish(this, info.localEndpoints())
                }
                resolving = callback
                try {
                    manager.resolveService(service, callback)
                } catch (e: SecurityException) {
                    close(e)
                    return
                } catch (_: IllegalArgumentException) {
                    resolving = null
                    current = null
                }
            }
        }

        @Synchronized
        fun finish(callback: NsdManager.ResolveListener, endpoints: List<WirelessEndpoint>) {
            if (stopped || callback !== resolving) return
            current?.let { service ->
                val old = records.remove(key(service))
                if (endpoints.isNotEmpty()) records[key(service)] = endpoints
                if (old != null || endpoints.isNotEmpty()) publish()
            }
            current = null
            resolving = null
            resolveNext()
        }

        @Synchronized
        fun stop() {
            stopped = true
            if (Build.VERSION.SDK_INT >= 34) resolving?.let { runCatching { manager.stopServiceResolution(it) } }
            runCatching { manager.stopServiceDiscovery(this) }
        }

        override fun onStartDiscoveryFailed(type: String, code: Int) { close(IllegalStateException()) }
        override fun onDiscoveryStopped(type: String) { close() }
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
    }
    manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
    awaitClose { listener.stop() }
}.conflate()
