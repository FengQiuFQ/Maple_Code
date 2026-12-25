package io.github.mangi.eta.ui.components.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.model.format.AgentFileChange
import io.github.mangi.eta.agent.model.format.AgentFileReference
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.StatusError
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleRollingNumber
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.model.ToolActivityMessageUi
import io.github.mangi.eta.ui.model.ToolActivityStatusUi
import io.github.mangi.eta.ui.screens.account.rememberRetained
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 写入、编辑文件工具行所处阶段。 */
private enum class FileWritePhase { Preparing, Running, Done, Ended }

private data class FileWriteLabel(val phase: FileWritePhase, val text: String)

private data class FileWritePath(val parent: String?, val name: String)

private data class FileWriteSubtitle(val text: String, val error: Boolean)

/** 这条写文件活动是否由 [FileWriteToolRow] 显示：生成参数、执行中、写成功，或本次运行里带着进度结束。 */
internal fun ToolActivityMessageUi.usesFileWriteRow(): Boolean =
    toolName in AgentFileReference.WRITING_TOOLS && (
        preparation != null ||
            status == ToolActivityStatusUi.Running ||
            writeProgress != null ||
            AgentFileReference.decode(command) != null
        )

/**
 * 写入、编辑文件的工具行，从模型生成参数到写完始终是同一行，原位过渡：
 * - 生成参数时：「正在写入文件 N 秒」+ 目标文件 + 随参数增长逐位翻动的绿色新增 / 红色删除行数；
 * - 执行中：动作名带扫光，行数停在参数里的规模；
 * - 写完：动作名转为常态色，行数翻到真实改动（编辑会去掉没变的上下文行）；点按展开限长预览与“打开”；
 * - 失败或中断：行数收起，下方给出原因。
 * 阶段切换走交叉淡化，文件名出现与变化、行数显隐都带宽度弹簧，不会整行跳变。
 */
