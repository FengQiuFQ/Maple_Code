package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Security
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleAccountRepository
import io.github.mangi.eta.data.account.MapleDeviceLoginProvider
import io.github.mangi.eta.data.account.MapleRegisterRequest
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.TrimWhitespace
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleBanner
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleErrorState
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MapleLoadingState
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.MapleWordmark
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.navigation.AppRoute
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 卡片内自绘内容（表单、说明文字）的左右边距；MIUIX 行组件自带同样的边距。 */
private val FormPadding = MapleDimens.CardContentPadding

/**
 * 未登录：品牌头 + 登录 / 注册。表单是否可用由服务端公开配置决定，
 * 配置读到之前不展示表单，避免先显示再被“只能走网页”替换掉。
 */
@Composable
internal fun MapleAccountSignedOutContent(
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    LaunchedEffect(store) {
        store.loadStatus()
        store.resumeCooldown()
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        AuthHeaderCard()
        SettingsGroupCard {
            MapleCrossfade(
                state = store.status,
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopCenter,
                transform = MapleMotion.StateSwap,
            ) { load ->
                when (load) {
                    MapleStatusLoad.Loading -> MapleLoadingState(
                        text = stringResource(R.string.maple_account_status_loading),
                    )
                    is MapleStatusLoad.Failed -> MapleErrorState(
                        message = load.message,
                        title = stringResource(R.string.maple_account_status_failed_title),
                        onAction = { store.loadStatus(force = true) },
                    )
                    is MapleStatusLoad.Ready -> AuthForms(
                        status = load.status,
                        store = store,
                        fields = fields,
                        linkError = linkError,
                        onOpenLink = onOpenLink,
                        onNavigate = onNavigate,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthHeaderCard() {
    SettingsGroupCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(MapleDimens.CardContentPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            MapleBanner(wordmark = MapleWordmark.MapleAi)
            Text(
                text = stringResource(R.string.maple_account_intro),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = MapleDimens.IconEndPadding),
            )
        }
    }
}

@Composable
private fun AuthForms(
    status: MapleServiceStatus,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    if (status.humanVerificationRequired) {
        // 浏览器完成登录验证，账户层领取应用的独立会话；原有网站、密钥和第三方入口保留。
        Column(modifier = Modifier.fillMaxWidth()) {
            WebOnlyNotice(
                message = stringResource(R.string.maple_account_web_only),
                linkError = linkError,
                onOpenLink = onOpenLink,
                onManualKey = { onNavigate(AppRoute.ModelProviders) },
                modifier = Modifier.padding(top = FormPadding),
                browserSignIn = true,
                enabled = !store.busy,
            )
            OAuthSection(
                status = status,
                enabled = !store.busy,
                onNavigate = onNavigate,
                modifier = Modifier.padding(bottom = FormPadding),
            )
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = FormPadding),
    ) {
        AuthTabs(
            selected = store.tab,
            enabled = !store.busy,
            onSelect = store::selectTab,
            modifier = Modifier.padding(horizontal = FormPadding),
        )
        MapleCrossfade(
            state = store.tab,
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) { tab ->
            when (tab) {
                MapleAuthTab.SignIn -> SignInForm(
                    status = status,
                    store = store,
                    fields = fields,
                    linkError = null,
                    onOpenLink = onOpenLink,
                    onNavigate = onNavigate,
                )
                MapleAuthTab.Register -> RegisterForm(
                    status = status,
                    store = store,
                    fields = fields,
                    linkError = null,
                    onOpenLink = onOpenLink,
                )
            }
        }
        MapleDeviceLoginSection(
            enabled = !store.busy,
            linkError = linkError,
            onOpenLink = onOpenLink,
            modifier = Modifier.padding(horizontal = FormPadding).padding(top = MapleDimens.GroupSpacing),
        )
        OAuthSection(status = status, enabled = !store.busy, onNavigate = onNavigate)
    }
}

/**
 * 第三方登录：只列出服务端 /api/status 开启的提供方；GitHub 复用系统浏览器设备授权。
 * 新用户经第三方授权后由服务端直接建号，所以登录与注册两个标签下都提供。
 */
@Composable
private fun OAuthSection(
    status: MapleServiceStatus,
    enabled: Boolean,
    onNavigate: (AppRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    val providers = status.oauthProviders
    if (providers.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.maple_account_oauth_title),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = FormPadding)
                .padding(horizontal = FormPadding),
        )
        providers.forEach { provider ->
            MapleSecondaryButton(
                text = stringResource(R.string.maple_account_oauth_continue, provider.name),
                onClick = {
                    if (provider.id == MapleDeviceLoginProvider.GitHub.id) {
                        MapleAccountRepository.startDeviceLogin(MapleDeviceLoginProvider.GitHub)
                    } else {
                        onNavigate(AppRoute.MapleAccountOAuth(providerId = provider.id))
                    }
                },
                enabled = enabled,
                modifier = Modifier
                    .padding(top = MapleDimens.GroupSpacing)
                    .padding(horizontal = FormPadding),
            )
        }
    }
}

/** 登录 / 注册切换：分段标签，切换给步进触感（分段控件本身不带触感）。 */
@Composable
private fun AuthTabs(
    selected: MapleAuthTab,
    enabled: Boolean,
    onSelect: (MapleAuthTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    val backdrop = rememberLayerBackdrop()
    val colors = MiuixTheme.colorScheme
    val signInLabel = stringResource(R.string.maple_action_sign_in)
    val registerLabel = stringResource(R.string.maple_account_tab_register)
    val tabs = remember(signInLabel, registerLabel) { listOf(signInLabel, registerLabel) }
    GlassSegmentedTabRow(
        tabs = tabs,
        selectedIndex = selected.ordinal,
        onSelect = { index ->
            val target = MapleAuthTab.entries.getOrNull(index)
            if (enabled && target != null && target != selected) {
                haptics.step()
                onSelect(target)
            }
        },
        backdrop = backdrop,
        modifier = modifier.fillMaxWidth(),
        surfaceAlpha = 0f,
        shadow = null,
        // 卡片内的实心分段：轨道与输入框同色，指示块与卡片同色，深浅色下都有层次。
        trackColor = colors.secondaryContainer,
        indicatorColor = colors.surfaceContainer,
        selectedContentColor = colors.onSurface,
        contentColor = colors.onSurfaceVariantSummary,
    )
}

@Composable
private fun SignInForm(
    status: MapleServiceStatus,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    if (!status.passwordLoginEnabled) {
        WebOnlyNotice(
            message = stringResource(R.string.maple_account_sign_in_disabled),
            linkError = linkError,
            onOpenLink = onOpenLink,
            onManualKey = { onNavigate(AppRoute.ModelProviders) },
            modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
        )
        return
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val passwordFocus = remember { FocusRequester() }
    val busy = store.signingIn
    val canSubmit = fields.signInUsername.text.isNotBlank() && fields.signInPassword.text.isNotEmpty()
    val submit: () -> Unit = {
        if (canSubmit) {
            keyboard?.hide()
            store.signIn(fields.signInUsername.text.toString(), fields.signInPassword.text.toString())
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        AccountMessage(
            text = store.registeredUsername?.let { stringResource(R.string.maple_account_registered, it) },
            tone = MapleTone.Positive,
            modifier = Modifier.padding(horizontal = FormPadding),
        )
        MapleAccountTextField(
            state = fields.signInUsername,
            label = stringResource(R.string.maple_account_field_username),
            icon = Icons.Rounded.Person,
            enabled = !busy,
            imeAction = ImeAction.Next,
            onImeAction = { passwordFocus.requestFocus() },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding),
        )
        MapleAccountPasswordField(
            state = fields.signInPassword,
            label = stringResource(R.string.maple_account_field_password),
            enabled = !busy,
            imeAction = ImeAction.Done,
            onImeAction = submit,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .focusRequester(passwordFocus),
        )
        MapleInlineError(message = store.signInError)
        MaplePrimaryButton(
            text = stringResource(R.string.maple_action_sign_in),
            onClick = submit,
            enabled = canSubmit,
            loading = busy,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun RegisterForm(
    status: MapleServiceStatus,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
) {
    if (!status.registerEnabled) {
        WebOnlyNotice(
            message = stringResource(R.string.maple_account_register_disabled),
            linkError = linkError,
            onOpenLink = onOpenLink,
            onManualKey = null,
            modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
        )
        return
    }
    val needsEmail = status.emailVerificationRequired
    val keyboard = LocalSoftwareKeyboardController.current
    val passwordFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    val emailFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val inviteFocus = remember { FocusRequester() }
    val busy = store.registering
    val canSubmit = fields.registerUsername.text.isNotBlank() &&
        fields.registerPassword.text.isNotEmpty() &&
        fields.registerConfirm.text.isNotEmpty() &&
        (!needsEmail || (fields.registerEmail.text.isNotBlank() && fields.registerCode.text.isNotBlank()))
    val mismatchMessage = stringResource(R.string.maple_account_password_mismatch)
    val submit: () -> Unit = {
        if (canSubmit) {
            keyboard?.hide()
            store.register(
                request = MapleRegisterRequest(
                    username = fields.registerUsername.text.toString(),
                    password = fields.registerPassword.text.toString(),
                    email = if (needsEmail) fields.registerEmail.text.toString() else "",
                    verificationCode = if (needsEmail) fields.registerCode.text.toString() else "",
                    inviteCode = fields.registerInvite.text.toString(),
                ),
                confirmPassword = fields.registerConfirm.text.toString(),
                mismatchMessage = mismatchMessage,
                onRegistered = { name ->
                    // 注册成功不自动登录：带着用户名回到登录，注册表单里的口令与验证码清掉。
                    fields.signInUsername.setTextAndPlaceCursorAtEnd(name)
                    fields.signInPassword.clearText()
                    fields.clearRegisterSecrets()
                },
            )
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        MapleAccountTextField(
            state = fields.registerUsername,
            label = stringResource(R.string.maple_account_field_username),
            icon = Icons.Rounded.Person,
            enabled = !busy,
            onImeAction = { passwordFocus.requestFocus() },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding),
        )
        MapleAccountPasswordField(
            state = fields.registerPassword,
            label = stringResource(R.string.maple_account_field_password),
            enabled = !busy,
            onImeAction = { confirmFocus.requestFocus() },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .focusRequester(passwordFocus),
        )
        MapleAccountPasswordField(
            state = fields.registerConfirm,
            label = stringResource(R.string.maple_account_field_confirm_password),
            enabled = !busy,
            onImeAction = { if (needsEmail) emailFocus.requestFocus() else inviteFocus.requestFocus() },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .focusRequester(confirmFocus),
        )
        if (needsEmail) {
            MapleAccountTextField(
                state = fields.registerEmail,
                label = stringResource(R.string.maple_account_field_email),
                icon = Icons.Rounded.Email,
                enabled = !busy,
                keyboardType = KeyboardType.Email,
                onImeAction = { codeFocus.requestFocus() },
                trailing = { SendCodeButton(store = store, email = fields.registerEmail, enabled = !busy) },
                modifier = Modifier
                    .padding(top = MapleDimens.GroupSpacing)
                    .padding(horizontal = FormPadding)
                    .focusRequester(emailFocus),
            )
            AccountMessage(
                text = store.codeSentTo?.let { stringResource(R.string.maple_account_code_sent, it) },
                tone = MapleTone.Positive,
                modifier = Modifier.padding(horizontal = FormPadding),
            )
            MapleInlineError(message = store.codeError)
            MapleAccountTextField(
                state = fields.registerCode,
                label = stringResource(R.string.maple_account_field_code),
                icon = Icons.Rounded.Security,
                enabled = !busy,
                keyboardType = KeyboardType.Ascii,
                onImeAction = { inviteFocus.requestFocus() },
                modifier = Modifier
                    .padding(top = MapleDimens.GroupSpacing)
                    .padding(horizontal = FormPadding)
                    .focusRequester(codeFocus),
            )
        }
        MapleAccountTextField(
            state = fields.registerInvite,
            label = stringResource(R.string.maple_account_field_invite),
            icon = Icons.Rounded.PersonAdd,
            enabled = !busy,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
            onImeAction = submit,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .focusRequester(inviteFocus),
        )
        MapleInlineError(message = store.registerError)
        MaplePrimaryButton(
            text = stringResource(R.string.maple_account_register_submit),
            onClick = submit,
            enabled = canSubmit,
            loading = busy,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .fillMaxWidth(),
        )
    }
}

/** 邮箱输入框行尾的发送按钮：发送中、冷却倒计时与可发送三种状态。 */
@Composable
private fun SendCodeButton(
    store: MapleAuthStore,
    email: TextFieldState,
    enabled: Boolean,
) {
    val label = when {
        store.sendingCode -> stringResource(R.string.maple_account_sending_code)
        store.cooldownSeconds > 0 -> stringResource(R.string.maple_account_resend_in, store.cooldownSeconds)
        else -> stringResource(R.string.maple_account_send_code)
    }
    MapleInlineButton(
        text = label,
        onClick = { store.sendCode(email.text.toString()) },
        enabled = enabled && !store.sendingCode && store.cooldownSeconds == 0 && email.text.isNotBlank(),
        primary = true,
        modifier = Modifier.padding(end = MapleDimens.IconEndPadding),
    )
}

/**
 * 应用内无法完成时的说明与去处：打开 Maple_AI 网站；[onManualKey] 不为空时
 * 再给出到模型提供商手动填写密钥的入口。
 */
@Composable
private fun WebOnlyNotice(
    message: String,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onManualKey: (() -> Unit)?,
    modifier: Modifier = Modifier,
    browserSignIn: Boolean = false,
    enabled: Boolean = true,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = FormPadding),
        )
        if (browserSignIn) {
            MapleDeviceLoginSection(
                enabled = enabled,
                linkError = linkError,
                onOpenLink = onOpenLink,
                primary = true,
                modifier = Modifier.padding(horizontal = FormPadding).padding(top = MapleDimens.GroupSpacing),
            )
            MapleInlineButton(
                text = stringResource(R.string.maple_account_open_website),
                onClick = { onOpenLink(MapleBrand.ACCOUNT_BASE_URL) },
                modifier = Modifier.padding(horizontal = FormPadding),
            )
        } else {
            MaplePrimaryButton(
                text = stringResource(R.string.maple_account_open_website),
                onClick = { onOpenLink(MapleBrand.ACCOUNT_BASE_URL) },
                modifier = Modifier
                    .padding(top = MapleDimens.GroupSpacing)
                    .padding(horizontal = FormPadding)
                    .fillMaxWidth(),
            )
            MapleInlineError(message = linkError)
        }
        if (onManualKey != null) {
            MapleArrowPreference(
                title = stringResource(R.string.maple_account_manual_key),
                summary = stringResource(R.string.maple_account_manual_key_summary),
                icon = Icons.Rounded.Key,
                onClick = onManualKey,
            )
        }
    }
}

/**
 * 两步验证弹窗。验证码错误时弹窗留着、展示服务端原因，可以直接重输；
 * 验证流程失效时由 Store 关闭弹窗并把原因放回登录表单。
 */
@Composable
internal fun MapleTwoFactorDialog(
    show: Boolean,
    store: MapleAuthStore,
    code: TextFieldState,
    cancelledMessage: String? = null,
) {
    val canSubmit = !store.verifying && code.text.isNotBlank()
    val submit: () -> Unit = {
        if (canSubmit) store.submitTwoFactor(code.text.toString())
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = stringResource(R.string.maple_account_two_factor_title),
        summary = stringResource(R.string.maple_account_two_factor_summary),
        onDismissRequest = { store.dismissTwoFactor(cancelledMessage) },
        onDismissFinished = { code.clearText() },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            GlassTextField(
                state = code,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.maple_account_field_code),
                enabled = !store.verifying,
                inputTransformation = TrimWhitespace,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done),
                onKeyboardAction = { submit() },
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            AccountMessage(text = store.twoFactorError, tone = MapleTone.Danger)
            DialogActions(
                confirmText = stringResource(
                    if (store.verifying) {
                        R.string.maple_account_two_factor_verifying
                    } else {
                        R.string.maple_account_two_factor_submit
                    },
                ),
                onCancel = { store.dismissTwoFactor(cancelledMessage) },
                onConfirm = submit,
                modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
                cancelEnabled = !store.verifying,
                confirmEnabled = canSubmit,
            )
        }
    }
}
