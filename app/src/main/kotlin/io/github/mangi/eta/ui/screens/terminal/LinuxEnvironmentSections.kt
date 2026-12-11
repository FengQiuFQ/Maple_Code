package io.github.mangi.eta.ui.screens.terminal

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.GlassSpinnerPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.state.DependencyInstallStage
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.isPending
import io.github.mangi.eta.ui.state.labelRes
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 顶部状态卡：发行版与版本、执行方式、当前状态一句话，以及主动作。
 * [summary] 只在状态或阶段变化时淡入淡出；下载百分比在对应行里逐帧前进，卡片不跟着闪。
 */
@Composable
internal fun LinuxEnvironmentStatusCard(
    title: String,
    mode: String,
    summary: String,
    busy: Boolean,
    actionText: String?,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shownAction = rememberLatestNonNull(actionText)
    SettingsGroupCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MapleDimens.CardContentPadding)
                .mapleAnimateContentSize(),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.GroupSpacing),
        ) {
            Column {
                MapleCrossfade(state = title) { text ->
                    Text(text = text, style = MiuixTheme.textStyles.headline1)
                }
                MapleCrossfade(state = mode) { text ->
                    Text(
                        text = text,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            MapleCrossfade(state = summary, modifier = Modifier.fillMaxWidth()) { text ->
                Text(
                    text = text,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            MapleExpand(visible = actionText != null) {
                MaplePrimaryButton(
                    text = shownAction.orEmpty(),
                    onClick = onAction,
                    modifier = Modifier.fillMaxWidth(),
                    loading = busy,
                )
            }
        }
    }
}

/** 发行版与执行方式两行；外层由 `settingsGroup` 提供分组卡片。 */
@Composable
internal fun ColumnScope.LinuxEnvironmentConfigurationRows(
    distribution: LinuxDistribution,
    backend: LinuxExecutionBackend,
    rootGranted: Boolean,
    enabled: Boolean,
    onDistributionSelected: (LinuxDistribution) -> Unit,
    onBackendSelected: (LinuxExecutionBackend) -> Unit,
) {
    val distributions = LinuxDistribution.entries
    val backends = listOf(LinuxExecutionBackend.PROOT, LinuxExecutionBackend.CHROOT)
    GlassSpinnerPreference(
        title = stringResource(R.string.linux_distribution_title),
        items = distributions.map {
            DropdownItem(
                text = it.displayName(),
                summary = stringResource(
                    when (it) {
                        LinuxDistribution.ALPINE -> R.string.linux_distribution_alpine_summary
                        LinuxDistribution.DEBIAN -> R.string.linux_distribution_debian_summary
                    },
                ),
            )
        },
        selectedIndex = distributions.indexOf(distribution),
        enabled = enabled,
        onSelectedIndexChange = { onDistributionSelected(distributions[it]) },
    )
    if (rootGranted || backend == LinuxExecutionBackend.CHROOT) {
        GlassSpinnerPreference(
            title = stringResource(R.string.capability_linux_backend),
            items = backends.map {
                DropdownItem(
                    text = it.displayName(),
                    summary = stringResource(
                        when (it) {
                            LinuxExecutionBackend.PROOT -> R.string.capability_linux_proot_summary
                            LinuxExecutionBackend.CHROOT -> R.string.capability_linux_chroot_summary
                        },
                    ),
                    enabled = it == LinuxExecutionBackend.PROOT || rootGranted,
                )
            },
            selectedIndex = backends.indexOf(backend),
            enabled = enabled,
            onSelectedIndexChange = { onBackendSelected(backends[it]) },
        )
    } else {
        BasicComponent(
            title = stringResource(R.string.capability_linux_backend),
            endActions = {
                StatusText(text = backend.displayName(), tone = MapleTone.Neutral)
            },
        )
    }
}

/**
 * 一个可安装目标的统一行：标题、一句说明、行尾状态；安装中显示真实阶段与进度，
 * 失败时在行内写出原因；“安装”“重试”“日志”按状态出现。
 * [unavailableReason] 非空表示所选发行版没有这组软件包：行尾显示“不可用”并写出原因，不给安装动作。
 * [extraActionText] 是已安装后才出现的附加动作（例如在终端里打开 Kimi CLI）。
 */
@Composable
internal fun DependencyInstallRow(
    title: String,
    description: String,
    state: DependencyInstallState,
    hasLog: Boolean,
    enabled: Boolean,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    onOpenLog: () -> Unit,
    unavailableReason: String? = null,
    extraActionText: String? = null,
    onExtraAction: () -> Unit = {},
) {
    DependencyOutcomeHaptics(state)
    // 收起动画期间内容仍要显示上一刻的值，不能在消失的过程中变成空白。
    val lastInstalling = rememberLatestNonNull(state as? DependencyInstallState.Installing)
    val lastFailure = rememberLatestNonNull(state as? DependencyInstallState.Failed)
    val shownUnavailable = rememberLatestNonNull(unavailableReason)
    val unavailable = unavailableReason != null
    val primaryAction = when {
        unavailable -> null
        state == DependencyInstallState.NotInstalled -> RowAction.INSTALL
        state is DependencyInstallState.Failed -> RowAction.RETRY
        else -> null
    }
    val showExtra = extraActionText != null && state is DependencyInstallState.Installed
    BasicComponent(
        title = title,
        summary = description,
        endActions = {
            if (unavailable) {
                StatusText(text = stringResource(R.string.maple_dependencies_state_unavailable), tone = MapleTone.Neutral)
            } else {
                StatusText(text = state.statusLabel(), tone = state.tone)
            }
        },
        bottomAction = {
            Column(modifier = Modifier.fillMaxWidth()) {
                MapleExpand(visible = unavailable) {
                    Text(
                        text = shownUnavailable.orEmpty(),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MapleDimens.IconEndPadding),
                    )
                }
                MapleExpand(visible = state.isPending) {
                    DependencyProgress(
                        installing = lastInstalling,
                        queued = state == DependencyInstallState.Queued,
                    )
                }
                MapleExpand(visible = !unavailable && state is DependencyInstallState.Failed) {
                    Text(
                        text = lastFailure?.reason.orEmpty(),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MapleDimens.IconEndPadding),
                    )
                }
                // 安装 / 重试：与账户页、完成页一样的整行主按钮；同时有日志时“查看日志”在左、主按钮在右，各占一半。
                // 收起动画期间保留上一刻的动作文字。
                val shownAction = rememberLatestNonNull(primaryAction)
                MapleExpand(visible = primaryAction != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MapleDimens.GroupSpacing),
                        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasLog) {
                            MapleSecondaryButton(
                                text = stringResource(R.string.maple_action_view_log),
                                onClick = onOpenLog,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        val retry = shownAction == RowAction.RETRY
                        MaplePrimaryButton(
                            text = stringResource(if (retry) R.string.maple_action_retry else R.string.maple_action_install),
                            onClick = if (retry) onRetry else onInstall,
                            enabled = enabled && primaryAction != null,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                // 已安装或安装中：日志与附加动作仍是靠右的小按钮，长列表里不占整行。
                MapleExpand(visible = primaryAction == null && (hasLog || showExtra)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = MapleDimens.IconEndPadding),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasLog) {
                            MapleInlineButton(
                                text = stringResource(R.string.maple_action_view_log),
                                onClick = onOpenLog,
                            )
                        }
                        if (showExtra) {
                            MapleInlineButton(
                                text = extraActionText.orEmpty(),
                                onClick = onExtraAction,
                                primary = true,
                                modifier = if (hasLog) Modifier.padding(start = MapleDimens.IconEndPadding) else Modifier,
                            )
                        }
                    }
                }
            }
        },
    )
}

