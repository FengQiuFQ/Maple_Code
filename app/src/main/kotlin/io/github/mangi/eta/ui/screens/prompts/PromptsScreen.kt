package io.github.mangi.eta.ui.screens.prompts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Description
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.R
import io.github.mangi.eta.data.library.CommunityLibraryStore
import io.github.mangi.eta.data.library.GitHubAccountState
import io.github.mangi.eta.data.library.LibraryItem
import io.github.mangi.eta.data.library.LibraryKind
import io.github.mangi.eta.data.library.LibraryLoad
import io.github.mangi.eta.data.library.LibraryReviewItem
import io.github.mangi.eta.data.library.LibraryScenario
import io.github.mangi.eta.data.library.LibrarySubmission
import io.github.mangi.eta.data.library.LibraryTask
import io.github.mangi.eta.data.library.SavedPrompt
import io.github.mangi.eta.data.library.isBusy
import io.github.mangi.eta.data.library.valueOrNull
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding
import io.github.mangi.eta.ui.markdown.LazyStaticMarkdown
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.screens.library.LibraryLazyList
import io.github.mangi.eta.ui.screens.library.LibraryReviewSheet
import io.github.mangi.eta.ui.screens.library.LibrarySubmissionSheet
import io.github.mangi.eta.ui.screens.library.LibraryTabbedPage
import io.github.mangi.eta.ui.screens.library.libraryAccountItems
import io.github.mangi.eta.ui.screens.library.libraryBrowseItems
import io.github.mangi.eta.ui.screens.library.libraryRepositoryItem
import io.github.mangi.eta.ui.screens.library.libraryReviewItems
import io.github.mangi.eta.ui.screens.library.librarySubmissionItems
import io.github.mangi.eta.ui.screens.library.libraryTaskItem
import io.github.mangi.eta.ui.screens.library.rememberCommunityLibraryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAB_SYSTEM = 0
private const val TAB_LIBRARY = 1
private const val TAB_MINE = 2

private enum class PromptViewMode { Preview, Edit }

/** 全局系统提示词的读写：读出已保存的内容，编辑草稿，保存后重新下发运行时配置。 */
@Stable
internal class SystemPromptModel(private val store: CommunityLibraryStore, private val scope: CoroutineScope) {
    /** null 表示还在读取。 */
    var saved by mutableStateOf<String?>(null)
        private set
    var draft by mutableStateOf("")
    var saving by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val dirty: Boolean get() = saved != null && draft.trim() != saved

    fun load() {
        scope.launch {
            val value = store.currentSystemPrompt()
            saved = value
            draft = value
        }
    }

    fun save(failure: String, onResult: (Boolean) -> Unit = {}) = commit(draft, failure, onResult)

    /** 把 [body] 设为全局系统提示词；成功后草稿与已保存内容同步。 */
    fun commit(body: String, failure: String, onResult: (Boolean) -> Unit = {}) {
        if (saving) return
        saving = true
        scope.launch {
            val committed = store.applySystemPrompt(body)
            if (committed) {
                saved = body.trim()
                draft = body.trim()
                error = null
            } else {
                error = failure
            }
            saving = false
            onResult(committed)
        }
    }
}

/**
 * 提示词页：
 * - 系统提示词：对所有模型服务商生效的全局提示词，预览与编辑同记忆页；
 * - 提示词库：从 GitHub 仓库下载带名称、场景与说明的预设提示词；
 * - 我的：本地保存的提示词、GitHub 账号、投稿状态，以及维护者的待审核队列。
 */