@Composable
internal fun FileWriteToolRow(
    message: ToolActivityMessageUi,
    modifier: Modifier = Modifier,
) {
    val file = remember(message.command) { AgentFileReference.decode(message.command) }
    val change = remember(message.command) { AgentFileChange.decode(message.command) }
    val progress = message.writeProgress
    val edit = message.toolName == "edit_file"
    val phase = when {
        message.preparation != null -> FileWritePhase.Preparing
        message.status == ToolActivityStatusUi.Running -> FileWritePhase.Running
        file != null -> FileWritePhase.Done
        else -> FileWritePhase.Ended
    }
    var expanded by rememberSaveable(message.id) { mutableStateOf(false) }
    val onExpandItem = LocalOnChatItemExpand.current
    val haptics = rememberMapleHaptics()
    val colors = MiuixTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val mutedInk = colors.onSurface.copy(alpha = if (dark) 0.56f else 0.52f)
    val nameInk = colors.onSurface.copy(alpha = if (dark) 0.86f else 0.82f)
    val titleStyle = MiuixTheme.textStyles.body2.copy(fontSize = 13.5.sp)

    val label = FileWriteLabel(
        phase = phase,
        text = if (phase == FileWritePhase.Preparing) {
            toolPreparationTitle(message)
        } else {
            stringResource(if (edit) R.string.maple_chat_file_change_edit else R.string.maple_chat_file_change_write)
        },
    )
    val pathSource = file?.path ?: progress?.path
    val path = remember(pathSource) { pathSource?.toDisplayPath() }
    val counts: Pair<Int, Int>? = when (phase) {
        FileWritePhase.Preparing, FileWritePhase.Running -> progress?.let { it.added to it.removed }
        FileWritePhase.Done -> change?.let { it.added to it.removed }
            ?: progress?.takeIf { !edit }?.let { it.added to it.removed }
        FileWritePhase.Ended -> null
    }
    val receivedChars = message.preparation?.receivedChars ?: 0
    val subtitle = when {
        phase == FileWritePhase.Preparing && progress == null && receivedChars > 0 -> FileWriteSubtitle(
            text = stringResource(R.string.maple_chat_arguments_received, receivedChars),
            error = false,
        )
        phase == FileWritePhase.Ended -> remember(message.status, message.resultSummary) { message.outcomeLine() }
            ?.let { FileWriteSubtitle(it, error = message.status == ToolActivityStatusUi.Failed) }
        else -> null
    }
    val resultDetail = message.resultSummary?.trim()?.takeIf(String::isNotEmpty)
    val hasDetail = file != null || (phase == FileWritePhase.Ended && resultDetail != null)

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
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 阶段内（例如计时秒数）原地更新，只有阶段变化才交叉淡化。
                MapleCrossfade(state = label, contentKey = { it.phase }) { shown ->
                    val active = shown.phase == FileWritePhase.Preparing || shown.phase == FileWritePhase.Running
                    ShimmerText(
                        text = shown.text,
                        active = active,
                        style = titleStyle,
                        color = if (active) colors.onSurface else mutedInk,
                    )
                }
                MapleCrossfade(state = path, modifier = Modifier.weight(1f, fill = false)) { shown ->
                    if (shown != null) {
                        Text(
                            text = buildAnnotatedString {
                                if (shown.parent != null) withStyle(SpanStyle(color = mutedInk)) { append("${shown.parent}/") }
                                withStyle(SpanStyle(color = nameInk)) { append(shown.name) }
                            },
                            style = titleStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                val shownCounts = rememberRetained(counts)
                AnimatedVisibility(
                    visible = counts != null,
                    enter = fadeIn(animationSpec = MapleMotion.standard()) +
                        expandHorizontally(animationSpec = MapleMotion.SpatialSize, expandFrom = Alignment.Start),
                    exit = fadeOut(animationSpec = MapleMotion.exit()) +
                        shrinkHorizontally(animationSpec = MapleMotion.CollapseSize, shrinkTowards = Alignment.Start),
                ) {
                    shownCounts?.let { (added, removed) ->
                        FileChangeCounts(
                            added = added,
                            removed = removed,
                            edit = edit,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
            // 预留箭头位置，可展开时淡入，不让行内文字横移。
            val chevronAlpha by animateFloatAsState(
                targetValue = if (hasDetail) 1f else 0f,
                animationSpec = MapleMotion.standard(),
                label = "file_write_chevron",
            )
            ExpandChevron(
                expanded = expanded && hasDetail,
                contentDescription = if (hasDetail) {
                    stringResource(if (expanded) R.string.tool_details_collapse else R.string.tool_details_expand)
                } else {
                    null
                },
                modifier = Modifier
                    .padding(start = 6.dp, end = 4.dp)
                    .graphicsLayer { alpha = chevronAlpha },
            )
        }

        val shownSubtitle = rememberRetained(subtitle)
        MapleExpand(visible = subtitle != null) {
            shownSubtitle?.let { line ->
                Text(
                    text = line.text,
                    style = MiuixTheme.textStyles.footnote2,
                    color = if (line.error) StatusError else colors.onSurfaceVariantSummary.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = expanded && hasDetail,
            enter = ExpandDownEnter,
            exit = CollapseUpExit,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 8.dp, end = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (file != null) {
                    if (change != null && change.lines.isNotEmpty()) FileChangePreview(change = change)
                    AgentFileOpenRow(
                        file = file,
                        messageId = message.id,
                        diffPreview = change?.lines?.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                            "${it.kind.mark}${it.text}"
                        },
                    )
                    // 早于改动摘要的旧记录没有预览，保留原来的结果说明。
                    if (change == null && resultDetail != null) {
                        ToolResultText(id = message.id, result = resultDetail, monospace = false)
                    }
                } else if (resultDetail != null) {
                    ToolResultText(id = message.id, result = resultDetail, monospace = false)
                }
            }
        }
    }
}

/** 绿色新增、红色删除，数字逐位翻动；编辑总是成对显示（含 0），写入只显示新增。 */
@Composable
internal fun FileChangeCounts(
    added: Int,
    removed: Int,
    edit: Boolean,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.maple_chat_file_change_summary, added, removed)
    val style = MiuixTheme.textStyles.body2.copy(
        fontSize = 13.5.sp,
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SignedCount(
            mark = stringResource(R.string.maple_chat_file_change_mark_added),
            value = added,
            color = MapleTone.Positive.color(),
            style = style,
        )
        if (edit || removed > 0) {
            SignedCount(
                mark = stringResource(R.string.maple_chat_file_change_mark_removed),
                value = removed,
                color = MapleTone.Danger.color(),
                style = style,
            )
        }
    }
}

@Composable
private fun SignedCount(
    mark: String,
    value: Int,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = mark, style = style, color = color, maxLines = 1)
        MapleRollingNumber(value = value, style = style, color = color)
    }
}

/**
 * 改动预览：新增行浅绿底、删除行浅红底，行首带 +/− 标记，上下文行不着色。
 * 每行单行截断，总行数由 [AgentFileChange] 限定；之外的改动只给出数量。
 */
@Composable
private fun FileChangePreview(change: AgentFileChange) {
    val colors = MiuixTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val addedInk = MapleTone.Positive.color()
    val removedInk = MapleTone.Danger.color()
    val tintAlpha = if (dark) 0.14f else 0.10f
    val codeStyle = MiuixTheme.textStyles.footnote2.copy(fontFamily = EtaMonospace)
    val addedMark = stringResource(R.string.maple_chat_file_change_mark_added)
    val removedMark = stringResource(R.string.maple_chat_file_change_mark_removed)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .squircleSurface(
                color = colors.surfaceContainer,
                cornerRadius = 10.dp,
            )
            .padding(vertical = 6.dp),
    ) {
        change.lines.forEach { line ->
            val (mark, markInk, background) = when (line.kind) {
                AgentFileChange.Kind.Added -> Triple(addedMark, addedInk, addedInk.copy(alpha = tintAlpha))
                AgentFileChange.Kind.Removed -> Triple(removedMark, removedInk, removedInk.copy(alpha = tintAlpha))
                AgentFileChange.Kind.Context -> Triple("", colors.onSurfaceVariantSummary, Color.Transparent)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(background)
                    .padding(horizontal = 10.dp, vertical = 1.dp),
            ) {
                Text(
                    text = mark,
                    style = codeStyle,
                    color = markInk,
                    maxLines = 1,
                    modifier = Modifier.width(14.dp),
                )
                Text(
                    text = line.text,
                    style = codeStyle,
                    color = if (line.kind == AgentFileChange.Kind.Context) {
                        colors.onSurfaceVariantSummary
                    } else {
                        colors.onSurface.copy(alpha = 0.88f)
                    },
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (change.hiddenChanges > 0) {
            Text(
                text = pluralStringResource(
                    R.plurals.maple_chat_file_change_hidden,
                    change.hiddenChanges,
                    change.hiddenChanges,
                ),
                style = MiuixTheme.textStyles.footnote2,
                color = colors.onSurfaceVariantSummary.copy(alpha = 0.72f),
                modifier = Modifier.padding(start = 24.dp, end = 10.dp, top = 4.dp),
            )
        }
    }
}

/** 行内只显示上一级目录 + 文件名；参数里的相对路径与解析后的绝对路径通常得到同一结果，不会来回跳。 */
private fun String.toDisplayPath(): FileWritePath? {
    val segments = trim().trimEnd('/').split('/').filter { it.isNotEmpty() && it != "." }
    val name = segments.lastOrNull() ?: return null
    return FileWritePath(parent = segments.getOrNull(segments.size - 2), name = name)
}
