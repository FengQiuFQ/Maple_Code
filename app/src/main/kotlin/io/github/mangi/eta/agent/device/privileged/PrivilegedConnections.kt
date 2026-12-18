package io.github.mangi.eta.agent.device.privileged

import android.content.Context
import android.content.SharedPreferences
import io.github.mangi.eta.agent.device.RootAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 提权连接的统一入口：Root 与 Shizuku/Sui（Shizuku 可以由“无线调试”启动，无需 Root）。
 * 用户在连接页选定一种方式；选定的方式就绪时用它，否则按 Shizuku → Root 取第一个就绪的。
 */
internal object PrivilegedConnections {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    data class State(
        val selected: PrivilegedKind? = null,
        val shizuku: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
        val rootGranted: Boolean = false,
        val active: PrivilegedIdentity? = null,
        /** 最近一次授权失败的原因；成功后清除。 */
        val lastError: String? = null,
        val busy: Boolean = false,
    )

    private const val FILE = "maple_privileged"
    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var rootBackend: RootPrivilegedBackend? = null

    @Volatile
    private var shizukuBackend: ShizukuPrivilegedBackend? = null

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val app = context.applicationContext
            ShizukuPrivilegedBackend.initSui(app)
            rootBackend = RootPrivilegedBackend(app)
            shizukuBackend = ShizukuPrivilegedBackend(app)
            runCatching { rikka.shizuku.Shizuku.addBinderDeadListener {
                scope.launch {
                    io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController.invalidateBackend(
                        io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayStartup.SHIZUKU,
                    )
                    refresh()
                }
            } }
            runCatching { rikka.shizuku.Shizuku.addBinderReceivedListenerSticky {
                scope.launch { refresh() }
            } }
            runCatching { rikka.shizuku.Shizuku.addRequestPermissionResultListener { _, _ ->
                scope.launch { refresh() }
            } }
            val stored = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            prefs = stored
            mutableState.value = mutableState.value.copy(
                selected = PrivilegedKind.fromWire(stored.getString("selected", null)),
            )
            // Root 授权在别处（系统增强页、check_root、自动复检）变化时同步连接状态，连接页不显示过期结果。
            scope.launch {
                RootAccess.state.map { it.isGranted }.distinctUntilChanged().drop(1).collect { refresh() }
            }
        }
        refresh()
    }

    fun shizuku(context: Context): ShizukuPrivilegedBackend {
        init(context)
        return checkNotNull(shizukuBackend)
    }

    /** 重新读取各方式的真实状态。Shizuku 查询走 Binder，调用方放在后台线程更稳妥。 */
    fun refresh() {
        val shizuku = shizukuBackend?.status() ?: ShizukuStatus.NOT_INSTALLED
        if (mutableState.value.rootGranted && !RootAccess.isGranted) {
            io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController.invalidateBackend(
                io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayStartup.ROOT,
            )
        }
        if (mutableState.value.shizuku == ShizukuStatus.READY && shizuku != ShizukuStatus.READY) {
            io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayController.invalidateBackend(
                io.github.mangi.eta.agent.virtualdisplay.VirtualDisplayStartup.SHIZUKU,
            )
        }
        mutableState.value = mutableState.value.copy(
            shizuku = shizuku,
            rootGranted = RootAccess.isGranted,
            active = activeBackend()?.identity(),
        )
    }

    fun select(context: Context, kind: PrivilegedKind?) {
        init(context)
        prefs?.edit()?.putString("selected", kind?.wire)?.apply()
        mutableState.value = mutableState.value.copy(selected = kind)
        refresh()
    }

    fun setBusy(busy: Boolean) {
        mutableState.value = mutableState.value.copy(busy = busy)
    }

    fun reportError(message: String?) {
        mutableState.value = mutableState.value.copy(lastError = message)
    }

    /** 当前可用的连接；没有任何就绪的方式时为 null。 */
    fun activeBackend(): PrivilegedBackend? {
        val candidates = listOfNotNull(shizukuBackend, rootBackend)
        val selected = mutableState.value.selected
        candidates.firstOrNull { it.kind == selected && it.isReady() }?.let { return it }
        return candidates.firstOrNull { it.isReady() }
    }
}
