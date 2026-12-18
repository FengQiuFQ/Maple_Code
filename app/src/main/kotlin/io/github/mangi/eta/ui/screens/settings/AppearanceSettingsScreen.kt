package io.github.mangi.eta.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.FormatSize
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.SwipeUp
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.github.mangi.eta.R
import io.github.mangi.eta.data.model.AppearanceAccentColor
import io.github.mangi.eta.data.model.AppearancePaletteStyle
import io.github.mangi.eta.data.model.AppearanceSettings
import io.github.mangi.eta.data.model.AppearanceThemeMode
import io.github.mangi.eta.data.repository.AppearanceSettingsRepository
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.ChoiceChip
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.ScaffoldPage
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.SettingsIcon
import io.github.mangi.eta.ui.components.maple.settingsGroup
import io.github.mangi.eta.ui.screens.settings.theme.ActiveThemeApplySheet
import io.github.mangi.eta.ui.screens.settings.theme.DeactivateThemeDialog
import io.github.mangi.eta.ui.screens.settings.theme.ThemeSettingsGroupContent
import io.github.mangi.eta.ui.screens.settings.theme.rememberThemeStoreService
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun AppearanceSettingsScreen(
    onBack: () -> Unit,
    onOpenThemeStore: () -> Unit = {},
) {
    val appearance = LocalAppearanceSettings.current
    val coroutineScope = rememberCoroutineScope()
    var showScaleDialog by remember { mutableStateOf(false) }
    val themeStore = rememberThemeStoreService()
    var showThemeParts by remember { mutableStateOf(false) }
    var showDeactivateTheme by remember { mutableStateOf(false) }

    fun update(transform: (AppearanceSettings) -> AppearanceSettings) {
        coroutineScope.launch {
            AppearanceSettingsRepository.update(transform)
        }
    }

    val themeModes = AppearanceThemeMode.entries
    val themeModeLabels = listOf(
        stringResource(R.string.appearance_theme_system),
        stringResource(R.string.appearance_theme_light),
        stringResource(R.string.appearance_theme_dark),
    )
    val paletteStyles = AppearancePaletteStyle.entries
    val paletteLabels = listOf(
        stringResource(R.string.appearance_palette_tonal_spot),
        stringResource(R.string.appearance_palette_neutral),
        stringResource(R.string.appearance_palette_vibrant),
        stringResource(R.string.appearance_palette_expressive),
        stringResource(R.string.appearance_palette_rainbow),
        stringResource(R.string.appearance_palette_fruit_salad),
        stringResource(R.string.appearance_palette_monochrome),
        stringResource(R.string.appearance_palette_fidelity),
        stringResource(R.string.appearance_palette_content),
        stringResource(R.string.appearance_palette_cmf),
    )
    val accentColors = AppearanceAccentColor.entries
    val accentLabels = listOf(
        stringResource(R.string.appearance_accent_system),
        stringResource(R.string.appearance_accent_blue),
        stringResource(R.string.appearance_accent_purple),
        stringResource(R.string.appearance_accent_pink),
        stringResource(R.string.appearance_accent_red),
        stringResource(R.string.appearance_accent_orange),
        stringResource(R.string.appearance_accent_yellow),
        stringResource(R.string.appearance_accent_green),
        stringResource(R.string.appearance_accent_teal),
        // 与 AppearanceAccentColor.CUSTOM 对齐：主题或取色写入的任意强调色。
        stringResource(R.string.appearance_accent_custom),
    )

    ScaffoldPage(
        title = stringResource(R.string.appearance_title),
        onBack = onBack,
    ) {
        settingsGroup(
            key = "appearance_theme",
            titleRes = R.string.theme_group_title,
        ) {
            if (themeStore == null) {
                MapleLoadingState(text = stringResource(R.string.maple_state_loading))
            } else {
                ThemeSettingsGroupContent(
                    service = themeStore,
                    onOpenStore = onOpenThemeStore,
                    onChangeParts = { showThemeParts = true },
                    onDeactivate = { showDeactivateTheme = true },
                )
            }
        }

        settingsGroup(
            key = "appearance_color",
            titleRes = R.string.appearance_group_color,
        ) {
            val backdrop = currentGlassOverlayBackdrop()
            // GlassDropdownPreference 与 MIUIX Switch 都自带触感，这里不再额外触发。
            GlassDropdownPreference(
                title = stringResource(R.string.appearance_theme_mode),
                items = themeModeLabels,
                selectedIndex = appearance.themeMode.ordinal,
                backdrop = backdrop,
                onSelectedIndexChange = { index ->
                    themeModes.getOrNull(index)?.let { mode ->
                        update { current -> current.copy(themeMode = mode) }
                    }
                },
                startAction = { SettingsIcon(Icons.Rounded.BrightnessHigh) },
            )
            SwitchPreference(
                title = stringResource(R.string.appearance_monet),
                checked = appearance.monetEnabled,
                onCheckedChange = { enabled ->
                    update { current -> current.copy(monetEnabled = enabled) }
                },
                startAction = { SettingsIcon(Icons.Rounded.AutoAwesome) },
            )
            MapleExpand(visible = appearance.monetEnabled) {
                Column {
                    GlassDropdownPreference(
                        title = stringResource(R.string.appearance_palette_style),
                        items = paletteLabels,
                        selectedIndex = appearance.paletteStyle.ordinal,
                        backdrop = backdrop,
                        onSelectedIndexChange = { index ->
                            paletteStyles.getOrNull(index)?.let { style ->
                                update { current -> current.copy(paletteStyle = style) }
                            }
                        },
                        startAction = { SettingsIcon(Icons.Rounded.Palette) },
                    )
                    GlassDropdownPreference(
                        title = stringResource(R.string.appearance_accent_color),
                        items = accentLabels,
                        selectedIndex = appearance.accentColor.ordinal,
                        backdrop = backdrop,
                        onSelectedIndexChange = { index ->
                            accentColors.getOrNull(index)?.let { accent ->
                                update { current -> current.copy(accentColor = accent) }
                            }
                        },
                        startAction = { SettingsIcon(Icons.Rounded.Tune) },
                    )
                    SwitchPreference(
                        title = stringResource(R.string.appearance_pure_black),
                        checked = appearance.pureBlackEnabled,
                        onCheckedChange = { enabled ->
                            update { current -> current.copy(pureBlackEnabled = enabled) }
                        },
                        startAction = { SettingsIcon(Icons.Rounded.Smartphone) },
                    )
                }
            }
        }

        // 桌面图标：与新手引导完成步是同一个选择器，选好后确认更换。
        settingsGroup(
            key = "appearance_app_icon",
            titleRes = R.string.maple_app_icon_title,
        ) {
            AppIconSettingsContent()
        }

        settingsGroup(
            key = "appearance_interface",
            titleRes = R.string.appearance_group_interface,
        ) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_system_interface_scale),
                summary = stringResource(R.string.maple_system_interface_scale_summary, appearance.interfaceScalePercent),
                icon = Icons.Rounded.FormatSize,
                onClick = { showScaleDialog = true },
            )
            SwitchPreference(
                title = stringResource(R.string.appearance_swipe_dismiss),
                checked = appearance.swipeDismissEnabled,
                onCheckedChange = { enabled ->
                    update { current -> current.copy(swipeDismissEnabled = enabled) }
                },
                startAction = { SettingsIcon(Icons.Rounded.SwipeUp) },
            )
            SwitchPreference(
                title = stringResource(R.string.appearance_predictive_back),
                checked = appearance.predictiveBackEnabled,
                onCheckedChange = { enabled ->
                    update { current -> current.copy(predictiveBackEnabled = enabled) }
                },
                startAction = { SettingsIcon(Icons.AutoMirrored.Rounded.ArrowBack) },
            )
            if (isRuntimeShaderSupported()) {
                SwitchPreference(
                    title = stringResource(R.string.appearance_progressive_blur),
                    summary = stringResource(R.string.appearance_progressive_blur_summary),
                    checked = appearance.progressiveBlurEnabled,
                    onCheckedChange = { enabled ->
                        update { current -> current.copy(progressiveBlurEnabled = enabled) }
                    },
                    startAction = { SettingsIcon(Icons.Rounded.Layers) },
                )
            }
            // 触感开关与其他外观项走同一条持久化路径，由根主题统一决定是否给出触感。
            SwitchPreference(
                title = stringResource(R.string.maple_settings_haptic_feedback),
                summary = stringResource(R.string.maple_settings_haptic_feedback_summary),
                checked = appearance.hapticFeedbackEnabled,
                onCheckedChange = { enabled ->
                    update { current -> current.copy(hapticFeedbackEnabled = enabled) }
                },
                startAction = { SettingsIcon(Icons.Rounded.TouchApp) },
            )
        }
    }

    if (themeStore != null) {
        ActiveThemeApplySheet(
            show = showThemeParts,
            service = themeStore,
            onDismiss = { showThemeParts = false },
        )
        DeactivateThemeDialog(
            show = showDeactivateTheme,
            service = themeStore,
            onDismiss = { showDeactivateTheme = false },
        )
    }

    InterfaceScaleDialog(
        show = showScaleDialog,
        currentPercent = appearance.interfaceScalePercent,
        onDismiss = { showScaleDialog = false },
        onApply = { percent ->
            showScaleDialog = false
            update { current -> current.copy(interfaceScalePercent = AppearanceSettings.clampInterfaceScale(percent)) }
        },
    )
}

