package io.github.mangi.eta.ui.screens.files

import android.content.ClipData
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.terminal.LinuxDistribution
import io.github.mangi.eta.agent.terminal.LinuxExecutionBackend
import io.github.mangi.eta.agent.terminal.ShellProcessSupervisor
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.Kind
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.Outcome
import io.github.mangi.eta.agent.terminal.linux.LinuxFileInspector.View
import io.github.mangi.eta.data.repository.LinuxEnvironmentSettingsRepository
import io.github.mangi.eta.ui.app.rememberExecutionNotificationRequest
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.TopBarActionButton
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.screens.terminal.DependencyInstallRow
import io.github.mangi.eta.ui.screens.terminal.displayName
import io.github.mangi.eta.ui.state.DependencyInstallState
import io.github.mangi.eta.ui.state.DependencyInstallStore
import io.github.mangi.eta.ui.state.DependencyTarget
import io.github.mangi.eta.ui.state.DependencyTargetId
import io.github.mangi.eta.ui.state.isPending
import io.github.mangi.eta.ui.state.titleRes
import io.github.mangi.eta.ui.state.unavailableReasonRes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Copy
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val OUTPUT_CHUNK_LINES = 200

/**
 * 文件检查器（Linux 文件页里二进制文件的查看方式）：识别类型后列出可用视图（归档条目、清单、资源、DEX、签名、
 * ELF、二进制 XML、十六进制），选中视图时在所选 Linux 环境里执行对应工具并显示原始输出。
 * 工具缺失时给出对应工具组的安装行（与 Linux 环境页同一行组件、同一安装 Store），装好后自动重新执行。
 */
@Stable
internal class FileInspectorState internal constructor(
    val path: String,
    val environment: LinuxFileInspector.Environment,
    private val supervisor: ShellProcessSupervisor,
    private val scope: CoroutineScope,
    private val onExtracted: (Boolean) -> Unit,
) {
    var detection by mutableStateOf<Outcome<LinuxFileInspector.Detection>?>(null)
        internal set
    var detectAttempt by mutableIntStateOf(0)
        private set
    var selectedView by mutableStateOf<View?>(null)
        private set
    var viewAttempt by mutableIntStateOf(0)
        private set
    var viewResult by mutableStateOf<Outcome<String>?>(null)
        internal set
    var outputChunks by mutableStateOf<List<String>>(emptyList())
        internal set
    var archiveResult by mutableStateOf<Outcome<List<LinuxFileInspector.ArchiveEntry>>?>(null)
        internal set
    var extractTarget by mutableStateOf<LinuxFileInspector.ArchiveEntry?>(null)
        private set
    var retainedExtractTarget by mutableStateOf<LinuxFileInspector.ArchiveEntry?>(null)
        private set
    var extracting by mutableStateOf(false)
        private set
    var extractOutcome by mutableStateOf<Outcome<String>?>(null)
        private set

    val detected: LinuxFileInspector.Detection? get() = (detection as? Outcome.Success)?.value

    /** 当前视图的输出（用于复制）；没有输出时为 null。 */
    val copyText: String? get() = (viewResult as? Outcome.Success)?.value?.takeIf { it.isNotEmpty() }

    fun retryDetect() {
        detectAttempt += 1
    }

    fun retryView() {
        viewAttempt += 1
    }

    fun select(view: View) {
        selectedView = view
    }

    fun closeView() {
        selectedView = null
        viewResult = null
        outputChunks = emptyList()
        archiveResult = null
        extractOutcome = null
    }

    fun requestExtract(entry: LinuxFileInspector.ArchiveEntry) {
        extractTarget = entry
        retainedExtractTarget = entry
    }

    fun dismissExtract() {
        extractTarget = null
    }

    fun onExtractDialogGone() {
        if (extractTarget == null) retainedExtractTarget = null
    }

    fun confirmExtract() {
        val entry = extractTarget ?: retainedExtractTarget ?: return
        extractTarget = null
        extracting = true
        extractOutcome = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                LinuxFileInspector.extractEntry(supervisor, environment, path, entry.name)
            }
            extracting = false
            extractOutcome = outcome
            onExtracted(outcome is Outcome.Success)
        }
    }
}

