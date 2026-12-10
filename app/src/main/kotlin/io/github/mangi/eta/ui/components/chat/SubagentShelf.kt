package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.subagent.SubagentActivitySnapshot
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 当前会话已加载消息里的子代理工具行（按时间先后），由首页提供给输入栏上方的收纳入口。
 * 结构相等的列表不触发读取方重组，流式增量不会让入口跟着刷新。
 */
internal val LocalSubagentShelfItems = compositionLocalOf<List<ToolActivityMessageUi>> { emptyList() }

/** 收纳入口里的一项：工具行与解出的子代理快照，以及按快照判定的运行状态。 */
@Immutable
private data class SubagentShelfEntry(
    val message: ToolActivityMessageUi,
    val snapshot: SubagentActivitySnapshot,
) {
    val backgroundRunning: Boolean
        get() = snapshot.background && snapshot.status == SubagentActivitySnapshot.STATUS_RUNNING
    val running: Boolean
        get() = message.status == ToolActivityStatusUi.Running || backgroundRunning
    val failed: Boolean
        get() = !running && (message.status == ToolActivityStatusUi.Failed ||
            snapshot.status == SubagentActivitySnapshot.STATUS_FAILED)
    val cancelled: Boolean
        get() = !running && !failed && (snapshot.status == SubagentActivitySnapshot.STATUS_CANCELLED ||
            message.status == ToolActivityStatusUi.Unknown)
}

private fun ToolActivityMessageUi.toShelfEntry(): SubagentShelfEntry = SubagentShelfEntry(
    message = this,
    snapshot = SubagentActivitySnapshot.decode(command) ?: SubagentActivitySnapshot(
        subagentType = argumentsSummary.substringBefore(" · ").ifBlank { "subagent" },
        description = argumentsSummary.substringAfter(" · ", argumentsSummary),
        status = when (status) {
            ToolActivityStatusUi.Running -> SubagentActivitySnapshot.STATUS_RUNNING
            ToolActivityStatusUi.Failed -> SubagentActivitySnapshot.STATUS_FAILED
            ToolActivityStatusUi.Unknown -> SubagentActivitySnapshot.STATUS_CANCELLED
            ToolActivityStatusUi.Success -> SubagentActivitySnapshot.STATUS_COMPLETED
        },
        output = resultSummary.orEmpty(),
    ),
)

/**
 * 子代理收纳入口：会话里出现过子代理时显示在输入栏上方，一行汇总运行中与后台的数量；
 * 点按打开面板，列出全部子代理，点某一项在面板内查看它的实时过程。
 */
@Composable
internal fun SubagentShelfSlot(modifier: Modifier = Modifier) {
    val items = LocalSubagentShelfItems.current
    val entries = remember(items) { items.map { it.toShelfEntry() } }
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    // 会话切换或子代理被删掉时收起面板，面板不指向不存在的条目。
    LaunchedEffect(entries.isEmpty()) {
        if (entries.isEmpty()) {
            showSheet = false
            selectedId = null
        }
    }
    MapleExpand(visible = entries.isNotEmpty()) {
        SubagentShelfStrip(
            entries = entries,
            onClick = {
                selectedId = null
                showSheet = true
            },
            modifier = modifier,
        )
    }

    val selected = entries.firstOrNull { it.message.id == selectedId }
    GlassBottomSheet(
        show = showSheet && entries.isNotEmpty(),
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = selected?.let { entry ->
            entry.snapshot.description.ifBlank { entry.message.argumentsSummary.ifBlank { "Subagent" } }
        } ?: stringResource(R.string.subagent_shelf_sheet_title),
        endAction = {
            MapleExpand(visible = selected != null) {
                MapleInlineButton(
                    text = stringResource(R.string.subagent_shelf_back),
                    onClick = { selectedId = null },
                )
            }
        },
        onDismissRequest = {
            showSheet = false
            selectedId = null
        },
    ) { innerPadding ->
        MapleCrossfade(state = selected?.message?.id) { shownId ->
            val shown = entries.firstOrNull { it.message.id == shownId }
            if (shown == null) {
                SubagentShelfList(
                    entries = entries,
                    contentPadding = innerPadding,
                    onOpen = { id -> selectedId = id },
                )
            } else {
                SubagentInspectorContent(
                    messageId = shown.message.id,
                    snapshot = shown.snapshot,
                    running = shown.running,
                    foregroundRunning = shown.message.status == ToolActivityStatusUi.Running &&
                        !shown.snapshot.background,
                    cancelled = shown.cancelled,
                    failed = shown.failed,
                    contentPadding = innerPadding,
                )
            }
        }
    }
}

