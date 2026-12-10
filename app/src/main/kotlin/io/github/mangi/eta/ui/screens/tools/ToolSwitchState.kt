package io.github.mangi.eta.ui.screens.tools

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.config.Prefs
import io.github.mangi.eta.ui.screens.settings.showSettingsWriteFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val toolPreferenceWrites = Mutex()

@Volatile
private var cachedDisabledTools: Set<String>? = null

/** 先展示进程缓存；偏好读取、落盘和框架同步都离开页面组合线程。 */
@Stable
internal class ToolSwitchState(context: Context, scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val writeScope = (appContext as? EtaApp)?.container?.applicationScope ?: scope
    private var revision = 0L
    private var pendingWrites = 0

    var disabledTools by mutableStateOf(cachedDisabledTools.orEmpty())
        private set
    var loaded by mutableStateOf(cachedDisabledTools != null)
        private set

    init {
        scope.launch {
            val prefs = withContext(Dispatchers.IO) {
                Prefs.initLocal(appContext)
                Prefs.localAgentPreferences()
            }
            val changes = Channel<Unit>(Channel.CONFLATED)
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key == Prefs.Keys.AGENT_DISABLED_TOOLS_JSON) changes.trySend(Unit)
            }
            prefs?.registerOnSharedPreferenceChangeListener(listener)
            try {
                changes.trySend(Unit)
                for (ignored in changes) {
                    val beforeRead = revision
                    val current = withContext(Dispatchers.IO) {
                        toolPreferenceWrites.withLock { Prefs.disabledTools(prefs) }
                    }
                    if (revision == beforeRead && pendingWrites == 0) {
                        cachedDisabledTools = current
                        disabledTools = current
                        loaded = true
                    }
                }
            } finally {
                prefs?.unregisterOnSharedPreferenceChangeListener(listener)
                changes.close()
            }
        }
    }

    fun setEnabled(toolIds: Collection<String>, enabled: Boolean) {
        val ids = toolIds.toList()
        val currentRevision = ++revision
        pendingWrites++
        disabledTools = disabledTools.toMutableSet().apply {
            ids.forEach { id ->
                val canonical = Prefs.canonicalToolSwitchId(id)
                if (enabled) {
                    remove(id)
                    remove(canonical)
                } else {
                    add(canonical)
                }
            }
        }
        // 使用应用作用域持有已发起的保存，离开工具页也照常落盘。
        writeScope.launch(Dispatchers.Main.immediate, start = CoroutineStart.UNDISPATCHED) {
            try {
                val (saved, current) = toolPreferenceWrites.withLock {
                    withContext(Dispatchers.IO) {
                        Prefs.initLocal(appContext)
                        val saved = Prefs.setToolsEnabled(ids, enabled, EtaApp.serviceInstance)
                        saved to Prefs.disabledTools()
                    }
                }
                if (revision == currentRevision) {
                    cachedDisabledTools = current
                    disabledTools = current
                    loaded = true
                }
                if (!saved) showSettingsWriteFailed(appContext)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                showSettingsWriteFailed(appContext)
            } finally {
                pendingWrites--
            }
        }
    }
}
