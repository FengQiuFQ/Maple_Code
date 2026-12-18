package io.github.mangi.eta.agent.device.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.ssl.SSLSockets
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.LocalNetworkPermission
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.KeyStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class WirelessEndpoint(val host: String, val port: Int) {
    companion object {
        fun parse(value: String): WirelessEndpoint? = runCatching {
            val uri = URI("tcp://${value.trim()}")
            val host = uri.host?.removeSurrounding("[", "]") ?: return null
            if (uri.port !in 1..65535 || !uri.rawPath.isNullOrEmpty() || uri.rawQuery != null ||
                uri.rawUserInfo != null || uri.rawFragment != null || AdbHosts.ownAddress(host) == null) return null
            WirelessEndpoint(host, uri.port)
        }.getOrNull()
    }
}

/** App-scoped pairing/connection state. No pairing code or plaintext private key is persisted. */
internal object WirelessDebugging {
    enum class Phase { IDLE, PAIRING, PAIRED, CONNECTING, CONNECTED, FAILED }
    data class State(val phase: Phase = Phase.IDLE, val paired: Boolean = false, val endpoint: String = "", val error: String? = null) {
        val busy: Boolean get() = phase == Phase.PAIRING || phase == Phase.CONNECTING
    }
    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationLock = java.util.concurrent.locks.ReentrantLock()
    @Volatile private var connection: AdbConnection? = null
    @Volatile private var identities: AdbIdentitySource? = null
    @Volatile private var initialized = false
    @Volatile private var applicationContext: Context? = null
    val ready: Boolean get() = connection?.isClosed == false && applicationContext?.let {
        LocalNetworkPermission.accessState(it) != LocalNetworkPermission.AccessState.DENIED
    } == true

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val app = context.applicationContext
            applicationContext = app
            val prefs = preferences(app)
            identities = AdbIdentitySource(
                WrappedKeyFile(File(app.noBackupFilesDir, "wireless-debugging/key.bin")) { wrappingKey() },
                { "maple-code@android" },
            )
            mutableState.value = State(
                phase = if (prefs.getBoolean("paired", false)) Phase.PAIRED else Phase.IDLE,
                paired = prefs.getBoolean("paired", false),
                endpoint = prefs.getString("endpoint", "").orEmpty(),
            )
            initialized = true
            scope.launch {
                while (true) {
                    delay(1_000)
                    val observed = state.value
                    if (observed.phase == Phase.CONNECTED && !ready &&
                        mutableState.compareAndSet(observed, observed.copy(phase = Phase.PAIRED))) {
                        connection?.close()
                    }
                }
            }
        }
    }

    fun pair(context: Context, address: String, code: String) = operation(context) {
        checkNetworkPermission(context)
        val endpoint = WirelessEndpoint.parse(address) ?: error(context.getString(R.string.maple_virtual_invalid_address))
        require(code.length == 6 && code.all { it in '0'..'9' }) { context.getString(R.string.maple_virtual_invalid_code) }
        disconnect()
        mutableState.value = state.value.copy(phase = Phase.PAIRING, error = null)
        AdbPairing(tls(checkNotNull(identities).forPairing())).pair(endpoint.host, endpoint.port, code)
        check(preferences(context).edit().putBoolean("paired", true).commit())
        mutableState.value = state.value.copy(phase = Phase.PAIRED, paired = true)
        // Pairing and connection ports are different. Never reuse the pairing port as a connection port.
        connectLocked(context, "")
    }

    fun connect(context: Context, address: String = state.value.endpoint) = operation(context) {
        connectLocked(context, address)
    }

    fun disconnect() {
        connection?.close()
        connection = null
        mutableState.value = state.value.copy(phase = if (state.value.paired) Phase.PAIRED else Phase.IDLE)
    }

    fun forget(context: Context) = operation(context) {
        disconnect()
        identities?.forget()
        check(preferences(context).edit().clear().commit())
        mutableState.value = State()
    }

    fun startProcess(context: Context, command: String): Process? {
        init(context)
        if (!ready) connect(context)
        val link = connection?.takeUnless { it.isClosed } ?: return null
        return AdbStreamProcess(link.exec(command))
    }

    private fun connectLocked(context: Context, address: String) {
        if (ready) { mutableState.value = state.value.copy(phase = Phase.CONNECTED); return }
        checkNetworkPermission(context)
        check(state.value.paired) { context.getString(R.string.maple_virtual_pair_first) }
        mutableState.value = state.value.copy(phase = Phase.CONNECTING, error = null)
        val endpoints = buildList {
            if (address.isNotBlank()) add(WirelessEndpoint.parse(address)
                ?: error(context.getString(R.string.maple_virtual_invalid_address)))
            addAll(discover(context))
        }.distinct()
        check(endpoints.isNotEmpty()) { context.getString(R.string.maple_virtual_enter_connect_address) }
        var failure: Exception? = null
        for (endpoint in endpoints) {
            try {
                connection = AdbConnection.open(endpoint.host, endpoint.port, tls(checkNotNull(identities).forConnect()), timeoutMs = 7_000)
                val value = if (endpoint.host.contains(':')) "[${endpoint.host}]:${endpoint.port}" else "${endpoint.host}:${endpoint.port}"
                check(preferences(context).edit().putString("endpoint", value).commit())
                mutableState.value = State(Phase.CONNECTED, paired = true, endpoint = value)
                return
            } catch (error: Exception) { failure = error }
        }
        throw checkNotNull(failure)
    }

    private fun operation(context: Context, action: () -> Unit) {
        init(context)
        if (!operationLock.tryLock()) return
        try {
            action()
        } catch (error: Exception) {
            val reason = when (error) {
                is AdbPairingException -> context.getString(when (error.reason) {
                    AdbPairingException.Reason.WRONG_CODE -> R.string.maple_virtual_pair_code_failed
                    AdbPairingException.Reason.TLS_FAILED -> R.string.maple_virtual_tls_failed
                    AdbPairingException.Reason.PROTOCOL -> R.string.maple_virtual_protocol_failed
                    AdbPairingException.Reason.NOT_LOCAL -> R.string.maple_virtual_invalid_address
                    else -> R.string.maple_virtual_adb_failed
                })
                is AdbConnectionException -> context.getString(when (error.reason) {
                    AdbConnectionException.Reason.UNAUTHORIZED -> R.string.maple_virtual_pair_again
                    AdbConnectionException.Reason.TLS_FAILED -> R.string.maple_virtual_tls_failed
                    AdbConnectionException.Reason.PROTOCOL -> R.string.maple_virtual_protocol_failed
                    AdbConnectionException.Reason.NOT_LOCAL -> R.string.maple_virtual_invalid_address
                    else -> R.string.maple_virtual_adb_failed
                })
                is AdbKeyUnreadableException -> context.getString(R.string.maple_virtual_pair_again)
                else -> error.message ?: error.javaClass.simpleName
            }
            mutableState.value = state.value.copy(phase = Phase.FAILED, error = reason)
        } finally { operationLock.unlock() }
    }

    @Suppress("DEPRECATION")
    private fun discover(context: Context): List<WirelessEndpoint> {
        val manager = context.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = java.util.concurrent.CopyOnWriteArrayList<WirelessEndpoint>()
        val done = CountDownLatch(1)
        val resolving = java.util.concurrent.atomic.AtomicBoolean(false)
        val expired = java.util.concurrent.atomic.AtomicBoolean(false)
        val pending = java.util.concurrent.ConcurrentLinkedQueue<NsdServiceInfo>()
        lateinit var resolveNext: () -> Unit
        resolveNext = {
            if (!expired.get() && resolving.compareAndSet(false, true)) {
                val info = pending.poll()
                if (info == null) resolving.set(false)
                else runCatching {
                    manager.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, code: Int) { resolving.set(false); resolveNext() }
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            val host = info.host?.hostAddress
                            if (!expired.get() && host != null && info.port in 1..65535 && AdbHosts.ownAddress(host) != null) {
                                found += WirelessEndpoint(host, info.port)
                                done.countDown()
                            }
                            resolving.set(false)
                            resolveNext()
                        }
                    })
                }.onFailure { resolving.set(false); resolveNext() }
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) { done.countDown() }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                pending.offer(info)
                resolveNext()
            }
        }
        try {
            manager.discoverServices(AdbServiceTypes.CONNECT, NsdManager.PROTOCOL_DNS_SD, listener)
            done.await(3_500, TimeUnit.MILLISECONDS)
        } finally { expired.set(true); runCatching { manager.stopServiceDiscovery(listener) } }
        return found.toList()
    }

    private fun tls(identity: AdbIdentity) = AdbTls(identity, KeyingMaterialExporter { socket, label, size ->
        SSLSockets.exportKeyingMaterial(socket, label, ByteArray(0), size)
            ?: error("TLS key export failed")
    })

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences("maple_wireless_debugging", Context.MODE_PRIVATE)

    private fun checkNetworkPermission(context: Context) {
        check(LocalNetworkPermission.accessState(context) != LocalNetworkPermission.AccessState.DENIED) {
            context.getString(R.string.maple_virtual_local_network)
        }
    }

    private fun wrappingKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }
    private const val KEY_ALIAS = "maple_wireless_key_wrap"
}