@Composable
internal fun PromptsScreen(onBack: () -> Unit) {
    val store = rememberCommunityLibraryStore()
    val state by store.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val systemPrompt = remember(store) { SystemPromptModel(store, scope) }
    LaunchedEffect(systemPrompt) { systemPrompt.load() }
    LaunchedEffect(store) { store.refreshIndex(LibraryKind.Prompts, force = false) }

    var tab by rememberSaveable { mutableStateOf(TAB_SYSTEM) }
    val listStates = listOf(rememberLazyListState(), rememberLazyListState(), rememberLazyListState())
    var query by rememberSaveable { mutableStateOf("") }
    var scenario by rememberSaveable { mutableStateOf<LibraryScenario?>(null) }

    LifecycleResumeEffect(store, tab) {
        if (tab == TAB_LIBRARY) store.refreshIndex(LibraryKind.Prompts)
        onPauseOrDispose { }
    }

    var detailItem by remember { mutableStateOf<LibraryItem?>(null) }
    var retainedDetail by remember { mutableStateOf<LibraryItem?>(null) }
    if (detailItem != null) retainedDetail = detailItem
    var editorTarget by remember { mutableStateOf<PromptEditorTarget?>(null) }
    var retainedEditor by remember { mutableStateOf<PromptEditorTarget?>(null) }
    if (editorTarget != null) retainedEditor = editorTarget
    var submission by remember { mutableStateOf<LibrarySubmission?>(null) }
    var retainedSubmission by remember { mutableStateOf<LibrarySubmission?>(null) }
    if (submission != null) retainedSubmission = submission
    var reviewItem by remember { mutableStateOf<LibraryReviewItem?>(null) }
    var retainedReview by remember { mutableStateOf<LibraryReviewItem?>(null) }
    if (reviewItem != null) retainedReview = reviewItem
    var deleteTarget by remember { mutableStateOf<LibraryItem?>(null) }
    var retainedDelete by remember { mutableStateOf<LibraryItem?>(null) }
    if (deleteTarget != null) retainedDelete = deleteTarget
    var notice by remember { mutableStateOf<String?>(null) }
    var retainedNotice by remember { mutableStateOf<String?>(null) }
    if (notice != null) retainedNotice = notice
    var pendingApply by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(tab, state.account) {
        if (tab == TAB_MINE && state.account is GitHubAccountState.SignedIn) {
            store.refreshSubmissions(LibraryKind.Prompts)
            store.refreshReviewQueue(LibraryKind.Prompts)
        }
    }
    val applyFailed = stringResource(R.string.settings_write_failed)
    val commitPrompt: (String) -> Unit = { body ->
        systemPrompt.commit(body, applyFailed) { ok -> if (ok) haptics.confirm() else haptics.reject() }
    }
    // 已有不同的系统提示词时先确认替换；替换前可以先把现在的内容存到“我的”。
    val applyPrompt: (String) -> Unit = { body ->
        val current = systemPrompt.saved
        if (current.isNullOrBlank() || current == body.trim()) commitPrompt(body) else pendingApply = body
    }
    val savedList = state.savedPrompts.valueOrNull.orEmpty()
    val promptsState = state.prompts
    val login = state.login?.lowercase()
    val myPublished = promptsState.index.valueOrNull?.items.orEmpty().filter { login != null && it.author == login }

    LibraryTabbedPage(
        title = stringResource(R.string.maple_prompts_title),
        tabs = listOf(
            stringResource(R.string.maple_prompts_tab_system),
            stringResource(R.string.maple_prompts_tab_library),
            stringResource(R.string.maple_prompts_tab_mine),
        ),
        selectedTab = tab,
        onSelectTab = { tab = it },
        onBack = onBack,
        listStates = listStates,
        overlay = {
            PromptDetailSheet(
                item = detailItem ?: retainedDetail,
                show = detailItem != null,
                store = store,
                login = login,
                savedPrompts = savedList,
                systemPrompt = systemPrompt,
                onApply = applyPrompt,
                onSave = { item, body ->
                    store.savePrompt(
                        SavedPrompt(
                            id = store.newSavedPromptId(),
                            name = item.name,
                            scenario = item.scenario,
                            description = item.description,
                            tags = item.tags,
                            language = item.language,
                            body = body,
                            sourceId = item.id,
                            sourceSha = item.sha256,
                        ),
                    )
                    haptics.confirm()
                },
                onUpdate = { item, body ->
                    detailItem = null
                    editorTarget = PromptEditorTarget.UpdatePublished(item, body)
                },
                onDelete = { item ->
                    detailItem = null
                    deleteTarget = item
                },
                onDismiss = { detailItem = null },
                onDismissFinished = { if (detailItem == null) retainedDetail = null },
            )
            PromptEditorSheet(
                target = editorTarget ?: retainedEditor,
                show = editorTarget != null,
                store = store,
                account = state.account,
                busy = promptsState.task is LibraryTask.Running,
                systemPrompt = systemPrompt,
                onApply = applyPrompt,
                onDismiss = { editorTarget = null },
                onDismissFinished = { if (editorTarget == null) retainedEditor = null },
                onSubmitted = {
                    editorTarget = null
                    tab = TAB_MINE
                },
            )
            LibrarySubmissionSheet(
                kind = LibraryKind.Prompts,
                submission = submission ?: retainedSubmission,
                show = submission != null,
                store = store,
                onResubmit = { detail ->
                    submission = null
                    scope.launch {
                        store.loadSubmittedPrompt(detail).fold(
                            onSuccess = { (slug, draft) -> editorTarget = PromptEditorTarget.Resubmit(slug, draft, detail) },
                            onFailure = { notice = it.message },
                        )
                    }
                },
                onDismiss = { submission = null },
                onDismissFinished = { if (submission == null) retainedSubmission = null },
            )
            LibraryReviewSheet(
                kind = LibraryKind.Prompts,
                item = reviewItem ?: retainedReview,
                show = reviewItem != null,
                busy = promptsState.task is LibraryTask.Running,
                store = store,
                onDismiss = { reviewItem = null },
                onDismissFinished = { if (reviewItem == null) retainedReview = null },
            )
            val activeDelete = deleteTarget ?: retainedDelete
            GlassDialog(
                show = deleteTarget != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_prompts_delete_published),
                summary = activeDelete?.let { stringResource(R.string.maple_prompts_delete_published_summary, it.name) },
                onDismissRequest = { deleteTarget = null },
                onDismissFinished = { if (deleteTarget == null) retainedDelete = null },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_library_delete),
                    destructive = true,
                    confirmEnabled = promptsState.task !is LibraryTask.Running,
                    onCancel = { deleteTarget = null },
                    onConfirm = {
                        deleteTarget?.let { store.deletePublished(LibraryKind.Prompts, it) }
                        deleteTarget = null
                        tab = TAB_MINE
                    },
                )
            }
            GlassDialog(
                show = pendingApply != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_prompts_replace_title),
                summary = stringResource(R.string.maple_prompts_replace_summary, systemPrompt.saved?.length ?: 0),
                onDismissRequest = { pendingApply = null },
            ) {
                Column {
                    GlassDialogButton(
                        onClick = {
                            val body = pendingApply ?: return@GlassDialogButton
                            haptics.click()
                            systemPrompt.saved?.takeIf { it.isNotBlank() }?.let { current ->
                                store.savePrompt(SavedPrompt(id = store.newSavedPromptId(), name = promptTitleOf(current), body = current))
                            }
                            pendingApply = null
                            commitPrompt(body)
                        },
                        role = GlassDialogButtonRole.Normal,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(text = stringResource(R.string.maple_prompts_replace_keep_copy), style = MiuixTheme.textStyles.button)
                    }
                    DialogActions(
                        confirmText = stringResource(R.string.maple_prompts_replace_confirm),
                        confirmEnabled = pendingApply != null,
                        onCancel = { pendingApply = null },
                        onConfirm = {
                            val body = pendingApply ?: return@DialogActions
                            pendingApply = null
                            commitPrompt(body)
                        },
                        modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
                    )
                }
            }
            GlassDialog(
                show = notice != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_library_failed_load_submission),
                summary = notice ?: retainedNotice,
                onDismissRequest = { notice = null },
                onDismissFinished = { if (notice == null) retainedNotice = null },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_library_dismiss),
                    onCancel = { notice = null },
                    onConfirm = { notice = null },
                )
            }
        },
    ) { selected, contentPadding, scrollBehavior, sidePadding ->
        when (selected) {
            TAB_SYSTEM -> SystemPromptTab(
                model = systemPrompt,
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                sidePadding = sidePadding,
                onSaveToMine = { body ->
                    store.savePrompt(SavedPrompt(id = store.newSavedPromptId(), name = promptTitleOf(body), body = body))
                    haptics.confirm()
                    tab = TAB_MINE
                },
            )
            TAB_LIBRARY -> LibraryLazyList(
                state = listStates[TAB_LIBRARY],
                contentPadding = contentPadding,
                scrollBehavior = scrollBehavior,
                sidePadding = sidePadding,
                refreshing = promptsState.index.isBusy(),
                onRefresh = { store.refreshIndex(LibraryKind.Prompts) },
            ) {
                libraryTaskItem(LibraryKind.Prompts, promptsState.task) { store.clearTask(LibraryKind.Prompts) }
                libraryBrowseItems(
                    kind = LibraryKind.Prompts,
                    state = promptsState,
                    query = query,
                    onQueryChange = { query = it },
                    scenario = scenario,
                    onScenarioChange = { scenario = it },
                    onRetry = { store.refreshIndex(LibraryKind.Prompts) },
                    onOpen = { detailItem = it },
                )
            }
            else -> LibraryLazyList(listStates[TAB_MINE], contentPadding, scrollBehavior, sidePadding) {
                libraryTaskItem(LibraryKind.Prompts, promptsState.task) { store.clearTask(LibraryKind.Prompts) }
                item(key = "saved_title") {
                    SmallTitle(text = stringResource(R.string.maple_prompts_saved_title), modifier = mapleAnimateItem())
                }
                item(key = "saved_new") {
                    SettingsGroupCard(modifier = mapleAnimateItem()) {
                        MapleActionRow(
                            text = stringResource(R.string.maple_prompts_new),
                            summary = stringResource(R.string.maple_prompts_new_summary),
                            icon = Icons.Rounded.Add,
                            primary = true,
                            onClick = { editorTarget = PromptEditorTarget.New },
                        )
                    }
                }
                when (val saved = state.savedPrompts) {
                    LibraryLoad.Idle, LibraryLoad.Loading -> item(key = "saved_loading") {
                        MapleLoadingState(text = stringResource(R.string.maple_library_loading), modifier = mapleAnimateItem())
                    }
                    is LibraryLoad.Failed -> item(key = "saved_failed") {
                        MapleErrorState(
                            message = saved.reason,
                            actionText = stringResource(R.string.maple_library_retry),
                            onAction = store::reloadSavedPrompts,
                            modifier = mapleAnimateItem(),
                        )
                    }
                    is LibraryLoad.Ready -> {
                        if (saved.error != null) {
                            item(key = "saved_error") {
                                MapleInlineError(
                                    message = saved.error,
                                    modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal).padding(bottom = MapleDimens.GroupSpacing),
                                )
                            }
                        }
                        if (saved.value.isEmpty()) {
                            item(key = "saved_empty") {
                                ListEmptyState(
                                    title = stringResource(R.string.maple_prompts_saved_empty),
                                    summary = stringResource(R.string.maple_prompts_saved_empty_summary),
                                    modifier = mapleAnimateItem(),
                                )
                            }
                        }
                        itemsIndexed(saved.value, key = { _, prompt -> "saved_${prompt.id}" }) { position, prompt ->
                            PreferenceGroupItem(
                                isFirst = position == 0,
                                isLast = position == saved.value.lastIndex,
                                modifier = mapleAnimateItem(),
                            ) {
                                val active = systemPrompt.saved != null && systemPrompt.saved == prompt.body.trim()
                                MapleArrowPreference(
                                    title = prompt.name.ifBlank { stringResource(R.string.maple_prompts_untitled) },
                                    summary = prompt.description.ifBlank { prompt.body.lineSequence().firstOrNull().orEmpty() },
                                    onClick = { editorTarget = PromptEditorTarget.Saved(prompt) },
                                    endActions = {
                                        StatusText(
                                            text = if (active) {
                                                stringResource(R.string.maple_prompts_in_use)
                                            } else {
                                                stringResource(LibraryScenario.fromKey(prompt.scenario).labelRes)
                                            },
                                            tone = if (active) MapleTone.Positive else MapleTone.Neutral,
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
                libraryAccountItems(store, state.account)
                if (state.account is GitHubAccountState.SignedIn) {
                    librarySubmissionItems(
                        kind = LibraryKind.Prompts,
                        state = promptsState,
                        onRetry = { store.refreshSubmissions(LibraryKind.Prompts) },
                        onOpen = { submission = it },
                    )
                    if (myPublished.isNotEmpty()) {
                        item(key = "published_title") {
                            SmallTitle(text = stringResource(R.string.maple_library_published_title), modifier = mapleAnimateItem())
                        }
                        itemsIndexed(myPublished, key = { _, entry -> "published_${entry.id}" }) { position, entry ->
                            PreferenceGroupItem(
                                isFirst = position == 0,
                                isLast = position == myPublished.lastIndex,
                                modifier = mapleAnimateItem(),
                            ) {
                                MapleArrowPreference(
                                    title = entry.name,
                                    summary = entry.description,
                                    onClick = { detailItem = entry },
                                    endActions = { StatusText(text = stringResource(entry.scenarioKind.labelRes)) },
                                )
                            }
                        }
                    }
                    libraryReviewItems(
                        kind = LibraryKind.Prompts,
                        state = promptsState,
                        onRetry = { store.refreshReviewQueue(LibraryKind.Prompts) },
                        onOpen = { reviewItem = it },
                    )
                }
                libraryRepositoryItem(LibraryKind.Prompts)
            }
        }
    }
}

// ---------------------------------------------------------------------- 系统提示词

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemPromptTab(
    model: SystemPromptModel,
    contentPadding: PaddingValues,
    scrollBehavior: top.yukonga.miuix.kmp.basic.ScrollBehavior,
    sidePadding: androidx.compose.ui.unit.Dp,
    onSaveToMine: (String) -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val saved = model.saved
    var mode by rememberSaveable { mutableStateOf<PromptViewMode?>(null) }
    LaunchedEffect(saved) {
        if (saved != null && mode == null) mode = if (saved.isBlank()) PromptViewMode.Edit else PromptViewMode.Preview
    }
    val currentMode = mode ?: PromptViewMode.Preview
    val imeVisible = WindowInsets.isImeVisible
    val failure = stringResource(R.string.settings_write_failed)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .horizontalCutoutPadding()
            .padding(top = contentPadding.calculateTopPadding() + MapleDimens.PageTopSpacing)
            .padding(horizontal = sidePadding)
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        MapleExpand(visible = !imeVisible) {
            Text(
                text = stringResource(R.string.maple_prompts_system_hint),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + 4.dp).padding(bottom = 10.dp),
            )
        }
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = MapleDimens.PageHorizontal),
            insideMargin = PaddingValues(0.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Description,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.maple_settings_system_prompt),
                        style = MiuixTheme.textStyles.body2,
                        fontWeight = FontWeight.Medium,
                        color = MiuixTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.maple_prompts_chars, model.draft.trim().length),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
                PreviewEditSwitch(mode = currentMode, enabled = saved != null, onModeChange = { mode = it })
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                if (saved == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                    }
                } else {
                    MapleCrossfade(state = currentMode) { current ->
                        when (current) {
                            PromptViewMode.Preview -> PromptPreview(
                                content = model.draft,
                                onStartEditing = {
                                    haptics.click()
                                    mode = PromptViewMode.Edit
                                },
                            )
                            PromptViewMode.Edit -> PromptBodyEditor(
                                value = model.draft,
                                enabled = !model.saving,
                                onValueChange = { model.draft = it },
                            )
                        }
                    }
                }
            }
        }
        MapleInlineError(message = model.error, modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal + 4.dp).padding(top = 8.dp))
        MapleExpand(visible = model.dirty || model.saving) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.PageHorizontal).padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).background(MiuixTheme.colorScheme.primary, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.memory_unsaved_changes),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        maxLines = 2,
                    )
                }
                MapleInlineButton(
                    text = stringResource(R.string.memory_discard),
                    enabled = !model.saving,
                    onClick = { model.draft = saved.orEmpty() },
                )
                MapleInlineButton(
                    text = stringResource(if (model.saving) R.string.memory_saving else R.string.memory_save),
                    enabled = !model.saving,
                    primary = true,
                    onClick = { model.save(failure) { ok -> if (ok) haptics.confirm() else haptics.reject() } },
                )
            }
        }
        MapleExpand(visible = !model.dirty && !model.saving && !saved.isNullOrBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.PageHorizontal).padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.maple_prompts_system_active),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.weight(1f),
                )
                MapleInlineButton(
                    text = stringResource(R.string.maple_prompts_save_to_mine),
                    onClick = { onSaveToMine(saved.orEmpty()) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun PromptPreview(content: String, onStartEditing: () -> Unit) {
    if (content.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(onClick = onStartEditing)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.maple_settings_system_prompt_unset),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.maple_prompts_system_empty_summary),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        return
    }
    LazyStaticMarkdown(
        content = content,
        tone = MarkdownTone.Answer,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        overscrollEffect = null,
    )
}

