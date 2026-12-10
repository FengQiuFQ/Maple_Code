package io.github.mangi.eta.ui.screens.settings.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.theme.ThemeSource
import io.github.mangi.eta.data.theme.ThemeStoreService
import io.github.mangi.eta.ui.app.LocalAppearanceSettings
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleActionRow
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleRowIconButton
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 来源面板：列出全部来源，当前来源打勾；自定义来源可删除（先确认）。
 * 切换来源时行尾转圈，完成后收起面板；失败原因留在面板里。
 */
@Composable
internal fun ThemeSourceSheet(
    show: Boolean,
    sources: List<ThemeSource>,
    selectedId: String,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
    onAddSource: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val maxHeight = rememberThemeSheetMaxHeight()
    var switchingId by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var pendingRemoval by remember { mutableStateOf<ThemeSource?>(null) }

    GlassBottomSheet(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        progressiveBlur = LocalAppearanceSettings.current.progressiveBlurEnabled,
        title = stringResource(R.string.theme_source_sheet_title),
        allowDismiss = switchingId == null,
        onDismissRequest = { if (switchingId == null) onDismiss() },
        onDismissFinished = { error = null },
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
            SettingsGroupCard {
                sources.forEach { source ->
                    val selected = source.id == selectedId
                    BasicComponent(
                        title = source.name,
                        summary = listOfNotNull(
                            stringResource(if (source.builtIn) R.string.theme_source_builtin else R.string.theme_source_custom),
                            sourceHost(source.urls.firstOrNull()),
                        ).joinToString(" · "),
                        enabled = switchingId == null,
                        onClick = {
                            if (switchingId != null) return@BasicComponent
                            haptics.click()
                            if (selected) {
                                onDismiss()
                                return@BasicComponent
                            }
                            switchingId = source.id
                            error = null
                            scope.launch {
                                try {
                                    service.selectSource(source.id)
                                    onDismiss()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Throwable) {
                                    haptics.reject()
                                    error = failure
                                } finally {
                                    switchingId = null
                                }
                            }
                        },
                        endActions = {
                            when {
                                switchingId == source.id -> InfiniteProgressIndicator(
                                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    size = 18.dp,
                                )
                                selected -> Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = stringResource(R.string.theme_source_selected),
                                    modifier = Modifier.size(MapleDimens.ButtonIconSize),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                            if (!source.builtIn) {
                                MapleRowIconButton(
                                    icon = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.theme_source_delete),
                                    enabled = switchingId == null,
                                    onClick = { pendingRemoval = source },
                                )
                            }
                        },
                    )
                }
                MapleInlineError(
                    message = error?.let { stringResource(R.string.theme_source_switch_failed, themeFailureText(it)) },
                )
            }
            SettingsGroupCard {
                MapleActionRow(
                    text = stringResource(R.string.theme_source_add),
                    summary = stringResource(R.string.theme_source_add_summary),
                    icon = Icons.Rounded.Add,
                    enabled = switchingId == null,
                    onClick = onAddSource,
                )
            }
        }
    }

    RemoveSourceDialog(
        source = pendingRemoval,
        service = service,
        onDismiss = { pendingRemoval = null },
    )
}

/** 删除自定义来源前的确认；删除中禁用按钮，失败原因留在弹窗里。 */
@Composable
private fun RemoveSourceDialog(
    source: ThemeSource?,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val shown = rememberRetained(source)
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    GlassDialog(
        show = source != null,
        onDismissRequest = { if (!removing) onDismiss() },
        onDismissFinished = { error = null },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.theme_source_delete_title),
        summary = shown?.let { stringResource(R.string.theme_source_delete_summary, it.name) },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            MapleInlineError(
                message = error?.let { stringResource(R.string.theme_source_delete_failed, themeFailureText(it)) },
            )
            DialogActions(
                confirmText = stringResource(R.string.theme_action_delete),
                destructive = true,
                cancelEnabled = !removing,
                confirmEnabled = !removing,
                onCancel = onDismiss,
                onConfirm = {
                    val target = shown ?: return@DialogActions
                    removing = true
                    error = null
                    scope.launch {
                        try {
                            service.removeCustomSource(target.id)
                            onDismiss()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            haptics.reject()
                            error = failure
                        } finally {
                            removing = false
                        }
                    }
                },
            )
        }
    }
}

/**
 * 添加自定义来源：名称（可选）+ HTTPS 目录地址。本地先检查地址，确认后由服务端拉取一次目录识别格式，
 * 期间显示读取中；成功后切换到新来源，失败给出真实原因。
 */
@Composable
internal fun AddThemeSourceDialog(
    show: Boolean,
    service: ThemeStoreService,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val name = remember { TextFieldState() }
    val url = remember { TextFieldState() }
    var verifying by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    val rawUrl = url.text.toString()
    val problem = checkSourceUrl(rawUrl)
    val canSubmit = rawUrl.isNotBlank() && problem == null && !verifying

    val submit: () -> Unit = submit@{
        if (!canSubmit) return@submit
        verifying = true
        error = null
        val nameValue = name.text.toString().trim()
        val urlValue = rawUrl.trim()
        scope.launch {
            try {
                val added = service.addCustomSource(nameValue, urlValue)
                service.selectSource(added.id)
                haptics.confirm()
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                haptics.reject()
                error = failure
            } finally {
                verifying = false
            }
        }
    }

    GlassDialog(
        show = show,
        onDismissRequest = { if (!verifying) onDismiss() },
        onDismissFinished = {
            name.clearText()
            url.clearText()
            error = null
        },
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.theme_source_add),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MapleDimens.IconEndPadding)) {
            GlassTextField(
                state = name,
                label = stringResource(R.string.theme_source_name),
                enabled = !verifying,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth(),
            )
            GlassTextField(
                state = url,
                label = stringResource(R.string.theme_source_url),
                enabled = !verifying,
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                onKeyboardAction = { submit() },
                modifier = Modifier.fillMaxWidth(),
            )
            MapleExpand(visible = verifying) {
                MapleLoadingState(text = stringResource(R.string.theme_source_verifying))
            }
            MapleInlineError(
                message = when {
                    problem == SourceUrlProblem.NOT_HTTPS -> stringResource(R.string.theme_source_url_not_https)
                    problem == SourceUrlProblem.MALFORMED -> stringResource(R.string.theme_source_url_malformed)
                    error != null -> stringResource(R.string.theme_source_add_failed, themeFailureText(error!!))
                    else -> null
                },
            )
            DialogActions(
                confirmText = stringResource(R.string.theme_source_add_confirm),
                confirmEnabled = canSubmit,
                cancelEnabled = !verifying,
                onCancel = onDismiss,
                onConfirm = submit,
            )
        }
    }
}
