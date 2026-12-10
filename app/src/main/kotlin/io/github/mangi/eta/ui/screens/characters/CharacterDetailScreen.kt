package io.github.mangi.eta.ui.screens.characters

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.roleplay.CharacterCardFormat
import io.github.mangi.eta.agent.roleplay.CharacterMacros
import io.github.mangi.eta.agent.roleplay.RoleplayBinding
import io.github.mangi.eta.ui.state.CharacterLibraryStore
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ItemDescriptionDialog
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun greetingTitle(index: Int): String =
    if (index == 0) stringResource(R.string.character_greeting_default)
    else stringResource(R.string.character_greeting_numbered, index + 1)

private sealed interface CharacterPreviewTitle {
    data object Description : CharacterPreviewTitle
    data class Greeting(val index: Int) : CharacterPreviewTitle
}

@Composable
private fun CharacterPreviewTitle.resolve(): String = when (this) {
    CharacterPreviewTitle.Description -> stringResource(R.string.character_section_description)
    is CharacterPreviewTitle.Greeting -> greetingTitle(index)
}

private data class CharacterTextPreview(val title: CharacterPreviewTitle, val text: String)
private data class CharacterDisplayText(val description: String, val greetings: List<String>)

@Composable
internal fun CharacterDetailScreen(
    id: String,
    store: CharacterLibraryStore,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
    onStart: (RoleplayBinding, String) -> Unit,
) {
    var showCompatibility by rememberSaveable(id) { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable(id) { mutableStateOf(false) }
    var preview by remember(id) { mutableStateOf<CharacterTextPreview?>(null) }
    var retainedPreview by remember(id) { mutableStateOf<CharacterTextPreview?>(null) }
    if (preview != null) retainedPreview = preview
    val pngExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        if (it != null) store.export(id, CharacterCardFormat.PNG, it)
    }
    val jsonExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) store.export(id, CharacterCardFormat.JSON, it)
    }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) store.changeAvatar(id, uri)
    }
    val profile = store.profileFor(id)
    val defaultUserName = stringResource(R.string.character_default_user_name)
    val userName = if (store.usePersona) store.persona.name.ifBlank { defaultUserName } else defaultUserName
    val cardKey = PageDataKey(profile?.card)
    var expandedText by remember(cardKey, userName) { mutableStateOf<CharacterDisplayText?>(null) }
    LaunchedEffect(cardKey, userName) {
        val card = profile?.card ?: return@LaunchedEffect
        expandedText = withContext(Dispatchers.Default) {
            CharacterDisplayText(
                description = CharacterMacros.expand(card.description, card, userName),
                greetings = (listOf(card.firstMessage) + card.alternateGreetings)
                    .map { CharacterMacros.expand(it, card, userName) },
            )
        }
    }
    val exportFallbackName = stringResource(R.string.character_export_default_basename)
    val usePersonaTitle = stringResource(R.string.character_detail_use_persona)
    val personaNameSummary = store.persona.name.ifBlank { stringResource(R.string.character_persona_name_unset) }
    val editPersonaTitle = stringResource(R.string.character_detail_edit_persona)
    val greetingsSectionTitle = stringResource(R.string.character_section_greetings)
    val editCharacterTitle = stringResource(R.string.character_action_edit)
    val memoryTitle = stringResource(R.string.character_memory_title)
    val memorySummary = stringResource(R.string.character_detail_memory_summary)
    val duplicateTitle = stringResource(R.string.character_action_duplicate)
    val exportPngTitle = stringResource(R.string.character_action_export_png)
    val exportJsonTitle = stringResource(R.string.character_action_export_json)
    val compatibilityTitle = stringResource(R.string.character_detail_compatibility_title)
    val compatibilitySummary = if (store.compatibilityWarnings.isNotEmpty()) {
        pluralStringResource(
            R.plurals.character_detail_compatibility_summary,
            store.compatibilityWarnings.size,
            store.compatibilityWarnings.size,
        )
    } else ""
    val deleteCharacterTitle = stringResource(R.string.character_action_delete)
    val deleteConfirmText = stringResource(R.string.action_delete)
    val deleteMessage = profile?.let {
        stringResource(R.string.character_delete_confirm_message, it.card.name)
    }.orEmpty()
    val activePreview = preview ?: retainedPreview
    val activePreviewTitle = activePreview?.title?.resolve().orEmpty()
    val haptics = rememberMapleHaptics()

    ScaffoldPage(
        title = "",
        onBack = onBack,
        compactTitle = true,
        overlay = {
            GlassDialog(
                show = showDeleteConfirm && profile != null,
                backdrop = currentGlassOverlayBackdrop(),
                title = deleteCharacterTitle,
                summary = deleteMessage,
                onDismissRequest = { showDeleteConfirm = false },
            ) {
                DialogActions(
                    confirmText = deleteConfirmText,
                    destructive = true,
                    confirmEnabled = !store.busy && profile != null,
                    onCancel = { showDeleteConfirm = false },
                    onConfirm = {
                        showDeleteConfirm = false
                        store.delete(id) { onBack() }
                    },
                )
            }
            ItemDescriptionDialog(
                show = preview != null,
                title = activePreviewTitle,
                description = activePreview?.text.orEmpty(),
                onDismiss = { preview = null },
            )
        },
    ) {
        if (profile == null) {
            item(key = "load_state") {
                // 读取中给转圈，读取失败给出原因与重试，不停在一句静态文案上。
                MapleCrossfade(state = store.isLoadingDetail, modifier = mapleAnimateItem()) { loading ->
                    if (loading) {
                        MapleLoadingState(text = stringResource(R.string.character_detail_loading))
                    } else {
                        MapleErrorState(
                            message = stringResource(R.string.character_detail_load_failed),
                            onAction = { store.loadDetail(id) },
                        )
                    }
                }
            }
            return@ScaffoldPage
        }
        item(key = "hero") {
            CharacterHero(
                profile = profile,
                busy = store.busy,
                onChangeAvatar = { avatarPicker.launch("image/*") },
                onToggleFavorite = { store.toggleFavorite(id) },
                onStart = { store.startConversation(id, onStart) },
                onReadDescription = {
                    expandedText?.let { preview = CharacterTextPreview(CharacterPreviewTitle.Description, it.description) }
                },
                description = expandedText?.description ?: stringResource(R.string.maple_state_loading),
            )
        }
        settingsGroup(key = "persona") {
            SwitchPreference(
                title = usePersonaTitle,
                summary = personaNameSummary,
                checked = store.usePersona,
                onCheckedChange = { store.usePersona = it },
            )
            ArrowPreference(
                title = editPersonaTitle,
                onClick = {
                    haptics.click()
                    onNavigate(AppRoute.CharacterPersona)
                },
            )
        }
        item(key = "greetings") {
            SmallTitle(greetingsSectionTitle)
            val greetings = expandedText?.greetings
            if (greetings == null) {
                MapleLoadingState(text = stringResource(R.string.maple_state_loading))
            } else {
                GreetingPager(
                    greetings = greetings,
                    selected = store.greetingIndex,
                    onSelect = { store.greetingIndex = it },
                    onRead = { index -> preview = CharacterTextPreview(CharacterPreviewTitle.Greeting(index), greetings[index]) },
                )
            }
        }
        settingsGroup(key = "management", titleRes = R.string.character_detail_section_manage) {
            ArrowPreference(title = editCharacterTitle, enabled = !store.busy, onClick = {
                haptics.click()
                store.prepareEditor(id)
                onNavigate(AppRoute.CharacterEditor(id))
            })
            ArrowPreference(title = memoryTitle, summary = memorySummary, onClick = {
                haptics.click()
                onNavigate(AppRoute.CharacterMemory(id))
            })
            ArrowPreference(title = duplicateTitle, enabled = !store.busy, onClick = {
                haptics.click()
                store.duplicate(id) {
                    haptics.confirm()
                    onNavigate(AppRoute.CharacterDetail(it))
                }
            })
            ArrowPreference(
                title = exportPngTitle,
                enabled = !store.busy,
                onClick = {
                    haptics.click()
                    pngExporter.launch(characterExportName(profile.card.name, "png", exportFallbackName))
                },
            )
            ArrowPreference(
                title = exportJsonTitle,
                enabled = !store.busy,
                onClick = {
                    haptics.click()
                    jsonExporter.launch(characterExportName(profile.card.name, "json", exportFallbackName))
                },
            )
        }
        if (store.compatibilityWarnings.isNotEmpty()) {
            settingsGroup(key = "compatibility") {
                ArrowPreference(
                    title = compatibilityTitle,
                    summary = compatibilitySummary,
                    onClick = {
                        haptics.click()
                        showCompatibility = !showCompatibility
                    },
                )
                MapleExpand(visible = showCompatibility) {
                    Column {
                        store.compatibilityWarnings.forEach { warning ->
                            Text(
                                text = warning,
                                modifier = Modifier.padding(horizontal = MapleDimens.CardContentPadding, vertical = 8.dp),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    }
                }
            }
        }
        settingsGroup(key = "danger") {
            ArrowPreference(
                title = deleteCharacterTitle,
                titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
                enabled = !store.busy,
                onClick = {
                    haptics.click()
                    showDeleteConfirm = true
                },
            )
        }
    }
}

private fun characterExportName(name: String, extension: String, fallbackBaseName: String): String {
    val basename = name.map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }
        .joinToString("").trim().trimEnd('.').take(64).ifBlank { fallbackBaseName }
    return "$basename.$extension"
}
