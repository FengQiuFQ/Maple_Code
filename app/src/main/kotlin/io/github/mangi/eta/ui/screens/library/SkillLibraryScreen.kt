package io.github.mangi.eta.ui.screens.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.skill.SkillIndexEntry
import io.github.mangi.eta.data.library.CommunityLibraryStore
import io.github.mangi.eta.data.library.GitHubAccountState
import io.github.mangi.eta.data.library.LibraryAction
import io.github.mangi.eta.data.library.LibraryItem
import io.github.mangi.eta.data.library.LibraryKind
import io.github.mangi.eta.data.library.LibraryReviewItem
import io.github.mangi.eta.data.library.LibraryScenario
import io.github.mangi.eta.data.library.LibrarySubmission
import io.github.mangi.eta.data.library.LibrarySubmissionDetail
import io.github.mangi.eta.data.library.LibraryTask
import io.github.mangi.eta.data.library.PromptDocument
import io.github.mangi.eta.data.library.SkillDocument
import io.github.mangi.eta.data.library.splitTags
import io.github.mangi.eta.data.library.valueOrNull
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.model.AgentSkillsAction
import io.github.mangi.eta.ui.model.AgentSkillsUiState
import io.github.mangi.eta.ui.screens.skills.SkillInstallDialogs
import java.io.File
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val TAB_BROWSE = 0
private const val TAB_MINE = 1

/** 上传面板打开的对象：新投稿，或把退回修改的投稿重新提交到原来的合并请求。 */
private data class SkillUploadTarget(val existing: LibrarySubmissionDetail? = null, val presetName: String? = null)

/**
 * Skill 库：
 * - 浏览：从 GitHub 仓库下载 Skill，安装走 Skills 页同一条 ZIP 安装与同名替换确认；
 * - 我的：上传本地安装的 Skill、GitHub 账号、投稿状态、自己发布的 Skill 与维护者的待审核队列。
 */
