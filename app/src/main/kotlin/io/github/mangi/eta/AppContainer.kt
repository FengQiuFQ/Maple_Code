package io.github.mangi.eta

import io.github.mangi.eta.data.account.MapleAccountRepository
import android.content.Context
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.mcp.McpStdioProcessPool
import io.github.mangi.eta.agent.plugin.PluginHooks
import io.github.mangi.eta.agent.plugin.PluginStore
import io.github.mangi.eta.agent.skill.SkillRuntime
import io.github.mangi.eta.agent.terminal.TerminalRuntime
import io.github.mangi.eta.agent.voice.asr.SpeechOssUpload
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.repository.AgentMemoryRepository
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.data.repository.McpServerRepository
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.ScheduledTaskRepository
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.workspace.WorkspaceSelectionStore
import io.github.mangi.eta.ui.app.PredictiveBackController
import io.github.mangi.eta.ui.state.ComposerDraftStore
import io.github.mangi.eta.ui.state.DependencyInstallStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 主进程显式依赖与运行时装配容器。
 *
 * 集中声明主进程存储、仓库、设备运行时的初始化顺序及后台预热任务，
 * 避免 `:voice` / `:recognition` 等辅助进程误触发主进程重型依赖，
 * 并作为后续逐步将全局单例仓库演进为构造器注入的统一入口。
 */
internal class AppContainer(
    private val appContext: Context,
) {
    val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val uiWarmupStarted = AtomicBoolean(false)

    val appearanceSettingsRepository: AppearanceSettingsRepository = AppearanceSettingsRepository
    val agentMemoryRepository: AgentMemoryRepository = AgentMemoryRepository
    val providerRepository: ProviderRepository = ProviderRepository
    val mcpServerRepository: McpServerRepository = McpServerRepository
    val scheduledTaskRepository: ScheduledTaskRepository = ScheduledTaskRepository
    val linuxEnvironmentSettingsRepository: LinuxEnvironmentSettingsRepository = LinuxEnvironmentSettingsRepository

    /**
     * 按依赖顺序完成主进程同步装配，并启动非阻塞后台预热任务。
     */
    fun initialize() {
        SettingsDataStore.init(appContext)
        // 尽早启动首次读取，与不依赖外观的上下文登记并行；窗口创建前仍等待正确的返回模式。
        val initialAppearance = applicationScope.async { appearanceSettingsRepository.settings() }
        TerminalRuntime.initialize(appContext)
        RootAccess.initialize(appContext)
        ComposerDraftStore.init(appContext)
        io.github.mangi.eta.data.repository.ConversationGroupRepository.init(appContext)
        WorkspaceSelectionStore.init(appContext)
        ContextExtensionsRepository.init(appContext)

        val predictiveBackEnabled = runBlocking {
            initialAppearance.await().predictiveBackEnabled
        }
        PredictiveBackController.apply(appContext.applicationInfo, predictiveBackEnabled)

        agentMemoryRepository.init(appContext)
        providerRepository.init(appContext)
        MapleAccountRepository.init(appContext)
        // stdio MCP 进程池只登记上下文与空闲回收，不启动任何进程；服务器在首次使用时才启动。
        McpStdioProcessPool.initialize(appContext)
        mcpServerRepository.init(appContext)
        scheduledTaskRepository.init(appContext)
        PluginStore.initialize(appContext)
        PluginHooks.initialize(appContext)

        scheduleBackgroundWarmup()
    }

    private fun scheduleBackgroundWarmup() {
        applicationScope.launch {
            TerminalRuntime.backgroundJobs(appContext).resume()
        }
        applicationScope.launch {
            runCatching {
                scheduledTaskRepository.reconcileAfterRestartOrClockChange(
                    recomputeAllSchedules = false,
                    rescheduleAlarm = true,
                    context = appContext,
                )
            }.onFailure { throwable ->
                AndroidAgentLogger.warn(
                    "Scheduled task reconcile failed: type=${throwable.safeLogType()}",
                )
            }
        }
        applicationScope.launch {
            try {
                SpeechOssUpload(appContext).retryPending(appContext)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                AndroidAgentLogger.warn("Maple_Code speech cleanup unavailable: type=${error.javaClass.simpleName}")
            }
        }
        applicationScope.launch {
            linuxEnvironmentSettingsRepository.initialize(appContext)
        }
    }

    /** 首帧完成后再预热可按需加载的索引，避免与冷启动的存储读取并发争用。 */
    fun onFirstContentDrawn() {
        if (!uiWarmupStarted.compareAndSet(false, true)) return
        applicationScope.launch {
            ContextExtensionsRepository.preload()
            // 索引预热后只初始化安装 Store；环境按页面或实际操作定向探测，重建不重复触发。
            runCatching {
                SkillRuntime.createIndexService(appContext).listInstalledSkills()
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                AndroidAgentLogger.warn(
                    "Agent skill index prewarm failed: type=${throwable.safeLogType()}",
                )
            }
            runCatching {
                DependencyInstallStore.get(appContext)
            }.onFailure { throwable ->
                if (throwable is CancellationException) throw throwable
                AndroidAgentLogger.warn(
                    "Dependency state prewarm failed: type=${throwable.safeLogType()}",
                )
            }
        }
    }
}
