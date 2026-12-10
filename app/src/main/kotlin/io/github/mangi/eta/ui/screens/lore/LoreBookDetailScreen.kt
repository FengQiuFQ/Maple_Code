package io.github.mangi.eta.ui.screens.lore

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.lore.LoreBookCodec
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val SCAN_DEPTH_STEPS = listOf(1, 2, 3, 4, 6, 8, 10, 15, 20, 30, 50)
private val BUDGET_STEPS = listOf(0, 500, 1_000, 2_000, 4_000, 8_000, 16_000, 32_000)
private const val SEARCH_THRESHOLD = 8

/**
 * 一本世界书：上面是本书的扫描与预算设置，中间是条目列表（条目多时可搜索），下面是新建、导出与删除。
 * 设置改动即时保存；条目在单独的编辑页里修改。
 */
@Composable
internal fun LoreBookDetailScreen(
    bookId: String,
    onBack: () -> Unit,
    onEditEntry: (entryId: String?) -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val data by ContextExtensionsRepository.state.collectAsStateWithLifecycle()
    val book = data.books.firstOrNull { it.id == bookId }
    var actionError by remember { mutableStateOf<String?>(null) }
    var exportStatus by remember { mutableStateOf<String?>(null) }
    var editingName by remember { mutableStateOf(false) }
    var editingDescription by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var query by rememberSaveable(bookId) { mutableStateOf("") }
    val entries = book?.entries.orEmpty()
    val shown = key(PageDataKey(entries), query) {
        if (query.isBlank()) entries else {
            val result by produceState<List<LoreEntry>?>(null) {
                value = withContext(Dispatchers.Default) { filterLoreEntries(entries, query) }
            }
            result
        }
    }

    fun save(transform: (LoreBook) -> LoreBook) {
        val current = book ?: return
        scope.launch {
            ContextExtensionsRepository.upsertBook(transform(current))
                .onFailure { actionError = loreFailureText(resources, it) }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val current = book
        if (uri == null || current == null) return@rememberLauncherForActivityResult
        exportStatus = null
        actionError = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt")
                        ?: error(resources.getString(R.string.maple_lore_export_unwritable))
                    output.use { it.write(LoreBookCodec.encode(current).toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess {
                haptics.confirm()
                exportStatus = resources.getString(R.string.maple_lore_export_done)
            }.onFailure { failure ->
                haptics.reject()
                actionError = resources.getString(R.string.maple_lore_export_failed, failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    ScaffoldPage(
        title = book?.name ?: stringResource(R.string.maple_lore_title),
        onBack = onBack,
    ) {
        if (book == null) {
            item(key = "lore_book_missing") {
                ListEmptyState(title = stringResource(R.string.maple_lore_book_missing), modifier = mapleAnimateItem())
            }
            return@ScaffoldPage
        }
        settingsGroup(key = "lore_book_settings", titleRes = R.string.maple_lore_group_book_settings) {
            SwitchPreference(
                title = stringResource(R.string.maple_lore_book_enabled),
                summary = stringResource(R.string.maple_lore_book_enabled_summary),
                checked = book.enabled,
                onCheckedChange = { enabled -> save { it.copy(enabled = enabled) } },
            )
            ArrowPreference(
                title = stringResource(R.string.maple_lore_field_book_name),
                summary = book.name,
                startAction = { SettingsIcon(Icons.Rounded.Edit) },
                onClick = { editingName = true },
            )
            ArrowPreference(
                title = stringResource(R.string.maple_lore_field_book_description),
                summary = book.description.ifBlank { stringResource(R.string.maple_lore_not_set) },
                startAction = { SettingsIcon(Icons.Rounded.Description) },
                onClick = { editingDescription = true },
            )
            val depthIndex = SCAN_DEPTH_STEPS.indexOfFirst { it >= book.scanDepth }.let { if (it < 0) SCAN_DEPTH_STEPS.lastIndex else it }
            SteppedSliderPreference(
                title = stringResource(R.string.maple_lore_scan_depth),
                summary = stringResource(R.string.maple_lore_scan_depth_summary),
                labels = SCAN_DEPTH_STEPS.map(Int::toString),
                selectedIndex = depthIndex,
                onSelectedIndexChange = { index -> save { it.copy(scanDepth = SCAN_DEPTH_STEPS[index]) } },
            )
            val budgetIndex = BUDGET_STEPS.indexOfFirst { it >= book.tokenBudget }.let { if (it < 0) BUDGET_STEPS.lastIndex else it }
            SteppedSliderPreference(
                title = stringResource(R.string.maple_lore_budget),
                summary = stringResource(R.string.maple_lore_budget_summary),
                labels = BUDGET_STEPS.map { if (it == 0) resources.getString(R.string.maple_lore_budget_auto) else it.toString() },
                selectedIndex = budgetIndex,
                onSelectedIndexChange = { index -> save { it.copy(tokenBudget = BUDGET_STEPS[index]) } },
            )
            SwitchPreference(
                title = stringResource(R.string.maple_lore_recursive),
                summary = stringResource(R.string.maple_lore_recursive_summary),
                checked = book.recursive,
                onCheckedChange = { recursive -> save { it.copy(recursive = recursive) } },
            )
        }

        item(key = "lore_entries_title") {
            SmallTitle(
                text = stringResource(R.string.maple_lore_group_entries, book.entries.size),
                modifier = mapleAnimateItem(),
            )
        }
        if (book.entries.size > SEARCH_THRESHOLD) {
            item(key = "lore_entries_search") {
                InputField(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = {},
                    expanded = false,
                    onExpandedChange = {},
                    label = stringResource(R.string.maple_lore_search_entries),
                    modifier = mapleAnimateItem()
                        .padding(horizontal = MapleDimens.PageHorizontal)
                        .padding(bottom = MapleDimens.GroupSpacing),
                )
            }
        }
        if (shown == null) {
            item(key = "lore_entries_loading") {
                MapleLoadingState(
                    text = stringResource(R.string.maple_state_loading),
                    modifier = mapleAnimateItem(),
                )
            }
        } else if (shown.isEmpty()) {
            settingsGroup(key = "lore_entries") {
                if (book.entries.isEmpty()) ListEmptyState(
                    title = stringResource(R.string.maple_lore_entries_empty),
                    summary = stringResource(R.string.maple_lore_entries_empty_summary),
                )
                else ListEmptyState(title = stringResource(R.string.maple_lore_search_no_match))
            }
        }
        if (shown != null) itemsIndexed(shown, key = { _, entry -> "lore_entry_${entry.id}" }, contentType = { _, _ -> "settings_group_row" }) { index, entry ->
            PreferenceGroupItem(
                isFirst = index == 0,
                isLast = index == shown.lastIndex,
                modifier = mapleAnimateItem(),
            ) {
                LoreEntryRow(
                    entry = entry,
                    onOpen = { onEditEntry(entry.id) },
                    onToggle = { enabled ->
                        scope.launch {
                            ContextExtensionsRepository.setEntryEnabled(book.id, entry.id, enabled)
                                .onFailure { actionError = loreFailureText(resources, it) }
                        }
                    },
                )
            }
        }
        settingsGroup(key = "lore_book_actions") {
            MapleActionRow(
                text = stringResource(R.string.maple_lore_entry_create),
                icon = Icons.Rounded.Add,
                primary = true,
                onClick = { onEditEntry(null) },
            )
            MapleActionRow(
                text = stringResource(R.string.maple_lore_export),
                summary = stringResource(R.string.maple_lore_export_summary),
                icon = Icons.Rounded.IosShare,
                enabled = book.entries.isNotEmpty(),
                onClick = { exportLauncher.launch(LoreBookCodec.suggestedFileName(book)) },
            )
            MapleExpand(visible = exportStatus != null) {
                BasicComponent(
                    title = exportStatus.orEmpty(),
                    endActions = { StatusText(text = stringResource(R.string.maple_lore_import_done), tone = MapleTone.Positive) },
                )
            }
            MapleActionRow(
                text = stringResource(R.string.maple_lore_delete_book),
                icon = Icons.Rounded.DeleteOutline,
                destructive = true,
                onClick = { confirmDelete = true },
            )
            MapleInlineError(message = actionError)
        }
    }

    val current = book ?: return
    LoreTextDialog(
        show = editingName,
        title = stringResource(R.string.maple_lore_field_book_name),
        label = stringResource(R.string.maple_lore_field_book_name),
        initial = current.name,
        validate = { if (it.isBlank()) "" else null },
        onDismiss = { editingName = false },
        onConfirm = { name ->
            editingName = false
            save { it.copy(name = name) }
        },
    )
    LoreTextDialog(
        show = editingDescription,
        title = stringResource(R.string.maple_lore_field_book_description),
        label = stringResource(R.string.maple_lore_field_book_description),
        initial = current.description,
        singleLine = false,
        onDismiss = { editingDescription = false },
        onConfirm = { description ->
            editingDescription = false
            save { it.copy(description = description) }
        },
    )
    GlassDialog(
        show = confirmDelete,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_lore_delete_book_title, current.name),
        summary = pluralStringResource(R.plurals.maple_lore_delete_book_summary, current.entries.size, current.entries.size),
        onDismissRequest = { confirmDelete = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_lore_delete),
            onCancel = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    ContextExtensionsRepository.deleteBook(current.id)
                        .onSuccess { onBack() }
                        .onFailure { actionError = loreFailureText(resources, it) }
                }
            },
            destructive = true,
        )
    }
}

@Composable
private fun LoreEntryRow(entry: LoreEntry, onOpen: () -> Unit, onToggle: (Boolean) -> Unit) {
    val trigger = if (entry.constant) {
        stringResource(R.string.maple_lore_entry_constant_short)
    } else {
        entry.keys.take(6).joinToString(", ").ifBlank { stringResource(R.string.maple_lore_entry_no_keys) }
    }
    val placement = when (entry.position) {
        LorePosition.AT_DEPTH -> stringResource(R.string.maple_lore_position_depth_short, entry.depth)
        else -> entry.position.label()
    }
    BasicComponent(
        title = entry.displayName.ifBlank { stringResource(R.string.maple_lore_entry_untitled) },
        summary = "$trigger\n$placement",
        startAction = {
            SettingsIcon(if (entry.constant) Icons.Rounded.PushPin else Icons.Rounded.Search, enabled = entry.enabled)
        },
        endActions = { Switch(checked = entry.enabled, onCheckedChange = onToggle) },
        onClick = onOpen,
    )
}

internal fun filterLoreEntries(entries: List<LoreEntry>, query: String): List<LoreEntry> {
    val needle = query.trim()
    if (needle.isEmpty()) return entries
    return entries.filter { entry ->
        entry.name.contains(needle, ignoreCase = true) ||
            entry.keys.any { it.contains(needle, ignoreCase = true) } ||
            entry.secondaryKeys.any { it.contains(needle, ignoreCase = true) } ||
            entry.content.contains(needle, ignoreCase = true)
    }
}