@Composable
internal fun SkillLibraryScreen(
    skillsState: AgentSkillsUiState,
    onInstallArchive: (File) -> Unit,
    onSkillsAction: (AgentSkillsAction) -> Unit,
    onBack: () -> Unit,
) {
    val store = rememberCommunityLibraryStore()
    val state by store.state.collectAsStateWithLifecycle()
    LaunchedEffect(store) { store.refreshIndex(LibraryKind.Skills, force = false) }

    var tab by rememberSaveable { mutableStateOf(TAB_BROWSE) }
    val listStates = listOf(rememberLazyListState(), rememberLazyListState())
    var query by rememberSaveable { mutableStateOf("") }
    var scenario by rememberSaveable { mutableStateOf<LibraryScenario?>(null) }

    var detailItem by remember { mutableStateOf<LibraryItem?>(null) }
    var retainedDetail by remember { mutableStateOf<LibraryItem?>(null) }
    if (detailItem != null) retainedDetail = detailItem
    var uploadTarget by remember { mutableStateOf<SkillUploadTarget?>(null) }
    var retainedUpload by remember { mutableStateOf<SkillUploadTarget?>(null) }
    if (uploadTarget != null) retainedUpload = uploadTarget
    var submission by remember { mutableStateOf<LibrarySubmission?>(null) }
    var retainedSubmission by remember { mutableStateOf<LibrarySubmission?>(null) }
    if (submission != null) retainedSubmission = submission
    var reviewItem by remember { mutableStateOf<LibraryReviewItem?>(null) }
    var retainedReview by remember { mutableStateOf<LibraryReviewItem?>(null) }
    if (reviewItem != null) retainedReview = reviewItem
    var deleteTarget by remember { mutableStateOf<LibraryItem?>(null) }
    var retainedDelete by remember { mutableStateOf<LibraryItem?>(null) }
    if (deleteTarget != null) retainedDelete = deleteTarget

    LaunchedEffect(tab, state.account) {
        if (tab == TAB_MINE && state.account is GitHubAccountState.SignedIn) {
            store.refreshSubmissions(LibraryKind.Skills)
            store.refreshReviewQueue(LibraryKind.Skills)
        }
    }
    val skillsLibrary = state.skills
    val busy = skillsLibrary.task is LibraryTask.Running
    val installing = busy && (skillsLibrary.task as? LibraryTask.Running)?.action == LibraryAction.Install
    val installBlocked = busy || skillsState.isImporting || skillsState.busySkillId != null
    val login = state.login?.lowercase()
    val myPublished = skillsLibrary.index.valueOrNull?.items.orEmpty().filter { login != null && it.author == login }
    val installedLabel = stringResource(R.string.maple_library_skill_installed)
    val isInstalled: (LibraryItem) -> Boolean = { item ->
        val name = item.skill ?: item.slug
        skillsState.skills.any { it.installed && (it.id == name || it.name == name) }
    }

    LibraryTabbedPage(
        title = stringResource(R.string.maple_library_skill_title),
        tabs = listOf(stringResource(R.string.maple_library_skill_tab_browse), stringResource(R.string.maple_library_skill_tab_mine)),
        selectedTab = tab,
        onSelectTab = { tab = it },
        onBack = onBack,
        listStates = listStates,
        overlay = {
            SkillDetailSheet(
                item = detailItem ?: retainedDetail,
                show = detailItem != null,
                store = store,
                login = login,
                installed = (detailItem ?: retainedDetail)?.let(isInstalled) == true,
                installEnabled = !installBlocked,
                onInstall = { item ->
                    detailItem = null
                    tab = TAB_BROWSE
                    store.installSkill(item, onInstallArchive)
                },
                onUpdate = { item ->
                    detailItem = null
                    tab = TAB_MINE
                    uploadTarget = SkillUploadTarget(presetName = item.skill ?: item.slug)
                },
                onDelete = { item ->
                    detailItem = null
                    deleteTarget = item
                },
                onDismiss = { detailItem = null },
                onDismissFinished = { if (detailItem == null) retainedDetail = null },
            )
            SkillUploadSheet(
                target = uploadTarget ?: retainedUpload,
                show = uploadTarget != null,
                store = store,
                account = state.account,
                busy = busy,
                onDismiss = { uploadTarget = null },
                onDismissFinished = { if (uploadTarget == null) retainedUpload = null },
                onSubmitted = {
                    uploadTarget = null
                    tab = TAB_MINE
                },
            )
            LibrarySubmissionSheet(
                kind = LibraryKind.Skills,
                submission = submission ?: retainedSubmission,
                show = submission != null,
                store = store,
                onResubmit = { detail ->
                    submission = null
                    val prefix = "${LibraryKind.Skills.itemsDir}/${login.orEmpty()}/"
                    val preset = detail.paths.firstOrNull { it.startsWith(prefix) }
                        ?.removePrefix(prefix)
                        ?.substringBefore('/')
                    uploadTarget = SkillUploadTarget(existing = detail, presetName = preset)
                },
                onDismiss = { submission = null },
                onDismissFinished = { if (submission == null) retainedSubmission = null },
            )
            LibraryReviewSheet(
                kind = LibraryKind.Skills,
                item = reviewItem ?: retainedReview,
                show = reviewItem != null,
                busy = busy,
                store = store,
                onDismiss = { reviewItem = null },
                onDismissFinished = { if (reviewItem == null) retainedReview = null },
            )
            val activeDelete = deleteTarget ?: retainedDelete
            GlassDialog(
                show = deleteTarget != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = stringResource(R.string.maple_library_skill_delete_published),
                summary = activeDelete?.let { stringResource(R.string.maple_library_skill_delete_published_summary, it.name) },
                onDismissRequest = { deleteTarget = null },
                onDismissFinished = { if (deleteTarget == null) retainedDelete = null },
            ) {
                DialogActions(
                    confirmText = stringResource(R.string.maple_library_delete),
                    destructive = true,
                    confirmEnabled = !busy,
                    onCancel = { deleteTarget = null },
                    onConfirm = {
                        deleteTarget?.let { store.deletePublished(LibraryKind.Skills, it) }
                        deleteTarget = null
                        tab = TAB_MINE
                    },
                )
            }
            // 安装结果与同名替换确认和 Skills 页是同一套状态与弹窗。
            SkillInstallDialogs(state = skillsState, onAction = onSkillsAction)
        },
    ) { selected, contentPadding, scrollBehavior, sidePadding ->
        when (selected) {
            TAB_BROWSE -> LibraryLazyList(listStates[TAB_BROWSE], contentPadding, scrollBehavior, sidePadding) {
                libraryTaskItem(LibraryKind.Skills, skillsLibrary.task) { store.clearTask(LibraryKind.Skills) }
                if (skillsState.isImporting && !installing) {
                    item(key = "skill_importing") {
                        SettingsGroupCard(modifier = mapleAnimateItem()) {
                            MapleLoadingState(text = stringResource(R.string.skills_installing_package))
                        }
                    }
                }
                libraryBrowseItems(
                    kind = LibraryKind.Skills,
                    state = skillsLibrary,
                    query = query,
                    onQueryChange = { query = it },
                    scenario = scenario,
                    onScenarioChange = { scenario = it },
                    onRetry = { store.refreshIndex(LibraryKind.Skills) },
                    onOpen = { detailItem = it },
                    trailing = { item -> if (isInstalled(item)) installedLabel to MapleTone.Positive else null },
                )
            }
            else -> LibraryLazyList(listStates[TAB_MINE], contentPadding, scrollBehavior, sidePadding) {
                libraryTaskItem(LibraryKind.Skills, skillsLibrary.task) { store.clearTask(LibraryKind.Skills) }
                item(key = "skill_upload_title") {
                    SmallTitle(text = stringResource(R.string.maple_library_skill_upload_title), modifier = mapleAnimateItem())
                }
                item(key = "skill_upload") {
                    SettingsGroupCard(modifier = mapleAnimateItem()) {
                        MapleActionRow(
                            text = stringResource(R.string.maple_library_skill_upload),
                            summary = stringResource(
                                if (state.account is GitHubAccountState.SignedIn) {
                                    R.string.maple_library_skill_upload_summary
                                } else {
                                    R.string.maple_library_submit_needs_account
                                },
                            ),
                            icon = Icons.Rounded.CloudUpload,
                            primary = true,
                            enabled = state.account is GitHubAccountState.SignedIn && !busy,
                            onClick = { uploadTarget = SkillUploadTarget() },
                        )
                    }
                }
                libraryAccountItems(store, state.account)
                if (state.account is GitHubAccountState.SignedIn) {
                    librarySubmissionItems(
                        kind = LibraryKind.Skills,
                        state = skillsLibrary,
                        onRetry = { store.refreshSubmissions(LibraryKind.Skills) },
                        onOpen = { submission = it },
                    )
                    if (myPublished.isNotEmpty()) {
                        item(key = "skill_published_title") {
                            SmallTitle(text = stringResource(R.string.maple_library_published_title), modifier = mapleAnimateItem())
                        }
                        itemsIndexed(myPublished, key = { _, entry -> "skill_published_${entry.id}" }) { position, entry ->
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
                        kind = LibraryKind.Skills,
                        state = skillsLibrary,
                        onRetry = { store.refreshReviewQueue(LibraryKind.Skills) },
                        onOpen = { reviewItem = it },
                    )
                }
                libraryRepositoryItem(LibraryKind.Skills)
            }
        }
    }
}

// ---------------------------------------------------------------------- 详情

@Composable
private fun SkillDetailSheet(
    item: LibraryItem?,
    show: Boolean,
    store: CommunityLibraryStore,
    login: String?,
    installed: Boolean,
    installEnabled: Boolean,
    onInstall: (LibraryItem) -> Unit,
    onUpdate: (LibraryItem) -> Unit,
    onDelete: (LibraryItem) -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val context = LocalContext.current
    val (markdown, retry) = rememberSheetLoad(item?.let { it.id to it.updatedAt }) {
        if (item == null) Result.failure<String>(IllegalStateException()) else store.loadSkillMarkdown(item)
    }
    LibrarySheet(show = show, title = item?.name, onDismiss = onDismiss, onDismissFinished = onDismissFinished) {
        if (item == null) return@LibrarySheet
        SettingsGroupCard {
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(top = 14.dp, bottom = 4.dp),
                )
            }
            BasicComponent(
                title = stringResource(R.string.maple_library_field_skill_name),
                endActions = { StatusText(text = item.skill ?: item.slug) },
            )
            BasicComponent(
                title = stringResource(R.string.maple_library_field_scenario),
                endActions = { StatusText(text = stringResource(item.scenarioKind.labelRes)) },
            )
            BasicComponent(
                title = stringResource(R.string.maple_library_field_author),
                endActions = {
                    StatusText(text = if (item.isOfficial) stringResource(R.string.maple_library_author_official) else item.author)
                },
            )
            if (item.tags.isNotEmpty()) {
                BasicComponent(
                    title = stringResource(R.string.maple_library_field_tags),
                    endActions = { StatusText(text = item.tags.joinToString(" · ")) },
                )
            }
            BasicComponent(
                title = stringResource(R.string.maple_library_field_files),
                endActions = {
                    StatusText(
                        text = stringResource(R.string.maple_library_skill_files_size, item.files.size, formatSize(item.size ?: item.files.sumOf { it.size })),
                    )
                },
            )
        }
        SettingsGroupCard {
            MapleActionRow(
                text = stringResource(if (installed) R.string.maple_library_skill_reinstall else R.string.maple_library_skill_install),
                summary = stringResource(
                    if (installed) R.string.maple_library_skill_reinstall_summary else R.string.maple_library_skill_install_summary,
                ),
                icon = Icons.Rounded.Download,
                primary = !installed,
                enabled = installEnabled,
                onClick = { onInstall(item) },
            )
            if (login != null && item.author == login) {
                MapleActionRow(
                    text = stringResource(R.string.maple_library_skill_update_published),
                    summary = stringResource(R.string.maple_library_skill_update_published_summary),
                    icon = Icons.Rounded.CloudUpload,
                    onClick = { onUpdate(item) },
                )
                MapleActionRow(
                    text = stringResource(R.string.maple_library_skill_delete_published),
                    icon = Icons.Rounded.DeleteForever,
                    destructive = true,
                    onClick = { onDelete(item) },
                )
            }
        }
        SmallTitle(text = SkillDocument.FILE_NAME)
        MapleCrossfade(state = markdown) { current ->
            Column {
                when (current) {
                    SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
                    is SheetLoad.Failed -> MapleErrorState(
                        message = current.reason,
                        actionText = stringResource(R.string.maple_library_retry),
                        onAction = retry,
                    )
                    is SheetLoad.Ready -> LibraryCodeBlock(text = current.value)
                }
            }
        }
        if (item.files.size > 1) {
            SmallTitle(text = stringResource(R.string.maple_library_field_files))
            SettingsGroupCard {
                item.files.forEach { file ->
                    BasicComponent(title = file.path, endActions = { StatusText(text = formatSize(file.size)) })
                }
            }
        }
        SettingsGroupCard {
            MapleActionRow(
                text = stringResource(R.string.maple_library_open_on_github),
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, "${LibraryKind.Skills.webUrl}/tree/main/${item.path}") },
            )
        }
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

