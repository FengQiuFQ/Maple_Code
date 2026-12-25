package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.Opacity
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.ThemeAdjustments
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.theme.ThemeMusicController
import io.github.mangi.eta.ui.theme.ThemeMusicFailure
import io.github.mangi.eta.ui.theme.ThemeMusicPlayback
import io.github.mangi.eta.ui.theme.ThemeMusicState
import io.github.mangi.eta.ui.theme.LocalPluginTheme
import io.github.mangi.eta.ui.theme.musicPlayback
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.StatusText
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 外观设置“主题”分组的内容：主题商店入口；正在使用主题时显示它，并只为它实际应用的部分
 * 给出调整项（不透明度、遮罩、模糊、动态壁纸、背景音乐），以及调整应用的部分、停用。
 * 拉条拖动中只改本地值，松手时写入一次。
 */
@Composable
internal fun ThemeSettingsGroupContent(
    service: ThemeStoreService,
    onOpenStore: () -> Unit,
    onChangeParts: () -> Unit,
    onDeactivate: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sources by service.sources.collectAsStateWithLifecycle()
    val selectedId by service.selectedSourceId.collectAsStateWithLifecycle()
    val storedActive by service.active.collectAsStateWithLifecycle()
    val pluginTheme = LocalPluginTheme.current
    val activeNow = storedActive.takeIf { pluginTheme == null }
    val installed by service.installed.collectAsStateWithLifecycle()
    var adjustError by remember { mutableStateOf<Throwable?>(null) }

    fun adjust(transform: (ThemeAdjustments) -> ThemeAdjustments) {
        adjustError = null
        scope.launch {
            try {
                service.updateAdjustments(transform)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                adjustError = failure
            }
        }
    }

    MapleArrowPreference(
        title = stringResource(R.string.theme_store_title),
        summary = pluginTheme?.choice?.label ?: sources.firstOrNull { it.id == selectedId }?.name,
        icon = Icons.Rounded.Storefront,
        onClick = onOpenStore,
    )
    PluginThemeSelection()

    // 停用后收起时仍显示最后一个主题，避免内容在动画中途清空。
    val active = rememberRetained(activeNow)
    MapleExpand(visible = activeNow != null) {
        if (active == null) return@MapleExpand
        val manifest = active.manifest
        val installedPreview = installed.firstOrNull { it.id == manifest.id }?.previewFile
        val preview by produceState<File?>(initialValue = installedPreview, active.directory, manifest.preview, installedPreview) {
            value = installedPreview ?: withContext(Dispatchers.IO) { active.file(manifest.preview) }
        }
        val values = effectiveThemeAdjustments(active, LocalMapleDarkTheme.current)
        Column {
            BasicComponent(
                title = manifest.name,
                summary = manifest.author.ifBlank { stringResource(R.string.theme_author_unknown) },
                startAction = { ThemeThumbnail(preview, contentVersion = manifest.installedAt) },
                endActions = { StatusText(text = stringResource(R.string.theme_state_in_use), tone = MapleTone.Positive) },
            )
            MapleExpand(visible = active.parts.any { it in WallpaperParts }) {
                Column {
                    AdjustmentSlider(
                        title = stringResource(R.string.theme_adjust_opacity),
                        icon = Icons.Rounded.Opacity,
                        stored = values.opacityPercent,
                        range = 0..100,
                        valueText = { stringResource(R.string.theme_adjust_percent, it) },
                        onCommit = { percent -> adjust { it.copy(surfaceOpacity = percent / 100f) } },
                    )
                    AdjustmentSlider(
                        title = stringResource(R.string.theme_adjust_dim),
                        summary = stringResource(R.string.theme_adjust_dim_summary),
                        icon = Icons.Rounded.Contrast,
                        stored = values.dimPercent,
                        range = -100..100,
                        valueText = { dimValueText(it) },
                        onCommit = { percent -> adjust { it.copy(dim = percent / 100f) } },
                    )
                    AdjustmentSlider(
                        title = stringResource(R.string.theme_adjust_blur),
                        icon = Icons.Rounded.BlurOn,
                        stored = values.blurDp,
                        range = 0..ThemeAdjustmentDefaults.MAX_BLUR_DP.toInt(),
                        valueText = { stringResource(R.string.theme_adjust_blur_value, it) },
                        onCommit = { blur -> adjust { it.copy(blurDp = blur.toFloat()) } },
                    )
                }
            }
            MapleExpand(visible = ThemePart.VIDEO in active.parts) {
                // MIUIX Switch 自带触感，这里不再额外触发。
                SwitchPreference(
                    title = stringResource(R.string.theme_adjust_video),
                    summary = stringResource(R.string.theme_adjust_video_summary),
                    checked = values.videoEnabled,
                    onCheckedChange = { on -> adjust { it.copy(videoEnabled = on) } },
                    startAction = { SettingsIcon(Icons.Rounded.VideoLibrary) },
                )
            }
            MapleExpand(visible = ThemePart.MUSIC in active.parts) {
                ThemeMusicSettings(active = active, onAdjust = ::adjust)
            }
            MapleInlineError(
                message = adjustError?.let { stringResource(R.string.theme_adjust_failed, themeFailureText(it)) },
            )
            MapleActionRow(
                text = stringResource(R.string.theme_adjust_parts),
                summary = themePartsText(active.parts),
                icon = Icons.Rounded.Tune,
                onClick = onChangeParts,
            )
            MapleActionRow(
                text = stringResource(R.string.theme_deactivate),
                icon = Icons.Rounded.PowerSettingsNew,
                destructive = true,
                onClick = onDeactivate,
            )
        }
    }
}