/** An exec stream owns just its helper, not the shared ADB connection. EOF invalidates the bridge. */
internal class AdbStreamProcess(private val stream: AdbConnection.AdbStream) : Process() {
    private val ended = CountDownLatch(1)
    private val source = stream.inputStream
    private val input = object : InputStream() {
        override fun read(): Int = source.read().also { if (it < 0) ended.countDown() }
        override fun read(bytes: ByteArray, offset: Int, count: Int): Int =
            source.read(bytes, offset, count).also { if (it < 0) ended.countDown() }
        override fun close() = destroy()
    }
    private val output = object : OutputStream() {
        override fun write(value: Int) = stream.write(byteArrayOf(value.toByte()))
        override fun write(bytes: ByteArray, offset: Int, count: Int) = stream.write(bytes.copyOfRange(offset, offset + count))
        override fun close() = destroy()
    }
    override fun getInputStream(): InputStream = input
    override fun getOutputStream(): OutputStream = output
    override fun getErrorStream(): InputStream = java.io.ByteArrayInputStream(ByteArray(0))
    override fun isAlive(): Boolean = ended.count > 0
    override fun destroy() { try { stream.close() } finally { ended.countDown() } }
    override fun destroyForcibly(): Process { destroy(); return this }
    override fun waitFor(): Int { ended.await(); return 0 }
    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = ended.await(timeout, unit)
    override fun exitValue(): Int = if (isAlive()) throw IllegalThreadStateException() else 0
}
