package io.github.mangi.eta.agent.device.adb

import android.content.Context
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

internal fun pairingCode(input: CharSequence?): String? =
    input?.toString()?.trim()?.takeIf { it.length == 6 && it.all { digit -> digit in '0'..'9' } }

internal data class WirelessEndpoint(val host: String, val port: Int) {
    val address: String get() = if (host.contains(':')) "[$host]:$port" else "$host:$port"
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
    enum class Phase { IDLE, SEARCHING, CODE_REQUIRED, PAIRING, PAIR_FAILED, PAIRED, CONNECTING, CONNECTED, FAILED }
    data class State(val phase: Phase = Phase.IDLE, val paired: Boolean = false, val endpoint: String = "", val error: String? = null) {
        val searching: Boolean get() = phase == Phase.SEARCHING || phase == Phase.CODE_REQUIRED
        val busy: Boolean get() = searching || phase == Phase.PAIRING || phase == Phase.CONNECTING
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

    fun beginSearch(context: Context): Boolean {
        init(context)
        if (!operationLock.tryLock()) return false
        try {
            if (state.value.busy || ready) return false
            mutableState.value = state.value.copy(phase = Phase.SEARCHING, error = null)
            return true
        } finally { operationLock.unlock() }
    }

    fun showPairingInput(available: Boolean, error: String? = null) {
        mutableState.update {
            if (!it.searching) it
            else it.copy(phase = if (available) Phase.CODE_REQUIRED else Phase.SEARCHING, error = error)
        }
    }

    fun endSearch(error: String? = null) {
        mutableState.update {
            if (!it.searching) it else it.copy(
                phase = when {
                    error != null -> Phase.PAIR_FAILED
                    it.paired -> Phase.PAIRED
                    else -> Phase.IDLE
                },
                error = error,
            )
        }
    }

    fun pair(context: Context, address: String, code: String, fromNotification: Boolean = false) =
        operation(context, fromNotification) {
            mutableState.value = state.value.copy(phase = Phase.PAIRING, error = null)
            checkNetworkPermission(context)
            val endpoint = WirelessEndpoint.parse(address) ?: error(context.getString(R.string.maple_virtual_invalid_address))
            val password = pairingCode(code) ?: error(context.getString(R.string.maple_virtual_invalid_code))
            connection?.close()
            connection = null
            AdbPairing(tls(checkNotNull(identities).forPairing())).pair(endpoint.host, endpoint.port, password)
            // Pairing can succeed even when the connection service has not appeared yet.
            check(preferences(context).edit().putBoolean("paired", true).remove("endpoint").commit())
            mutableState.value = State(Phase.PAIRED, paired = true)
            connectLocked(context, "", pairingPort = endpoint.port)
        }

    fun connect(context: Context, address: String? = null) = operation(context) {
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

    private fun connectLocked(context: Context, address: String?, pairingPort: Int? = null) {
        if (ready) { mutableState.value = state.value.copy(phase = Phase.CONNECTED); return }
        checkNetworkPermission(context)
        check(state.value.paired) { context.getString(R.string.maple_virtual_pair_first) }
        mutableState.value = state.value.copy(phase = Phase.CONNECTING, error = null)
        val manual = address?.takeIf { it.isNotBlank() }?.let {
            WirelessEndpoint.parse(it) ?: error(context.getString(R.string.maple_virtual_invalid_address))
        }
        // A cached address may belong to yesterday's Wi-Fi. Never let it block fresh discovery.
        val endpoints = sequence {
            if (manual != null) yield(manual)
            yieldAll(discover(context, pairingPort))
            if (address == null) WirelessEndpoint.parse(state.value.endpoint)?.let { yield(it) }
        }.distinct()
        var failure: Exception? = null
        for (endpoint in endpoints) {
            try {
                val link = AdbConnection.open(endpoint.host, endpoint.port, tls(checkNotNull(identities).forConnect()), timeoutMs = 7_000)
                val value = endpoint.address
                preferences(context).edit().putString("endpoint", value).apply()
                connection = link
                mutableState.value = State(Phase.CONNECTED, paired = true, endpoint = value)
                return
            } catch (error: Exception) { failure = error }
        }
        throw failure ?: IllegalStateException(context.getString(R.string.maple_virtual_enter_connect_address))
    }

    private fun operation(context: Context, fromNotification: Boolean = false, action: () -> Unit) {
        init(context)
        if (!operationLock.tryLock()) return
        try {
            if (fromNotification) {
                if (state.value.phase != Phase.CODE_REQUIRED) return
            } else if (state.value.searching) return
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
            val failed = if (state.value.phase == Phase.PAIRING) Phase.PAIR_FAILED else Phase.FAILED
            mutableState.value = state.value.copy(phase = failed, error = reason)
        } finally { operationLock.unlock() }
    }

    private fun discover(context: Context, pairingPort: Int?): List<WirelessEndpoint> = try {
        runBlocking {
            withTimeoutOrNull(5_000) {
                wirelessEndpoints(context, AdbServiceTypes.CONNECT)
                    .first { records -> records.any { it.port != pairingPort } }
                    .filterNot { it.port == pairingPort }
            }.orEmpty()
        }
    } catch (e: SecurityException) {
        error(context.getString(R.string.maple_virtual_local_network))
    } catch (_: RuntimeException) {
        // NSD is optional for a previously paired phone with a still-valid local address.
        emptyList()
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
