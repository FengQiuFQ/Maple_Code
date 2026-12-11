package io.github.mangi.eta.ui.screens.prompts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.library.CommunityLibraryStore
import io.github.mangi.eta.data.library.DEFAULT_LIBRARY_LANGUAGE
import io.github.mangi.eta.data.library.GitHubAccountState
import io.github.mangi.eta.data.library.LibraryItem
import io.github.mangi.eta.data.library.LibraryKind
import io.github.mangi.eta.data.library.LibraryScenario
import io.github.mangi.eta.data.library.LibrarySubmissionDetail
import io.github.mangi.eta.data.library.PromptDocument
import io.github.mangi.eta.data.library.PromptDraft
import io.github.mangi.eta.data.library.SavedPrompt
import io.github.mangi.eta.data.library.splitTags
import io.github.mangi.eta.ui.components.SettingsTextField
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.markdown.MarkdownTone
import io.github.mangi.eta.ui.markdown.StaticMarkdown
import io.github.mangi.eta.ui.screens.library.LibraryFieldLabel
import io.github.mangi.eta.ui.screens.library.LibrarySheet
import io.github.mangi.eta.ui.screens.library.ScenarioChipRow
import io.github.mangi.eta.ui.screens.library.SheetLoad
import io.github.mangi.eta.ui.screens.library.openUrl
import io.github.mangi.eta.ui.screens.library.rememberSheetLoad
import io.github.mangi.eta.ui.screens.settings.theme.rememberThemeSheetMaxHeight
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 编辑面板打开的对象：新建、本地保存的、已收录的（更新）、退回修改的投稿（重新提交）。 */
internal sealed interface PromptEditorTarget {
    data object New : PromptEditorTarget

    data class Saved(val prompt: SavedPrompt) : PromptEditorTarget

    data class UpdatePublished(val item: LibraryItem, val body: String) : PromptEditorTarget

    data class Resubmit(val slug: String, val draft: PromptDraft, val detail: LibrarySubmissionDetail) : PromptEditorTarget
}

private val LanguageTag = Regex("^[a-z]{2,3}(-[A-Za-z0-9]{2,8})*$")

/** 新写的提示词按系统语言标注；不合规时用库的默认语言。 */
private fun defaultPromptLanguage(): String =
    Locale.getDefault().toLanguageTag().takeIf { LanguageTag.matches(it) } ?: DEFAULT_LIBRARY_LANGUAGE

// ---------------------------------------------------------------------- 库条目详情

/**
 * 库里一条提示词：名称、场景、说明、标签、作者与正文。可以设为系统提示词、保存到“我的”；
 * 自己发布的条目还能修改后提交更新，或从库里删除。
 */
