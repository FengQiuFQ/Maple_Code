package io.github.mangi.eta.ui.screens.terminal

import android.content.ClipData
import android.text.format.DateFormat
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyLogLine
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.isPending
import io.github.mangi.eta.ui.state.label
import io.github.mangi.eta.ui.state.titleRes
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Copy
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 每个可选中文本块的行数：整份日志放进一个 Text 会让几千行一次排版，逐行又无法跨行选中。 */
private const val LOG_CHUNK_LINES = 40L

/**
 * 某个安装目标的日志页。内容来自 [DependencyInstallStore] 持有的真实安装输出，
 * 安装进行中且停在底部时持续跟随最新行；用户向上翻看后不再强行拉回。
 */
@Composable
internal fun InstallLogScreen(targetId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val id = remember(targetId) { DependencyTargetId.parse(targetId) }
    val listState = rememberLazyListState()
    val title = stringResource(R.string.maple_route_install_log)
    if (id == null) {
        ScaffoldPage(title = title, onBack = onBack, listState = listState) {
            item(key = "unknown") {
                MapleErrorState(
                    message = stringResource(R.string.maple_dependencies_log_unknown_target, targetId),
                    modifier = mapleAnimateItem(),
                )
            }
        }
        return
    }

    val store = remember(appContext) { DependencyInstallStore.get(appContext) }
    LaunchedEffect(store, id) { store.refreshNow(listOf(id)) }
    val logFlow = remember(store, id) { store.log(id) }
    val snapshot by logFlow.collectAsStateWithLifecycle()
    val stateFlow = remember(store, id) {
        store.states.map { states ->
            val state = states[id.value] ?: DependencyInstallState.NotInstalled
            if (state is DependencyInstallState.Installing) DependencyInstallState.Installing(state.stage) else state
        }.distinctUntilChanged()
    }
    val state by stateFlow.collectAsStateWithLifecycle(initialValue = store.state(id))
    val lines = snapshot?.lines.orEmpty()
    val chunks = remember(lines) { lines.groupBy { it.sequence / LOG_CHUNK_LINES }.toList() }
    val clipboard = LocalClipboard.current
    val haptics = rememberMapleHaptics()
    val scope = rememberCoroutineScope()

    LogTailFollower(listState = listState, lineCount = lines.size, pending = state.isPending)

    ScaffoldPage(
        title = title,
        onBack = onBack,
        listState = listState,
        actions = {
            TopBarActionButton(
                icon = MiuixIcons.Glass.Copy,
                contentDescription = stringResource(R.string.maple_action_copy),
                enabled = lines.isNotEmpty(),
                onClick = {
                    scope.launch {
                        val text = withContext(Dispatchers.IO) { store.logText(id) }
                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(targetId, text)))
                        haptics.confirm()
                    }
                },
            )
        },
    ) {
        item(key = "header") {
            SettingsGroupCard(modifier = mapleAnimateItem()) {
                BasicComponent(
                    title = stringResource(id.target.titleRes),
                    summary = id.distribution.label(appContext),
                    endActions = {
                        StatusText(text = state.statusLabel(), tone = state.tone)
                    },
                )
            }
        }
        val current = snapshot
        when {
            current == null -> item(key = "loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_dependencies_log_loading),
                    modifier = mapleAnimateItem(),
                )
            }
            current.loadError != null -> item(key = "error") {
                MapleErrorState(
                    message = stringResource(R.string.maple_dependencies_log_load_failed, current.loadError),
                    modifier = mapleAnimateItem(),
                    onAction = { store.reloadLog(id) },
                )
            }
            current.lines.isEmpty() -> item(key = "empty") {
                ListEmptyState(
                    title = stringResource(R.string.maple_dependencies_log_empty_title),
                    summary = stringResource(R.string.maple_dependencies_log_empty_summary),
                    modifier = mapleAnimateItem(),
                )
            }
            else -> chunks.forEach { (chunk, chunkLines) ->
                item(key = "chunk-$chunk", contentType = "log_chunk") {
                    LogChunk(lines = chunkLines, modifier = mapleAnimateItem())
                }
            }
        }
    }
}

@Composable
private fun LogChunk(lines: List<DependencyLogLine>, modifier: Modifier = Modifier) {
    val text = remember(lines) {
        lines.joinToString("\n") { line ->
            DateFormat.format("HH:mm:ss", line.timeMillis).toString() + "  " + line.text
        }
    }
    SelectionContainer(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.footnote1.copy(fontFamily = FontFamily.Monospace),
            color = MiuixTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 安装进行中跟随日志尾部：只在用户停在底部时跟随；用户手动向上滚动并松手后暂停，
 * 再滚回底部即恢复。距离较远时先定位到末尾条目，剩余距离用弹簧补齐，不出现整屏跳切。
 */
@Composable
private fun LogTailFollower(listState: LazyListState, lineCount: Int, pending: Boolean) {
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) follow = !listState.canScrollForward
        }
    }
    LaunchedEffect(lineCount, pending) {
        if (!pending || !follow || lineCount == 0) return@LaunchedEffect
        val lastIndex = listState.layoutInfo.totalItemsCount - 1
        if (lastIndex < 0) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()
        if (lastVisible == null || lastVisible.index < lastIndex - 1) {
            listState.animateScrollToItem(lastIndex)
        }
        val info = listState.layoutInfo
        val tail = info.visibleItemsInfo.lastOrNull() ?: return@LaunchedEffect
        val distance = tail.offset + tail.size - info.viewportEndOffset
        if (distance > 0) {
            listState.animateScrollBy(distance.toFloat(), MapleMotion.spatial())
        }
    }
}
