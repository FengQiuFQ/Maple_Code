package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.EtaApp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.ConversationTitleSettings
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.model.enabledModel
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.FooterHint
import io.github.mangi.eta.ui.components.OptionalModelPickerContent
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.model.AgentModelPickerProjector
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun ConversationTitleSettingsScreen(
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val providersFlow = remember { ProviderRepository.providersFlow() }
    val primaryProviderIdFlow = remember { RuntimeConfigRepository.selectedProviderIdFlow() }
    val primaryModelIdFlow = remember { RuntimeConfigRepository.selectedModelIdFlow() }
    val titleSettingsFlow = remember { RuntimeConfigRepository.conversationTitleSettingsFlow() }
    val initialProviders = remember { ProviderRepository.cachedProviders() }
    val initialProviderId = remember { RuntimeConfigRepository.cachedSelectedProviderId() }
    val initialModelId = remember { RuntimeConfigRepository.cachedSelectedModelId() }
    val providers by providersFlow.collectAsStateWithLifecycle(initialValue = initialProviders)
    val primaryProviderId by primaryProviderIdFlow.collectAsStateWithLifecycle(initialValue = initialProviderId)
    val primaryModelId by primaryModelIdFlow.collectAsStateWithLifecycle(initialValue = initialModelId)
    val titleSettings by titleSettingsFlow
        .collectAsStateWithLifecycle(initialValue = ConversationTitleSettings())

    LaunchedEffect(Unit) {
        RuntimeConfigRepository.ensureDefaults(EtaApp.serviceInstance)
    }

    val pickerState = remember(providers, primaryProviderId, primaryModelId) {
        AgentModelPickerProjector.project(providers, primaryProviderId, primaryModelId)
    }
    val resolvedCustom = remember(providers, titleSettings.modelId) {
        titleSettings.modelId?.takeIf { it.isNotBlank() }?.let { id ->
            providers.enabledModel(id)
        }
    }
    val primaryModelName = pickerState.selectedModel?.displayName
    val followTitle = stringResource(R.string.conversation_title_settings_follow_conversation)
    val followSubtitle = primaryModelName?.let {
        stringResource(R.string.conversation_title_settings_follow_conversation_with_name, it)
    } ?: stringResource(R.string.conversation_title_settings_follow_conversation_hint)
    val modelSummary = when {
        resolvedCustom != null -> "${resolvedCustom.provider.name} / ${resolvedCustom.model.displayName}"
        !primaryModelName.isNullOrBlank() ->
            stringResource(R.string.conversation_title_settings_follow_conversation_with_name, primaryModelName)
        else -> followTitle
    }

    val effectiveCapabilities = remember(providers, resolvedCustom, primaryModelId) {
        val target = resolvedCustom ?: providers.enabledModel(primaryModelId)
        target?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
    }
    val effortOptions = remember(effectiveCapabilities) {
        val efforts = effectiveCapabilities?.selectableEfforts.orEmpty()
        listOf<ReasoningEffort?>(null) + efforts
    }
    val autoMinimalLabel = stringResource(R.string.conversation_title_settings_reasoning_auto_minimal)
    val providerDefaultLabel = stringResource(R.string.conversation_title_settings_reasoning_provider_default)
    val effortLabels = remember(effortOptions, autoMinimalLabel, providerDefaultLabel) {
        effortOptions.map { effort ->
            when (effort) {
                null -> autoMinimalLabel
                ReasoningEffort.DEFAULT -> providerDefaultLabel
                else -> effort.displayName
            }
        }
    }
    val selectedEffortIndex = remember(effortOptions, titleSettings.reasoningEffort) {
        val current = titleSettings.resolvedReasoningEffort
        effortOptions.indexOf(current).takeIf { it >= 0 } ?: 0
    }

    var showModelSheet by remember { mutableStateOf(false) }

    val onToggleEnabled: (Boolean) -> Unit = { checked ->
        scope.launch {
            RuntimeConfigRepository.setConversationTitleSettings(
                titleSettings.copy(enabled = checked),
            )
        }
    }
    val onSelectModel: (String?) -> Unit = { modelId ->
        showModelSheet = false
        val nextTarget = modelId?.let { providers.enabledModel(it) } ?: providers.enabledModel(primaryModelId)
        val nextCapabilities = nextTarget?.let { (provider, model) ->
            RuntimeConfigRepository.reasoningCapabilities(provider, model)
        }
        val currentEffort = titleSettings.resolvedReasoningEffort
        val keepEffort = currentEffort != null &&
            nextCapabilities?.selectableEfforts?.contains(currentEffort) == true
        scope.launch {
            RuntimeConfigRepository.setConversationTitleSettings(
                titleSettings.copy(
                    modelId = modelId,
                    reasoningEffort = if (keepEffort) currentEffort.wireValue else null,
                ),
            )
        }
    }
    val onEffortChange: (Int) -> Unit = { index ->
        val chosen = effortOptions.getOrNull(index)
        scope.launch {
            RuntimeConfigRepository.setConversationTitleSettings(
                titleSettings.copy(reasoningEffort = chosen?.wireValue),
            )
        }
    }

    val pageTitle = stringResource(R.string.conversation_title_settings_title)
    val enabledTitle = stringResource(R.string.conversation_title_settings_enabled)
    val modelTitle = stringResource(R.string.conversation_title_settings_model)
    val effortTitle = stringResource(R.string.conversation_title_settings_reasoning_effort)
    val unsupportedSummary = stringResource(R.string.conversation_title_settings_reasoning_unsupported)
    val noteText = stringResource(R.string.conversation_title_settings_note)

    ScaffoldPage(
        title = pageTitle,
        onBack = onBack,
        overlay = {
            GlassBottomSheet(
                show = showModelSheet,
                backdrop = currentGlassOverlayBackdrop(),
                progressiveBlur = false,
                title = modelTitle,
                onDismissRequest = { showModelSheet = false },
                insideMargin = DpSize(0.dp, 0.dp),
            ) { _ ->
                OptionalModelPickerContent(
                    pickerState = pickerState,
                    selectedSecondaryModelId = resolvedCustom?.model?.id,
                    followTitle = followTitle,
                    followSubtitle = followSubtitle,
                    onSelectModel = onSelectModel,
                )
            }
        },
    ) {
        settingsGroup(
            key = "title_settings_group",
            titleRes = R.string.conversation_title_settings_group,
        ) {
            SwitchPreference(
                title = enabledTitle,
                checked = titleSettings.enabled,
                onCheckedChange = onToggleEnabled,
                startAction = { SettingsIcon(Icons.Rounded.AutoAwesome) },
            )
            MapleArrowPreference(
                title = modelTitle,
                summary = modelSummary,
                icon = Icons.Rounded.Hub,
                enabled = titleSettings.enabled,
                onClick = { showModelSheet = true },
            )
            // 换模型后可选档位会变：有多档时显示拉条，否则说明当前模型不支持调整。
            MapleCrossfade(
                state = effortOptions.size > 1,
                modifier = Modifier.fillMaxWidth(),
                transform = MapleMotion.StateSwap,
            ) { selectable ->
                if (selectable) {
                    SteppedSliderPreference(
                        title = effortTitle,
                        labels = effortLabels,
                        selectedIndex = selectedEffortIndex,
                        onSelectedIndexChange = onEffortChange,
                        icon = Icons.Rounded.Tune,
                        enabled = titleSettings.enabled,
                    )
                } else {
                    BasicComponent(
                        title = effortTitle,
                        summary = unsupportedSummary,
                        startAction = { SettingsIcon(Icons.Rounded.Tune, enabled = false) },
                        enabled = false,
                    )
                }
            }
        }
        item(key = "title_settings_note", contentType = "settings_footer") {
            FooterHint(text = noteText, modifier = mapleAnimateItem())
        }
    }
}