@Composable
internal fun PromptDetailSheet(
    item: LibraryItem?,
    show: Boolean,
    store: CommunityLibraryStore,
    login: String?,
    savedPrompts: List<SavedPrompt>,
    systemPrompt: SystemPromptModel,
    onApply: (String) -> Unit,
    onSave: (LibraryItem, String) -> Unit,
    onUpdate: (LibraryItem, String) -> Unit,
    onDelete: (LibraryItem) -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
) {
    val context = LocalContext.current
    val bodyMaxHeight = rememberThemeSheetMaxHeight() * 0.5f
    val (body, retry) = rememberSheetLoad(item?.let { it.id to it.sha256 }) {
        if (item == null) Result.failure<String>(IllegalStateException()) else store.loadPromptBody(item)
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
                title = stringResource(R.string.maple_library_field_scenario),
                endActions = { StatusText(text = stringResource(item.scenarioKind.labelRes)) },
            )
            BasicComponent(
                title = stringResource(R.string.maple_library_field_author),
                endActions = {
                    StatusText(
                        text = if (item.isOfficial) stringResource(R.string.maple_library_author_official) else item.author,
                    )
                },
            )
            if (item.tags.isNotEmpty()) {
                BasicComponent(
                    title = stringResource(R.string.maple_library_field_tags),
                    endActions = { StatusText(text = item.tags.joinToString(" · ")) },
                )
            }
            item.chars?.let { chars ->
                BasicComponent(
                    title = stringResource(R.string.maple_library_field_length),
                    endActions = { StatusText(text = stringResource(R.string.maple_prompts_chars, chars)) },
                )
            }
        }
        SmallTitle(text = stringResource(R.string.maple_prompts_body))
        MapleCrossfade(state = body) { current ->
            Column {
                when (current) {
                    SheetLoad.Loading -> MapleLoadingState(text = stringResource(R.string.maple_library_loading))
                    is SheetLoad.Failed -> MapleErrorState(
                        message = current.reason,
                        actionText = stringResource(R.string.maple_library_retry),
                        onAction = retry,
                    )
                    is SheetLoad.Ready -> {
                        val text = current.value
                        PromptBodySection(body = text, stateKey = Triple(show, item.id, item.sha256), maxHeight = bodyMaxHeight) {
                            StaticMarkdown(
                                content = text,
                                tone = MarkdownTone.Answer,
                                modifier = Modifier.padding(MapleDimens.CardContentPadding),
                            )
                        }
                        val inUse = systemPrompt.saved != null && systemPrompt.saved == text.trim()
                        val saved = savedPrompts.any { it.sourceId == item.id && it.sourceSha == item.sha256 && item.sha256 != null }
                        SettingsGroupCard {
                            MapleActionRow(
                                text = stringResource(if (inUse) R.string.maple_prompts_in_use else R.string.maple_prompts_apply),
                                summary = stringResource(R.string.maple_prompts_apply_summary),
                                icon = Icons.Rounded.CheckCircle,
                                primary = !inUse,
                                enabled = !inUse && systemPrompt.saved != null,
                                loading = systemPrompt.saving,
                                onClick = { onApply(text) },
                            )
                            MapleActionRow(
                                text = stringResource(if (saved) R.string.maple_prompts_saved else R.string.maple_prompts_save_to_mine),
                                icon = Icons.Rounded.BookmarkAdd,
                                enabled = !saved,
                                onClick = { onSave(item, text) },
                            )
                            if (login != null && item.author == login) {
                                MapleActionRow(
                                    text = stringResource(R.string.maple_prompts_edit_published),
                                    summary = stringResource(R.string.maple_prompts_edit_published_summary),
                                    icon = Icons.Rounded.Edit,
                                    onClick = { onUpdate(item, text) },
                                )
                                MapleActionRow(
                                    text = stringResource(R.string.maple_prompts_delete_published),
                                    icon = Icons.Rounded.DeleteForever,
                                    destructive = true,
                                    onClick = { onDelete(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
        SettingsGroupCard {
            MapleActionRow(
                text = stringResource(R.string.maple_library_open_on_github),
                icon = Icons.AutoMirrored.Rounded.OpenInNew,
                onClick = { openUrl(context, "${LibraryKind.Prompts.webUrl}/blob/main/${item.path}") },
            )
        }
    }
}

// ---------------------------------------------------------------------- 编辑与投稿

/**
 * 提示词表单：名称、场景、说明、标签与正文。新建或本地保存的提示词可以保存、设为系统提示词、投稿；
 * 已收录的条目提交更新，退回修改的投稿推送到原来的合并请求。
 */
@Composable
internal fun PromptEditorSheet(
    target: PromptEditorTarget?,
    show: Boolean,
    store: CommunityLibraryStore,
    account: GitHubAccountState,
    busy: Boolean,
    systemPrompt: SystemPromptModel,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit,
    onSubmitted: () -> Unit,
) {
    val initial = remember(target) {
        when (target) {
            null, PromptEditorTarget.New -> PromptDraft(
                name = "",
                scenario = LibraryScenario.General,
                description = "",
                tags = emptyList(),
                language = defaultPromptLanguage(),
                body = "",
            )
            is PromptEditorTarget.Saved -> target.prompt.draft
            is PromptEditorTarget.UpdatePublished -> PromptDraft(
                name = target.item.name,
                scenario = target.item.scenarioKind,
                description = target.item.description,
                tags = target.item.tags,
                language = target.item.language,
                body = target.body,
            )
            is PromptEditorTarget.Resubmit -> target.draft
        }
    }
    val fixedSlug = when (target) {
        is PromptEditorTarget.UpdatePublished -> target.item.slug
        is PromptEditorTarget.Resubmit -> target.slug
        else -> null
    }
    val bodyMaxHeight = rememberThemeSheetMaxHeight() * 0.5f
    var name by remember(target) { mutableStateOf(initial.name) }
    var scenario by remember(target) { mutableStateOf(initial.scenario) }
    var description by remember(target) { mutableStateOf(initial.description) }
    var tags by remember(target) { mutableStateOf(initial.tags.joinToString(", ")) }
    var body by remember(target) { mutableStateOf(initial.body) }
    var slug by remember(target) { mutableStateOf(fixedSlug ?: CommunityLibraryStore.suggestSlug(initial.name)) }
    var slugEdited by remember(target) { mutableStateOf(fixedSlug != null || target is PromptEditorTarget.Saved) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    val draft = PromptDraft(
        name = name,
        scenario = scenario,
        description = description,
        tags = splitTags(tags),
        language = initial.language,
        body = body,
    )
    val bodyMissing = stringResource(R.string.maple_library_err_body_missing)
    val title = when (target) {
        is PromptEditorTarget.UpdatePublished -> stringResource(R.string.maple_prompts_edit_published)
        is PromptEditorTarget.Resubmit -> stringResource(R.string.maple_library_resubmit)
        is PromptEditorTarget.Saved -> stringResource(R.string.maple_prompts_edit_saved)
        else -> stringResource(R.string.maple_prompts_new)
    }

    LibrarySheet(show = show, title = title, onDismiss = onDismiss, onDismissFinished = onDismissFinished) {
        if (target == null) return@LibrarySheet
        SettingsGroupCard {
            Column(
                modifier = Modifier.padding(MapleDimens.CardContentPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SettingsTextField(
                    label = stringResource(R.string.maple_library_field_name),
                    value = name,
                    inputTransformation = null,
                    onChange = { value ->
                        name = value
                        if (!slugEdited) slug = CommunityLibraryStore.suggestSlug(value)
                        error = null
                    },
                )
                SettingsTextField(
                    label = stringResource(R.string.maple_library_field_description),
                    value = description,
                    singleLine = false,
                    onChange = {
                        description = it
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
            onSelect = { selected -> if (selected != null) scenario = selected },
            includeAll = false,
        )
        SmallTitle(text = stringResource(R.string.maple_prompts_body_count, PromptDocument.normalizeBody(body).length, PromptDocument.BODY_MAX))
        PromptBodySection(body = body, stateKey = show to target, maxHeight = bodyMaxHeight) {
            PromptBodyEditor(
                value = body,
                enabled = !busy,
                onValueChange = {
                    body = it
                    error = null
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
                scrollable = false,
            )
        }
        MapleInlineError(message = error, modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal))

        if (target is PromptEditorTarget.New || target is PromptEditorTarget.Saved) {
            SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.maple_prompts_save_local),
                    summary = stringResource(R.string.maple_prompts_save_local_summary),
                    icon = Icons.Rounded.Save,
                    primary = true,
                    onClick = {
                        if (PromptDocument.normalizeBody(body).isEmpty()) {
                            error = bodyMissing
                            return@MapleActionRow
                        }
                        val existing = (target as? PromptEditorTarget.Saved)?.prompt
                        store.savePrompt(
                            SavedPrompt(
                                id = existing?.id ?: store.newSavedPromptId(),
                                name = name.trim(),
                                scenario = scenario.key,
                                description = description.trim(),
                                tags = splitTags(tags),
                                language = initial.language,
                                body = PromptDocument.normalizeBody(body),
                                sourceId = existing?.sourceId,
                                sourceSha = existing?.sourceSha,
                            ),
                        )
                        onDismiss()
                    },
                )
                val normalized = PromptDocument.normalizeBody(body)
                val inUse = normalized.isNotEmpty() && systemPrompt.saved == normalized
                MapleActionRow(
                    text = stringResource(if (inUse) R.string.maple_prompts_in_use else R.string.maple_prompts_apply),
                    summary = stringResource(R.string.maple_prompts_apply_summary),
                    icon = Icons.Rounded.CheckCircle,
                    enabled = !inUse && normalized.isNotEmpty() && systemPrompt.saved != null,
                    loading = systemPrompt.saving,
                    onClick = { onApply(normalized) },
                )
                if (target is PromptEditorTarget.Saved) {
                    MapleActionRow(
                        text = stringResource(R.string.maple_library_delete),
                        icon = Icons.Rounded.Delete,
                        destructive = true,
                        onClick = {
                            store.deleteSavedPrompt(target.prompt.id)
                            onDismiss()
                        },
                    )
                }
            }
        }

        SmallTitle(text = stringResource(R.string.maple_prompts_submit_title))
        SettingsGroupCard {
            val login = (account as? GitHubAccountState.SignedIn)?.login
            if (fixedSlug == null) {
                Column(modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding).padding(top = MapleDimens.CardContentPadding)) {
                    SettingsTextField(
                        label = stringResource(R.string.maple_library_field_slug),
                        value = slug,
                        onChange = {
                            slug = it.lowercase()
                            slugEdited = true
                            error = null
                        },
                    )
                }
            }
            LibraryFieldLabel(
                text = stringResource(
                    R.string.maple_prompts_submit_path,
                    LibraryKind.Prompts.itemPath(login?.lowercase() ?: "<github>", slug),
                ),
            )
            MapleActionRow(
                text = stringResource(
                    when (target) {
                        is PromptEditorTarget.UpdatePublished -> R.string.maple_prompts_submit_update
                        is PromptEditorTarget.Resubmit -> R.string.maple_library_resubmit
                        else -> R.string.maple_prompts_submit
                    },
                ),
                summary = stringResource(
                    when {
                        login == null -> R.string.maple_library_submit_needs_account
                        target is PromptEditorTarget.UpdatePublished -> R.string.maple_prompts_submit_update_summary
                        else -> R.string.maple_prompts_submit_summary
                    },
                ),
                icon = Icons.Rounded.CloudUpload,
                primary = target is PromptEditorTarget.UpdatePublished || target is PromptEditorTarget.Resubmit,
                enabled = login != null && !busy,
                loading = busy,
                onClick = {
                    val issue = PromptDocument.validate(draft) ?: store.slugIssue(LibraryKind.Prompts, slug)
                    if (issue != null) {
                        error = issue
                        return@MapleActionRow
                    }
                    store.submitPrompt(draft, slug, (target as? PromptEditorTarget.Resubmit)?.detail)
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