/** 为 [path] 建一份检查器状态；路径变化时重新识别。 */
@Composable
internal fun rememberFileInspector(
    path: String,
    environment: LinuxFileInspector.Environment,
    supervisor: ShellProcessSupervisor,
): FileInspectorState {
    val haptics = rememberMapleHaptics()
    val scope = rememberCoroutineScope()
    val state = remember(path, environment) {
        FileInspectorState(path, environment, supervisor, scope) { success ->
            if (success) haptics.confirm() else haptics.reject()
        }
    }
    LaunchedEffect(state, state.detectAttempt) {
        state.detection = null
        state.detection = withContext(Dispatchers.IO) { LinuxFileInspector.detect(supervisor, environment, path) }
    }
    val detected = state.detected
    LaunchedEffect(state, detected, state.selectedView, state.viewAttempt) {
        val file = detected ?: return@LaunchedEffect
        val view = state.selectedView ?: return@LaunchedEffect
        state.viewResult = null
        state.outputChunks = emptyList()
        state.archiveResult = null
        if (view == View.ENTRIES) {
            state.archiveResult = withContext(Dispatchers.IO) { LinuxFileInspector.listArchive(supervisor, environment, path) }
        } else {
            val (result, chunks) = withContext(Dispatchers.IO) {
                val result = LinuxFileInspector.view(supervisor, environment, path, file.kind, view)
                result to ((result as? Outcome.Success)?.value?.let(::inspectorOutputChunks).orEmpty())
            }
            state.outputChunks = chunks
            state.viewResult = result
        }
    }
    return state
}

/** 页面标题：选中视图时是视图名。 */
@Composable
internal fun FileInspectorState.titleOrNull(): String? = selectedView?.let { stringResource(it.titleRes()) }

/** 顶栏复制：与安装日志页相同的图标与反馈。 */
@Composable
internal fun FileInspectorCopyAction(state: FileInspectorState) {
    val text = state.copyText ?: return
    val clipboard = LocalClipboard.current
    val haptics = rememberMapleHaptics()
    val scope = rememberCoroutineScope()
    TopBarActionButton(
        icon = MiuixIcons.Glass.Copy,
        contentDescription = stringResource(R.string.maple_action_copy),
        onClick = {
            scope.launch {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(state.path.substringAfterLast('/'), text)))
                haptics.confirm()
            }
        },
    )
}

/** 解出条目的确认对话框，放在页面 overlay 里。 */
@Composable
internal fun FileInspectorExtractDialog(state: FileInspectorState) {
    val shown = state.extractTarget ?: state.retainedExtractTarget
    GlassDialog(
        show = state.extractTarget != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_files_extract_title),
        summary = shown?.let {
            stringResource(R.string.maple_files_extract_message, it.name, LinuxFileInspector.extractDestination(state.path))
        },
        onDismissRequest = { state.dismissExtract() },
        onDismissFinished = { state.onExtractDialogGone() },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_files_extract_confirm),
            confirmEnabled = shown != null,
            onCancel = { state.dismissExtract() },
            onConfirm = { state.confirmExtract() },
        )
    }
}

/** 检查器的列表内容；[onOpenFile] 用于打开解出的文件（仍在 Linux 文件页里）。 */
internal fun LazyListScope.fileInspectorContent(
    state: FileInspectorState,
    onOpenFile: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    val distribution = state.environment.distribution
    val detected = state.detected
    when {
        detected == null -> detectionState(
            outcome = state.detection,
            distribution = distribution,
            onRetry = state::retryDetect,
        )
        state.selectedView == null -> overview(detection = detected, onSelect = state::select)
        state.selectedView == View.ENTRIES -> archiveView(
            outcome = state.archiveResult,
            distribution = distribution,
            extracting = state.extracting,
            extractOutcome = state.extractOutcome,
            onExtract = state::requestExtract,
            onOpenExtracted = onOpenFile,
            onRetry = state::retryView,
            onNavigate = onNavigate,
        )
        else -> outputView(
            outcome = state.viewResult,
            chunks = state.outputChunks,
            distribution = distribution,
            onRetry = state::retryView,
            onNavigate = onNavigate,
        )
    }
}

private val TextInset = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding

private fun LazyListScope.detectionState(
    outcome: Outcome<LinuxFileInspector.Detection>?,
    distribution: LinuxDistribution,
    onRetry: () -> Unit,
) {
    item(key = "detect-state") {
        when (outcome) {
            null -> MapleLoadingState(
                text = stringResource(R.string.maple_files_running, distribution.displayName()),
                modifier = mapleAnimateItem(),
            )
            else -> FailureState(outcome = outcome, onRetry = onRetry, modifier = mapleAnimateItem())
        }
    }
}

