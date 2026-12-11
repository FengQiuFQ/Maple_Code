package io.github.mangi.eta.ui.screens.providers

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.PageDataKey
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.data.model.ProviderSetting
import io.github.mangi.eta.data.model.ProviderSourceTypes
import io.github.mangi.eta.data.model.typeLabel
import io.github.mangi.eta.data.provider.BuiltinProviders
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ListEmptyState
import io.github.mangi.eta.ui.components.MapleLeafIcon
import io.github.mangi.eta.ui.components.PreferenceGroupItem
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.isMapleProvider
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.mapleAnimateContentSize
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.navigation.AppRoute
import io.github.mangi.eta.ui.navigation.NewProviderType
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

@Composable
internal fun ModelProviderListScreen(
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val providersFlow = remember { ProviderRepository.providersFlow() }
    val selectedProviderIdFlow = remember { RuntimeConfigRepository.selectedProviderIdFlow() }
    val initialProviders = remember { ProviderRepository.cachedProviders() }
    val initialSelectedProviderId = remember { RuntimeConfigRepository.cachedSelectedProviderId() }
    val providers by providersFlow.collectAsStateWithLifecycle(initialValue = initialProviders)
    val selectedProviderId by selectedProviderIdFlow.collectAsStateWithLifecycle(initialValue = initialSelectedProviderId)
    var searchQuery by remember { mutableStateOf("") }
    var providerToDelete by remember { mutableStateOf<ProviderSetting?>(null) }
    var retainedProviderToDelete by remember { mutableStateOf<ProviderSetting?>(null) }
    if (providerToDelete != null) retainedProviderToDelete = providerToDelete

    val haptics = rememberMapleHaptics()
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val preparedProviders by produceState<Pair<Map<String, String>, List<ProviderSetting>>?>(
        null, PageDataKey(providers), resources, configuration, searchQuery,
    ) {
        value = withContext(Dispatchers.Default) {
            val names = providers.associate { provider ->
                val nameRes = if (isMapleProvider(provider.id)) {
                    R.string.maple_brand_service_name
                } else {
                    BuiltinProviders.defaultNameRes(provider.id, provider.name)
                }
                provider.id to (nameRes?.let { resources.getString(it) } ?: provider.name)
            }
            val query = searchQuery.trim()
            names to providers.filter { provider ->
                val localizedName = names[provider.id] ?: provider.name
                query.isBlank() ||
                    provider.name.contains(query, ignoreCase = true) ||
                    localizedName.contains(query, ignoreCase = true) ||
                    provider.baseUrl.contains(query, ignoreCase = true) ||
                    provider.typeLabel.contains(query, ignoreCase = true)
            }
        }
    }
    val displayNames = preparedProviders?.first.orEmpty()
    val filteredProviders = preparedProviders?.second.orEmpty()

    val activeDeleteTarget = providerToDelete ?: retainedProviderToDelete
    val activeDeleteName = activeDeleteTarget?.let { target ->
        displayNames[target.id] ?: target.name
    }.orEmpty()
    val onConfirmDelete: () -> Unit = {
        scope.launch {
            activeDeleteTarget?.let { provider ->
                withContext(Dispatchers.IO) {
                    ProviderRepository.deleteProvider(provider.id)
                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                }
            }
            providerToDelete = null
        }
    }

    ScaffoldPage(title = stringResource(R.string.ui_model_provider_e8c7f5), onBack = onBack) {
        item(key = "search") {
            InputField(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                onSearch = {},
                expanded = false,
                onExpandedChange = {},
                label = stringResource(R.string.ui_search_provider_74e049),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MapleDimens.PageHorizontal)
                    .padding(top = 8.dp, bottom = 4.dp),
            )
        }

        item(key = "builtin_service_section") {
            MapleBuiltinProviderEntry(onNavigate = onNavigate)
        }

        item(key = "create_section") {
            ProviderSection(title = stringResource(R.string.ui_add_new_provider_74df54)) {
                ArrowPreference(
                    title = stringResource(R.string.catalog_i18n_title),
                    summary = stringResource(R.string.catalog_i18n_entry_summary),
                    startAction = {
                        SettingsIcon(
                            icon = Icons.Rounded.TravelExplore,
                            tint = MiuixTheme.colorScheme.primary,
                        )
                    },
                    onClick = {
                        haptics.click()
                        onNavigate(AppRoute.CommunityCatalog)
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.ui_added_openai_compatible_6bd471),
                    summary = stringResource(R.string.ui_support_chatgpt_deepseek_kimi_glm_qwen_etc_b31d02),
                    startAction = {
                        ProviderBrandIcon(ProviderSourceTypes.OPENAI)
                    },
                    onClick = {
                        haptics.click()
                        onNavigate(AppRoute.ModelProviderNew(NewProviderType.OpenAiCompatible))
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.ui_new_anthropic_db6098),
                    summary = stringResource(R.string.ui_support_anthropic_claude_official_or_compatible_api_de3f80),
                    startAction = {
                        ProviderBrandIcon(ProviderSourceTypes.ANTHROPIC)
                    },
                    onClick = {
                        haptics.click()
                        onNavigate(AppRoute.ModelProviderNew(NewProviderType.Anthropic))
                    },
                )
                ArrowPreference(
                    title = stringResource(R.string.provider_i18n_add_gemini),
                    summary = stringResource(R.string.provider_i18n_add_gemini_summary),
                    startAction = { ProviderBrandIcon(ProviderSourceTypes.GEMINI) },
                    onClick = {
                        haptics.click()
                        onNavigate(AppRoute.ModelProviderNew(NewProviderType.Gemini))
                    },
                )
            }
        }

        item(key = "list_title", contentType = "section_title") {
            SmallTitle(
                text = pluralStringResource(R.plurals.provider_configured_count, filteredProviders.size, filteredProviders.size),
                modifier = mapleAnimateItem(),
            )
        }
        if (preparedProviders == null || filteredProviders.isEmpty()) {
            item(key = "list_empty", contentType = "empty") {
                ProviderSection(title = null, modifier = Modifier.mapleAnimateContentSize()) {
                    if (preparedProviders == null) {
                        MapleLoadingState(text = stringResource(R.string.maple_state_loading))
                    } else {
                        ListEmptyState(
                            title = if (searchQuery.isBlank()) {
                                stringResource(R.string.provider_empty)
                            } else {
                                stringResource(R.string.provider_no_matches)
                            },
                        )
                    }
                }
            }
        } else {
            itemsIndexed(
                items = filteredProviders,
                key = { _, provider -> "provider:${provider.id}" },
                contentType = { _, _ -> "provider" },
            ) { index, provider ->
                PreferenceGroupItem(
                    isFirst = index == 0,
                    isLast = index == filteredProviders.lastIndex,
                    modifier = mapleAnimateItem(),
                ) {
                    ProviderListItem(
                        provider = provider,
                        displayName = displayNames[provider.id] ?: provider.name,
                        isSelected = provider.id == selectedProviderId,
                        onOpen = { onNavigate(AppRoute.ModelProviderDetail(provider.id)) },
                        onDelete = if (!provider.isBuiltIn) {
                            { providerToDelete = provider }
                        } else {
                            null
                        },
                        onSelect = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    RuntimeConfigRepository.setSelectedProviderId(provider.id)
                                    RuntimeConfigRepository.syncToRemotePreferences(EtaApp.serviceInstance)
                                }
                            }
                        },
                    )
                }
            }
        }

        item(key = "transfer_section") {
            ProviderTransferSection()
        }
    }

    GlassDialog(
        show = providerToDelete != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.ui_remove_provider_9f848f),
        summary = stringResource(R.string.provider_delete_summary, activeDeleteName),
        onDismissRequest = { providerToDelete = null },
        onDismissFinished = { if (providerToDelete == null) retainedProviderToDelete = null },
    ) {
        DialogActions(
            confirmText = stringResource(R.string.ui_delete_3755f5),
            destructive = true,
            onCancel = { providerToDelete = null },
            onConfirm = onConfirmDelete,
        )
    }
}