private enum class RowAction { INSTALL, RETRY }

/**
 * 安装中的进度：阶段与已用时间、进度条，以及真实的细节——下载字节、包管理器报告的当前软件包与计数、
 * 免 Root 解包已处理的条目数。没有的项不显示，不用固定值占位。
 */
@Composable
private fun DependencyProgress(
    installing: DependencyInstallState.Installing?,
    queued: Boolean,
) {
    val context = LocalContext.current
    val active = installing?.takeUnless { queued }
    val stageText = when {
        active == null -> stringResource(R.string.maple_dependencies_stage_waiting)
        active.stage == DependencyInstallStage.DOWNLOADING && active.item != null ->
            stringResource(R.string.maple_dependencies_stage_downloading_item, active.item)
        else -> stringResource(active.stage.labelRes())
    }
    val fraction = active?.fraction
    val bytesText = active?.takeIf { it.totalBytes > 0L }?.let {
        stringResource(
            R.string.maple_dependencies_progress_bytes,
            Formatter.formatShortFileSize(context, it.downloadedBytes),
            Formatter.formatShortFileSize(context, it.totalBytes),
        )
    }
    val downloadText = when {
        bytesText == null -> null
        active.stage == DependencyInstallStage.DOWNLOADING && fraction != null ->
            stringResource(R.string.linux_progress_percent, bytesText, (fraction * 100f).toInt())
        else -> stringResource(R.string.maple_dependencies_progress_fetched, bytesText)
    }
    val packageText = active?.let { current ->
        current.currentPackage?.let { name ->
            if (current.packageTotal > 0 && current.packageIndex > 0) {
                stringResource(R.string.maple_dependencies_progress_package_count, name, current.packageIndex, current.packageTotal)
            } else {
                stringResource(R.string.maple_dependencies_progress_package, name)
            }
        }
    }
    val entriesText = active?.extractedEntries?.takeIf { it > 0L }?.let { entries ->
        stringResource(R.string.maple_dependencies_progress_entries, entries)
    }
    val detail = listOfNotNull(downloadText, packageText, entriesText).joinToString(" · ").ifBlank { null }
    val shownDetail = rememberLatestNonNull(detail)
    val elapsedSeconds = rememberElapsedSeconds(active?.startedAtMillis ?: 0L)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = MapleDimens.IconEndPadding),
        verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 阶段变化才淡入淡出；时间、字节与计数是连续数值，原位更新。
            MapleCrossfade(state = stageText, modifier = Modifier.weight(1f)) { text ->
                Text(
                    text = text,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            if (elapsedSeconds != null) {
                Text(
                    text = stringResource(R.string.maple_dependencies_progress_elapsed, DateUtils.formatElapsedTime(elapsedSeconds)),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        MapleCrossfade(state = fraction != null, modifier = Modifier.fillMaxWidth()) { determinate ->
            if (determinate) {
                // 每次进度事件都把真实比例交给弹簧；阶段结束、条形淡出时朝满格收尾。
                val animated = animateMapleProgress(fraction ?: 1f)
                LinearProgressIndicator(
                    progress = { animated.value },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        MapleExpand(visible = detail != null) {
            Text(
                text = shownDetail.orEmpty(),
                style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** 从 [startedAtMillis] 起已过去的秒数，每秒更新；未开始（0）时为 null。 */
@Composable
private fun rememberElapsedSeconds(startedAtMillis: Long): Long? {
    if (startedAtMillis <= 0L) return null
    val elapsed by produceState(
        initialValue = ((System.currentTimeMillis() - startedAtMillis) / 1_000L).coerceAtLeast(0L),
        key1 = startedAtMillis,
    ) {
        while (true) {
            value = ((System.currentTimeMillis() - startedAtMillis) / 1_000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }
    return elapsed
}

/** 从“安装中/等待中”到达结果时给一次触感：成功 confirm，失败 reject。 */
@Composable
private fun DependencyOutcomeHaptics(state: DependencyInstallState) {
    val haptics = rememberMapleHaptics()
    val wasPending = remember { Latest(state.isPending) }
    LaunchedEffect(state.isPending) {
        if (wasPending.value) {
            when (state) {
                is DependencyInstallState.Installed -> haptics.confirm()
                is DependencyInstallState.Failed -> haptics.reject()
                else -> Unit
            }
        }
        wasPending.value = state.isPending
    }
}

@Composable
internal fun DependencyInstallState.statusLabel(): String = stringResource(
    when (this) {
        DependencyInstallState.NotInstalled -> R.string.maple_state_not_installed
        DependencyInstallState.Queued -> R.string.maple_dependencies_state_queued
        is DependencyInstallState.Installing -> R.string.maple_state_installing
        is DependencyInstallState.Installed -> R.string.maple_state_installed
        is DependencyInstallState.Failed -> R.string.maple_state_failed
    },
)

internal val DependencyInstallState.tone: MapleTone
    get() = when (this) {
        DependencyInstallState.NotInstalled, DependencyInstallState.Queued -> MapleTone.Neutral
        is DependencyInstallState.Installing -> MapleTone.Accent
        is DependencyInstallState.Installed -> MapleTone.Positive
        is DependencyInstallState.Failed -> MapleTone.Danger
    }

/** 普通对象（非 State）持有最近一次的非空值，只供同一次组合读取。 */
private class Latest<T>(var value: T)

@Composable
private fun <T : Any> rememberLatestNonNull(value: T?): T? {
    val holder = remember { Latest<T?>(null) }
    if (value != null) holder.value = value
    return holder.value
}

@Composable
internal fun LinuxDistribution.displayName(): String = stringResource(
    when (this) {
        LinuxDistribution.ALPINE -> R.string.linux_distribution_alpine
        LinuxDistribution.DEBIAN -> R.string.linux_distribution_debian
    },
)

@Composable
internal fun LinuxExecutionBackend.displayName(): String = stringResource(
    when (this) {
        LinuxExecutionBackend.PROOT -> R.string.capability_linux_proot
        LinuxExecutionBackend.CHROOT -> R.string.capability_linux_chroot
    },
)