private fun LazyListScope.overview(
    detection: LinuxFileInspector.Detection,
    onSelect: (View) -> Unit,
) {
    item(key = "summary") {
        val context = LocalContext.current
        SettingsGroupCard(modifier = mapleAnimateItem()) {
            BasicComponent(
                title = stringResource(detection.kind.labelRes()),
                summary = listOfNotNull(
                    Formatter.formatShortFileSize(context, detection.sizeBytes),
                    detection.description.takeIf { it.isNotBlank() },
                ).joinToString("\n"),
            )
        }
    }
    if (detection.kind == Kind.TEXT) {
        item(key = "text-hint") {
            Text(
                text = stringResource(R.string.maple_files_text_hint),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = mapleAnimateItem()
                    .padding(horizontal = TextInset)
                    .padding(top = MapleDimens.IconEndPadding),
            )
        }
    }
    settingsGroup(key = "views", titleRes = R.string.maple_files_views_title) {
        detection.views.forEach { view ->
            MapleArrowPreference(
                title = stringResource(view.titleRes()),
                summary = stringResource(view.summaryRes()),
                onClick = { onSelect(view) },
            )
        }
    }
}

private fun LazyListScope.archiveView(
    outcome: Outcome<List<LinuxFileInspector.ArchiveEntry>>?,
    distribution: LinuxDistribution,
    extracting: Boolean,
    extractOutcome: Outcome<String>?,
    onExtract: (LinuxFileInspector.ArchiveEntry) -> Unit,
    onOpenExtracted: (String) -> Unit,
    onRetry: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    when (outcome) {
        null -> item(key = "entries-loading") {
            MapleLoadingState(
                text = stringResource(R.string.maple_files_running, distribution.displayName()),
                modifier = mapleAnimateItem(),
            )
        }
        is Outcome.Success -> {
            val entries = outcome.value
            item(key = "entries-status") {
                Column(modifier = mapleAnimateItem().padding(horizontal = TextInset)) {
                    Text(
                        text = stringResource(R.string.maple_files_entries_count, entries.size),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                    if (outcome.truncated) {
                        Text(
                            text = stringResource(R.string.maple_files_output_truncated),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    MapleExpand(visible = extracting) {
                        Text(
                            text = stringResource(R.string.maple_files_extracting),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
                        )
                    }
                    ExtractResult(outcome = extractOutcome, onOpen = onOpenExtracted)
                }
            }
            if (entries.isEmpty()) {
                item(key = "entries-empty") {
                    ListEmptyState(title = stringResource(R.string.maple_files_entries_empty), modifier = mapleAnimateItem())
                }
            } else {
                // 大型 APK 有上千个条目：每个条目一个 Lazy 条目，滚动时只组合可见部分。
                itemsIndexed(entries, key = { index, entry -> "entry-$index-${entry.name}" }) { index, entry ->
                    val context = LocalContext.current
                    PreferenceGroupItem(
                        isFirst = index == 0,
                        isLast = index == entries.lastIndex,
                        modifier = mapleAnimateItem(),
                    ) {
                        BasicComponent(
                            title = entry.name,
                            summary = if (entry.isDirectory) {
                                entry.modified
                            } else {
                                Formatter.formatShortFileSize(context, entry.sizeBytes) + " · " + entry.modified
                            },
                            enabled = !extracting,
                            onClick = if (entry.isDirectory) null else ({ onExtract(entry) }),
                        )
                    }
                }
            }
        }
        is Outcome.MissingTool -> item(key = "entries-missing") {
            MissingToolState(outcome, distribution, onRetry, onNavigate, modifier = mapleAnimateItem())
        }
        else -> item(key = "entries-error") {
            FailureState(outcome = outcome, onRetry = onRetry, modifier = mapleAnimateItem())
        }
    }
}

private fun LazyListScope.outputView(
    outcome: Outcome<String>?,
    chunks: List<String>,
    distribution: LinuxDistribution,
    onRetry: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    when (outcome) {
        null -> item(key = "output-loading") {
            MapleLoadingState(
                text = stringResource(R.string.maple_files_running, distribution.displayName()),
                modifier = mapleAnimateItem(),
            )
        }
        is Outcome.Success -> {
            if (outcome.truncated) {
                item(key = "output-truncated") {
                    Text(
                        text = stringResource(R.string.maple_files_output_truncated),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = mapleAnimateItem()
                            .padding(horizontal = TextInset)
                            .padding(bottom = MapleDimens.IconEndPadding),
                    )
                }
            }
            if (chunks.isEmpty()) {
                item(key = "output-empty") {
                    ListEmptyState(title = stringResource(R.string.maple_files_output_empty), modifier = mapleAnimateItem())
                }
            } else {
                // 长输出按行分块成多个 Lazy 条目，滚动时只组合可见部分。
                itemsIndexed(chunks, key = { index, _ -> "output-$index" }) { _, chunk ->
                    SettingsGroupCard(modifier = mapleAnimateItem()) {
                        SelectionContainer {
                            Text(
                                text = chunk,
                                style = MiuixTheme.textStyles.footnote1.copy(fontFamily = EtaMonospace),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(MapleDimens.CardContentPadding),
                            )
                        }
                    }
                }
            }
        }
        is Outcome.MissingTool -> item(key = "output-missing") {
            MissingToolState(outcome, distribution, onRetry, onNavigate, modifier = mapleAnimateItem())
        }
        else -> item(key = "output-error") {
            FailureState(outcome = outcome, onRetry = onRetry, modifier = mapleAnimateItem())
        }
    }
}

internal fun inspectorOutputChunks(output: String): List<String> = output.trimEnd().takeIf { it.isNotEmpty() }
    ?.lineSequence()?.chunked(OUTPUT_CHUNK_LINES)?.map { it.joinToString("\n") }?.toList().orEmpty()

@Composable
private fun ExtractResult(outcome: Outcome<String>?, onOpen: (String) -> Unit) {
    when (outcome) {
        null -> Unit
        is Outcome.Success -> Column(
            modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
            verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
        ) {
            Text(
                text = stringResource(R.string.maple_files_extracted, outcome.value),
                style = MiuixTheme.textStyles.body2.copy(fontFamily = EtaMonospace),
                color = MiuixTheme.colorScheme.onSurface,
            )
            MapleInlineButton(
                text = stringResource(R.string.maple_files_open_extracted),
                onClick = { onOpen(outcome.value) },
                primary = true,
            )
        }
        else -> MapleInlineError(
            message = stringResource(R.string.maple_files_extract_failed, failureMessage(outcome)),
            modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
        )
    }
}

/** 缺工具：写出缺的命令；能装的工具组直接给安装行（真实状态来自安装 Store），装好后自动重跑。 */
@Composable
private fun MissingToolState(
    outcome: Outcome.MissingTool,
    distribution: LinuxDistribution,
    onRetry: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val store = remember(appContext) { DependencyInstallStore.get(appContext) }
    val states by store.states.collectAsStateWithLifecycle()
    val logsAvailable by store.logsAvailable.collectAsStateWithLifecycle()
    val requestExecutionNotifications = rememberExecutionNotificationRequest()
    val installScope = rememberCoroutineScope()
    var preparing by remember(distribution) { mutableStateOf(false) }
    var preparationError by remember(distribution) { mutableStateOf<String?>(null) }
    val candidates = outcome.groups.map { it.dependencyTarget() }
    val target = candidates.firstOrNull { it.availableOn(distribution) }
    val tools = outcome.tools.joinToString(", ").ifBlank { "—" }

    fun idOf(dependency: DependencyTarget) = DependencyTargetId(distribution, dependency)
    fun stateOf(dependency: DependencyTarget): DependencyInstallState =
        states[idOf(dependency).value] ?: DependencyInstallState.NotInstalled

    val targetState = target?.let(::stateOf)
    // 从“安装中”到“已安装”时重新执行当前视图。
    val wasPending = remember { mutableStateOf(false) }
    LaunchedEffect(targetState) {
        if (wasPending.value && targetState is DependencyInstallState.Installed) onRetry()
        wasPending.value = targetState?.isPending == true
    }

    fun startInstall(dependency: DependencyTarget, retry: Boolean) {
        if (preparing) return
        preparing = true
        preparationError = null
        installScope.launch {
            try {
                val backend = withContext(Dispatchers.IO) {
                    LinuxEnvironmentSettingsRepository.backend(appContext, distribution)
                }
                if (backend == LinuxExecutionBackend.PROOT) requestExecutionNotifications()
                val requirements = generateSequence(dependency) { it.requires }
                    .map { idOf(it) }.toList()
                store.refreshNow(requirements)
                val id = idOf(dependency)
                store.installWithDependencies(id, reinstall = retry || store.state(id) is DependencyInstallState.Installed)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                preparationError = failure.message ?: failure.javaClass.simpleName
            } finally {
                preparing = false
            }
        }
    }

    Column(modifier = modifier) {
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_files_missing_title),
                summary = stringResource(R.string.maple_files_missing_tools, tools, distribution.displayName()),
            )
            when {
                target != null -> DependencyInstallRow(
                    title = stringResource(target.titleRes),
                    description = stringResource(R.string.maple_files_missing_install_hint),
                    state = stateOf(target),
                    hasLog = idOf(target).value in logsAvailable,
                    enabled = !preparing,
                    onInstall = { startInstall(target, retry = false) },
                    onRetry = { startInstall(target, retry = true) },
                    onOpenLog = { onNavigate(AppRoute.InstallLog(idOf(target).value)) },
                )
                candidates.isNotEmpty() -> BasicComponent(
                    title = stringResource(candidates.first().titleRes),
                    summary = stringResource(candidates.first().unavailableReasonRes(distribution)),
                )
                else -> BasicComponent(
                    summary = stringResource(R.string.maple_files_missing_manual, tools),
                )
            }
            MapleInlineError(message = preparationError)
            if (targetState == null || targetState is DependencyInstallState.Installed) {
                MapleArrowPreference(
                    title = stringResource(R.string.maple_action_retry),
                    onClick = onRetry,
                )
            }
        }
    }
}