private val InterfaceScalePresets = listOf(80, 90, 100, 110, 120, 130)

/** 界面缩放：输入 80–130 的整数或点选预设，确认后在根主题统一生效并持久化。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InterfaceScaleDialog(
    show: Boolean,
    currentPercent: Int,
    onDismiss: () -> Unit,
    onApply: (Int) -> Unit,
) {
    val input = remember(show) { TextFieldState(currentPercent.toString()) }
    val raw = input.text.toString().trim()
    val parsed = raw.toIntOrNull()
    val valid = parsed != null &&
        parsed in AppearanceSettings.MIN_INTERFACE_SCALE..AppearanceSettings.MAX_INTERFACE_SCALE
    GlassDialog(
        show = show,
        onDismissRequest = onDismiss,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_system_interface_scale),
        summary = stringResource(
            R.string.maple_system_interface_scale_dialog_summary,
            AppearanceSettings.MIN_INTERFACE_SCALE,
            AppearanceSettings.MAX_INTERFACE_SCALE,
        ),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassTextField(
                state = input,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                label = stringResource(R.string.maple_system_interface_scale_hint),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
                verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding),
            ) {
                InterfaceScalePresets.forEach { preset ->
                    ChoiceChip(
                        text = stringResource(R.string.maple_system_interface_scale_percent, preset),
                        selected = parsed == preset,
                        onClick = { input.setTextAndPlaceCursorAtEnd(preset.toString()) },
                    )
                }
            }
            MapleInlineError(
                message = if (raw.isEmpty() || valid) {
                    null
                } else {
                    stringResource(
                        R.string.maple_system_interface_scale_invalid,
                        AppearanceSettings.MIN_INTERFACE_SCALE,
                        AppearanceSettings.MAX_INTERFACE_SCALE,
                    )
                },
            )
            DialogActions(
                confirmText = stringResource(R.string.maple_system_interface_scale_apply),
                confirmEnabled = valid,
                onCancel = onDismiss,
                onConfirm = { parsed?.let(onApply) },
            )
        }
    }
}