// ---------------------------------------------------------------------- 上传

/**
 * 上传本地安装的 Skill：先选一个，再补名称、场景与标签（写进上传副本的 SKILL.md metadata）。
 * 重新提交时按投稿里的目录名预选同名 Skill。
 */
@Composable
private fun SkillUploadSheet(
    target: SkillUploadTarget?,
    show: Boolean,
    store: CommunityLibraryStore,
    account: GitHubAccountState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
    onSubmitted: () -> Unit,
) {
    // 每次打开重新列出本地 Skill；关闭动画期间 target 保持不变，不会重复读取。
    val (skills, retry) = rememberSheetLoad(target) { store.uploadableSkills() }
    var selected by remember(target) { mutableStateOf<SkillIndexEntry?>(null) }
    val available = (skills as? SheetLoad.Ready)?.value
    LaunchedEffect(available, target?.presetName) {
        val preset = target?.presetName ?: return@LaunchedEffect
        if (selected == null) selected = available?.firstOrNull { it.name == preset }
    }
    val title = when {
        target?.existing != null -> stringResource(R.string.maple_library_resubmit)
        else -> stringResource(R.string.maple_library_skill_upload)
    }
    LibrarySheet(show = show, title = title, onDismiss = onDismiss, onDismissFinished = onDismissFinished) {
        if (target == null) return@LibrarySheet
        MapleCrossfade(state = selected) { chosen ->
            Column {
                if (chosen == null) {
                    SkillPicker(skills = skills, onRetry = retry, onPick = { selected = it })
                } else {
                    SkillUploadForm(
                        entry = chosen,
                        target = target,
                        store = store,
                        account = account,
                        busy = busy,
                        onChangeSkill = { selected = null },
                        onSubmitted = onSubmitted,
                    )
                }
            }
        }
    }
}