@Composable
private fun FailureState(outcome: Outcome<*>, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val retryable = outcome !is Outcome.NotFile && outcome !is Outcome.NotInstalled
    MapleErrorState(
        title = when (outcome) {
            is Outcome.Failed, Outcome.TimedOut -> stringResource(R.string.maple_files_error_failed_title)
            else -> null
        },
        message = failureMessage(outcome),
        actionText = if (retryable) stringResource(R.string.maple_action_retry) else null,
        onAction = if (retryable) onRetry else null,
        modifier = modifier,
    )
}

@Composable
private fun failureMessage(outcome: Outcome<*>): String = when (outcome) {
    is Outcome.Failed -> outcome.message.ifBlank { stringResource(R.string.maple_files_error_failed) }
    Outcome.TimedOut -> stringResource(R.string.maple_files_error_timeout)
    Outcome.NotFile -> stringResource(R.string.linux_files_error_not_file)
    Outcome.Unreadable -> stringResource(R.string.linux_files_error_unreadable)
    Outcome.NotInstalled -> stringResource(R.string.linux_files_not_installed)
    is Outcome.MissingTool -> stringResource(R.string.maple_files_missing_manual, outcome.tools.joinToString(", "))
    is Outcome.Success -> ""
}

private fun LinuxFileInspector.ToolGroup.dependencyTarget(): DependencyTarget = when (this) {
    LinuxFileInspector.ToolGroup.ANDROID_BUILD -> DependencyTarget.ANDROID_BUILD
    LinuxFileInspector.ToolGroup.APK_ANALYSIS -> DependencyTarget.APK_ANALYSIS
    LinuxFileInspector.ToolGroup.NATIVE_TOOLS -> DependencyTarget.NATIVE_TOOLS
}

