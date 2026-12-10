package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.state.EnhancementSettingsHistory
import java.util.WeakHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.SwitchPreference

/**
 * 框架偏好的界面绑定：[prefs] 为 RemotePreferences（跨进程提交到框架数据库），未就绪时为 null，
 * 此时依赖它的行禁止修改；[hasConnectedFramework] 记录本机是否曾连上过框架，决定相关行是否出现。
 */
@Stable
internal class FrameworkPreferencesState(
    initialPrefs: SharedPreferences?,
    initialConnected: Boolean,
) {
    var prefs by mutableStateOf(initialPrefs)
        internal set
    var hasConnectedFramework by mutableStateOf(initialConnected)
        internal set
}

private var knownFrameworkConnection = false

/** 主线程只访问已经读到的值；SharedPreferences 和远端读取留在 IO。 */
private object SettingsBooleanCache {
    private val snapshots = WeakHashMap<SharedPreferences?, MutableMap<String, Boolean>>()

    @Synchronized fun get(prefs: SharedPreferences?, key: String): Boolean? = snapshots[prefs]?.get(key)

    @Synchronized fun put(prefs: SharedPreferences?, key: String, value: Boolean) {
        snapshots.getOrPut(prefs) { mutableMapOf() }[key] = value
    }
}

/**
 * 绑定 XposedService：service 到达时切换到 RemotePreferences，并顺带对齐本地 Agent 配置与运行时配置；
 * 首帧只读进程内缓存，避免进入页面时在主线程触发同步 Binder。设置主页、系统入口与权限页共用这一份逻辑。
 */
@Composable
internal fun rememberFrameworkPreferences(
    history: EnhancementSettingsHistory,
): FrameworkPreferencesState {
    val coroutineScope = rememberCoroutineScope()
    val state = remember(history) {
        FrameworkPreferencesState(
            initialPrefs = Prefs.cachedRemotePreferencesForUi(EtaApp.serviceInstance),
            initialConnected = knownFrameworkConnection,
        )
    }
    LaunchedEffect(history, state) {
        if (withContext(Dispatchers.IO) { history.hasConnected }) {
            knownFrameworkConnection = true
            state.hasConnectedFramework = true
        }
    }
    DisposableEffect(state) {
        var lastService = EtaApp.serviceInstance
        var binding: Job? = null
        val initialCached = Prefs.cachedRemotePreferencesForUi(lastService)
        if (initialCached != null) {
            state.prefs = initialCached
            state.hasConnectedFramework = true
            knownFrameworkConnection = true
        }
        val listener = object : EtaApp.ServiceStateListener {
            override fun onServiceStateChanged(service: io.github.libxposed.service.XposedService?) {
                if (service === lastService && state.prefs != null) return
                lastService = service
                binding?.cancel()
                binding = coroutineScope.launch {
                    val resolvedPrefs = withContext(Dispatchers.IO) {
                        Prefs.remotePreferencesForUi(service).also { connected ->
                            if (connected != null) {
                                history.captureConnected(connected)
                            }
                            Prefs.reconcileAgentPreferences(service)
                            RuntimeConfigRepository.ensureDefaults(service)
                        }
                    }
                    state.prefs = resolvedPrefs
                    if (resolvedPrefs != null) {
                        state.hasConnectedFramework = true
                        knownFrameworkConnection = true
                    }
                }
            }
        }
        EtaApp.addServiceStateListener(listener, notifyImmediately = initialCached == null)
        onDispose {
            binding?.cancel()
            EtaApp.removeServiceStateListener(listener)
        }
    }
    return state
}

/**
 * 布尔开关行：读写给定的 SharedPreferences，并监听外部改动；[prefs] 为 null 时禁用并显示历史值。
 * 本地 Agent 键写入后回写框架，保持 Hook 入口拿到一致的初始配置。
 * 懒列表页面传入页面级写入作用域与锁，行移出视口时仍按顺序完成已发起的保存。
 */
