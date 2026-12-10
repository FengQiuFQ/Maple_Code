package io.github.mangi.eta.ui.screens.lore

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.lore.LoreKeyMatcher
import io.github.mangi.eta.data.lore.ContextExtensionsRepository
import io.github.mangi.eta.data.lore.LoreBook
import io.github.mangi.eta.data.lore.LoreEntry
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.data.lore.LoreRole
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.components.rememberUnsavedChangesBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference

private val DEPTH_STEPS = listOf(0, 1, 2, 3, 4, 6, 8, 10, 15, 20)
private val ENTRY_SCAN_STEPS = listOf(-1, 1, 2, 3, 4, 6, 8, 10, 15, 20, 30, 50)

/** 编辑中的条目：文本字段保留原始输入，保存时再解析关键词与数字。 */
private data class LoreEntryDraft(
    val name: String,
    val keys: String,
    val secondaryKeys: String,
    val selective: Boolean,
    val content: String,
    val enabled: Boolean,
    val constant: Boolean,
    val useRegex: Boolean,
    val caseSensitive: Boolean,
    val position: LorePosition,
    val depth: Int,
    val role: LoreRole,
    val priority: String,
    val order: String,
    val scanDepth: Int?,
) {
    fun toEntry(id: String) = LoreEntry(
        id = id,
        name = name.trim(),
        keys = parseKeys(keys),
        secondaryKeys = parseKeys(secondaryKeys),
        selective = selective && parseKeys(secondaryKeys).isNotEmpty(),
        content = content.trim(),
        enabled = enabled,
        constant = constant,
        useRegex = useRegex,
        caseSensitive = caseSensitive,
        position = position,
        depth = depth,
        role = role,
        priority = priority.trim().toIntOrNull() ?: 0,
        order = order.trim().toIntOrNull() ?: LoreEntry.DEFAULT_ORDER,
        scanDepth = scanDepth,
    )

    companion object {
        fun from(entry: LoreEntry?) = LoreEntryDraft(
            name = entry?.name.orEmpty(),
            keys = formatKeys(entry?.keys.orEmpty()),
            secondaryKeys = formatKeys(entry?.secondaryKeys.orEmpty()),
            selective = entry?.selective ?: false,
            content = entry?.content.orEmpty(),
            enabled = entry?.enabled ?: true,
            constant = entry?.constant ?: false,
            useRegex = entry?.useRegex ?: false,
            caseSensitive = entry?.caseSensitive ?: false,
            position = entry?.position ?: LorePosition.SYSTEM_END,
            depth = entry?.depth ?: LoreEntry.DEFAULT_DEPTH,
            role = entry?.role ?: LoreRole.SYSTEM,
            priority = (entry?.priority ?: 0).toString(),
            order = (entry?.order ?: LoreEntry.DEFAULT_ORDER).toString(),
            scanDepth = entry?.scanDepth,
        )
    }
}

/**
 * 条目编辑页。内容与触发条件在上，插入位置在下；返回时有未保存的改动会先询问。
 * 保存前校验：内容不能为空，非常驻条目至少要有一个关键词，正则关键词必须能编译。
 */