private fun Kind.labelRes(): Int = when (this) {
    Kind.APK -> R.string.maple_files_kind_apk
    Kind.JAR -> R.string.maple_files_kind_jar
    Kind.ZIP -> R.string.maple_files_kind_zip
    Kind.DEX -> R.string.maple_files_kind_dex
    Kind.ELF -> R.string.maple_files_kind_elf
    Kind.BINARY_XML -> R.string.maple_files_kind_binary_xml
    Kind.RESOURCE_TABLE -> R.string.maple_files_kind_resource_table
    Kind.TEXT -> R.string.maple_files_kind_text
    Kind.OTHER -> R.string.maple_files_kind_other
}

private fun View.titleRes(): Int = when (this) {
    View.ENTRIES -> R.string.maple_files_view_entries
    View.MANIFEST -> R.string.maple_files_view_manifest
    View.RESOURCES -> R.string.maple_files_view_resources
    View.DEX_CLASSES -> R.string.maple_files_view_dex_classes
    View.DEX_HEADER -> R.string.maple_files_view_dex_header
    View.SIGNATURE -> R.string.maple_files_view_signature
    View.ELF -> R.string.maple_files_view_elf
    View.XML_TREE -> R.string.maple_files_view_xml_tree
    View.HEX -> R.string.maple_files_view_hex
}

private fun View.summaryRes(): Int = when (this) {
    View.ENTRIES -> R.string.maple_files_view_entries_summary
    View.MANIFEST -> R.string.maple_files_view_manifest_summary
    View.RESOURCES -> R.string.maple_files_view_resources_summary
    View.DEX_CLASSES -> R.string.maple_files_view_dex_classes_summary
    View.DEX_HEADER -> R.string.maple_files_view_dex_header_summary
    View.SIGNATURE -> R.string.maple_files_view_signature_summary
    View.ELF -> R.string.maple_files_view_elf_summary
    View.XML_TREE -> R.string.maple_files_view_xml_tree_summary
    View.HEX -> R.string.maple_files_view_hex_summary
}
