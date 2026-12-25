package io.github.mangi.eta.ui.components.chat

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Language
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.luminance
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.browser.BrowserSessionSnapshot
import io.github.mangi.eta.ui.components.browser.BrowserReceiptStrip
import io.github.mangi.eta.agent.overlay.toolDisplayName
import io.github.mangi.eta.agent.subagent.AgentSubagentToolCatalog
import io.github.mangi.eta.agent.subagent.SubagentActivitySnapshot
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.model.pluginToolCard
import io.github.mangi.eta.ui.components.plugin.PluginToolCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.LocalAgentBrowserSession
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.StatusRunning
import io.github.mangi.eta.ui.components.StatusSuccess
import io.github.mangi.eta.ui.components.color
import io.github.mangi.eta.ui.components.iconForTool
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/**
 * 工作过程之外单独出现的工具条目（例如旧会话或语音浮层），沿用时间线节点外观。
 */
@Composable
internal fun ToolActivityInline(
    message: ToolActivityMessageUi,
    onOpenBrowser: () -> Unit,
    showBrowserShortcut: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    if (compact) {
        ToolActivityRow(message, onOpenBrowser, showBrowserShortcut, modifier)
        return
    }
    Box(modifier = modifier.padding(horizontal = 20.dp, vertical = 2.dp)) {
        WorkTimelineNode(
            icon = iconForTool(message.toolName),
            tone = message.status.nodeTone(),
            isLast = true,
            connectTop = false,
        ) {
            ToolActivityRow(message, onOpenBrowser, showBrowserShortcut)
        }
    }
}

/**
 * 工具的折叠形态是两行：做了什么，以及一行结论。命令、完整结果和浏览器预览只在展开后
 * 组合，长会话中成百上千个工具行保持轻量。
 */
@Composable
internal fun ToolActivityRow(
    message: ToolActivityMessageUi,
    onOpenBrowser: () -> Unit,
    showBrowserShortcut: Boolean,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    // 参数准备占位接替为具体工具行时交叉淡化；同一种行内的更新原地进行，退场的旧行保留它自己的数据。
    if (message.preparation != null || message.slotId != null) {
        MapleCrossfade(
            state = message,
            modifier = modifier,
            contentKey = { it.rowKind() },
        ) { shown ->
            ToolActivityRowContent(shown, onOpenBrowser, showBrowserShortcut, Modifier, showTitle)
        }
    } else {
        ToolActivityRowContent(message, onOpenBrowser, showBrowserShortcut, modifier, showTitle)
    }
}

private fun ToolActivityMessageUi.rowKind(): Int = when {
    usesFileWriteRow() -> 1
    preparation != null -> 2
    else -> 0
}

