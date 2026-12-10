package io.github.mangi.eta.ui.screens.characters

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.roleplay.CharacterBookEntryDraft
import io.github.mangi.eta.agent.roleplay.CharacterWorldbook
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.state.CharacterLibraryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
private fun CharacterWorldbookEntryEditor(
    entry: CharacterBookEntryDraft,
    enabled: Boolean,
    unsupported: List<String>,
    onChange: (CharacterBookEntryDraft) -> Unit,
    onDelete: () -> Unit,
) {
    if (unsupported.isNotEmpty()) {
        val semicolonSep = stringResource(R.string.character_list_separator_semicolon)
        Text(
            stringResource(R.string.character_worldbook_entry_unsupported_notice, unsupported.joinToString(semicolonSep)),
            style = MiuixTheme.textStyles.body2,
            modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 8.dp),
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
    val contentLabel = stringResource(R.string.character_worldbook_field_content)
    CharacterFieldGroupLabel(contentLabel)
    CharacterTextField(stringResource(R.string.character_worldbook_entry_title_label), entry.name, { onChange(entry.copy(name = it)) }, enabled, singleLine = true)
    CharacterTextField(contentLabel, entry.content, { onChange(entry.copy(content = it)) }, enabled, minLines = 4)
    CharacterFieldGroupLabel(stringResource(R.string.character_worldbook_group_trigger))
    CharacterTextField(stringResource(R.string.character_worldbook_primary_keys_label), entry.keys.joinToString("\n"), { onChange(entry.copy(keys = it.lines())) }, enabled)
    CharacterTextField(stringResource(R.string.character_worldbook_secondary_keys_label), entry.secondaryKeys.joinToString("\n"), { onChange(entry.copy(secondaryKeys = it.lines())) }, enabled)
    SwitchPreference(
        title = stringResource(R.string.character_worldbook_selective_title),
        checked = entry.selective,
        enabled = enabled,
        onCheckedChange = { onChange(entry.copy(selective = it)) },
    )
    CharacterFieldGroupLabel(stringResource(R.string.character_worldbook_group_insertion))
    SwitchPreference(
        title = stringResource(R.string.character_worldbook_constant_title),
        checked = entry.constant,
        enabled = enabled,
        onCheckedChange = { onChange(entry.copy(constant = it)) },
    )
    SwitchPreference(
        title = stringResource(R.string.character_worldbook_before_char_title),
        summary = stringResource(R.string.character_worldbook_before_char_summary),
        checked = entry.position == "before_char",
        enabled = enabled,
        onCheckedChange = { onChange(entry.copy(position = if (it) "before_char" else "after_char")) },
    )
    CharacterTextField(stringResource(R.string.character_worldbook_insertion_order_label), entry.insertionOrder.toString(), { value ->
        value.toIntOrNull()?.takeIf { it >= 0 }?.let { onChange(entry.copy(insertionOrder = it)) }
    }, enabled, singleLine = true)
    TextButton(
        text = stringResource(R.string.character_worldbook_remove_entry),
        enabled = enabled,
        onClick = rememberHapticClick(onDelete),
        cornerRadius = MapleDimens.ButtonCorner,
        minHeight = MapleDimens.ButtonHeight,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.CardContentPadding, vertical = 10.dp),
    )
}

private fun optionalNonNegativeInt(value: String, onValue: (Int?) -> Unit) {
    if (value.isBlank()) onValue(null)
    else value.toIntOrNull()?.takeIf { it >= 0 }?.let(onValue)
}

