package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import kotlinx.coroutines.Dispatchers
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
            initialConnected = history.hasConnected,
        )
    }
    DisposableEffect(state) {
        var lastService = EtaApp.serviceInstance
        val initialCached = Prefs.cachedRemotePreferencesForUi(lastService)
        if (initialCached != null) {
            state.prefs = initialCached
            state.hasConnectedFramework = true
        }
        val listener = object : EtaApp.ServiceStateListener {
            override fun onServiceStateChanged(service: io.github.libxposed.service.XposedService?) {
                if (service === lastService && state.prefs != null) return
                lastService = service
                coroutineScope.launch {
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
                    }
                }
            }
        }
        EtaApp.addServiceStateListener(listener, notifyImmediately = initialCached == null)
        onDispose { EtaApp.removeServiceStateListener(listener) }
    }
    return state
}

/**
 * 布尔开关行：读写给定的 SharedPreferences，并监听外部改动；[prefs] 为 null 时禁用并显示历史值。
 * 本地 Agent 键写入后回写框架，保持 Hook 入口拿到一致的初始配置。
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
) {
    val enabled = prefs != null
    val scope = rememberCoroutineScope()
    val writes = remember(prefs, key) { Mutex() }
    val default = Prefs.Keys.BOOLEAN_DEFAULTS[key] ?: true
    var checked by remember(prefs, key) {
        mutableStateOf(prefs?.getBoolean(key, default) ?: history.checked(key, default))
    }
    DisposableEffect(prefs, key) {
        val targetPrefs = prefs ?: return@DisposableEffect onDispose {}
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { changedPrefs, changedKey ->
            if (changedKey == key) {
                checked = changedPrefs.getBoolean(key, default)
            }
        }
        targetPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { targetPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val onToggle: (Boolean) -> Unit = { value ->
        val targetPrefs = prefs
        if (targetPrefs != null) {
            scope.launch {
                writes.withLock {
                    val committed = withContext(Dispatchers.IO) {
                        putBooleanSync(targetPrefs, key, value).also { saved ->
                            if (saved) history.recordCommittedBoolean(key, value)
                        }
                    }
                    if (committed) {
                        checked = value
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
