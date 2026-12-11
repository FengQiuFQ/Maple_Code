package io.github.mangi.eta.ui.screens.library

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Link
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.library.CommunityLibraryStore
import io.github.mangi.eta.data.library.GitHubAccountState
import io.github.mangi.eta.data.library.LibraryAction
import io.github.mangi.eta.data.library.LibraryItem
import io.github.mangi.eta.data.library.LibraryKind
import io.github.mangi.eta.data.library.LibraryKindState
import io.github.mangi.eta.data.library.LibraryLoad
import io.github.mangi.eta.data.library.LibraryReviewItem
import io.github.mangi.eta.data.library.LibraryScenario
import io.github.mangi.eta.data.library.LibrarySubmission
import io.github.mangi.eta.data.library.LibraryTask
import io.github.mangi.eta.data.library.SubmitStage
import io.github.mangi.eta.data.library.SubmissionStatus
import io.github.mangi.eta.data.library.valueOrNull
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PageBottomSpacer
import io.github.mangi.eta.ui.components.PageScaffold
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.animateMapleProgress
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.layout.horizontalCutoutPadding
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.PullToRefreshDefaults
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
internal fun rememberCommunityLibraryStore(): CommunityLibraryStore {
    val context = LocalContext.current.applicationContext
    return remember(context) { CommunityLibraryStore.get(context) }
}

/**
 * 社区库页面骨架：折叠大标题下方是分段切换，各分段内容同位交叉淡入。
 * [listStates] 每个分段一个，用来判断内容是否滚到顶栏下面。
 */
@Composable
internal fun LibraryTabbedPage(
    title: String,
    tabs: List<String>,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onBack: () -> Unit,
    listStates: List<LazyListState>,
    overlay: @Composable () -> Unit = {},
    content: @Composable (tab: Int, contentPadding: PaddingValues, scrollBehavior: ScrollBehavior, sidePadding: Dp) -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val activeList = listStates[selectedTab.coerceIn(0, listStates.lastIndex)]
    val scrollBehavior = MiuixScrollBehavior()
    val isContentScrolled by remember(activeList) { derivedStateOf { activeList.canScrollBackward } }
    PageScaffold(
        title = title,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        isContentScrolled = isContentScrolled,
        overlay = overlay,
        topBarBottomContent = { backdrop ->
            val fallbackBackdrop = rememberLayerBackdrop()
            GlassSegmentedTabRow(
                tabs = tabs,
                selectedIndex = selectedTab,
                onSelect = { index ->
                    if (index != selectedTab) {
                        haptics.step()
                        onSelectTab(index)
                    }
                },
                backdrop = backdrop ?: fallbackBackdrop,
                surfaceAlpha = if (backdrop != null && isContentScrolled) 1f else 0f,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GlassTopAppBarDefaults.HorizontalPadding)
                    .padding(top = 6.dp, bottom = 12.dp),
            )
        },
    ) { contentPadding, behavior, sidePadding ->
        MapleCrossfade(
            state = selectedTab,
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopStart,
        ) { tab ->
            content(tab, contentPadding, behavior, sidePadding)
        }
    }
}