/**
 * 背景音乐：开关的说明写当前真实状态（正在播放、被打断、其他应用在放音乐……），
 * 打开后给出音量（拖动时实时试听）；停在可继续的状态时给出“继续播放”，播放失败给出原因与重试。
 */
@Composable
private fun ThemeMusicSettings(
    active: ThemeRuntime,
    onAdjust: ((ThemeAdjustments) -> ThemeAdjustments) -> Unit,
) {
    val playback = active.musicPlayback() ?: return
    val state by ThemeMusicController.state.collectAsStateWithLifecycle()
    val failure = (state as? ThemeMusicState.Failed)?.failure
    Column {
        // MIUIX Switch 自带触感，这里不再额外触发。
        SwitchPreference(
            title = stringResource(R.string.theme_adjust_music),
            summary = musicStateText(playback, state),
            checked = playback.enabled,
            onCheckedChange = { on -> onAdjust { it.copy(musicEnabled = on) } },
            startAction = { SettingsIcon(Icons.Rounded.MusicNote) },
        )
        MapleExpand(visible = playback.enabled) {
            Column {
                AdjustmentSlider(
                    title = stringResource(R.string.theme_adjust_music_volume),
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    stored = (playback.volume * 100).roundToInt(),
                    range = 0..100,
                    valueText = { stringResource(R.string.theme_adjust_percent, it) },
                    onCommit = { percent -> onAdjust { it.copy(musicVolume = percent / 100f) } },
                    onPreview = { percent -> ThemeMusicController.previewVolume(percent / 100f) },
                )
                MapleInlineError(message = failure?.let { stringResource(R.string.theme_music_failed, musicFailureText(it)) })
                MapleExpand(visible = state.resumable) {
                    MapleActionRow(
                        text = stringResource(if (failure != null) R.string.maple_action_retry else R.string.theme_music_resume),
                        icon = if (failure != null) Icons.Rounded.Refresh else Icons.Rounded.PlayArrow,
                        onClick = ThemeMusicController::resume,
                    )
                }
            }
        }
    }
}

@Composable
private fun musicStateText(playback: ThemeMusicPlayback, state: ThemeMusicState): String = stringResource(
    when (state) {
        ThemeMusicState.Playing -> if (playback.loop) R.string.theme_music_state_playing_loop else R.string.theme_music_state_playing
        ThemeMusicState.Loading -> R.string.theme_music_state_loading
        ThemeMusicState.Paused -> R.string.theme_music_state_paused
        ThemeMusicState.OtherAudio -> R.string.theme_music_state_other_audio
        ThemeMusicState.Interrupted -> R.string.theme_music_state_interrupted
        ThemeMusicState.Speech -> R.string.theme_music_state_speech
        ThemeMusicState.Unplugged -> R.string.theme_music_state_unplugged
        ThemeMusicState.Finished -> R.string.theme_music_state_finished
        is ThemeMusicState.Failed -> R.string.theme_music_state_failed
        ThemeMusicState.Off -> R.string.theme_music_state_off
    },
)

