package io.github.mangi.eta.ui.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.library.CommunityLibraryStore
import io.github.mangi.eta.data.library.LibraryKind
import io.github.mangi.eta.data.library.LibraryReviewDetail
import io.github.mangi.eta.data.library.LibraryReviewItem
import io.github.mangi.eta.data.library.LibrarySubmission
import io.github.mangi.eta.data.library.LibrarySubmissionDetail
import io.github.mangi.eta.data.library.SubmissionStatus
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import io.github.mangi.eta.ui.screens.settings.theme.rememberThemeSheetMaxHeight
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 面板里一次读取的状态，带重试。 */
internal sealed interface SheetLoad<out T> {
    data object Loading : SheetLoad<Nothing>

    data class Ready<T>(val value: T) : SheetLoad<T>

    data class Failed(val reason: String) : SheetLoad<Nothing>
}

@Composable
internal fun <T> rememberSheetLoad(key: Any?, load: suspend () -> Result<T>): Pair<SheetLoad<T>, () -> Unit> {
    var attempt by remember(key) { mutableIntStateOf(0) }
    val state by produceState<SheetLoad<T>>(SheetLoad.Loading, key, attempt) {
        if (key == null) return@produceState
        value = SheetLoad.Loading
        value = load().fold(
            onSuccess = { SheetLoad.Ready(it) },
            onFailure = { SheetLoad.Failed(it.message.orEmpty()) },
        )
    }
    return state to { attempt++ }
}

/** 社区库的详情面板骨架：限制高度、内容可滚动、避开导航栏。 */
@Composable
internal fun LibrarySheet(
    show: Boolean,
    title: String?,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val maxHeight = rememberThemeSheetMaxHeight()
    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = title,
        onDismissRequest = onDismiss,
        onDismissFinished = onDismissFinished,
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = contentPadding.calculateTopPadding())
                .navigationBarsPadding()
                .padding(bottom = MapleDimens.CardContentPadding),
            content = content,
        )
    }
}

/** 等宽显示的文件原文；过长时截断并注明。 */
@Composable
internal fun LibraryCodeBlock(text: String, modifier: Modifier = Modifier) {
    val shown = if (text.length > CODE_PREVIEW_MAX) text.take(CODE_PREVIEW_MAX) else text
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal)
            .padding(bottom = MapleDimens.GroupSpacing)
            .squircleClip(12.dp)
            .background(MiuixTheme.colorScheme.surfaceContainerHigh)
            .padding(12.dp),
    ) {
        Text(
            text = shown,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            color = MiuixTheme.colorScheme.onSurface,
        )
        if (shown.length < text.length) {
            Text(
                text = stringResource(R.string.maple_library_preview_truncated, CODE_PREVIEW_MAX),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

private const val CODE_PREVIEW_MAX = 6_000

// ---------------------------------------------------------------------- 投稿详情

/**
 * 投稿详情：状态、未通过的原因或维护者回复；打开的投稿可以修改后重新提交或撤回。
 * [onResubmit] 只在“需要修改”且分支还在时出现。
 */
@Composable
internal fun LibrarySubmissionSheet(
    kind: LibraryKind,
    submission: LibrarySubmission?,
    show: Boolean,
    store: CommunityLibraryStore,
    onResubmit: (LibrarySubmissionDetail) -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val context = LocalContext.current
    val (detail, retry) = rememberSheetLoad(submission?.number) {
        store.loadSubmissionDetail(kind, submission?.number ?: 0)
    }
    LibrarySheet(show = show, title = submission?.title, onDismiss = onDismiss, onDismissFinished = onDismissFinished) {
        if (submission == null) return@LibrarySheet
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_library_submission_status),
                summary = "#${submission.number}",
                endActions = { StatusText(text = stringResource(submission.status.labelRes), tone = submission.status.tone) },
            )
        }
        MapleCrossfade(state = detail) { current ->
            Column {
                when (current) {
                    SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
                    is SheetLoad.Failed -> MapleErrorState(
                        message = current.reason,
                        actionText = stringResource(R.string.maple_library_retry),
                        onAction = retry,
                    )
                    is SheetLoad.Ready -> SubmissionDetailContent(
                        submission = submission,
                        detail = current.value,
                        onResubmit = onResubmit,
                        onWithdraw = {
                            store.withdraw(kind, submission.number)
                            onDismiss()
                        },
                    )
                }
            }
        }
        SettingsGroupCard {
            MapleActionRow(
                text = stringResource(R.string.maple_library_open_on_github),
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, submission.url) },
            )
        }
    }
}

