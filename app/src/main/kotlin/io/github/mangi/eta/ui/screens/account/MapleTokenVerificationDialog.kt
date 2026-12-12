package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleInferenceVerification
import io.github.mangi.eta.data.account.MapleResult
import io.github.mangi.eta.data.account.MapleTokenBrowserState
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.TrimWhitespace
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 创建本机模型密钥所需的账户验证，输入仅在内存中，提交和关闭时清除。 */
@Composable
internal fun MapleTokenVerificationDialog(verification: MapleInferenceVerification?) {
    val retained = rememberRetained(verification)
    val active = verification ?: retained ?: return
    val methods = active.methods.filter { it == "password" || it == "2fa" }.distinct()
    val browserAvailable = active.methods.any { it == "password" || it == "2fa" || it == "passkey" }
    val context = LocalContext.current
    var selected by remember(methods) { mutableStateOf(methods.firstOrNull().orEmpty()) }
    var linkError by remember { mutableStateOf<String?>(null) }
    val password = remember { TextFieldState() }
    val code = remember { TextFieldState() }
    val scope = rememberCoroutineScope()
    val haptics = rememberMapleHaptics()
    val clear: () -> Unit = {
        password.clearText()
        code.clearText()
    }
    val openBrowser: (String) -> Unit = { url ->
        linkError = openMapleLink(context, url)
        if (linkError != null) haptics.reject()
    }
    val awaitingBrowserUrl = (active.browser as? MapleTokenBrowserState.AwaitingApproval)?.verificationUrl
    LaunchedEffect(verification != null, active.browser::class, awaitingBrowserUrl) {
        clear()
        linkError = null
        if (verification != null && active.browser is MapleTokenBrowserState.AwaitingApproval) {
            MapleAccountRepository.takeInferenceVerificationBrowserUrl()?.let(openBrowser)
        }
    }
    DisposableEffect(Unit) { onDispose { clear() } }
    val value = if (selected == "password") password else code
    val idle = active.browser == MapleTokenBrowserState.Idle
    val canCancel = verification != null && active.browser != MapleTokenBrowserState.Completing
    val canSubmit = verification != null && idle && !active.submitting && selected.isNotEmpty() && value.text.isNotBlank()
    val submit: () -> Unit = {
        val input = value.text.toString()
        if (canSubmit && input.isNotBlank()) {
            val method = selected
            clear()
            scope.launch {
                when (MapleAccountRepository.submitInferenceVerification(method, input)) {
                    is MapleResult.Success -> haptics.confirm()
                    is MapleResult.Failure -> haptics.reject()
                }
            }
        }
    }
    val startBrowser: () -> Unit = {
        if (verification != null && idle && !active.submitting && browserAvailable) {
            clear()
            linkError = null
            MapleAccountRepository.startBrowserInferenceVerification()
        }
    }
    val dismiss: () -> Unit = {
        if (canCancel) {
            clear()
            linkError = null
            MapleAccountRepository.cancelInferenceVerification()
        }
    }
    GlassDialog(
        show = verification != null,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_token_verification_title),
        summary = active.recoveryReason?.let {
            stringResource(R.string.maple_account_token_recovery_summary, it)
        } ?: stringResource(
            when {
                !idle || methods.isEmpty() -> R.string.maple_account_proof_summary
                selected == "password" -> R.string.maple_account_token_verification_password_summary
                else -> R.string.maple_account_token_verification_code_summary
            },
        ),
        onDismissRequest = dismiss,
        onDismissFinished = clear,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            MapleCrossfade(state = active.browser, modifier = Modifier.fillMaxWidth()) { browser ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (browser) {
                        MapleTokenBrowserState.Idle -> {
                            if (methods.size > 1) {
                                val backdrop = rememberLayerBackdrop()
                                val colors = MiuixTheme.colorScheme
                                GlassSegmentedTabRow(
                                    tabs = methods.map { method ->
                                        stringResource(
                                            if (method == "password") R.string.maple_account_token_method_password
                                            else R.string.maple_account_token_method_code,
                                        )
                                    },
                                    selectedIndex = methods.indexOf(selected).coerceAtLeast(0),
                                    onSelect = { index ->
                                        if (idle && !active.submitting) methods.getOrNull(index)?.let { method ->
                                            if (method != selected) {
                                                haptics.step()
                                                clear()
                                                selected = method
                                            }
                                        }
                                    },
                                    backdrop = backdrop,
                                    modifier = Modifier.fillMaxWidth().padding(bottom = MapleDimens.GroupSpacing),
                                    surfaceAlpha = 0f,
                                    shadow = null,
                                    trackColor = colors.secondaryContainer,
                                    indicatorColor = colors.surfaceContainer,
                                    selectedContentColor = colors.onSurface,
                                    contentColor = colors.onSurfaceVariantSummary,
                                )
                            }
                            MapleCrossfade(state = selected, modifier = Modifier.fillMaxWidth()) { method ->
                                if (method == "password") {
                                    MapleAccountPasswordField(
                                        state = password,
                                        label = stringResource(R.string.maple_account_field_password),
                                        enabled = idle && !active.submitting,
                                        imeAction = ImeAction.Done,
                                        onImeAction = submit,
                                    )
                                } else if (method == "2fa") {
                                    GlassTextField(
                                        state = code,
                                        label = stringResource(R.string.maple_account_field_code),
                                        modifier = Modifier.fillMaxWidth(),
                                        enabled = idle && !active.submitting,
                                        inputTransformation = TrimWhitespace,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                                        onKeyboardAction = { submit() },
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                    )
                                }
                            }
                            if (browserAvailable && methods.isNotEmpty()) {
                                MapleSecondaryButton(
                                    text = stringResource(R.string.maple_account_proof_start),
                                    onClick = startBrowser,
                                    enabled = verification != null && idle && !active.submitting,
                                    modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
                                )
                            }
                        }
                        MapleTokenBrowserState.Starting -> MapleLoadingState(
                            text = stringResource(R.string.maple_account_proof_starting),
                        )
                        is MapleTokenBrowserState.AwaitingApproval -> MapleLoadingState(
                            text = stringResource(R.string.maple_account_proof_waiting),
                        )
                        MapleTokenBrowserState.Completing -> MapleLoadingState(
                            text = stringResource(R.string.maple_account_two_factor_verifying),
                        )
                    }
                }
            }
            AccountMessage(text = active.error, tone = MapleTone.Danger)
            AccountMessage(text = linkError, tone = MapleTone.Danger)
            DialogActions(
                confirmText = stringResource(
                    when {
                        active.browser is MapleTokenBrowserState.AwaitingApproval -> R.string.maple_account_proof_reopen
                        !idle || active.submitting -> R.string.maple_account_two_factor_verifying
                        methods.isEmpty() -> R.string.maple_account_proof_start
                        active.recoveryReason != null -> R.string.maple_account_token_recovery_confirm
                        else -> R.string.maple_account_two_factor_submit
                    },
                ),
                onCancel = dismiss,
                onConfirm = {
                    when (val browser = active.browser) {
                        is MapleTokenBrowserState.AwaitingApproval -> openBrowser(browser.verificationUrl)
                        MapleTokenBrowserState.Idle -> if (methods.isEmpty()) startBrowser() else submit()
                        else -> Unit
                    }
                },
                cancelEnabled = canCancel,
                confirmEnabled = verification != null && when (active.browser) {
                    is MapleTokenBrowserState.AwaitingApproval -> true
                    MapleTokenBrowserState.Idle -> if (methods.isEmpty()) browserAvailable && !active.submitting else canSubmit
                    else -> false
                },
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
            )
        }
    }
}
