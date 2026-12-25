package io.github.mangi.eta.ui.screens.terminal

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.linux.CustomLinuxTools
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.isPending
import io.github.mangi.eta.ui.state.labelRes
import io.github.mangi.eta.ui.state.packageSummaryRes
import io.github.mangi.eta.ui.state.titleRes
import io.github.mangi.eta.ui.state.unavailableReasonRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 可选工具行的说明文案；已安装时换成“已就绪”的说明。 */
private data class OptionalToolUi(
    val target: DependencyTarget,
    @param:StringRes val summaryRes: Int,
    @param:StringRes val readyRes: Int,
    @param:StringRes val debianSummaryRes: Int = summaryRes,
    @param:StringRes val debianReadyRes: Int = readyRes,
)

private val optionalToolUis = listOf(
    OptionalToolUi(
        target = DependencyTarget.PYTHON,
        summaryRes = R.string.linux_python_tools_summary,
        readyRes = R.string.linux_python_tools_ready,
        debianSummaryRes = R.string.linux_python_tools_summary_debian,
        debianReadyRes = R.string.linux_python_tools_ready_debian,
    ),
    OptionalToolUi(DependencyTarget.NODE, R.string.linux_node_tools_summary, R.string.linux_node_tools_ready),
    OptionalToolUi(DependencyTarget.SSH, R.string.linux_ssh_tools_summary, R.string.linux_ssh_tools_ready),
    OptionalToolUi(
        DependencyTarget.APK_ANALYSIS,
        R.string.linux_apk_tools_summary,
        R.string.linux_apk_tools_ready,
        debianSummaryRes = R.string.maple_dependencies_apk_summary_debian,
        debianReadyRes = R.string.maple_dependencies_apk_ready_debian,
    ),
    OptionalToolUi(DependencyTarget.REA, R.string.maple_rea_summary, R.string.maple_rea_ready),
)

private sealed interface StatusAction {
    data object Enhancements : StatusAction
    data object Busy : StatusAction
    data class Install(val target: DependencyTarget) : StatusAction
    data class Retry(val target: DependencyTarget) : StatusAction
}