/** 分段里的滚动列表，接入顶栏折叠、越界回弹与到边触感。 */
@Composable
internal fun LibraryLazyList(
    state: LazyListState,
    contentPadding: PaddingValues,
    scrollBehavior: ScrollBehavior,
    sidePadding: Dp,
    refreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val scrollState = scrollBehavior.state
    val list: @Composable () -> Unit = {
        LazyColumn(
            state = state,
            modifier = Modifier
                .fillMaxSize()
                .horizontalCutoutPadding()
                .scrollEndHaptic()
                .overScrollVertical(onOffsetChanged = { scrollState.overscrollOffset = it })
                .then(if (onRefresh == null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier),
            contentPadding = PaddingValues(
                start = sidePadding,
                top = contentPadding.calculateTopPadding() + MapleDimens.PageTopSpacing,
                end = sidePadding,
            ),
        ) {
            content()
            item(key = "bottom_spacer") { PageBottomSpacer() }
        }
    }
    if (onRefresh == null) {
        list()
    } else {
        var requestedByGesture by remember { mutableStateOf(false) }
        LaunchedEffect(refreshing) {
            if (!refreshing) requestedByGesture = false
        }
        PullToRefresh(
            isRefreshing = requestedByGesture && refreshing,
            onRefresh = {
                requestedByGesture = true
                onRefresh()
            },
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            topAppBarScrollBehavior = scrollBehavior,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            refreshTextStyle = PullToRefreshDefaults.refreshTextStyle.copy(color = MiuixTheme.colorScheme.onSurfaceVariantSummary),
            refreshTexts = listOf(
                stringResource(R.string.maple_library_pull_refresh),
                stringResource(R.string.maple_library_release_refresh),
                stringResource(R.string.maple_library_refreshing),
                stringResource(R.string.maple_library_refresh_finished),
            ),
            content = list,
        )
    }
}

// ---------------------------------------------------------------------- 浏览

/**
 * 库的浏览列表：搜索、场景筛选、条目。先显示缓存，再后台刷新；刷新失败时保留缓存并说明原因。
 * [trailing] 给出条目行尾的状态（例如“已安装”），为 null 时显示场景。
 */
internal fun LazyListScope.libraryBrowseItems(
    kind: LibraryKind,
    state: LibraryKindState,
    query: String,
    onQueryChange: (String) -> Unit,
    scenario: LibraryScenario?,
    onScenarioChange: (LibraryScenario?) -> Unit,
    onRetry: () -> Unit,
    onOpen: (LibraryItem) -> Unit,
    trailing: (LibraryItem) -> Pair<String, MapleTone>? = { null },
) {
    val index = state.index
    val items = index.valueOrNull?.items.orEmpty()
    item(key = "${kind.name}_search") {
        InputField(
            query = query,
            onQueryChange = onQueryChange,
            onSearch = onQueryChange,
            expanded = false,
            onExpandedChange = {},
            label = stringResource(R.string.maple_library_search_hint),
            modifier = mapleAnimateItem()
                .fillMaxWidth()
                .padding(horizontal = MapleDimens.PageHorizontal)
                .padding(bottom = MapleDimens.GroupSpacing),
        )
    }
    val present = LibraryScenario.entries.filter { candidate -> items.any { it.scenarioKind == candidate } }
    if (present.size > 1) {
        item(key = "${kind.name}_scenarios") {
            ScenarioChipRow(
                scenarios = present,
                selected = scenario,
                onSelect = onScenarioChange,
                modifier = mapleAnimateItem(),
            )
        }
    }
    item(key = "${kind.name}_index_state") {
        Column(modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal)) {
            if (kind != LibraryKind.Prompts) {
                MapleExpand(visible = (index as? LibraryLoad.Ready<*>)?.refreshing == true) {
                    MapleLoadingState(text = stringResource(R.string.maple_library_refreshing))
                }
            }
            MapleInlineError(
                message = (index as? LibraryLoad.Ready<*>)?.error?.let {
                    stringResource(R.string.maple_library_showing_cached, it)
                },
                modifier = Modifier.padding(bottom = MapleDimens.GroupSpacing),
            )
        }
    }
    when (index) {
        LibraryLoad.Idle, LibraryLoad.Loading -> item(key = "${kind.name}_loading") {
            MapleLoadingState(text = stringResource(R.string.maple_library_loading), modifier = mapleAnimateItem())
        }
        is LibraryLoad.Failed -> item(key = "${kind.name}_failed") {
            MapleErrorState(
                title = stringResource(R.string.maple_library_load_failed),
                message = index.reason,
                actionText = stringResource(R.string.maple_library_retry),
                onAction = onRetry,
                modifier = mapleAnimateItem(),
            )
        }
        is LibraryLoad.Ready -> {
            val filtered = items.filter { (scenario == null || it.scenarioKind == scenario) && it.matches(query) }
            if (filtered.isEmpty()) {
                item(key = "${kind.name}_empty") {
                    ListEmptyState(
                        title = stringResource(
                            if (items.isEmpty()) R.string.maple_library_empty else R.string.maple_library_no_match,
                        ),
                        modifier = mapleAnimateItem(),
                    )
                }
            } else {
                item(key = "${kind.name}_count") {
                    SmallTitle(
                        text = stringResource(R.string.maple_library_count, filtered.size),
                        modifier = mapleAnimateItem(),
                    )
                }
                itemsIndexed(filtered, key = { _, entry -> "${kind.name}_item_${entry.id}" }) { position, entry ->
                    PreferenceGroupItem(
                        isFirst = position == 0,
                        isLast = position == filtered.lastIndex,
                        modifier = mapleAnimateItem(),
                    ) {
                        val status = trailing(entry)
                        MapleArrowPreference(
                            title = entry.name,
                            summary = entry.description,
                            onClick = { onOpen(entry) },
                            endActions = {
                                StatusText(
                                    text = status?.first ?: stringResource(entry.scenarioKind.labelRes),
                                    tone = status?.second ?: MapleTone.Neutral,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ScenarioChipRow(
    scenarios: List<LibraryScenario>,
    selected: LibraryScenario?,
    onSelect: (LibraryScenario?) -> Unit,
    modifier: Modifier = Modifier,
    includeAll: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing),
        horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
    ) {
        if (includeAll) {
            ChoiceChip(
                text = stringResource(R.string.maple_library_scenario_all),
                selected = selected == null,
                onClick = { onSelect(null) },
            )
        }
        scenarios.forEach { scenario ->
            ChoiceChip(
                text = stringResource(scenario.labelRes),
                selected = selected == scenario,
                onClick = { onSelect(scenario) },
            )
        }
    }
}

// ---------------------------------------------------------------------- 账号

internal fun LazyListScope.libraryAccountItems(store: CommunityLibraryStore, account: GitHubAccountState) {
    item(key = "account_title") {
        SmallTitle(text = stringResource(R.string.maple_library_account_title), modifier = mapleAnimateItem())
    }
    item(key = "account_card") {
        SettingsGroupCard(modifier = mapleAnimateItem()) {
            GitHubAccountContent(store = store, account = account)
        }
    }
}

@Composable
private fun GitHubAccountContent(store: CommunityLibraryStore, account: GitHubAccountState) {
    val context = LocalContext.current
    val haptics = rememberMapleHaptics()
    MapleCrossfade(state = account, contentAlignment = Alignment.TopStart) { current ->
        Column {
            when (current) {
                GitHubAccountState.NotConfigured -> BasicComponent(
                    title = stringResource(R.string.maple_library_account_not_configured),
                    summary = stringResource(R.string.maple_library_account_not_configured_summary),
                    startAction = { SettingsIcon(Icons.Rounded.AccountCircle, enabled = false) },
                )
                is GitHubAccountState.SignedOut -> {
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_account_connect),
                        summary = stringResource(R.string.maple_library_account_connect_summary),
                        icon = Icons.Rounded.Link,
                        primary = true,
                        onClick = store::signIn,
                    )
                    MapleInlineError(
                        message = current.error,
                        modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(bottom = 12.dp),
                    )
                }
                GitHubAccountState.Starting -> MapleLoadingState(text = stringResource(R.string.maple_library_account_starting))
                is GitHubAccountState.AwaitingUser -> {
                    val code = current.code
                    Column(modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 14.dp)) {
                        Text(
                            text = stringResource(R.string.maple_library_account_code_hint),
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        Text(
                            text = code.userCode,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = MiuixTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            text = stringResource(R.string.maple_library_account_waiting),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_account_copy_open),
                        icon = Icons.Rounded.ContentCopy,
                        primary = true,
                        onClick = {
                            copyText(context, code.userCode)
                            haptics.confirm()
                            openUrl(context, code.verificationUri)
                        },
                    )
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_account_cancel),
                        icon = Icons.Rounded.Close,
                        onClick = store::cancelSignIn,
                    )
                }
                is GitHubAccountState.SignedIn -> {
                    BasicComponent(
                        title = current.login,
                        summary = stringResource(R.string.maple_library_account_signed_in),
                        startAction = { SettingsIcon(Icons.Rounded.AccountCircle) },
                    )
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_account_sign_out),
                        icon = Icons.AutoMirrored.Rounded.Logout,
                        destructive = true,
                        onClick = store::signOut,
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 我的投稿

internal fun LazyListScope.librarySubmissionItems(
    kind: LibraryKind,
    state: LibraryKindState,
    onRetry: () -> Unit,
    onOpen: (LibrarySubmission) -> Unit,
) {
    item(key = "${kind.name}_submissions_title") {
        SmallTitle(text = stringResource(R.string.maple_library_submissions_title), modifier = mapleAnimateItem())
    }
    when (val submissions = state.submissions) {
        LibraryLoad.Idle, LibraryLoad.Loading -> item(key = "${kind.name}_submissions_loading") {
            MapleLoadingState(text = stringResource(R.string.maple_library_loading), modifier = mapleAnimateItem())
        }
        is LibraryLoad.Failed -> item(key = "${kind.name}_submissions_failed") {
            MapleErrorState(
                message = submissions.reason,
                actionText = stringResource(R.string.maple_library_retry),
                onAction = onRetry,
                modifier = mapleAnimateItem(),
            )
        }
        is LibraryLoad.Ready -> {
            if (submissions.error != null) {
                item(key = "${kind.name}_submissions_error") {
                    MapleInlineError(
                        message = submissions.error,
                        modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal).padding(bottom = MapleDimens.GroupSpacing),
                    )
                }
            }
            if (submissions.value.isEmpty()) {
                item(key = "${kind.name}_submissions_empty") {
                    ListEmptyState(
                        title = stringResource(R.string.maple_library_submissions_empty),
                        modifier = mapleAnimateItem(),
                    )
                }
            }
            itemsIndexed(submissions.value, key = { _, entry -> "${kind.name}_submission_${entry.number}" }) { position, entry ->
                PreferenceGroupItem(
                    isFirst = position == 0,
                    isLast = position == submissions.value.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    MapleArrowPreference(
                        title = entry.title,
                        summary = "#${entry.number}",
                        onClick = { onOpen(entry) },
                        endActions = { StatusText(text = stringResource(entry.status.labelRes), tone = entry.status.tone) },
                    )
                }
            }
        }
    }
}

@get:StringRes
internal val SubmissionStatus.labelRes: Int
    get() = when (this) {
        SubmissionStatus.Checking -> R.string.maple_library_status_checking
        SubmissionStatus.PendingReview -> R.string.maple_library_status_pending
        SubmissionStatus.NeedsChanges -> R.string.maple_library_status_needs_changes
        SubmissionStatus.Merging -> R.string.maple_library_status_merging
        SubmissionStatus.Merged -> R.string.maple_library_status_merged
        SubmissionStatus.Closed -> R.string.maple_library_status_closed
    }

internal val SubmissionStatus.tone: MapleTone
    get() = when (this) {
        SubmissionStatus.Checking -> MapleTone.Neutral
        SubmissionStatus.PendingReview, SubmissionStatus.Merging -> MapleTone.Accent
        SubmissionStatus.NeedsChanges -> MapleTone.Warning
        SubmissionStatus.Merged -> MapleTone.Positive
        SubmissionStatus.Closed -> MapleTone.Neutral
    }

// ---------------------------------------------------------------------- 待审核

internal fun LazyListScope.libraryReviewItems(
    kind: LibraryKind,
    state: LibraryKindState,
    onRetry: () -> Unit,
    onOpen: (LibraryReviewItem) -> Unit,
) {
    if (!state.canReview) return
    item(key = "${kind.name}_review_title") {
        SmallTitle(text = stringResource(R.string.maple_library_review_title), modifier = mapleAnimateItem())
    }
    when (val queue = state.reviewQueue) {
        LibraryLoad.Idle, LibraryLoad.Loading -> item(key = "${kind.name}_review_loading") {
            MapleLoadingState(text = stringResource(R.string.maple_library_loading), modifier = mapleAnimateItem())
        }
        is LibraryLoad.Failed -> item(key = "${kind.name}_review_failed") {
            MapleErrorState(
                message = queue.reason,
                actionText = stringResource(R.string.maple_library_retry),
                onAction = onRetry,
                modifier = mapleAnimateItem(),
            )
        }
        is LibraryLoad.Ready -> {
            if (queue.error != null) {
                item(key = "${kind.name}_review_error") {
                    MapleInlineError(
                        message = queue.error,
                        modifier = mapleAnimateItem().padding(horizontal = MapleDimens.PageHorizontal).padding(bottom = MapleDimens.GroupSpacing),
                    )
                }
            }
            if (queue.value.isEmpty()) {
                item(key = "${kind.name}_review_empty") {
                    ListEmptyState(title = stringResource(R.string.maple_library_review_empty), modifier = mapleAnimateItem())
                }
            }
            itemsIndexed(queue.value, key = { _, entry -> "${kind.name}_review_${entry.number}" }) { position, entry ->
                PreferenceGroupItem(
                    isFirst = position == 0,
                    isLast = position == queue.value.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    MapleArrowPreference(
                        title = entry.title,
                        summary = stringResource(R.string.maple_library_review_from, entry.author, entry.number),
                        onClick = { onOpen(entry) },
                        endActions = {
                            StatusText(
                                text = stringResource(
                                    if (entry.isIssue) R.string.maple_library_review_kind_issue else R.string.maple_library_review_kind_pull,
                                ),
                            )
                        },
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------- 任务

/** 当前写操作的进度与结果：真实阶段、上传进度、成功后的合并请求链接、失败原因。 */
internal fun LazyListScope.libraryTaskItem(kind: LibraryKind, task: LibraryTask?, onDismiss: () -> Unit) {
    item(key = "${kind.name}_task") {
        val context = LocalContext.current
        val haptics = rememberMapleHaptics()
        LaunchedEffect(task) {
            when (task) {
                is LibraryTask.Succeeded -> haptics.confirm()
                is LibraryTask.Failed -> haptics.reject()
                else -> Unit
            }
        }
        MapleExpand(visible = task != null, modifier = mapleAnimateItem()) {
            SettingsGroupCard {
                when (task) {
                    is LibraryTask.Running -> {
                        val fraction = if (task.total > 0) task.done.toFloat() / task.total else null
                        Column(modifier = Modifier.padding(MapleDimens.CardContentPadding)) {
                            Text(
                                text = runningLabel(task),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurface,
                            )
                            if (fraction != null) {
                                val progress by animateMapleProgress(fraction)
                                LinearProgressIndicator(progress = progress, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                            } else {
                                LinearProgressIndicator(progress = null, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
                            }
                        }
                    }
                    is LibraryTask.Succeeded -> {
                        BasicComponent(
                            title = stringResource(successLabel(task.action)),
                            summary = stringResource(successSummary(task.action)),
                        )
                        task.url?.let { url ->
                            MapleActionRow(
                                text = stringResource(R.string.maple_library_open_request),
                                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                                onClick = { openUrl(context, url) },
                            )
                        }
                        MapleActionRow(
                            text = stringResource(R.string.maple_library_dismiss),
                            icon = Icons.Rounded.Close,
                            onClick = onDismiss,
                        )
                    }
                    is LibraryTask.Failed -> {
                        BasicComponent(title = stringResource(failureLabel(task.action)))
                        MapleInlineError(
                            message = task.reason,
                            modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(bottom = 8.dp),
                        )
                        MapleActionRow(
                            text = stringResource(R.string.maple_library_dismiss),
                            icon = Icons.Rounded.Close,
                            onClick = onDismiss,
                        )
                    }
                    null -> Unit
                }
            }
        }
    }
}

@Composable
private fun runningLabel(task: LibraryTask.Running): String = when {
    task.action == LibraryAction.Install && task.total > 0 ->
        stringResource(R.string.maple_library_task_downloading, task.done, task.total)
    task.stage == SubmitStage.Preparing -> stringResource(R.string.maple_library_task_preparing)
    task.stage == SubmitStage.Uploading && task.total > 0 ->
        stringResource(R.string.maple_library_task_uploading, task.done, task.total)
    task.stage == SubmitStage.Committing -> stringResource(R.string.maple_library_task_committing)
    task.stage == SubmitStage.Requesting -> stringResource(R.string.maple_library_task_requesting)
    else -> stringResource(R.string.maple_library_task_working)
}

@StringRes
private fun successLabel(action: LibraryAction): Int = when (action) {
    LibraryAction.Submit -> R.string.maple_library_done_submit
    LibraryAction.Delete -> R.string.maple_library_done_delete
    LibraryAction.Withdraw -> R.string.maple_library_done_withdraw
    LibraryAction.Approve -> R.string.maple_library_done_approve
    LibraryAction.SendBack -> R.string.maple_library_done_send_back
    LibraryAction.Close -> R.string.maple_library_done_close
    LibraryAction.Install -> R.string.maple_library_done_install
}

@StringRes
private fun successSummary(action: LibraryAction): Int = when (action) {
    LibraryAction.Submit -> R.string.maple_library_done_submit_summary
    LibraryAction.Delete -> R.string.maple_library_done_delete_summary
    LibraryAction.Approve -> R.string.maple_library_done_approve_summary
    else -> R.string.maple_library_done_generic_summary
}

@StringRes
private fun failureLabel(action: LibraryAction): Int = when (action) {
    LibraryAction.Submit -> R.string.maple_library_failed_submit
    LibraryAction.Delete -> R.string.maple_library_failed_delete
    LibraryAction.Withdraw -> R.string.maple_library_failed_withdraw
    LibraryAction.Install -> R.string.maple_library_failed_install
    LibraryAction.Approve, LibraryAction.SendBack, LibraryAction.Close -> R.string.maple_library_failed_review
}

// ---------------------------------------------------------------------- 工具

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
        copyText(context, url)
    }
}

internal fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Maple Code", text))
}

/** 库的仓库主页一行，放在“我的”分段底部。 */
internal fun LazyListScope.libraryRepositoryItem(kind: LibraryKind) {
    item(key = "${kind.name}_repository") {
        val context = LocalContext.current
        SettingsGroupCard(modifier = mapleAnimateItem()) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_library_repository),
                summary = kind.fullName,
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, kind.webUrl) },
            )
        }
    }
}

/** 头部只有标题时的分组卡片内容，供表单与详情复用。 */
@Composable
internal fun LibraryFieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 6.dp),
    )
}