@Composable
private fun musicFailureText(failure: ThemeMusicFailure): String = when (failure) {
    ThemeMusicFailure.Missing -> stringResource(R.string.theme_music_failure_missing)
    ThemeMusicFailure.Io -> stringResource(R.string.theme_music_failure_io)
    ThemeMusicFailure.Unsupported -> stringResource(R.string.theme_music_failure_unsupported)
    is ThemeMusicFailure.Player -> stringResource(R.string.theme_music_failure_player, failure.what, failure.extra)
}

/**
 * 整数刻度的调整拉条。拖动中只改本地值（[onPreview] 可实时试听）；松手时若与已保存的值不同，回调一次 [onCommit]。
 * 已保存的值变化（写入完成或别处修改）时本地值跟随。
 */
@Composable
private fun AdjustmentSlider(
    title: String,
    icon: ImageVector,
    stored: Int,
    range: IntRange,
    valueText: @Composable (Int) -> String,
    onCommit: (Int) -> Unit,
    summary: String? = null,
    onPreview: ((Int) -> Unit)? = null,
) {
    var local by remember(stored) { mutableFloatStateOf(stored.toFloat()) }
    val shown = local.roundToInt().coerceIn(range.first, range.last)
    SliderPreference(
        value = local,
        onValueChange = {
            local = it
            onPreview?.invoke(it.roundToInt().coerceIn(range.first, range.last))
        },
        onValueChangeFinished = {
            val committed = local.roundToInt().coerceIn(range.first, range.last)
            if (committed != stored) onCommit(committed)
        },
        title = title,
        summary = summary,
        startAction = { SettingsIcon(icon) },
        valueText = valueText(shown),
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}

/** “调整应用的部分”：为正在使用的主题打开应用面板，预选它当前的部分。 */
@Composable
internal fun ActiveThemeApplySheet(
    show: Boolean,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
) {
    val active by service.active.collectAsStateWithLifecycle()
    val installed by service.installed.collectAsStateWithLifecycle()
    val theme = rememberRetained(installed.firstOrNull { it.id == active?.manifest?.id })
    ThemeApplySheet(
        show = show && theme != null,
        theme = theme,
        active = active,
        service = service,
        onDismiss = onDismiss,
    )
}

/**
 * 停用主题：壁纸与字体随之移除；颜色可恢复为应用主题之前的设置，也可保留现在的样子。
 * 进行中按钮禁用，失败原因留在弹窗里。
 */
@Composable
internal fun DeactivateThemeDialog(
    show: Boolean,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }

    fun deactivate(restoreColors: Boolean) {
        if (working) return
        working = true
        error = null
        scope.launch {
            try {
                service.clearActive(restoreColors)
                haptics.confirm()
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                haptics.reject()
                error = failure
            } finally {
                working = false
            }
        }
    }

    GlassDialog(
        show = show,
        onDismissRequest = { if (!working) onDismiss() },
        onDismissFinished = { error = null },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.theme_deactivate_title),
        summary = stringResource(R.string.theme_deactivate_summary),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            MapleExpand(visible = working) {
                MapleLoadingState(text = stringResource(R.string.theme_deactivating))
            }
            MapleInlineError(
                message = error?.let { stringResource(R.string.theme_deactivate_failed, themeFailureText(it)) },
            )
            DialogChoice(
                text = stringResource(R.string.theme_deactivate_restore),
                role = GlassDialogButtonRole.Primary,
                enabled = !working,
                onClick = { deactivate(restoreColors = true) },
            )
            DialogChoice(
                text = stringResource(R.string.theme_deactivate_keep),
                role = GlassDialogButtonRole.Normal,
                enabled = !working,
                onClick = { deactivate(restoreColors = false) },
            )
            DialogChoice(
                text = stringResource(R.string.action_cancel),
                role = GlassDialogButtonRole.Normal,
                enabled = !working,
                onClick = onDismiss,
            )
        }
    }
}

/** 弹窗里纵向排列的整行按钮；三个选项放不进 [io.github.mangi.eta.ui.components.DialogActions] 的左右两格。 */
@Composable
private fun DialogChoice(
    text: String,
    role: GlassDialogButtonRole,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptics = rememberMapleHaptics()
    GlassDialogButton(
        onClick = {
            haptics.click()
            onClick()
        },
        enabled = enabled,
        role = role,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MiuixTheme.textStyles.button,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
