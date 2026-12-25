package io.github.mangi.eta.ui.screens.phone

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessMedium
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.FormatColorText
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.artseek.ArtseekRuntime
import io.github.mangi.eta.agent.artseek.ArtseekStatus
import io.github.mangi.eta.agent.device.privileged.PrivilegedKind
import io.github.mangi.eta.agent.overlay.AgentOverlayState
import io.github.mangi.eta.agent.overlay.ui.AgentOverlayGlow
import io.github.mangi.eta.agent.overlay.ui.ScreenCornerRadii
import io.github.mangi.eta.agent.phone.GlowBrightness
import io.github.mangi.eta.agent.phone.GlowPalette
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Ink
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Outline
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Paper
import io.github.mangi.eta.agent.phone.MapleDiveCaptionStyle.Size
import io.github.mangi.eta.agent.phone.MapleDiveSettings
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.voice.ui.MapleDiveCaptionText
import io.github.mangi.eta.data.model.ModelReasoningCapabilities
import io.github.mangi.eta.data.model.ReasoningEffort
import io.github.mangi.eta.data.repository.ProviderRepository
import io.github.mangi.eta.data.repository.RuntimeConfigRepository
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.chat.MapleDiveInputPreferenceRows
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.SteppedSliderPreference
import io.github.mangi.eta.ui.screens.settings.rememberSettingsModelProjection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

private sealed interface MapleDiveLoadState {
    data object Loading : MapleDiveLoadState
    data object Ready : MapleDiveLoadState
    data class Failed(val message: String) : MapleDiveLoadState
}

@Composable
internal fun MapleDiveScreen(
    context: Context,
    onBack: () -> Unit,
    onOpenConnection: () -> Unit,
) {
    val appContext = context.applicationContext
    val settings by MapleDiveSettingsStore.settings.collectAsStateWithLifecycle()
    var loadState by remember(appContext) { mutableStateOf<MapleDiveLoadState>(MapleDiveLoadState.Loading) }
    var loadAttempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(appContext, loadAttempt) {
        loadState = MapleDiveLoadState.Loading
        try {
            withContext(Dispatchers.IO) { MapleDiveSettingsStore.init(appContext) }
            loadState = MapleDiveLoadState.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            loadState = MapleDiveLoadState.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    ScaffoldPage(
        title = stringResource(R.string.maple_dive_title),
        onBack = onBack,
        topBarBottomContent = { MapleDivePreview(settings) },
    ) {
        item(key = "maple_dive_content") {
            MapleCrossfade(
                state = loadState,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopStart,
                transform = MapleMotion.StateSwap,
            ) { state ->
                when (state) {
                    MapleDiveLoadState.Loading -> MapleLoadingState(
                        text = stringResource(R.string.maple_dive_settings_loading),
                    )
                    is MapleDiveLoadState.Failed -> MapleErrorState(
                        message = state.message,
                        onAction = { loadAttempt++ },
                    )
                    MapleDiveLoadState.Ready -> MapleDiveSettingsContent(
                        context = context,
                        settings = settings,
                        onOpenConnection = onOpenConnection,
                    )
                }
            }
        }
    }
}

@Composable
private fun MapleDiveSettingsContent(
    context: Context,
    settings: MapleDiveSettings,
    onOpenConnection: () -> Unit,
) {
    val writer = rememberPhoneSettingsWriter(context)
    val artseek by ArtseekRuntime.status.collectAsStateWithLifecycle()
    val providersFlow = remember { ProviderRepository.providersFlow() }
    val providerIdFlow = remember { RuntimeConfigRepository.selectedProviderIdFlow() }
    val modelIdFlow = remember { RuntimeConfigRepository.selectedModelIdFlow() }
    val providers by providersFlow.collectAsStateWithLifecycle(initialValue = ProviderRepository.cachedProviders())
    val providerId by providerIdFlow.collectAsStateWithLifecycle(initialValue = RuntimeConfigRepository.cachedSelectedProviderId())
    val modelId by modelIdFlow.collectAsStateWithLifecycle(initialValue = RuntimeConfigRepository.cachedSelectedModelId())
    val modelProjection by rememberSettingsModelProjection(providers, providerId, modelId)
    val appContext = context.applicationContext
    LifecycleResumeEffect(appContext, settings.artseekEnabled) {
        if (settings.artseekEnabled) ArtseekRuntime.probe(appContext) else ArtseekRuntime.cancelProbe()
        onPauseOrDispose { }
    }

    Column {
        SmallTitle(text = stringResource(R.string.maple_dive_group_input))
        SettingsGroupCard {
            MapleDiveInputPreferenceRows(
                settings = settings,
                onTopInputChange = { top ->
                    writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(topInput = top) } })
                },
                onShowInputChange = { show ->
                    writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(showInput = show) } })
                },
            )
        }
        MapleDiveReasoning(settings, modelProjection.capabilities, modelProjection.picker.isLoaded) { effort ->
            writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(reasoningEffort = effort) } })
        }
        MapleDiveAppearance(settings) { change ->
            writer.submit({ MapleDiveSettingsStore.update(context, change) })
        }
        SmallTitle(text = stringResource(R.string.maple_dive_group_observation))
        SettingsGroupCard {
            PhoneConnectionPreference(onOpenConnection)
            SwitchPreference(
                title = stringResource(R.string.maple_dive_artseek_enabled),
                summary = stringResource(R.string.maple_dive_artseek_summary),
                checked = settings.artseekEnabled,
                onCheckedChange = { enabled ->
                    writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(artseekEnabled = enabled) } })
                },
                startAction = { SettingsIcon(Icons.Rounded.Visibility) },
            )
            MapleExpand(visible = settings.artseekEnabled) {
                MapleCrossfade(state = artseek, modifier = Modifier.fillMaxWidth()) { status ->
                    MapleDiveObservationStatus(status = status, onProbe = { ArtseekRuntime.probe(appContext) })
                }
            }
        }
    }
}