@Composable
private fun SubmissionDetailContent(
    submission: LibrarySubmission,
    detail: LibrarySubmissionDetail,
    onResubmit: (LibrarySubmissionDetail) -> Unit,
    onWithdraw: () -> Unit,
) {
    Column {
        if (detail.reasons.isNotEmpty()) {
            SmallTitle(text = stringResource(R.string.maple_library_submission_reasons))
            SettingsGroupCard {
                detail.reasons.forEach { reason ->
                    BasicComponent(title = reason)
                }
            }
        }
        detail.reviewerNote?.takeIf { it.isNotBlank() }?.let { note ->
            SmallTitle(text = stringResource(R.string.maple_library_submission_note))
            SettingsGroupCard {
                StaticMarkdown(
                    content = note,
                    tone = MarkdownTone.Answer,
                    modifier = Modifier.padding(MapleDimens.CardContentPadding),
                )
            }
        }
        val canResubmit = detail.open && submission.status == SubmissionStatus.NeedsChanges &&
            detail.headRepository != null && detail.headBranch != null
        if (detail.open) {
            SettingsGroupCard {
                if (canResubmit) {
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_resubmit),
                        summary = stringResource(R.string.maple_library_resubmit_summary),
                        icon = Icons.Rounded.Edit,
                        primary = true,
                        onClick = { onResubmit(detail) },
                    )
                }
                MapleActionRow(
                    text = stringResource(R.string.maple_library_withdraw),
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    destructive = true,
                    onClick = onWithdraw,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------- 审核详情

private enum class ReviewDecision { SendBack, Close }

/**
 * 维护者审核：自动审核结论、投稿说明、改动文件原文；通过并合并（Issue 投稿为收录）、
 * 退回修改或关闭，后两者需要写给投稿人的说明。
 */
@Composable
internal fun LibraryReviewSheet(
    kind: LibraryKind,
    item: LibraryReviewItem?,
    show: Boolean,
    busy: Boolean,
    store: CommunityLibraryStore,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val context = LocalContext.current
    var decision by remember { mutableStateOf<ReviewDecision?>(null) }
    var retainedDecision by remember { mutableStateOf<ReviewDecision?>(null) }
    if (decision != null) retainedDecision = decision
    val note = remember(item?.number) { TextFieldState() }
    val (detail, retry) = rememberSheetLoad(item?.number) {
        if (item == null) Result.failure<LibraryReviewDetail>(IllegalStateException()) else store.loadReviewDetail(kind, item)
    }
    LibrarySheet(show = show, title = item?.title, onDismiss = onDismiss, onDismissFinished = onDismissFinished) {
        if (item == null) return@LibrarySheet
        SettingsGroupCard {
            BasicComponent(
                title = stringResource(R.string.maple_library_review_from, item.author, item.number),
                summary = stringResource(
                    if (item.isIssue) R.string.maple_library_review_kind_issue else R.string.maple_library_review_kind_pull,
                ),
            )
            MapleActionRow(
                text = stringResource(R.string.maple_library_open_on_github),
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, item.url) },
            )
        }
        MapleCrossfade(state = detail) { current ->
            Column {
                when (current) {
                    SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
                    is SheetLoad.Failed -> MapleErrorState(
                        message = current.reason,
                        actionText = stringResource(R.string.maple_library_retry),
                        onAction = retry,
                    )
                    is SheetLoad.Ready -> ReviewDetailContent(
                        detail = current.value,
                        busy = busy,
                        onApprove = {
                            store.approve(kind, current.value)
                            onDismiss()
                        },
                        onDecide = { decision = it },
                    )
                }
            }
        }
    }
    val activeDecision = decision ?: retainedDecision
    GlassDialog(
        show = decision != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(
            if (activeDecision == ReviewDecision.Close) R.string.maple_library_review_close else R.string.maple_library_review_send_back,
        ),
        summary = stringResource(R.string.maple_library_review_note_summary),
        onDismissRequest = { decision = null },
        onDismissFinished = { if (decision == null) retainedDecision = null },
    ) {
        Column {
            GlassTextField(
                state = note,
                label = stringResource(R.string.maple_library_review_note_hint),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                modifier = Modifier.fillMaxWidth(),
            )
            DialogActions(
                confirmText = stringResource(
                    if (activeDecision == ReviewDecision.Close) R.string.maple_library_review_close else R.string.maple_library_review_send_back,
                ),
                destructive = activeDecision == ReviewDecision.Close,
                confirmEnabled = note.text.isNotBlank() && !busy && item != null,
                onCancel = { decision = null },
                onConfirm = {
                    val target = item ?: return@DialogActions
                    val text = note.text.toString()
                    when (activeDecision) {
                        ReviewDecision.Close -> store.closeReview(kind, target, text)
                        else -> store.sendBack(kind, target, text)
                    }
                    note.clearText()
                    decision = null
                    onDismiss()
                },
                modifier = Modifier.padding(top = MapleDimens.CardContentPadding),
            )
        }
    }
}

@Composable
private fun ReviewDetailContent(
    detail: LibraryReviewDetail,
    busy: Boolean,
    onApprove: () -> Unit,
    onDecide: (ReviewDecision) -> Unit,
) {
    Column {
        detail.botSummary?.takeIf { it.isNotBlank() }?.let { summary ->
            SmallTitle(text = stringResource(R.string.maple_library_review_bot))
            SettingsGroupCard {
                StaticMarkdown(content = summary, tone = MarkdownTone.Answer, modifier = Modifier.padding(MapleDimens.CardContentPadding))
            }
        }
        if (detail.body.isNotBlank()) {
            SmallTitle(text = stringResource(R.string.maple_library_review_body))
            SettingsGroupCard {
                StaticMarkdown(content = detail.body, tone = MarkdownTone.Answer, modifier = Modifier.padding(MapleDimens.CardContentPadding))
            }
        }
        if (detail.files.isNotEmpty()) {
            SmallTitle(text = stringResource(R.string.maple_library_review_files, detail.files.size))
            detail.files.forEach { file ->
                SettingsGroupCard {
                    BasicComponent(
                        title = file.path,
                        summary = stringResource(R.string.maple_library_review_file_changes, file.additions, file.deletions),
                        endActions = { StatusText(text = reviewFileStatus(file.status)) },
                    )
                }
                file.text?.let { LibraryCodeBlock(text = it) }
            }
        }
        SettingsGroupCard {
            MapleActionRow(
                text = stringResource(if (detail.item.isIssue) R.string.maple_library_review_accept else R.string.maple_library_review_merge),
                summary = stringResource(
                    if (detail.item.isIssue) R.string.maple_library_review_accept_summary else R.string.maple_library_review_merge_summary,
                ),
                icon = Icons.Rounded.TaskAlt,
                primary = true,
                enabled = !busy,
                onClick = onApprove,
            )
            MapleActionRow(
                text = stringResource(R.string.maple_library_review_send_back),
                icon = Icons.AutoMirrored.Rounded.Undo,
                enabled = !busy,
                onClick = { onDecide(ReviewDecision.SendBack) },
            )
            MapleActionRow(
                text = stringResource(R.string.maple_library_review_close),
                icon = Icons.Rounded.Block,
                destructive = true,
                enabled = !busy,
                onClick = { onDecide(ReviewDecision.Close) },
            )
        }
    }
}

@Composable
private fun reviewFileStatus(status: String): String = stringResource(
    when (status) {
        "added" -> R.string.maple_library_file_added
        "removed" -> R.string.maple_library_file_removed
        "renamed" -> R.string.maple_library_file_renamed
        else -> R.string.maple_library_file_modified
    },
)