@Composable
internal fun SwitchPref(
    context: Context,
    prefs: SharedPreferences?,
    title: String,
    key: String,
    icon: ImageVector,
    summary: String? = null,
    history: EnhancementSettingsHistory = remember(context.applicationContext) {
        EnhancementSettingsHistory(context)
    },
    writeScope: CoroutineScope = rememberCoroutineScope(),
    writeMutex: Mutex = remember(prefs, key) { Mutex() },
) {
    val default = Prefs.Keys.BOOLEAN_DEFAULTS[key] ?: true
    val initialChecked = remember(prefs, key) { SettingsBooleanCache.get(prefs, key) }
    var checked by remember(prefs, key) {
        mutableStateOf(initialChecked ?: default)
    }
    var loaded by remember(prefs, key) { mutableStateOf(initialChecked != null) }
    val updates = remember(prefs, key) { Channel<Unit>(Channel.CONFLATED) }
    LaunchedEffect(prefs, key, history, writeMutex) {
        for (ignored in updates) {
            writeMutex.withLock {
                val value = withContext(Dispatchers.IO) {
                    prefs?.getBoolean(key, default) ?: history.checked(key, default)
                }
                checked = value
                loaded = true
                SettingsBooleanCache.put(prefs, key, value)
            }
        }
    }
    DisposableEffect(prefs, key) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changedKey ->
            if (changedKey == null || changedKey == key) updates.trySend(Unit)
        }
        prefs?.registerOnSharedPreferenceChangeListener(listener)
        updates.trySend(Unit)
        onDispose {
            prefs?.unregisterOnSharedPreferenceChangeListener(listener)
            updates.close()
        }
    }
    val enabled = prefs != null && loaded
    val onToggle: (Boolean) -> Unit = { value ->
        val targetPrefs = prefs
        if (targetPrefs != null) {
            writeScope.launch {
                writeMutex.withLock {
                    val committed = withContext(Dispatchers.IO) {
                        putBooleanSync(targetPrefs, key, value).also { saved ->
                            if (saved) history.recordCommittedBoolean(key, value)
                        }
                    }
                    if (committed) {
                        checked = value
                        SettingsBooleanCache.put(targetPrefs, key, value)
                        if (key in Prefs.Keys.LOCAL_AGENT_KEYS) {
                            withContext(Dispatchers.IO) {
                                Prefs.reconcileAgentPreferences(EtaApp.serviceInstance)
                            }
                        }
                    } else {
                        showSettingsWriteFailed(context)
                    }
                }
            }
        }
    }

    // MIUIX Switch 自带切换触感，这里不再额外触发。
    SwitchPreference(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onToggle,
        startAction = {
            SettingsIcon(icon = icon, enabled = enabled)
        },
        enabled = enabled,
    )
}

internal fun putBooleanSync(
    prefs: SharedPreferences,
    key: String,
    value: Boolean,
): Boolean =
    runCatching { prefs.edit().putBoolean(key, value).commit() }.getOrDefault(false)

internal fun putStringSync(
    prefs: SharedPreferences,
    key: String,
    value: String,
): Boolean =
    runCatching { prefs.edit().putString(key, value).commit() }.getOrDefault(false)

internal fun showSettingsWriteFailed(context: Context) {
    Toast.makeText(
        context.applicationContext,
        context.getString(R.string.settings_write_failed),
        Toast.LENGTH_SHORT,
    ).show()
}

/**
 * 打开外部页面（系统设置、浏览器）。失败时把系统给出的原因直接提示出来，返回是否已打开。
 */
internal fun launchExternal(context: Context, intent: Intent): Boolean =
    runCatching { context.startActivity(intent) }
        .onFailure { failure ->
            Toast.makeText(
                context.applicationContext,
                context.getString(
                    R.string.maple_settings_open_failed,
                    failure.message ?: failure.javaClass.simpleName,
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
        .isSuccess

internal fun openUrl(context: Context, url: String): Boolean =
    launchExternal(
        context,
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
