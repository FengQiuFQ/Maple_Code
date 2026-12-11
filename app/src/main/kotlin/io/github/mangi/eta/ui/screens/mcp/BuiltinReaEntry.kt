package io.github.mangi.eta.ui.screens.mcp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.device.RootAccess
import io.github.mangi.eta.agent.mcp.BuiltinReaMcp
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.data.model.McpServerSetting
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.terminal.DependencyInstallRow
import io.github.mangi.eta.ui.screens.terminal.displayName
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.titleRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun reaInstallTargets(distribution: LinuxDistribution): List<DependencyTargetId> =
    generateSequence(DependencyTarget.REA) { it.requires }.toList().asReversed()
        .map { DependencyTargetId(distribution, it) }

/** 展示正在执行的真实依赖；前置失败时不被后面的排队状态遮住。 */
internal fun reaPreparationState(
    targets: List<DependencyTargetId>,
    states: Map<String, DependencyInstallState>,
): Pair<DependencyTargetId, DependencyInstallState> {
    fun state(id: DependencyTargetId) = states[id.value] ?: DependencyInstallState.NotInstalled
    val current = targets.firstOrNull { state(it) is DependencyInstallState.Installing }
        ?: targets.firstOrNull { state(it) is DependencyInstallState.Failed }
        ?: targets.firstOrNull { state(it) == DependencyInstallState.Queued }
        ?: targets.last()
    return current to state(current)
}

/** 进入页面只读已有状态；点击准备才读取环境、探测就绪并加入原有安装队列。 */
@Composable
internal fun BuiltinReaSetupRow(onNavigate: (AppRoute) -> Unit, server: McpServerSetting? = null) {
    val context = LocalContext.current.applicationContext
    val store = remember(context) { DependencyInstallStore.get(context) }
    val scope = rememberCoroutineScope()
    val root by RootAccess.state.collectAsStateWithLifecycle()
    val relevantIds = remember { LinuxDistribution.entries.flatMap(::reaInstallTargets).mapTo(hashSetOf()) { it.value } }
    val preparationStates = remember(store, relevantIds) {
        store.states.map { states -> states.filterKeys { it in relevantIds } }.distinctUntilChanged()
    }
    val states by preparationStates.collectAsStateWithLifecycle(initialValue = emptyMap())
    val logsAvailable by store.logsAvailable.collectAsStateWithLifecycle()
    var requestedConfiguration by remember { mutableStateOf<Pair<LinuxDistribution, LinuxExecutionBackend>?>(null) }
    var resolving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val installedConfiguration = server?.let { configured ->
        BuiltinReaMcp.distribution(configured)?.let { distribution ->
            BuiltinReaMcp.backend(configured)?.let { distribution to it }
        }
    }
    val knownConfiguration = installedConfiguration ?: requestedConfiguration
    val distribution = knownConfiguration?.first ?: states.keys.toList().asReversed().firstNotNullOfOrNull { key ->
        DependencyTargetId.parse(key)?.takeIf { it.target == DependencyTarget.REA }?.distribution
    }
    val backend = knownConfiguration?.second
    val targets = remember(distribution) { distribution?.let(::reaInstallTargets).orEmpty() }
    val target = targets.lastOrNull()
    val preparation = if (target != null && target.value in states) reaPreparationState(targets, states) else null
    val lastPreparation = remember { arrayOfNulls<Pair<DependencyTargetId, DependencyInstallState>>(1) }
    if (preparation != null) lastPreparation[0] = preparation
    val requiresRoot = backend == LinuxExecutionBackend.CHROOT && !root.isGranted
    val requestNotifications = rememberExecutionNotificationRequest()
    val displayedTarget = preparation?.first
    val logTarget = displayedTarget?.takeIf { it.value in logsAvailable }
        ?: targets.asReversed().firstOrNull { it.value in logsAvailable }
    fun prepare(reinstall: Boolean = false) {
        if (resolving || requiresRoot) return
        resolving = true
        error = null
        scope.launch {
            try {
                val selected = withContext(Dispatchers.IO) {
                    val selectedDistribution = LinuxEnvironmentSettingsRepository.selectedFlow(context).first()
                    selectedDistribution to LinuxEnvironmentSettingsRepository.backendFlow(context, selectedDistribution).first()
                }
                requestedConfiguration = selected
                if (selected.second == LinuxExecutionBackend.CHROOT && !RootAccess.state.value.isGranted) {
                    error = context.getString(R.string.capability_linux_root_lost)
                    return@launch
                }
                if (selected.second == LinuxExecutionBackend.PROOT) requestNotifications()
                val required = reaInstallTargets(selected.first)
                store.refreshNow(required)
                store.installWithDependencies(required.last(), reinstall = reinstall)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.localizedMessage ?: failure.javaClass.simpleName
            } finally {
                resolving = false
            }
        }
    }
    MapleCrossfade(state = preparation != null) { hasState ->
        val shown = lastPreparation[0]
        if (!hasState || shown == null) {
            MapleActionRow(
                text = stringResource(R.string.maple_rea_title),
                summary = stringResource(if (requiresRoot) R.string.capability_linux_root_lost else R.string.maple_rea_install_summary),
                icon = null,
                loading = resolving,
                enabled = !requiresRoot,
                onClick = { prepare() },
            )
        } else {
            DependencyInstallRow(
                title = stringResource(R.string.maple_rea_title),
                description = if (shown.first.target == DependencyTarget.REA) {
                    stringResource(R.string.maple_rea_install_summary)
                } else {
                    stringResource(
                        R.string.maple_rea_dependency_summary,
                        shown.first.distribution.displayName(),
                        stringResource(shown.first.target.titleRes),
                    )
                },
                state = shown.second,
                hasLog = logTarget != null,
                enabled = !requiresRoot && !resolving,
                onInstall = { prepare() },
                onRetry = { prepare(reinstall = true) },
                onOpenLog = { logTarget?.let { onNavigate(AppRoute.InstallLog(it.value)) } },
                unavailableReason = if (requiresRoot) stringResource(R.string.capability_linux_root_lost) else null,
                extraActionText = stringResource(R.string.maple_rea_restore_mcp),
                onExtraAction = { prepare(reinstall = true) },
            )
        }
    }
    MapleInlineError(message = error)
    MapleArrowPreference(
        title = stringResource(R.string.ui_linux_tool_environment_314d22),
        summary = knownConfiguration?.let { (selected, execution) -> "${selected.displayName()} · ${execution.displayName()}" },
        onClick = { onNavigate(AppRoute.LinuxEnvironment) },
    )
}
