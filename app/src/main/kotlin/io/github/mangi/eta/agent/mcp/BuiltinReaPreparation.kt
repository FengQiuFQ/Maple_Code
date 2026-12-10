package io.github.mangi.eta.agent.mcp

import android.content.Context
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** 只从实际工具调用进入；准备、重试与手动入口共用 App 级队列。 */
internal object BuiltinReaPreparation {
    suspend fun prepare(context: Context, frozen: McpServerSetting): McpServerSetting = withContext(Dispatchers.IO) {
        require(BuiltinReaMcp.isVirtual(frozen) && frozen.activeTools.isNotEmpty())
        val current = McpServerRepository.serverById(BuiltinReaMcp.SERVER_ID)
        if (current != null && !BuiltinReaMcp.isVirtual(current)) return@withContext current

        val distribution = LinuxEnvironmentSettingsRepository.selectedFlow(context).first()
        // 选定当前执行方式；后续队列运行时沿用已有环境选择与切换约束。
        LinuxEnvironmentSettingsRepository.backendFlow(context, distribution).first()
        val target = DependencyTargetId(distribution, DependencyTarget.REA)
        val store = DependencyInstallStore.get(context)
        store.prepareAndAwait(target)
        var installed = McpServerRepository.serverById(BuiltinReaMcp.SERVER_ID)
        if (installed == null || BuiltinReaMcp.isVirtual(installed)) {
            // 磁盘已就绪但配置曾被删除或仍是虚拟目录：用同一队列恢复并验证注册。
            store.prepareAndAwait(target, reinstall = true)
            installed = McpServerRepository.serverById(BuiltinReaMcp.SERVER_ID)
        }
        checkNotNull(installed) { "REA MCP registration is missing after preparation" }.also {
            check(!BuiltinReaMcp.isVirtual(it)) { "REA MCP preparation did not finish registration" }
        }
    }
}
