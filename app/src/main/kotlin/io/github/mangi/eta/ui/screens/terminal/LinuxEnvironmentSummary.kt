package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.labelRes
import io.github.mangi.eta.ui.state.titleRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn

/**
 * 设置主页“Linux 环境与依赖”一行的摘要（发行版、安装状态、进行中的进度）。
 * 设置页只调用这里；返回 null 表示不显示摘要。
 *
 * 有安装在跑时显示该目标与真实阶段（下载时带百分比）；否则显示“发行版 · 状态”。
 * Store 首次探测完成前返回 null，不先给一个猜测的“未安装”。
 */
@Composable
internal fun linuxEnvironmentSummary(): String? {
    val appContext = LocalContext.current.applicationContext
    val store = remember(appContext) { DependencyInstallStore.get(appContext) }
    val selectionFlow = remember(appContext) {
        LinuxEnvironmentSettingsRepository.selectedFlow(appContext).flowOn(Dispatchers.IO)
    }
    val distribution by selectionFlow.collectAsStateWithLifecycle(initialValue = null)
    val states by store.states.collectAsStateWithLifecycle()
    val activeId by store.activeId.collectAsStateWithLifecycle()
    LaunchedEffect(store, distribution) {
        val selected = distribution ?: return@LaunchedEffect
        val missing = listOf(DependencyTarget.BASE, DependencyTarget.BASE_TOOLS)
            .map { DependencyTargetId(selected, it) }
            .filterNot { it.value in store.states.value }
        if (missing.isNotEmpty()) store.refreshNow(missing)
    }

    val running = activeId?.let { id -> (states[id.value] as? DependencyInstallState.Installing)?.let { id to it } }
    if (running != null) {
        val (id, installing) = running
        val text = stringResource(id.target.titleRes) + " · " + stringResource(installing.stage.labelRes())
        val fraction = installing.fraction ?: return text
        return stringResource(R.string.linux_progress_percent, text, (fraction * 100f).toInt())
    }

    val selectedDistribution = distribution ?: return null
    val base = states[DependencyTargetId(selectedDistribution, DependencyTarget.BASE).value] ?: return null
    val tools = states[DependencyTargetId(selectedDistribution, DependencyTarget.BASE_TOOLS).value]
        ?: DependencyInstallState.NotInstalled
    val stateText = when {
        base is DependencyInstallState.Failed || tools is DependencyInstallState.Failed ->
            stringResource(R.string.maple_state_failed)
        base == DependencyInstallState.Queued || tools == DependencyInstallState.Queued ->
            stringResource(R.string.maple_dependencies_state_queued)
        base !is DependencyInstallState.Installed -> stringResource(R.string.maple_state_not_installed)
        tools is DependencyInstallState.Installed -> stringResource(R.string.maple_state_installed)
        else -> stringResource(R.string.maple_dependencies_summary_tools_missing)
    }
    return selectedDistribution.displayName() + " · " + stateText
}
