package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.InstalledTheme
import io.github.mangi.eta.data.theme.ThemePart
import io.github.mangi.eta.data.theme.ThemeRuntime
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.preference.SwitchPreference

/** 面板最高占窗口的比例；内容更长时在面板内滚动。 */
internal const val ThemeSheetMaxHeightFraction = 0.88f

/** 在弹层外读取宿主高度，避免把弹层自己的测量高度再按比例缩短。 */
@Composable
internal fun rememberThemeSheetMaxHeight(): Dp =
    with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } * ThemeSheetMaxHeightFraction

/**
 * 应用面板：每个主题包提供的部分一行开关，默认全开；为正在使用的主题再次打开时沿用当前勾选。
 * 确认后调用 [ThemeStoreService.apply]，进行中不能收起，失败原因留在面板里。
 * 商店详情与外观设置“调整应用的部分”共用这一个面板。
 */
@Composable
internal fun ThemeApplySheet(
    show: Boolean,
    theme: InstalledTheme?,
    active: ThemeRuntime?,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
    onDismissFinished: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val maxHeight = rememberThemeSheetMaxHeight()
    var applying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    // 每次打开按当时的主题与使用状态重新取初值。
    var selected by remember(show, theme?.id) {
        mutableStateOf(theme?.let { initialApplyParts(it, active) } ?: emptySet())
    }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.theme_apply_title),
        allowDismiss = !applying,
        onDismissRequest = { if (!applying) onDismiss() },
        onDismissFinished = {
            error = null
            onDismissFinished()
        },
        insideMargin = DpSize(0.dp, 0.dp),
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = contentPadding.calculateTopPadding())
                .navigationBarsPadding()
                .padding(bottom = MapleDimens.CardContentPadding),
        ) {
            if (theme != null) {
                val manifest = theme.manifest
                SettingsGroupCard {
                    BasicComponent(
                        title = manifest.name,
                        summary = themeMetaLine(manifest.author, manifest.version, theme.sizeBytes),
                        startAction = { ThemeThumbnail(theme.previewFile, contentVersion = theme.manifest.installedAt) },
                    )
                }
                SmallTitle(text = stringResource(R.string.theme_apply_parts_title))
                SettingsGroupCard {
                    // MIUIX Switch 自带触感，这里不再额外触发。
                    ThemePart.entries.filter { it in manifest.parts }.forEach { part ->
                        SwitchPreference(
                            title = stringResource(part.titleRes()),
                            summary = stringResource(part.summaryRes()),
                            checked = part in selected,
                            enabled = !applying,
                            onCheckedChange = { on ->
                                selected = if (on) selected + part else selected - part
                                error = null
                            },
                        )
                    }
                    MapleInlineError(
                        message = error?.let { stringResource(R.string.theme_apply_failed, themeFailureText(it)) },
                    )
                    MaplePrimaryButton(
                        text = stringResource(R.string.theme_action_apply_confirm),
                        enabled = selected.isNotEmpty(),
                        loading = applying,
                        onClick = {
                            if (applying || selected.isEmpty()) return@MaplePrimaryButton
                            applying = true
                            error = null
                            val parts = selected
                            scope.launch {
                                try {
                                    service.apply(theme.id, parts)
                                    haptics.confirm()
                                    onDismiss()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Throwable) {
                                    haptics.reject()
                                    error = failure
                                } finally {
                                    applying = false
                                }
                            }
                        },
                        modifier = Modifier
                            .padding(MapleDimens.CardContentPadding)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}