@Composable
internal fun PromptBodyEditor(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxSize(),
    scrollable: Boolean = true,
) {
    val colors = MiuixTheme.colorScheme
    val focusRequester = remember { FocusRequester() }
    val textStyle = MiuixTheme.textStyles.body2.copy(lineHeight = 22.sp)
    Box(
        modifier = modifier
            .clickable(interactionSource = null, indication = null) { focusRequester.requestFocus() }
            .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        if (value.isEmpty()) {
            Text(
                text = stringResource(R.string.maple_settings_system_prompt_hint),
                style = textStyle,
                color = colors.onSurfaceVariantSummary,
            )
        }
        BasicTextField(
            state = rememberDraftTextFieldState(value, onValueChange),
            enabled = enabled,
            textStyle = textStyle.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
    }
}

@Composable
private fun PreviewEditSwitch(mode: PromptViewMode, enabled: Boolean, onModeChange: (PromptViewMode) -> Unit) {
    val backdrop = rememberLayerBackdrop()
    val colors = MiuixTheme.colorScheme
    val previewLabel = stringResource(R.string.memory_mode_preview)
    val editLabel = stringResource(R.string.memory_mode_edit)
    val tabs = remember(previewLabel, editLabel) { listOf(previewLabel, editLabel) }
    val haptics = rememberMapleHaptics()
    GlassSegmentedTabRow(
        tabs = tabs,
        selectedIndex = mode.ordinal,
        onSelect = { index ->
            if (enabled) {
                if (index != mode.ordinal) haptics.step()
                onModeChange(PromptViewMode.entries[index])
            }
        },
        backdrop = backdrop,
        modifier = Modifier.width(156.dp),
        surfaceAlpha = 0f,
        shadow = null,
        height = 34.dp,
        trackColor = colors.surfaceContainerHigh,
        indicatorColor = colors.surface,
        selectedContentColor = colors.onSurface,
        contentColor = colors.onSurfaceVariantSummary,
    )
}

/** 没有名称时用正文第一行（去掉 Markdown 标题符号）作名称。 */
internal fun promptTitleOf(body: String): String =
    body.lineSequence().map { it.trim().trimStart('#', ' ') }.firstOrNull { it.isNotBlank() }?.take(40).orEmpty()