@Composable
private fun SubagentShelfStrip(
    entries: List<SubagentShelfEntry>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val runningCount = entries.count { it.running }
    val backgroundCount = entries.count { it.backgroundRunning }
    val active = runningCount > 0
    val tint = if (active) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary
    val openLabel = stringResource(R.string.subagent_shelf_open)
    val summary = if (active) {
        buildString {
            append(stringResource(R.string.subagent_shelf_running, runningCount))
            if (backgroundCount > 0) {
                append(" · ")
                append(stringResource(R.string.subagent_shelf_background, backgroundCount))
            }
        }
    } else {
        stringResource(R.string.subagent_shelf_count, entries.size)
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .maplePressScale(interactionSource)
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainer,
                cornerRadius = ShelfCornerRadius,
            )
            .squircleBorder(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = 0.55f),
                cornerRadius = ShelfCornerRadius,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptics.click()
                    onClick()
                },
            )
            .semantics { contentDescription = openLabel }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Rounded.Inventory2,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = tint,
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.subagent_shelf_label),
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
        )
        Spacer(modifier = Modifier.width(6.dp))
        MapleCrossfade(state = summary, modifier = Modifier.weight(1f)) { text ->
            Text(
                text = text,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}

@Composable
private fun SubagentShelfList(
    entries: List<SubagentShelfEntry>,
    contentPadding: PaddingValues,
    onOpen: (String) -> Unit,
) {
    val density = LocalDensity.current
    val maxSheetHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.76f
    // 运行中的排在前面，同一状态内新的在前。
    val ordered = remember(entries) {
        entries.withIndex()
            .sortedWith(compareByDescending<IndexedValue<SubagentShelfEntry>> { it.value.running }.thenByDescending { it.index })
            .map { it.value }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxSheetHeight)
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ordered.forEach { entry ->
            SubagentShelfRow(entry = entry, onClick = { onOpen(entry.message.id) })
        }
    }
}

@Composable
private fun SubagentShelfRow(
    entry: SubagentShelfEntry,
    onClick: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val snapshot = entry.snapshot
    val title = snapshot.description.ifBlank { entry.message.argumentsSummary.ifBlank { "Subagent" } }
    val status = when {
        entry.backgroundRunning -> snapshot.currentAction.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.subagent_status_background)
        entry.running -> snapshot.currentAction.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.subagent_status_running)
        entry.cancelled -> stringResource(R.string.subagent_status_stopped)
        entry.failed -> snapshot.error?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }
            ?: stringResource(R.string.subagent_status_incomplete)
        snapshot.toolStepCount > 0 -> stringResource(R.string.subagent_completed_with_tools, snapshot.toolStepCount)
        else -> stringResource(R.string.subagent_status_completed)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .maplePressScale(interactionSource)
            .squircleSurface(color = MiuixTheme.colorScheme.surfaceContainer, cornerRadius = 12.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptics.click()
                    onClick()
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SubagentTypeBadge(type = snapshot.subagentType.ifBlank { "subagent" }, active = entry.running)
            MapleExpand(visible = snapshot.background) {
                SubagentBackgroundBadge(modifier = Modifier.padding(start = 4.dp))
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = title,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.6f),
            )
        }
        MapleCrossfade(state = status) { text ->
            Text(
                text = text,
                style = MiuixTheme.textStyles.footnote2,
                color = if (entry.failed) {
                    StatusError
                } else {
                    MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

private val ShelfCornerRadius = 16.dp