@Composable
private fun SkillPicker(skills: SheetLoad<List<SkillIndexEntry>>, onRetry: () -> Unit, onPick: (SkillIndexEntry) -> Unit) {
    when (skills) {
        SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
        is SheetLoad.Failed -> MapleErrorState(
            message = skills.reason,
            actionText = stringResource(R.string.maple_library_retry),
            onAction = onRetry,
        )
        is SheetLoad.Ready -> {
            if (skills.value.isEmpty()) {
                ListEmptyState(
                    title = stringResource(R.string.maple_library_skill_upload_none),
                    summary = stringResource(R.string.maple_library_skill_upload_none_summary),
                    icon = Icons.Rounded.Extension,
                )
            } else {
                SmallTitle(text = stringResource(R.string.maple_library_skill_upload_pick))
                SettingsGroupCard {
                    skills.value.forEach { entry ->
                        MapleArrowPreference(
                            title = entry.name,
                            summary = entry.description,
                            onClick = { onPick(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SkillUploadForm(
    entry: SkillIndexEntry,
    target: SkillUploadTarget,
    store: CommunityLibraryStore,
    account: GitHubAccountState,
    busy: Boolean,
    onChangeSkill: () -> Unit,
    onSubmitted: () -> Unit,
) {
    val (header, retry) = rememberSheetLoad(entry.id to entry.skillFilePath) { store.readSkillHeader(entry) }
    when (val current = header) {
        SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
        is SheetLoad.Failed -> {
            MapleErrorState(
                title = stringResource(R.string.maple_library_skill_header_failed),
                message = current.reason,
                actionText = stringResource(R.string.maple_library_retry),
                onAction = retry,
            )
            SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.maple_library_skill_upload_change),
                    icon = Icons.Rounded.SwapHoriz,
                    onClick = onChangeSkill,
                )
            }
        }
        is SheetLoad.Ready -> {
            val parsed = current.value
            var title by remember(parsed) { mutableStateOf(parsed.title ?: parsed.name) }
            var scenario by remember(parsed) { mutableStateOf(LibraryScenario.fromKey(parsed.scenario ?: LibraryScenario.Other.key)) }
            var tags by remember(parsed) { mutableStateOf(parsed.tags.joinToString(", ")) }
            var error by remember(parsed) { mutableStateOf<String?>(null) }
            val login = (account as? GitHubAccountState.SignedIn)?.login?.lowercase()
            val updating = store.isPublishedByMe(LibraryKind.Skills, parsed.name)
            val nameMissing = stringResource(R.string.maple_library_err_name_missing)
            val nameTooLong = stringResource(R.string.maple_library_err_name_too_long, PromptDocument.NAME_MAX)
            SettingsGroupCard {
                BasicComponent(
                    title = parsed.name,
                    summary = parsed.description,
                    endActions = {
                        StatusText(
                            text = stringResource(if (updating) R.string.maple_library_skill_will_update else R.string.maple_library_skill_will_add),
                            tone = MapleTone.Accent,
                        )
                    },
                )
                MapleActionRow(
                    text = stringResource(R.string.maple_library_skill_upload_change),
                    icon = Icons.Rounded.SwapHoriz,
                    enabled = !busy,
                    onClick = onChangeSkill,
                )
            }
            SettingsGroupCard {
                Column(
                    modifier = Modifier.padding(MapleDimens.CardContentPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SettingsTextField(
                        label = stringResource(R.string.maple_library_field_title),
                        value = title,
                        inputTransformation = null,
                        onChange = {
                            title = it
                            error = null
                        },
                    )
                    SettingsTextField(
                        label = stringResource(R.string.maple_library_field_tags_hint),
                        value = tags,
                        inputTransformation = null,
                        onChange = {
                            tags = it
                            error = null
                        },
                    )
                }
            }
            SmallTitle(text = stringResource(R.string.maple_library_field_scenario))
            ScenarioChipRow(
                scenarios = LibraryScenario.entries,
                selected = scenario,
                onSelect = { picked -> if (picked != null) scenario = picked },
                includeAll = false,
            )
            MapleInlineError(message = error, modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal))
            SettingsGroupCard {
                LibraryFieldLabel(
                    text = stringResource(
                        R.string.maple_prompts_submit_path,
                        LibraryKind.Skills.itemPath(login ?: "<github>", parsed.name) + "/",
                    ),
                )
                MapleActionRow(
                    text = stringResource(
                        when {
                            target.existing != null -> R.string.maple_library_resubmit
                            updating -> R.string.maple_library_skill_submit_update
                            else -> R.string.maple_library_skill_submit
                        },
                    ),
                    summary = stringResource(
                        if (login == null) R.string.maple_library_submit_needs_account else R.string.maple_library_skill_submit_summary,
                    ),
                    icon = Icons.Rounded.CloudUpload,
                    primary = true,
                    enabled = login != null && !busy,
                    loading = busy,
                    onClick = {
                        val trimmed = title.trim()
                        error = when {
                            trimmed.isEmpty() -> nameMissing
                            trimmed.length > PromptDocument.NAME_MAX -> nameTooLong
                            else -> null
                        }
                        if (error != null) return@MapleActionRow
                        store.submitSkill(
                            entry,
                            SkillDocument.LibraryMetadata(title = trimmed, scenario = scenario, tags = splitTags(tags)),
                            target.existing,
                        )
                        onSubmitted()
                    },
                )
            }
            Text(
                text = stringResource(R.string.maple_library_license_note),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = MapleDimens.PageHorizontal + 4.dp),
            )
        }
    }
}