@Composable
private fun ToolActivityRowContent(
    message: ToolActivityMessageUi,
    onOpenBrowser: () -> Unit,
    showBrowserShortcut: Boolean,
    modifier: Modifier,
    showTitle: Boolean,
) {
    // 写入、编辑文件从生成参数到写完都用专用行：文件名 + 逐位翻动的增删行数。
    if (message.usesFileWriteRow()) {
        FileWriteToolRow(message = message, modifier = modifier)
        return
    }
    if (message.preparation != null) {
        ToolPreparationRow(message, modifier)
        return
    }
    val running = message.status == ToolActivityStatusUi.Running
    val elapsedSeconds = rememberRunningSeconds(message.id, running)
    if (message.toolName == AgentSubagentToolCatalog.TOOL_NAME) {
        val snapshot = remember(message.command, message.argumentsSummary, message.resultSummary, message.status) {
            SubagentActivitySnapshot.decode(message.command) ?: SubagentActivitySnapshot(
                subagentType = message.argumentsSummary.substringBefore(" · ").ifBlank { "subagent" },
                description = message.argumentsSummary.substringAfter(" · ", message.argumentsSummary),
                status = when (message.status) {
                    ToolActivityStatusUi.Running -> SubagentActivitySnapshot.STATUS_RUNNING
                    ToolActivityStatusUi.Failed -> SubagentActivitySnapshot.STATUS_FAILED
                    ToolActivityStatusUi.Unknown -> SubagentActivitySnapshot.STATUS_CANCELLED
                    ToolActivityStatusUi.Success -> SubagentActivitySnapshot.STATUS_COMPLETED
                },
                output = message.resultSummary.orEmpty(),
            )
        }
        SubagentActivityRow(
            message = message,
            snapshot = snapshot,
            elapsedSeconds = elapsedSeconds,
            modifier = modifier,
        )
        return
    }
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val onExpandItem = LocalOnChatItemExpand.current
    val haptics = rememberMapleHaptics()
    // 只有「当前浏览器」条目订阅实时会话快照，避免每个工具行都跟随快照重组。
    val browser = LocalAgentBrowserSession.current
    val browserSnapshot = if (showBrowserShortcut && browser != null) {
        browser.snapshots.collectAsStateWithLifecycle().value
    } else {
        null
    }
    val failed = message.status == ToolActivityStatusUi.Failed
    val title = message.argumentsSummary.ifBlank { toolDisplayName(message.toolName) }
    val outcome = remember(message.status, message.resultSummary) { message.outcomeLine() }
    val browserLine = browserSnapshot?.let { snapshot ->
        when {
            snapshot.isLoading -> stringResource(R.string.tool_browser_loading, snapshot.progress)
            snapshot.host.isNotBlank() && snapshot.title.isNotBlank() -> "${snapshot.host} · ${snapshot.title}"
            snapshot.host.isNotBlank() -> snapshot.host
            else -> null
        }
    }
    val subtitle = browserLine ?: outcome
    // 结果只有一行且已作为结论显示时，展开不会带来新信息，不提供展开入口。
    val resultDetail = message.resultSummary?.trim()?.takeIf { it.isNotEmpty() && it != outcome }
    val hasDetail = (!message.command.isNullOrBlank() && message.toolName != io.github.mangi.eta.agent.widget.InlineWidget.TOOL_NAME) ||
        !message.presentationJson.isNullOrBlank() ||
        resultDetail != null ||
        showBrowserShortcut

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WorkRowHeight)
                .clip(RoundedCornerShape(10.dp))
                .then(
                    if (hasDetail) {
                        Modifier.clickable {
                            haptics.click()
                            val nextExpanded = !expanded
                            if (nextExpanded) onExpandItem()
                            expanded = nextExpanded
                        }
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (showTitle) {
                    val dark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
                    ShimmerText(
                        text = title,
                        active = running,
                        style = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp),
                        color = if (running) {
                            MiuixTheme.colorScheme.onSurface
                        } else {
                            MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.56f else 0.52f)
                        },
                    )
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = if (message.isTerminalTool() && browserLine == null) {
                            MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace)
                        } else {
                            MiuixTheme.textStyles.footnote2
                        },
                        color = if (failed) {
                            StatusError
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = if (showTitle) 1.dp else 0.dp),
                    )
                }
            }
            if (elapsedSeconds != null && elapsedSeconds >= RUNNING_TIMER_THRESHOLD_SECONDS) {
                Text(
                    text = stringResource(R.string.tool_elapsed_seconds, elapsedSeconds),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f),
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (hasDetail) {
                ExpandChevron(
                    expanded = expanded,
                    contentDescription = stringResource(
                        if (expanded) R.string.tool_details_collapse else R.string.tool_details_expand,
                    ),
                    modifier = Modifier.padding(start = 6.dp, end = 4.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = ExpandDownEnter,
            exit = CollapseUpExit,
        ) {
            ToolActivityDetail(
                message = message,
                browserSnapshot = browserSnapshot,
                showBrowserShortcut = showBrowserShortcut,
                onOpenBrowser = onOpenBrowser,
            )
        }
    }
}

/**
 * 连续调用同一工具的分组：标题汇总次数，展开后每次调用只占一行，失败的调用仍可单独展开。
 */
@Composable
internal fun ToolGroupRow(
    group: AgentWorkStep.ToolGroup,
    onOpenBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by rememberSaveable(group.key) { mutableStateOf(false) }
    val onExpandItem = LocalOnChatItemExpand.current
    val haptics = rememberMapleHaptics()
    val running = group.running
    val latest = group.calls.last()
    val title = toolDisplayName(group.toolName) + " · " +
        pluralStringResource(R.plurals.tool_group_calls, group.calls.size, group.calls.size)
    val subtitle = when {
        running -> latest.argumentsSummary.takeIf(String::isNotBlank)
        group.failedCount > 0 -> pluralStringResource(
            R.plurals.work_summary_failed,
            group.failedCount,
            group.failedCount,
        )
        else -> null
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = WorkRowHeight)
                .clip(RoundedCornerShape(10.dp))
                .clickable {
                    haptics.click()
                    val nextExpanded = !expanded
                    if (nextExpanded) onExpandItem()
                    expanded = nextExpanded
                }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                val dark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
                ShimmerText(
                    text = title,
                    active = running,
                    style = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp),
                    color = if (running) {
                        MiuixTheme.colorScheme.onSurface
                    } else {
                        MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.56f else 0.52f)
                    },
                )
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MiuixTheme.textStyles.footnote2,
                        color = if (!running && group.failedCount > 0) {
                            StatusError
                        } else {
                            MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.72f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                }
            }
            ExpandChevron(
                expanded = expanded,
                contentDescription = stringResource(
                    if (expanded) R.string.tool_details_collapse else R.string.tool_details_expand,
                ),
                modifier = Modifier.padding(start = 6.dp, end = 4.dp),
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = ExpandDownEnter,
            exit = CollapseUpExit,
        ) {
            Column(modifier = Modifier.padding(bottom = 4.dp)) {
                group.calls.forEach { call ->
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier
                                .padding(top = 13.dp, end = 8.dp)
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(call.status.dotColor()),
                        )
                        ToolActivityRow(
                            message = call,
                            onOpenBrowser = onOpenBrowser,
                            showBrowserShortcut = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolActivityDetail(
    message: ToolActivityMessageUi,
    browserSnapshot: BrowserSessionSnapshot?,
    showBrowserShortcut: Boolean,
    onOpenBrowser: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 8.dp, end = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val fileReference = remember(message.command) {
            io.github.mangi.eta.agent.model.format.AgentFileReference.decode(message.command)
        }
        if (fileReference != null) {
            // 写文件工具：展开后直接给出文件与打开入口，不把内部记录当命令显示。
            AgentFileOpenRow(file = fileReference)
        } else if (!message.command.isNullOrBlank() && message.toolName != io.github.mangi.eta.agent.widget.InlineWidget.TOOL_NAME) {
            ToolCommandBlock(command = message.command, context = message.argumentsSummary)
        }
        val pluginCard = remember(message.presentationJson, message.toolName) { message.pluginToolCard() }
        MapleExpand(visible = pluginCard != null) {
            pluginCard?.let { PluginToolCard(id = message.id, card = it) }
        }
        val result = (pluginCard?.text ?: message.resultSummary)?.takeIf(String::isNotBlank)
        if (result != null) {
            ToolResultText(
                id = message.id,
                result = result,
                monospace = message.isTerminalTool(),
            )
        }
        MapleExpand(visible = pluginCard?.textTruncated == true) {
            pluginCard?.let { card ->
                Text(
                    text = stringResource(R.string.maple_plugin_toolcard_text_truncated, card.text.length),
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        if (showBrowserShortcut) {
            val session = LocalAgentBrowserSession.current
            val receipts = session?.receipts?.collectAsStateWithLifecycle()?.value.orEmpty()
            if (receipts.isNotEmpty()) {
                BrowserReceiptStrip(
                    receipts = receipts,
                    onOpenBrowser = onOpenBrowser,
                )
            } else {
                browserSnapshot?.takeIf { it.available }?.let { snapshot ->
                    BrowserPagePreview(snapshot = snapshot)
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    text = stringResource(R.string.ui_open_current_browser_58358e),
                    onClick = onOpenBrowser,
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                    minHeight = 36.dp,
                    textStyle = MiuixTheme.textStyles.body2,
                )
            }
        }
    }
}

/**
 * 工具输出默认只露出前 [MAX_RESULT_LINES] 行；超出时给出“展开全部 / 收起”。
 * 展开状态按条目身份保存，滚出视口或重建后保持；展开前先解除跟底，列表不会被拽走。
 */
@Composable
internal fun ToolResultText(
    id: String,
    result: String,
    monospace: Boolean,
) {
    var showAll by rememberSaveable(id) { mutableStateOf(false) }
    var overflowing by remember(id, result) { mutableStateOf(false) }
    val onExpandItem = LocalOnChatItemExpand.current
    val haptics = rememberMapleHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainer,
                cornerRadius = 10.dp,
            )
            .mapleAnimateContentSize(),
    ) {
        SelectionContainer {
            Text(
                text = result,
                style = if (monospace) {
                    MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace)
                } else {
                    MiuixTheme.textStyles.footnote2
                },
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = if (showAll) Int.MAX_VALUE else MAX_RESULT_LINES,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { layout ->
                    if (!showAll) overflowing = layout.hasVisualOverflow
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
        if (overflowing || showAll) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp)
                    .clickable {
                        haptics.click()
                        if (!showAll) onExpandItem()
                        showAll = !showAll
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (showAll) R.string.maple_chat_output_show_less else R.string.maple_chat_output_show_all,
                    ),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * 运行计时只在工具执行中组合，每秒仅使这一小段文字重组。起点按条目身份保存，
 * 滚出视口再回来时继续计时；它是界面侧的近似值，不写入归档。
 */
@Composable
internal fun rememberRunningSeconds(id: String, running: Boolean, startedAtElapsedMs: Long? = null): Int? {
    if (!running) return null
    val fallbackStart = rememberSaveable(id) { startedAtElapsedMs ?: SystemClock.elapsedRealtime() }
    val startedAt = startedAtElapsedMs ?: fallbackStart
    var seconds by remember(id, startedAt) {
        mutableIntStateOf(((SystemClock.elapsedRealtime() - startedAt) / 1_000).toInt().coerceAtLeast(0))
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(id, startedAt, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                seconds = ((SystemClock.elapsedRealtime() - startedAt) / 1_000).toInt().coerceAtLeast(0)
                delay(1_000)
            }
        }
    }
    return seconds
}

@Composable
internal fun toolPreparationTitle(message: ToolActivityMessageUi): String {
    val preparation = requireNotNull(message.preparation)
    val seconds = rememberRunningSeconds(message.id, true, preparation.startedAtElapsedMs) ?: 0
    val title = stringResource(if (message.toolName in setOf("write_file", "edit_file")) {
        R.string.maple_chat_writing_file
    } else R.string.maple_chat_preparing)
    return stringResource(R.string.maple_chat_preparation_seconds, title, seconds)
}

@Composable
private fun ToolPreparationRow(message: ToolActivityMessageUi, modifier: Modifier) {
    Column(modifier = modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        ShimmerText(
            text = toolPreparationTitle(message),
            active = true,
            style = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp),
            color = MiuixTheme.colorScheme.onSurface,
        )
        val received = message.preparation?.receivedChars ?: 0
        if (received > 0) {
            Text(
                text = stringResource(R.string.maple_chat_arguments_received, received),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

private fun ToolActivityMessageUi.isTerminalTool(): Boolean =
    toolName in setOf("terminal", "terminal_job", "terminal_daemon", "run_command")

@Composable
private fun ToolActivityStatusUi.dotColor() = when (this) {
    ToolActivityStatusUi.Running -> StatusRunning
    ToolActivityStatusUi.Success -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
    ToolActivityStatusUi.Failed -> StatusError
    ToolActivityStatusUi.Unknown -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.45f)
}

private const val RUNNING_TIMER_THRESHOLD_SECONDS = 3
private const val MAX_RESULT_LINES = 12

/**
 * 浏览器工具的实时页面预览：迷你地址条 + 当前视口截图。
 *
 * 截图只在页面恢复到前台时按加载中/已稳定的原有节拍刷新；离开前台或销毁组合即停止。
 * 截图不可用时退化为图标占位。
 */
@Composable
private fun BrowserPagePreview(
    snapshot: BrowserSessionSnapshot,
    modifier: Modifier = Modifier,
) {
    val browser = LocalAgentBrowserSession.current ?: return
    val liveFrame by browser.liveFrames.collectAsStateWithLifecycle()
    LaunchedEffect(browser, snapshot.url, snapshot.isLoading) {
        if (liveFrame == null) {
            withContext(Dispatchers.IO) { browser.refreshLiveFrame() }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .squircleSurface(
                color = MiuixTheme.colorScheme.surfaceContainer,
                cornerRadius = 10.dp,
            ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(if (snapshot.isLoading) StatusRunning else StatusSuccess),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = snapshot.host.ifBlank { snapshot.displayUrl },
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val image = liveFrame?.bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = stringResource(R.string.tool_browser_preview),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp),
                contentScale = ContentScale.Crop,
                alignment = Alignment.TopCenter,
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MiuixTheme.colorScheme.outline,
                )
            }
        }
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            if (snapshot.title.isNotBlank()) {
                Text(
                    text = snapshot.title,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (snapshot.displayUrl.isNotBlank()) {
                Text(
                    text = snapshot.displayUrl,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ToolCommandBlock(
    command: String,
    context: String,
    modifier: Modifier = Modifier,
) {
    @Suppress("DEPRECATION")
    val clipboardManager = LocalClipboardManager.current
    val haptics = rememberMapleHaptics()
    var copied by remember(command) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            kotlinx.coroutines.delay(1_400)
            copied = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .squircleSurface(
                color = MiuixTheme.colorScheme.surface,
                cornerRadius = 10.dp,
            )
            .squircleBorder(
                width = 0.5.dp,
                color = MiuixTheme.colorScheme.outline.copy(alpha = 0.5f),
                cornerRadius = 10.dp,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = context.ifBlank { stringResource(R.string.shell_command) },
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    @Suppress("DEPRECATION")
                    clipboardManager.setText(AnnotatedString(command))
                    haptics.confirm()
                    copied = true
                },
                minWidth = 32.dp,
                minHeight = 32.dp,
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check
                        else Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(
                        if (copied) R.string.copy_copied else R.string.copy_command,
                    ),
                    modifier = Modifier.size(14.dp),
                    tint = if (copied) {
                        MiuixTheme.colorScheme.primary
                    } else {
                        MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.8f)
                    },
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(0.5.dp)
                .background(MiuixTheme.colorScheme.outline.copy(alpha = 0.45f)),
        )
        SelectionContainer {
            Text(
                text = command,
                style = MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace),
                color = MiuixTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            )
        }
    }
}
