package io.github.mangi.eta.ui.screens.lore

import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.lore.LoreBookCodec
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch

/**
 * 世界书列表：每本书一行，开关决定是否对所有会话生效，点按进入条目编辑。
 * 新建与导入是列表下方的两行动作；导入结果（成功的条目数或失败原因）写在动作行下面。
 */
@Composable
internal fun LoreBooksScreen(
    onBack: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val data by ContextExtensionsRepository.state.collectAsStateWithLifecycle()
    val loadError by ContextExtensionsRepository.loadError.collectAsStateWithLifecycle()
    var showCreate by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var importedSummary by remember { mutableStateOf<String?>(null) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        actionError = null
        importedSummary = null
        scope.launch {
            val result = runCatching {
                val book = withContext(Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                        input.readNBytes(LoreBookCodec.MAX_IMPORT_BYTES + 1)
                    } ?: throw LoreBookCodec.ImportException(LoreBookCodec.Problem.EMPTY)
                    val fallbackName = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.')
                        ?.takeIf { it.isNotBlank() } ?: resources.getString(R.string.maple_lore_untitled_book)
                    LoreBookCodec.decode(bytes, fallbackName)
                }
                ContextExtensionsRepository.addBooks(listOf(book)).getOrThrow()
                book
            }
            importing = false
            result.onSuccess { book ->
                haptics.confirm()
                importedSummary = resources.getQuantityString(
                    R.plurals.maple_lore_imported, book.entries.size, book.name, book.entries.size,
                )
            }.onFailure { failure ->
                haptics.reject()
                actionError = loreFailureText(resources, failure)
            }
        }
    }

    ScaffoldPage(title = stringResource(R.string.maple_lore_title), onBack = onBack) {
        item(key = "lore_intro") { LoreNote(stringResource(R.string.maple_lore_intro), modifier = mapleAnimateItem()) }
        val problem = loadError
        if (problem != null) {
            item(key = "lore_load_error") {
                MapleErrorState(
                    message = stringResource(R.string.maple_lore_load_failed, problem),
                    onAction = { scope.launch { ContextExtensionsRepository.reload() } },
                    modifier = mapleAnimateItem(),
                )
            }
            return@ScaffoldPage
        }
        item(key = "lore_books_title", contentType = "settings_group_title") {
            SmallTitle(text = stringResource(R.string.maple_lore_group_books), modifier = mapleAnimateItem())
        }
        if (data.books.isEmpty()) {
            settingsGroup(key = "lore_books") {
                ListEmptyState(
                    title = stringResource(R.string.maple_lore_empty),
                    summary = stringResource(R.string.maple_lore_empty_summary),
                    icon = Icons.Rounded.AutoStories,
                )
            }
        }
        itemsIndexed(data.books, key = { _, book -> "lore_book_${book.id}" }, contentType = { _, _ -> "settings_group_row" }) { index, book ->
            PreferenceGroupItem(
                isFirst = index == 0,
                isLast = index == data.books.lastIndex,
                modifier = mapleAnimateItem(),
            ) {
                LoreBookRow(
                    book = book,
                    onOpen = { onOpenBook(book.id) },
                    onToggle = { enabled ->
                        scope.launch {
                            ContextExtensionsRepository.setBookEnabled(book.id, enabled)
                                .onFailure { actionError = loreFailureText(resources, it) }
                        }
                    },
                )
            }
        }
        settingsGroup(key = "lore_actions") {
            MapleActionRow(
                text = stringResource(R.string.maple_lore_create),
                icon = Icons.Rounded.Add,
                primary = true,
                onClick = {
                    actionError = null
                    showCreate = true
                },
            )
            MapleActionRow(
                text = stringResource(R.string.maple_lore_import),
                summary = stringResource(R.string.maple_lore_import_summary),
                icon = Icons.Rounded.FileOpen,
                loading = importing,
                onClick = {
                    actionError = null
                    importLauncher.launch(arrayOf("application/json", "text/plain", "image/png", "application/octet-stream"))
                },
            )
            MapleExpand(visible = importedSummary != null) {
                BasicComponent(
                    title = importedSummary.orEmpty(),
                    endActions = { StatusText(text = stringResource(R.string.maple_lore_import_done), tone = MapleTone.Positive) },
                )
            }
            MapleInlineError(message = actionError)
        }
    }

    LoreTextDialog(
        show = showCreate,
        title = stringResource(R.string.maple_lore_create),
        label = stringResource(R.string.maple_lore_field_book_name),
        initial = "",
        confirmText = stringResource(R.string.maple_lore_create_confirm),
        validate = { if (it.isBlank()) "" else null },
        onDismiss = { showCreate = false },
        onConfirm = { name ->
            showCreate = false
            val book = LoreBook(id = ContextExtensionsRepository.newId(), name = name)
            scope.launch {
                ContextExtensionsRepository.upsertBook(book)
                    .onSuccess { onOpenBook(book.id) }
                    .onFailure { actionError = loreFailureText(resources, it) }
            }
        },
    )
}

@Composable
private fun LoreBookRow(book: LoreBook, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    val enabledEntries = book.entries.count { it.enabled }
    val constantEntries = book.entries.count { it.enabled && it.constant }
    val counts = if (constantEntries > 0) {
        pluralStringResource(R.plurals.maple_lore_book_counts_constant, enabledEntries, enabledEntries, constantEntries)
    } else {
        pluralStringResource(R.plurals.maple_lore_book_counts, enabledEntries, enabledEntries)
    }
    BasicComponent(
        title = book.name,
        summary = listOf(counts, book.description.lineSequence().firstOrNull().orEmpty())
            .filter { it.isNotBlank() }
            .joinToString("\n"),
        startAction = { SettingsIcon(Icons.Rounded.AutoStories, enabled = book.enabled) },
        endActions = { Switch(checked = book.enabled, onCheckedChange = onToggle) },
        onClick = onOpen,
    )
}

/** 把导入与存储失败换成本地文案；其余错误直接给出系统返回的原因。 */
internal fun loreFailureText(resources: Resources, failure: Throwable): String {
    if (failure is LoreBookCodec.ImportException) {
        return resources.getString(
            when (failure.problem) {
                LoreBookCodec.Problem.EMPTY -> R.string.maple_lore_import_empty
                LoreBookCodec.Problem.TOO_LARGE -> R.string.maple_lore_import_too_large
                LoreBookCodec.Problem.NOT_JSON -> R.string.maple_lore_import_not_json
                LoreBookCodec.Problem.NO_BOOK -> R.string.maple_lore_import_no_book
                LoreBookCodec.Problem.NO_ENTRIES -> R.string.maple_lore_import_no_entries
                LoreBookCodec.Problem.TOO_MANY_ENTRIES -> R.string.maple_lore_import_too_many
            },
        )
    }
    return when (failure.message) {
        "max_books" -> resources.getString(R.string.maple_lore_limit_books, ContextExtensionsRepository.MAX_BOOKS)
        "max_entries" -> resources.getString(R.string.maple_lore_limit_entries, ContextExtensionsRepository.MAX_ENTRIES_PER_BOOK)
        "max_rules" -> resources.getString(R.string.maple_lore_limit_rules, ContextExtensionsRepository.MAX_REGEX_RULES)
        "max_quick_messages" -> resources.getString(R.string.maple_lore_limit_quick, ContextExtensionsRepository.MAX_QUICK_MESSAGES)
        "missing_book" -> resources.getString(R.string.maple_lore_book_missing)
        null, "" -> resources.getString(R.string.maple_lore_save_failed_unknown)
        else -> resources.getString(R.string.maple_lore_save_failed, failure.message)
    }
}
