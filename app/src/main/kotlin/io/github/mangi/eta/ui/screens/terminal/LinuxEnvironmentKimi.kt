package io.github.mangi.eta.ui.screens.terminal

import android.content.Context
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.ptySupported
import io.github.mangi.eta.agent.terminal.terminalEnvironment
import io.github.mangi.eta.ui.app.TerminalSessionHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在控制台里打开 Kimi CLI：切到所选发行版、新开一个 PTY 会话，会话连上后输入 `kimi` 并回车。
 * 等待放在应用级作用域里，离开 Linux 环境页、进入终端页的过程中不会被取消。
 */
internal object KimiCliLauncher {
    private const val START_TIMEOUT_MS = 30_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pending: Job? = null

    /** 返回 false 表示本机不能开控制台会话（缺少 PTY 组件），调用方如实提示，不跳转。 */
    suspend fun launch(context: Context, distribution: LinuxDistribution): Boolean {
        if (!withContext(Dispatchers.IO) { ptySupported() }) return false
        val console = TerminalSessionHost.get(context.applicationContext).console
        val environment = distribution.terminalEnvironment
        val existing = console.uiState.value.sessions.map { it.id }.toSet()
        console.refreshLinuxEnvironment()
        console.switchEnvironment(environment)
        // 已经显示过控制台时直接新开会话；否则终端页量出网格后会为这个环境新建会话。
        console.newSession()
        pending?.cancel()
        pending = scope.launch {
            withTimeoutOrNull(START_TIMEOUT_MS) {
                console.uiState.first { state ->
                    val active = state.activeSessionId
                    state.connected && state.environment == environment && active != null && active !in existing
                }
            } ?: return@launch
            console.write("kimi\r")
        }
        return true
    }
}