@Composable
private fun MapleDiveReasoning(
    settings: MapleDiveSettings,
    capabilities: ModelReasoningCapabilities?,
    loaded: Boolean,
    onEffortChange: (ReasoningEffort) -> Unit,
) {
    SmallTitle(text = stringResource(R.string.maple_dive_group_reasoning))
    SettingsGroupCard {
        MapleCrossfade(state = loaded to capabilities, modifier = Modifier.fillMaxWidth()) { (ready, current) ->
            when {
                !ready -> MapleLoadingState(text = stringResource(R.string.maple_dive_reasoning_loading))
                current == null -> BasicComponent(
                    title = stringResource(R.string.maple_dive_reasoning_effort),
                    summary = stringResource(R.string.maple_dive_reasoning_unsupported),
                    startAction = { SettingsIcon(Icons.Rounded.Tune, enabled = false) },
                    enabled = false,
                )
                else -> {
                    val efforts = current.selectableEfforts
                    val effective = current.normalize(settings.reasoningEffort)
                    SteppedSliderPreference(
                        title = stringResource(R.string.maple_dive_reasoning_effort),
                        summary = if (effective == settings.reasoningEffort) {
                            stringResource(R.string.maple_dive_reasoning_summary)
                        } else {
                            stringResource(R.string.maple_dive_reasoning_mapped,
                                mapleDiveEffortLabel(settings.reasoningEffort), mapleDiveEffortLabel(effective))
                        },
                        labels = efforts.map { mapleDiveEffortLabel(it) },
                        selectedIndex = efforts.indexOf(effective),
                        onSelectedIndexChange = { index -> onEffortChange(efforts[index]) },
                        icon = Icons.Rounded.Tune,
                    )
                }
            }
        }
    }
}

@Composable
private fun mapleDiveEffortLabel(effort: ReasoningEffort): String = stringResource(
    when (effort) {
        ReasoningEffort.OFF -> R.string.maple_chat_effort_name_off
        ReasoningEffort.DEFAULT -> R.string.maple_chat_effort_name_default
        ReasoningEffort.MINIMAL -> R.string.maple_chat_effort_name_minimal
        ReasoningEffort.LOW -> R.string.maple_chat_effort_name_low
        ReasoningEffort.MEDIUM -> R.string.maple_chat_effort_name_medium
        ReasoningEffort.HIGH -> R.string.maple_chat_effort_name_high
        ReasoningEffort.XHIGH -> R.string.maple_chat_effort_name_xhigh
        ReasoningEffort.MAX -> R.string.maple_chat_effort_name_max
    },
)

