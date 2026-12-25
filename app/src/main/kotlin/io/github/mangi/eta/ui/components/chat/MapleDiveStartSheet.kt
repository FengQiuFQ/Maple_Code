package io.github.mangi.eta.ui.components.chat

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.mangi.eta.R
import io.github.mangi.eta.agent.accessibility.AgentAccessibilityService
import io.github.mangi.eta.agent.phone.MapleDiveSettingsStore
import io.github.mangi.eta.agent.voice.MapleDiveEntry
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.screens.phone.rememberPhoneSettingsWriter
import io.github.mangi.eta.ui.screens.permissions.BackgroundRunAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalMapleDiveSettingsOpen = staticCompositionLocalOf<() -> Unit> { {} }

private sealed interface MapleDiveStartLoadState {
    data object Loading : MapleDiveStartLoadState
    data object Ready : MapleDiveStartLoadState
    data class Failed(val message: String) : MapleDiveStartLoadState
}

/** 聊天里的浮屏配置与完整设置共用偏好；启动动作交回聊天当前指令。 */
@Composable
internal fun MapleDiveStartSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    onStart: (Boolean) -> Unit,
    glassBackdrop: Backdrop? = null,
) {
    val context = LocalContext.current
    val openSettings = LocalMapleDiveSettingsOpen.current
    val writer = rememberPhoneSettingsWriter(context)
    val haptics = rememberMapleHaptics()
    val settings by MapleDiveSettingsStore.settings.collectAsStateWithLifecycle()
    val active by MapleDiveEntry.active.collectAsStateWithLifecycle()
    val connected by AgentAccessibilityService.connected.collectAsStateWithLifecycle(
        initialValue = AgentAccessibilityService.isAvailable(),
    )
    var overlayGranted by remember(context) { mutableStateOf(Settings.canDrawOverlays(context)) }
    var accessibility by remember(context) { mutableStateOf(BackgroundRunAccess.accessibilityState(context)) }
    var actionError by remember { mutableStateOf<String?>(null) }
    val failureFormat = stringResource(R.string.maple_dive_launcher_action_failed)
    fun openPermission(intent: Intent) {
        actionError = null
        try {
            context.startActivity(intent)
        } catch (failure: Exception) {
            haptics.reject()
            actionError = failureFormat.format(failure.localizedMessage ?: failure.javaClass.simpleName)
        }
    }
    LifecycleResumeEffect(show, connected) {
        if (show) {
            overlayGranted = Settings.canDrawOverlays(context)
            accessibility = BackgroundRunAccess.accessibilityState(context)
            actionError = null
        }
        onPauseOrDispose { }
    }
    var loadAttempt by remember { mutableIntStateOf(0) }
    val loadState by produceState<MapleDiveStartLoadState>(MapleDiveStartLoadState.Loading, context, loadAttempt) {
        value = MapleDiveStartLoadState.Loading
        value = try {
            withContext(Dispatchers.IO) { MapleDiveSettingsStore.init(context) }
            MapleDiveStartLoadState.Ready
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            MapleDiveStartLoadState.Failed(failure.localizedMessage ?: failure.javaClass.simpleName)
        }
    }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop() ?: glassBackdrop,
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.maple_dive_title),
        onDismissRequest = onDismiss,
    ) { innerPadding ->
        MapleCrossfade(
            state = loadState,
            contentAlignment = Alignment.TopStart,
            transform = MapleMotion.StateSwap,
            modifier = Modifier
                .fillMaxWidth()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(bottom = MapleDimens.CardContentPadding),
        ) { state ->
            when (state) {
                MapleDiveStartLoadState.Loading -> MapleLoadingState(
                    text = stringResource(R.string.maple_dive_settings_loading),
                )
                is MapleDiveStartLoadState.Failed -> MapleErrorState(
                    message = state.message,
                    onAction = { loadAttempt++ },
                )
                MapleDiveStartLoadState.Ready -> Column {
                    SettingsGroupCard {
                        MapleExpand(visible = !connected) {
                            val restricted = accessibility == BackgroundRunAccess.AccessibilityState.RESTRICTED
                            MapleArrowPreference(
                                title = stringResource(R.string.maple_phone_mode_row_a11y),
                                summary = stringResource(when (accessibility) {
                                    BackgroundRunAccess.AccessibilityState.RESTRICTED -> R.string.maple_phone_mode_a11y_restricted_action
                                    BackgroundRunAccess.AccessibilityState.ENABLED_NOT_CONNECTED -> R.string.maple_permission_accessibility_not_connected
                                    else -> R.string.maple_phone_mode_a11y_action
                                }),
                                icon = Icons.Rounded.AccessibilityNew,
                                onClick = {
                                    openPermission(if (restricted && !BackgroundRunAccess.isAccessibilityServiceListed(context)) {
                                        BackgroundRunAccess.appDetailsSettingsIntent(context)
                                    } else BackgroundRunAccess.accessibilitySettingsIntent())
                                },
                            )
                        }
                        MapleExpand(visible = !overlayGranted) {
                            MapleArrowPreference(
                                title = stringResource(R.string.maple_dive_overlay_permission),
                                summary = stringResource(R.string.maple_dive_overlay_action),
                                icon = Icons.Rounded.Layers,
                                onClick = { openPermission(MapleDiveReadiness.permissionIntent(context)) },
                            )
                        }
                        MapleDiveInputPreferenceRows(
                            settings = settings,
                            onTopInputChange = { top ->
                                writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(topInput = top) } })
                            },
                            onShowInputChange = { showInput ->
                                writer.submit({ MapleDiveSettingsStore.update(context) { it.copy(showInput = showInput) } })
                            },
                        )
                        MapleArrowPreference(
                            title = stringResource(R.string.maple_dive_launcher_settings),
                            icon = Icons.Rounded.Settings,
                            onClick = {
                                onDismiss()
                                openSettings()
                            },
                        )
                    }
                    MapleExpand(visible = !settings.showInput) {
                        Text(
                            text = stringResource(R.string.maple_dive_hidden_input_summary),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier
                                .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
                                .padding(bottom = MapleDimens.GroupSpacing),
                        )
                    }
                    MapleInlineError(
                        message = actionError,
                        modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
                    )
                    MapleCrossfade(
                        state = active,
                        modifier = Modifier.padding(horizontal = MapleDimens.PageHorizontal),
                    ) { returnToSession ->
                        MaplePrimaryButton(
                            text = stringResource(if (returnToSession) R.string.maple_dive_return else R.string.maple_dive_start),
                            enabled = overlayGranted && connected,
                            onClick = {
                                overlayGranted = Settings.canDrawOverlays(context)
                                if (MapleDiveReadiness.ready(context)) {
                                    try {
                                        onStart(settings.showInput)
                                        onDismiss()
                                    } catch (failure: RuntimeException) {
                                        haptics.reject()
                                        actionError = failureFormat.format(
                                            failure.localizedMessage ?: failure.javaClass.simpleName,
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