/**
 * Linux 环境与依赖。安装状态、进度与日志全部来自 [DependencyInstallStore]，
 * 页面只负责展示和发起动作；离开页面后安装继续，回来时看到的是同一份状态。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun LinuxEnvironmentScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val appContext = context.applicationContext
    val store = remember(appContext) { DependencyInstallStore.get(appContext) }
    val root by RootAccess.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(appContext) {
        RootAccess.refresh(appContext)
        onPauseOrDispose { }
    }
    val requestExecutionNotifications = rememberExecutionNotificationRequest()
    val coroutineScope = rememberCoroutineScope()
    val configurationFlow = remember(appContext, root.isGranted) {
        LinuxEnvironmentSettingsRepository.selectedFlow(appContext).flatMapLatest { distribution ->
            LinuxEnvironmentSettingsRepository.backendFlow(appContext, distribution).map { distribution to it }
        }.flowOn(Dispatchers.IO)
    }
    val configuration by configurationFlow.collectAsStateWithLifecycle(initialValue = null)
    val currentConfiguration = configuration
    if (currentConfiguration == null) {
        ScaffoldPage(title = stringResource(R.string.ui_linux_tool_environment_314d22), onBack = onBack) {
            item(key = "loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_state_loading),
                    modifier = mapleAnimateItem(),
                )
            }
        }
        return
    }
    val (selectedDistribution, backend) = currentConfiguration
    // 页面结构只关心阶段和结果；字节、包计数与日志更新由对应安装行独立消费。
    val overviewFlow = remember(store) {
        store.states.map(::dependencyOverviewStates).distinctUntilChanged()
    }
    val initialOverview = remember(store) { dependencyOverviewStates(store.states.value) }
    val states by overviewFlow.collectAsStateWithLifecycle(initialValue = initialOverview)
    val requiresRoot = backend == LinuxExecutionBackend.CHROOT && !root.isGranted

    // 进入页面、切换发行版或执行方式时重新探测完成标记；探测完成前状态卡显示“加载中”而不是猜测。
    var probed by remember(selectedDistribution, backend) { mutableStateOf(false) }
    LaunchedEffect(store, selectedDistribution, backend) {
        store.refreshNow(DependencyTarget.entries.map { DependencyTargetId(selectedDistribution, it) })
        probed = true
    }

    fun idOf(target: DependencyTarget) = DependencyTargetId(selectedDistribution, target)
    fun stateOf(target: DependencyTarget): DependencyInstallState =
        states[idOf(target).value] ?: DependencyInstallState.NotInstalled
    val baseState = stateOf(DependencyTarget.BASE)
    val toolsState = stateOf(DependencyTarget.BASE_TOOLS)
    val baseReady = baseState is DependencyInstallState.Installed
    val toolsReady = toolsState is DependencyInstallState.Installed
    val anyPending = states.values.any { it.isPending }

    fun startInstall(target: DependencyTarget, retry: Boolean) {
        if (requiresRoot) return
        // 通知权限只能在界面里申请；前台执行资格由 Store 在开始安装时取得。
        if (backend == LinuxExecutionBackend.PROOT) requestExecutionNotifications()
        store.installWithDependencies(idOf(target), reinstall = retry)
    }

    fun installAll() {
        if (requiresRoot) return
        if (backend == LinuxExecutionBackend.PROOT) requestExecutionNotifications()
        store.installAll(selectedDistribution)
    }

    val applicableTargets = DependencyTarget.installOrder(selectedDistribution)
    val missingCount = applicableTargets.count { stateOf(it) !is DependencyInstallState.Installed }
    val pendingCount = applicableTargets.count { stateOf(it).isPending }
    var kimiLaunchFailed by remember { mutableStateOf(false) }
    val customTools by CustomLinuxTools.tools.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { CustomLinuxTools.current() } }

    val statusAction: StatusAction? = when {
        !probed -> null
        requiresRoot -> StatusAction.Enhancements
        baseState.isPending || toolsState.isPending -> StatusAction.Busy
        baseState is DependencyInstallState.Failed -> StatusAction.Retry(DependencyTarget.BASE)
        !baseReady -> StatusAction.Install(DependencyTarget.BASE)
        toolsState is DependencyInstallState.Failed -> StatusAction.Retry(DependencyTarget.BASE_TOOLS)
        !toolsReady -> StatusAction.Install(DependencyTarget.BASE_TOOLS)
        else -> null
    }
    val activeEnvironment = when {
        baseState.isPending -> DependencyTarget.BASE to baseState
        toolsState.isPending -> DependencyTarget.BASE_TOOLS to toolsState
        else -> null
    }
    val statusSummary = when {
        !probed -> stringResource(R.string.maple_state_loading)
        requiresRoot -> stringResource(R.string.capability_linux_root_lost)
        activeEnvironment != null -> {
            val (target, state) = activeEnvironment
            val phase = when (state) {
                is DependencyInstallState.Installing -> stringResource(state.stage.labelRes())
                else -> stringResource(R.string.maple_dependencies_state_queued)
            }
            stringResource(target.titleRes) + " · " + phase
        }
        baseState is DependencyInstallState.Failed ->
            stringResource(DependencyTarget.BASE.titleRes) + " · " + stringResource(R.string.maple_state_failed)
        toolsReady -> stringResource(R.string.linux_environment_tools_ready)
        toolsState is DependencyInstallState.Failed ->
            stringResource(DependencyTarget.BASE_TOOLS.titleRes) + " · " + stringResource(R.string.maple_state_failed)
        baseReady -> stringResource(R.string.linux_environment_base_ready)
        else -> stringResource(R.string.linux_not_installed) + "\n" + stringResource(
            when {
                backend == LinuxExecutionBackend.PROOT -> R.string.capability_linux_proot_requirements
                selectedDistribution == LinuxDistribution.ALPINE -> R.string.linux_requirements
                else -> R.string.linux_debian_requirements
            },
        )
    }
    val statusTitle = listOfNotNull(
        selectedDistribution.displayName(),
        (baseState as? DependencyInstallState.Installed)?.version?.takeIf { it.isNotBlank() },
    ).joinToString(" ")
    val statusActionText = when (statusAction) {
        StatusAction.Enhancements -> stringResource(R.string.capability_enhancements)
        StatusAction.Busy -> stringResource(R.string.linux_installing)
        is StatusAction.Retry -> stringResource(R.string.maple_action_retry)
        is StatusAction.Install -> stringResource(
            if (statusAction.target == DependencyTarget.BASE) R.string.linux_install_base else R.string.linux_install_base_tools,
        )
        null -> null
    }
    val backendName = backend.displayName()

    val componentRow: @Composable (DependencyTarget, String, Boolean) -> Unit = { target, description, enabled ->
        LiveDependencyInstallRow(
            store = store,
            id = idOf(target),
            title = stringResource(target.titleRes),
            description = description,
            enabled = enabled,
            onInstall = { startInstall(target, retry = false) },
            onRetry = { startInstall(target, retry = true) },
            onOpenLog = { onNavigate(AppRoute.InstallLog(idOf(target).value)) },
        )
    }

    ScaffoldPage(
        title = stringResource(R.string.ui_linux_tool_environment_314d22),
        onBack = onBack,
    ) {
        item(key = "status-card") {
            LinuxEnvironmentStatusCard(
                title = statusTitle,
                mode = backendName,
                summary = statusSummary,
                busy = statusAction == StatusAction.Busy,
                actionText = statusActionText,
                onAction = {
                    when (val action = statusAction) {
                        StatusAction.Enhancements -> onNavigate(AppRoute.SystemEnhance)
                        is StatusAction.Install -> startInstall(action.target, retry = false)
                        is StatusAction.Retry -> startInstall(action.target, retry = true)
                        StatusAction.Busy, null -> Unit
                    }
                },
                modifier = mapleAnimateItem(),
            )
        }
        settingsGroup(key = "configuration", titleRes = R.string.linux_environment_configuration) {
            LinuxEnvironmentConfigurationRows(
                distribution = selectedDistribution,
                backend = backend,
                rootGranted = root.isGranted,
                // 安装或排队期间锁定：队列里的目标按当时的发行版与执行方式定位 rootfs。
                enabled = !anyPending,
                onDistributionSelected = { distribution ->
                    if (!anyPending && distribution != selectedDistribution) {
                        coroutineScope.launch { LinuxEnvironmentSettingsRepository.select(distribution) }
                    }
                },
                onBackendSelected = { selectedBackend ->
                    if (!anyPending && selectedBackend != backend &&
                        (selectedBackend == LinuxExecutionBackend.PROOT || root.isGranted)
                    ) {
                        coroutineScope.launch {
                            LinuxEnvironmentSettingsRepository.selectBackend(selectedDistribution, selectedBackend)
                        }
                    }
                },
            )
            // 自定义工具在 Linux 环境里执行，基础环境装好后才出现。
            MapleExpand(visible = baseReady) {
                MapleArrowPreference(
                    title = stringResource(R.string.maple_custom_tools_title),
                    summary = when (val tools = customTools) {
                        null -> stringResource(R.string.maple_state_loading)
                        else -> if (tools.isEmpty()) {
                            stringResource(R.string.maple_custom_tools_entry_summary_empty)
                        } else {
                            stringResource(R.string.maple_custom_tools_entry_summary_count, tools.size)
                        }
                    },
                    onClick = { onNavigate(AppRoute.CustomLinuxTools) },
                )
            }
        }
        settingsGroup(key = "components", titleRes = R.string.maple_dependencies_group_environment) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_dependencies_install_all),
                summary = when {
                    !probed -> stringResource(R.string.maple_state_loading)
                    pendingCount > 0 -> stringResource(R.string.maple_dependencies_install_all_busy, pendingCount)
                    missingCount == 0 -> stringResource(
                        R.string.maple_dependencies_install_all_done,
                        selectedDistribution.displayName(),
                    )
                    else -> stringResource(R.string.maple_dependencies_install_all_summary, missingCount)
                },
                onClick = { installAll() },
                enabled = probed && !requiresRoot && missingCount > pendingCount,
            )
            componentRow(
                DependencyTarget.BASE,
                stringResource(R.string.maple_dependencies_target_base_summary),
                !requiresRoot,
            )
            componentRow(
                DependencyTarget.BASE_TOOLS,
                stringResource(R.string.maple_dependencies_target_base_tools_summary),
                !requiresRoot && baseReady,
            )
        }
        settingsGroup(key = "files", titleRes = R.string.linux_environment_files) {
            MapleArrowPreference(
                title = stringResource(R.string.capability_workspace),
                summary = stringResource(R.string.capability_workspace_summary),
                onClick = { onNavigate(AppRoute.Workspace()) },
            )
            MapleExpand(visible = baseReady) {
                Column {
                    MapleArrowPreference(
                        title = stringResource(R.string.shared_folders_entry_title),
                        summary = stringResource(R.string.linux_environment_shared_folders_summary),
                        onClick = { onNavigate(AppRoute.SharedFolders) },
                    )
                    MapleArrowPreference(
                        title = stringResource(R.string.linux_files_entry_title),
                        summary = stringResource(R.string.linux_files_entry_summary),
                        onClick = { onNavigate(AppRoute.LinuxFiles(selectedDistribution.wireName)) },
                    )
                }
            }
        }
        if (toolsReady) {
            settingsGroup(key = "optional-tools", titleRes = R.string.ui_optional_tools_3097d6) {
                optionalToolUis.forEach { tool ->
                    val ready = stateOf(tool.target) is DependencyInstallState.Installed
                    val debian = selectedDistribution == LinuxDistribution.DEBIAN
                    val descriptionRes = when {
                        ready && debian -> tool.debianReadyRes
                        ready -> tool.readyRes
                        debian -> tool.debianSummaryRes
                        else -> tool.summaryRes
                    }
                    componentRow(tool.target, stringResource(descriptionRes), !requiresRoot)
                }
                // 工具组与上面的可选工具同一种行：发行版缺包时写明原因，不可安装。
                DependencyTarget.TOOL_GROUPS.forEach { target ->
                    val available = target.availableOn(selectedDistribution)
                    LiveDependencyInstallRow(
                        store = store,
                        id = idOf(target),
                        title = stringResource(target.titleRes),
                        description = target.packageSummaryRes(selectedDistribution)?.let { stringResource(it) }.orEmpty(),
                        enabled = !requiresRoot && available,
                        onInstall = { startInstall(target, retry = false) },
                        onRetry = { startInstall(target, retry = true) },
                        onOpenLog = { onNavigate(AppRoute.InstallLog(idOf(target).value)) },
                        unavailableReason = if (available) {
                            null
                        } else {
                            stringResource(target.unavailableReasonRes(selectedDistribution))
                        },
                    )
                }
                LiveDependencyInstallRow(
                    store = store,
                    id = idOf(DependencyTarget.KIMI_CLI),
                    title = stringResource(DependencyTarget.KIMI_CLI.titleRes),
                    description = stringResource(R.string.maple_dependencies_target_kimi_summary),
                    enabled = !requiresRoot,
                    onInstall = { startInstall(DependencyTarget.KIMI_CLI, retry = false) },
                    onRetry = { startInstall(DependencyTarget.KIMI_CLI, retry = true) },
                    onOpenLog = { onNavigate(AppRoute.InstallLog(idOf(DependencyTarget.KIMI_CLI).value)) },
                    extraActionText = stringResource(R.string.maple_dependencies_kimi_open),
                    onExtraAction = {
                        coroutineScope.launch {
                            kimiLaunchFailed = !KimiCliLauncher.launch(appContext, selectedDistribution)
                            if (!kimiLaunchFailed) onNavigate(AppRoute.Terminal())
                        }
                    },
                )
                MapleInlineError(
                    message = if (kimiLaunchFailed) stringResource(R.string.maple_dependencies_kimi_console_unavailable) else null,
                )
            }
        }
    }
}

/** 概览保留真实阶段与最终结果，安装进度仍由每一行直接订阅 Store。 */
internal fun dependencyOverviewStates(states: Map<String, DependencyInstallState>): Map<String, DependencyInstallState> =
    states.mapValues { (_, state) ->
        if (state is DependencyInstallState.Installing) DependencyInstallState.Installing(state.stage) else state
    }

@Composable
private fun LiveDependencyInstallRow(
    store: DependencyInstallStore,
    id: DependencyTargetId,
    title: String,
    description: String,
    enabled: Boolean,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onOpenLog: () -> Unit,
    unavailableReason: String? = null,
    extraActionText: String? = null,
    onExtraAction: () -> Unit = {},
) {
    val stateFlow = remember(store, id) {
        store.states.map { it[id.value] ?: DependencyInstallState.NotInstalled }.distinctUntilChanged()
    }
    val initialState = remember(store, id) { store.state(id) }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = initialState)
    val logFlow = remember(store, id) {
        store.logsAvailable.map { id.value in it }.distinctUntilChanged()
    }
    val initialHasLog = remember(store, id) { id.value in store.logsAvailable.value }
    val hasLog by logFlow.collectAsStateWithLifecycle(initialValue = initialHasLog)
    DependencyInstallRow(
        title = title,
        description = description,
        state = state,
        hasLog = hasLog,
        enabled = enabled,
        onInstall = onInstall,
        onRetry = onRetry,
        onOpenLog = onOpenLog,
        unavailableReason = unavailableReason,
        extraActionText = extraActionText,
        onExtraAction = onExtraAction,
    )
}