@Composable
private fun MapleBuiltinProviderEntry(onNavigate: (AppRoute) -> Unit) {
    val state by MapleAccountRepository.state.collectAsStateWithLifecycle()
    MapleBuiltinProviderEntry(state = state, onNavigate = onNavigate)
}

@Composable
internal fun MapleBuiltinProviderEntry(
    state: MapleAccountState,
    onNavigate: (AppRoute) -> Unit,
) {
    val haptics = rememberMapleHaptics()
    val (summary, statusLabel, tone) = when (state) {
        MapleAccountState.Restoring -> Triple(
            stringResource(R.string.maple_account_restoring),
            stringResource(R.string.maple_state_loading),
            MapleTone.Neutral,
        )
        MapleAccountState.SignedOut -> Triple(
            stringResource(R.string.maple_provider_builtin_signed_out),
            stringResource(R.string.maple_provider_builtin_sign_in),
            MapleTone.Accent,
        )
        is MapleAccountState.SignedIn -> {
            val connection = state.connection
            val verification = state.inferenceVerification
            when {
                verification != null -> Triple(
                    verification.error ?: stringResource(R.string.maple_provider_builtin_verification),
                    stringResource(R.string.maple_provider_builtin_verify),
                    if (verification.error == null) MapleTone.Warning else MapleTone.Danger,
                )
                state.refreshing && state.connectionError == null -> Triple(
                    stringResource(
                        if (connection == null) R.string.maple_account_models_connecting else R.string.maple_account_models_resyncing,
                        state.groupDisplayName(state.selectedGroup),
                    ),
                    stringResource(R.string.maple_account_models_state_syncing),
                    MapleTone.Accent,
                )
                state.connectionError != null -> Triple(
                    state.connectionError,
                    stringResource(R.string.maple_state_failed),
                    MapleTone.Danger,
                )
                connection != null -> Triple(
                    pluralStringResource(
                        R.plurals.maple_account_models_connected,
                        connection.modelCount,
                        connection.modelCount,
                        state.groupDisplayName(connection.group),
                    ),
                    stringResource(R.string.maple_account_models_state_connected),
                    MapleTone.Positive,
                )
                else -> Triple(
                    stringResource(R.string.maple_account_models_none),
                    stringResource(R.string.maple_account_models_state_none),
                    MapleTone.Neutral,
                )
            }
        }
    }

    ProviderSection(
        title = stringResource(R.string.maple_provider_builtin_section),
        modifier = Modifier.mapleAnimateContentSize(),
    ) {
        ArrowPreference(
            title = stringResource(R.string.maple_brand_service_name),
            summary = summary,
            startAction = {
                SettingsIcon(icon = MapleLeafIcon.Leaf, tint = MiuixTheme.colorScheme.primary)
            },
            endActions = { StatusText(text = statusLabel, tone = tone) },
            onClick = {
                haptics.click()
                onNavigate(AppRoute.MapleAccount)
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderListItem(
    provider: ProviderSetting,
    displayName: String,
    isSelected: Boolean,
    onOpen: () -> Unit,
    onDelete: (() -> Unit)?,
    onSelect: () -> Unit,
) {
    val opacity = if (provider.isEnabled) 1f else 0.6f
    val subtitle = listOfNotNull(
        provider.typeLabel,
        pluralStringResource(R.plurals.provider_models_count, provider.models.size, provider.models.size),
        stringResource(R.string.ui_built_in_09ceea).takeIf { provider.isBuiltIn },
        stringResource(R.string.ui_disabled_0fe5a9).takeIf { !provider.isEnabled },
        // 已启用但没填 Key 的服务商可以被勾选为默认，但发不出请求；在这里直接写明。
        stringResource(R.string.maple_provider_key_missing).takeIf {
            provider.isEnabled && provider.authMode == ProviderAuthModes.API_KEY && provider.apiKey.isBlank()
        },
    ).joinToString(" · ")
    val haptics = rememberMapleHaptics()

    BasicComponent(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    haptics.click()
                    onOpen()
                },
                onLongClick = onDelete?.let { delete ->
                    {
                        haptics.longPress()
                        delete()
                    }
                },
            )
            .graphicsLayer { alpha = opacity },
        startAction = { ProviderIcon(provider) },
        endActions = {
            Checkbox(
                state = ToggleableState(isSelected),
                onClick = if (provider.isEnabled) onSelect else null,
                enabled = provider.isEnabled,
            )
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = displayName,
                fontSize = MiuixTheme.textStyles.headline1.fontSize,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (isSelected) {
                TagChip(text = stringResource(R.string.ui_current_25e74d), tone = TagChipTone.Emphasized)
            }
        }
        Text(
            text = provider.baseUrl,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
        Text(
            text = subtitle,
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