internal fun LazyListScope.characterWorldbookSection(
    store: CharacterLibraryStore,
    advanced: Boolean,
    expanded: Boolean,
    expandedEntry: Int?,
    onToggleExpanded: () -> Unit,
    onExpandEntry: (Int?) -> Unit,
) {
    val card = store.draft ?: return
    val book = store.editorWorldbook
    val enabled = !store.busy
    characterEditorItem("worldbook-title", advanced) {
        CharacterSectionHeader(stringResource(R.string.character_worldbook_section))
    }
    characterEditorItem("worldbook-expand", advanced) {
        val summary = if (book == null) {
            stringResource(R.string.character_editor_loading)
        } else {
            val countText = pluralStringResource(R.plurals.character_worldbook_entry_count, book.entries.size, book.entries.size)
            val toggleText = stringResource(if (expanded) R.string.character_worldbook_collapse else R.string.character_worldbook_expand_edit)
            stringResource(R.string.character_worldbook_summary_format, countText, toggleText)
        }
        ExpandableSectionCard(
            title = stringResource(R.string.character_worldbook_embedded),
            summary = summary,
            expanded = expanded,
            onToggle = onToggleExpanded,
        )
    }
    // 收起时不注册成千上万个零高度条目，避免 Lazy 为填满视口仍组合全部条目。
    if (!advanced || !expanded) return
    if (book == null) {
        characterEditorItem("worldbook-loading", true) {
            if (store.isLoadingWorldbook) {
                MapleLoadingState(text = stringResource(R.string.character_editor_loading))
            } else {
                MapleErrorState(
                    message = stringResource(R.string.character_editor_load_failed),
                    onAction = store::loadWorldbook,
                )
            }
        }
        return
    }
    characterEditorItem("worldbook-name", true) {
            CharacterTextField(stringResource(R.string.character_worldbook_name_label), book.name, { value -> store.updateWorldbook { it.copy(name = value) } }, enabled, singleLine = true)
    }
    characterEditorItem("worldbook-depth", true) {
            CharacterTextField(stringResource(R.string.character_worldbook_scan_depth_label), book.scanDepth?.toString().orEmpty(), { value ->
                optionalNonNegativeInt(value) { number -> store.updateWorldbook { it.copy(scanDepth = number) } }
            }, enabled, singleLine = true)
    }
    characterEditorItem("worldbook-budget", true) {
            CharacterTextField(stringResource(R.string.character_worldbook_token_budget_label), book.tokenBudget?.toString().orEmpty(), { value ->
                optionalNonNegativeInt(value) { number -> store.updateWorldbook { it.copy(tokenBudget = number) } }
            }, enabled, singleLine = true)
    }
    characterEditorItem("worldbook-recursive", true) {
            SettingsGroupCard {
                SwitchPreference(
                    title = stringResource(R.string.character_worldbook_recursive_title),
                    summary = stringResource(R.string.character_worldbook_recursive_summary),
                    checked = book.recursiveScanning == true,
                    enabled = enabled,
                    onCheckedChange = { value -> store.updateWorldbook { it.copy(recursiveScanning = value) } },
                )
            }
    }
    characterEditorItem("worldbook-entries-title", true) {
            CharacterSectionHeader(stringResource(R.string.character_worldbook_entries_section))
    }
    itemsIndexed(book.entries, key = { index, _ -> "worldbook-entry-$index" }, contentType = { _, _ -> "worldbook-entry" }) { index, entry ->
        // 仅为真实进入视口的条目准备兼容信息；输入草稿不等这项派生结果。
        val unsupported by produceState(emptyList<String>(), PageDataKey(entry)) {
            value = withContext(Dispatchers.Default) {
                CharacterWorldbook.unsupportedEntries(card.withWorldbook(book.copy(entries = listOf(entry))))
                    .firstOrNull()?.reasons.orEmpty()
            }
        }
        MapleExpand(visible = true, modifier = mapleAnimateItem()) {
                val haptics = rememberMapleHaptics()
                val semicolonSep = stringResource(R.string.character_list_separator_semicolon)
                val commaSep = stringResource(R.string.character_list_separator_comma)
                val entryTitle = entry.name.take(120).ifBlank { stringResource(R.string.character_worldbook_entry_default_title, index + 1) }
                val entrySummary = when {
                    !entry.enabled -> stringResource(R.string.character_worldbook_entry_disabled)
                    unsupported.isNotEmpty() -> stringResource(
                        R.string.character_worldbook_entry_skipped,
                        unsupported.joinToString(semicolonSep),
                    )
                    entry.constant -> stringResource(R.string.character_worldbook_entry_always_in_context)
                    else -> entry.keys.take(4).joinToString(commaSep).take(160)
                        .ifBlank { stringResource(R.string.character_worldbook_entry_no_keys) }
                }
                val onToggleEntry: (Boolean) -> Unit = { value ->
                    store.updateWorldbook { current ->
                        current.copy(entries = current.entries.toMutableList().apply { this[index] = entry.copy(enabled = value) })
                    }
                }
                SettingsGroupCard {
                    ArrowPreference(
                        title = entryTitle,
                        summary = entrySummary,
                        onClick = {
                            haptics.click()
                            onExpandEntry(if (expandedEntry == index) null else index)
                        },
                        endActions = {
                            Switch(
                                checked = entry.enabled,
                                enabled = enabled,
                                onCheckedChange = onToggleEntry,
                            )
                        },
                    )
                    MapleExpand(visible = expandedEntry == index) {
                        Column {
                            CharacterWorldbookEntryEditor(
                                entry = entry,
                                enabled = enabled,
                                unsupported = unsupported,
                                onChange = { updated ->
                                    store.updateWorldbook { current ->
                                        current.copy(entries = current.entries.toMutableList().apply { this[index] = updated })
                                    }
                                },
                                onDelete = {
                                    onExpandEntry(null)
                                    store.updateWorldbook { current ->
                                        current.copy(entries = current.entries.filterIndexed { i, _ -> i != index })
                                    }
                                },
                            )
                        }
                    }
                }
        }
    }
    characterEditorItem("worldbook-add-entry", true) {
            MapleSecondaryButton(
                text = stringResource(R.string.character_worldbook_add_entry),
                onClick = {
                    val newIndex = book.entries.size
                    store.updateWorldbook { it.copy(entries = it.entries + CharacterBookEntryDraft()) }
                    onExpandEntry(newIndex)
                },
                enabled = enabled,
                modifier = Modifier
                    .padding(horizontal = CharacterCardPadding)
                    .padding(bottom = MapleDimens.GroupSpacing),
            )
    }
}