@Composable
internal fun LoreEntryEditorScreen(
    bookId: String,
    entryId: String?,
    onBack: () -> Unit,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val data by ContextExtensionsRepository.state.collectAsStateWithLifecycle()
    val book: LoreBook? = data.books.firstOrNull { it.id == bookId }
    val existing = entryId?.let { id -> book?.entries?.firstOrNull { it.id == id } }
    val stableId = rememberSaveable(bookId, entryId) { entryId ?: ContextExtensionsRepository.newId() }
    val baseline = remember(bookId, entryId, existing != null) { LoreEntryDraft.from(existing) }
    var draft by remember(bookId, entryId, existing != null) { mutableStateOf(baseline) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    var invalidRegex by remember(draft.useRegex, draft.keys, draft.secondaryKeys, draft.caseSensitive) {
        mutableStateOf<List<String>?>(if (draft.useRegex) null else emptyList())
    }
    LaunchedEffect(draft.useRegex, draft.keys, draft.secondaryKeys, draft.caseSensitive) {
        invalidRegex = withContext(Dispatchers.Default) {
            if (draft.useRegex) LoreKeyMatcher.invalidRegexKeys(parseKeys(draft.keys) + parseKeys(draft.secondaryKeys), draft.caseSensitive)
            else emptyList()
        }
    }
    val validation: String? = when {
        draft.content.isBlank() -> stringResource(R.string.maple_lore_entry_need_content)
        !draft.constant && parseKeys(draft.keys).isEmpty() -> stringResource(R.string.maple_lore_entry_need_keys)
        !invalidRegex.isNullOrEmpty() -> stringResource(R.string.maple_lore_entry_bad_regex, invalidRegex.orEmpty().joinToString(", "))
        else -> null
    }

    fun save(onSaved: () -> Unit) {
        if (validation != null || invalidRegex == null || saving || book == null) return
        saving = true
        saveError = null
        scope.launch {
            ContextExtensionsRepository.upsertEntry(bookId, draft.toEntry(stableId))
                .onSuccess {
                    haptics.confirm()
                    saving = false
                    onSaved()
                }
                .onFailure { failure ->
                    haptics.reject()
                    saving = false
                    saveError = loreFailureText(resources, failure)
                }
        }
    }

    val guardedBack = rememberUnsavedChangesBack(
        dirty = book != null && draft != baseline,
        onBack = onBack,
        onSave = { onSaved -> save(onSaved) },
        saving = saving,
    )

    ScaffoldPage(
        title = stringResource(if (existing == null) R.string.maple_lore_entry_create else R.string.maple_lore_entry_edit),
        onBack = guardedBack,
    ) {
        if (book == null || (entryId != null && existing == null)) {
            item(key = "entry_missing") {
                ListEmptyState(title = stringResource(R.string.maple_lore_entry_missing), modifier = mapleAnimateItem())
            }
            return@ScaffoldPage
        }
        item(key = "entry_content_title") { SmallTitle(stringResource(R.string.maple_lore_group_content), modifier = mapleAnimateItem()) }
        item(key = "entry_name") {
            LoreTextField(
                label = stringResource(R.string.maple_lore_field_entry_name),
                value = draft.name,
                onChange = { draft = draft.copy(name = it) },
                singleLine = true,
                modifier = mapleAnimateItem(),
            )
        }
        item(key = "entry_content") {
            LoreTextField(
                label = stringResource(R.string.maple_lore_field_content),
                value = draft.content,
                onChange = { draft = draft.copy(content = it) },
                minLines = 5,
                maxLines = 16,
                modifier = mapleAnimateItem(),
            )
        }

        settingsGroup(key = "entry_trigger", titleRes = R.string.maple_lore_group_trigger) {
            SwitchPreference(
                title = stringResource(R.string.maple_lore_entry_constant),
                summary = stringResource(R.string.maple_lore_entry_constant_summary),
                checked = draft.constant,
                onCheckedChange = { draft = draft.copy(constant = it) },
            )
            MapleExpand(visible = !draft.constant) {
                androidx.compose.foundation.layout.Column {
                    LoreTextField(
                        label = stringResource(R.string.maple_lore_field_keys),
                        value = draft.keys,
                        onChange = { draft = draft.copy(keys = it) },
                        minLines = 1,
                        maxLines = 4,
                        horizontalPadding = MapleDimens.CardContentPadding,
                        modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
                    )
                    SwitchPreference(
                        title = stringResource(R.string.maple_lore_entry_selective),
                        summary = stringResource(R.string.maple_lore_entry_selective_summary),
                        checked = draft.selective,
                        onCheckedChange = { draft = draft.copy(selective = it) },
                    )
                    MapleExpand(visible = draft.selective) {
                        LoreTextField(
                            label = stringResource(R.string.maple_lore_field_secondary_keys),
                            value = draft.secondaryKeys,
                            onChange = { draft = draft.copy(secondaryKeys = it) },
                            minLines = 1,
                            maxLines = 4,
                            horizontalPadding = MapleDimens.CardContentPadding,
                        )
                    }
                    SwitchPreference(
                        title = stringResource(R.string.maple_lore_entry_regex),
                        summary = stringResource(R.string.maple_lore_entry_regex_summary),
                        checked = draft.useRegex,
                        onCheckedChange = { draft = draft.copy(useRegex = it) },
                    )
                    SwitchPreference(
                        title = stringResource(R.string.maple_lore_entry_case),
                        checked = draft.caseSensitive,
                        onCheckedChange = { draft = draft.copy(caseSensitive = it) },
                    )
                    val scanIndex = ENTRY_SCAN_STEPS.indexOf(draft.scanDepth ?: -1).let { if (it < 0) 0 else it }
                    SteppedSliderPreference(
                        title = stringResource(R.string.maple_lore_entry_scan_depth),
                        summary = stringResource(R.string.maple_lore_entry_scan_depth_summary, book.scanDepth),
                        labels = ENTRY_SCAN_STEPS.map { if (it < 0) resources.getString(R.string.maple_lore_entry_scan_inherit) else it.toString() },
                        selectedIndex = scanIndex,
                        onSelectedIndexChange = { index ->
                            draft = draft.copy(scanDepth = ENTRY_SCAN_STEPS[index].takeIf { it >= 0 })
                        },
                    )
                }
            }
        }

        settingsGroup(key = "entry_placement", titleRes = R.string.maple_lore_group_placement) {
            val positions = LorePosition.entries
            GlassDropdownPreference(
                title = stringResource(R.string.maple_lore_entry_position),
                items = positions.map { it.label() },
                selectedIndex = positions.indexOf(draft.position),
                onSelectedIndexChange = { draft = draft.copy(position = positions[it]) },
                backdrop = currentGlassOverlayBackdrop(),
            )
            MapleExpand(visible = draft.position == LorePosition.AT_DEPTH) {
                androidx.compose.foundation.layout.Column {
                    val depthIndex = DEPTH_STEPS.indexOfFirst { it >= draft.depth }.let { if (it < 0) DEPTH_STEPS.lastIndex else it }
                    SteppedSliderPreference(
                        title = stringResource(R.string.maple_lore_entry_depth),
                        summary = stringResource(R.string.maple_lore_entry_depth_summary),
                        labels = DEPTH_STEPS.map(Int::toString),
                        selectedIndex = depthIndex,
                        onSelectedIndexChange = { draft = draft.copy(depth = DEPTH_STEPS[it]) },
                    )
                    val roles = LoreRole.entries
                    GlassDropdownPreference(
                        title = stringResource(R.string.maple_lore_entry_role),
                        items = roles.map { it.label() },
                        selectedIndex = roles.indexOf(draft.role),
                        onSelectedIndexChange = { draft = draft.copy(role = roles[it]) },
                        backdrop = currentGlassOverlayBackdrop(),
                    )
                }
            }
            LoreTextField(
                label = stringResource(R.string.maple_lore_field_order),
                value = draft.order,
                onChange = { value -> draft = draft.copy(order = value.filter { it.isDigit() || it == '-' }.take(6)) },
                singleLine = true,
                keyboardType = KeyboardType.Number,
                horizontalPadding = MapleDimens.CardContentPadding,
                modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
            )
            LoreTextField(
                label = stringResource(R.string.maple_lore_field_priority),
                value = draft.priority,
                onChange = { value -> draft = draft.copy(priority = value.filter { it.isDigit() || it == '-' }.take(6)) },
                singleLine = true,
                keyboardType = KeyboardType.Number,
                horizontalPadding = MapleDimens.CardContentPadding,
            )
        }
        item(key = "entry_placement_hint") {
            LoreNote(stringResource(R.string.maple_lore_placement_hint), modifier = mapleAnimateItem())
        }

        settingsGroup(key = "entry_enabled") {
            SwitchPreference(
                title = stringResource(R.string.maple_lore_entry_enabled),
                checked = draft.enabled,
                onCheckedChange = { draft = draft.copy(enabled = it) },
            )
        }

        item(key = "entry_save") {
            androidx.compose.foundation.layout.Column(modifier = mapleAnimateItem()) {
                MapleInlineError(message = validation?.takeIf { draft != baseline })
                MapleInlineError(message = saveError)
                MaplePrimaryButton(
                    text = stringResource(R.string.maple_lore_save),
                    onClick = { save(onBack) },
                    enabled = validation == null && invalidRegex != null,
                    loading = saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MapleDimens.PageHorizontal)
                        .padding(bottom = MapleDimens.GroupSpacing),
                )
            }
        }
        if (existing != null) {
            settingsGroup(key = "entry_delete") {
                MapleActionRow(
                    text = stringResource(R.string.maple_lore_entry_delete),
                    icon = Icons.Rounded.DeleteOutline,
                    destructive = true,
                    onClick = { confirmDelete = true },
                )
            }
        }
    }

    GlassDialog(
        show = confirmDelete,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_lore_entry_delete_title),
        summary = existing?.displayName?.takeIf { it.isNotBlank() },
        onDismissRequest = { confirmDelete = false },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.maple_lore_delete),
            onCancel = { confirmDelete = false },
            onConfirm = {
                confirmDelete = false
                val target = existing ?: return@DialogActions
                scope.launch {
                    ContextExtensionsRepository.deleteEntry(bookId, target.id)
                        .onSuccess { onBack() }
                        .onFailure { saveError = loreFailureText(resources, it) }
                }
            },
            destructive = true,
        )
    }
}