@Composable
private fun MapleDiveAppearance(settings: MapleDiveSettings, update: ((MapleDiveSettings) -> MapleDiveSettings) -> Unit) {
    fun changeCaption(change: (MapleDiveCaptionStyle) -> MapleDiveCaptionStyle) {
        update { it.copy(caption = change(it.caption)) }
    }
    val caption = settings.caption
    SmallTitle(text = stringResource(R.string.maple_dive_group_caption))
    SettingsGroupCard {
        GlassDropdownPreference(
            title = stringResource(R.string.maple_dive_caption_ink),
            items = Ink.entries.map { stringResource(it.label) },
            selectedIndex = caption.ink.ordinal,
            onSelectedIndexChange = { index -> changeCaption { it.withInk(Ink.entries[index]) } },
            backdrop = currentGlassOverlayBackdrop(),
            startAction = { SettingsIcon(Icons.Rounded.FormatColorText) },
        )
        GlassDropdownPreference(
            title = stringResource(R.string.maple_dive_caption_paper),
            items = Paper.entries.map { stringResource(it.label) },
            selectedIndex = caption.paper.ordinal,
            onSelectedIndexChange = { index -> changeCaption { it.withPaper(Paper.entries[index]) } },
            backdrop = currentGlassOverlayBackdrop(),
            startAction = { SettingsIcon(Icons.Rounded.FormatColorFill) },
        )
        SteppedSliderPreference(
            title = stringResource(R.string.maple_dive_caption_outline),
            labels = Outline.entries.map { stringResource(it.label) },
            selectedIndex = caption.outline.ordinal,
            onSelectedIndexChange = { index -> changeCaption { it.copy(outline = Outline.entries[index]) } },
            icon = Icons.Rounded.TextFields,
        )
        SteppedSliderPreference(
            title = stringResource(R.string.maple_dive_caption_size),
            labels = Size.entries.map { "${it.percent}%" },
            selectedIndex = caption.size.ordinal,
            onSelectedIndexChange = { index -> changeCaption { it.copy(size = Size.entries[index]) } },
            icon = Icons.Rounded.FormatSize,
        )
        MapleActionRow(
            text = stringResource(R.string.maple_dive_caption_reset),
            icon = Icons.Rounded.Restore,
            enabled = caption != MapleDiveCaptionStyle(),
            onClick = { changeCaption { MapleDiveCaptionStyle() } },
        )
    }
    SmallTitle(text = stringResource(R.string.maple_dive_group_glow))
    SettingsGroupCard {
        SwitchPreference(
            title = stringResource(R.string.maple_dive_glow_enabled),
            checked = settings.edgeGlow,
            onCheckedChange = { enabled -> update { it.copy(edgeGlow = enabled) } },
            startAction = { SettingsIcon(Icons.Rounded.AutoAwesome) },
        )
        MapleExpand(visible = settings.edgeGlow) {
            Column {
                GlassDropdownPreference(
                    title = stringResource(R.string.maple_dive_glow_palette),
                    items = GlowPalette.entries.map { stringResource(it.label) },
                    selectedIndex = settings.glowPalette.ordinal,
                    onSelectedIndexChange = { index -> update { it.copy(glowPalette = GlowPalette.entries[index]) } },
                    backdrop = currentGlassOverlayBackdrop(),
                    startAction = { SettingsIcon(Icons.Rounded.Palette) },
                )
                SteppedSliderPreference(
                    title = stringResource(R.string.maple_dive_glow_brightness),
                    labels = GlowBrightness.entries.map { "${it.percent}%" },
                    selectedIndex = settings.glowBrightness.ordinal,
                    onSelectedIndexChange = { index -> update { it.copy(glowBrightness = GlowBrightness.entries[index]) } },
                    icon = Icons.Rounded.BrightnessMedium,
                )
            }
        }
    }
}

@Composable
private fun MapleDivePreview(settings: MapleDiveSettings) {
    val colors = MiuixTheme.colorScheme
    val radius = with(LocalDensity.current) { MapleDimens.ButtonCorner.toPx() }
    Box(
        modifier = Modifier.fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = MapleDimens.PageHorizontal, vertical = MapleDimens.PageTopSpacing)
            .clip(RoundedCornerShape(MapleDimens.ButtonCorner))
            .background(Brush.linearGradient(listOf(colors.primary.copy(alpha = 0.28f), colors.surfaceContainerHigh)))
            .heightIn(min = MapleDimens.ButtonHeight + MapleDimens.IconSize),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize()) {
            AgentOverlayGlow(
                state = AgentOverlayState.Initial,
                corners = ScreenCornerRadii(radius, radius, radius, radius),
                edgeBeam = settings.edgeGlow,
                palette = settings.glowPalette,
                brightness = settings.glowBrightness.percent / 100f,
            )
        }
        MapleCrossfade(state = settings.caption, contentAlignment = Alignment.Center) { style ->
            MapleDiveCaptionText(stringResource(R.string.maple_dive_caption_preview), style)
        }
    }
}

@Composable
private fun MapleDiveObservationStatus(status: ArtseekStatus, onProbe: () -> Unit) {
    when (status) {
        ArtseekStatus.Checking -> MapleLoadingState(text = stringResource(R.string.maple_dive_artseek_checking))
        is ArtseekStatus.Unavailable -> MapleErrorState(message = status.message, onAction = onProbe)
        ArtseekStatus.Idle -> MapleActionRow(
            text = stringResource(R.string.maple_dive_artseek_retry),
            summary = stringResource(R.string.maple_dive_artseek_idle),
            icon = Icons.Rounded.Refresh,
            onClick = onProbe,
        )
        is ArtseekStatus.Ready -> BasicComponent(
            title = stringResource(R.string.maple_dive_runtime_service),
            summary = stringResource(
                R.string.maple_dive_artseek_ready,
                status.version,
                stringResource(
                    when (status.backend) {
                        PrivilegedKind.ROOT -> R.string.maple_phone_conn_root
                        PrivilegedKind.SHIZUKU -> R.string.maple_phone_conn_shizuku
                    },
                ),
                status.uid,
            ),
            endActions = {
                StatusText(text = stringResource(R.string.maple_phone_ui_connected), tone = MapleTone.Positive)
            },
        )
    }
}
