package io.github.mangi.eta.ui.screens.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import io.github.mangi.eta.R
import io.github.mangi.eta.core.MapleBrand
import io.github.mangi.eta.data.account.MapleRegisterRequest
import io.github.mangi.eta.data.account.MapleRegistrationIssue
import io.github.mangi.eta.data.account.MapleServiceStatus
import io.github.mangi.eta.data.account.isMapleEmailVerificationCode
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.TrimWhitespace
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleArrowPreference
import io.github.mangi.eta.ui.components.maple.MapleBanner
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.maple.MaplePrimaryButton
import io.github.mangi.eta.ui.components.maple.MapleSecondaryButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.MapleWordmark
import io.github.mangi.eta.ui.components.maple.SettingsGroupCard
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import io.github.mangi.eta.ui.navigation.AppRoute
import kotlinx.coroutines.flow.drop
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 卡片内自绘内容（表单、说明文字）的左右边距；MIUIX 行组件自带同样的边距。 */
private val FormPadding = MapleDimens.CardContentPadding

/**
 * 未登录：品牌头 + 原生登录 / 注册；开启人机验证时仅在提交前显示验证面板。
 *
 * 表单不等登录选项读取完成：读取期间按默认选项（密码登录、邮箱验证注册）直接显示，读到后在原位更新；
 * 读取失败时表单照常可用，顶部给出原因与重试。每次提交前账户层都会重新读取最新选项。
 */
@Composable
internal fun MapleAccountSignedOutContent(
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    // 只保留本次点击，离开表单时丢弃。确认后再从表单读取密码和验证码。
    var pendingAction by remember(store, fields, store.tab) { mutableStateOf<(() -> Unit)?>(null) }
    val requireLegalAgreement: (() -> Unit) -> Unit = { action ->
        if (!store.busy && pendingAction == null) {
            keyboard?.hide()
            pendingAction = action
        }
    }
    LaunchedEffect(store) {
        store.loadStatus()
        store.resumeCooldown()
    }
    LaunchedEffect(store, fields) {
        snapshotFlow {
            listOf(
                fields.signInUsername.text.toString(), fields.signInPassword.text.toString(),
                fields.registerUsername.text.toString(), fields.registerPassword.text.toString(),
                fields.registerConfirm.text.toString(), fields.registerEmail.text.toString(),
                fields.registerCode.text.toString(), fields.registerInvite.text.toString(),
            )
        }.drop(1).collect { store.onAuthFieldsEdited() }
    }
    DisposableEffect(store, fields) {
        onDispose {
            store.cancelNativeAction()
            fields.clearSecrets()
        }
    }
    val load = store.status
    val status = rememberRetained((load as? MapleStatusLoad.Ready)?.status) ?: MapleServiceStatus.Default
    Column(modifier = Modifier.fillMaxWidth()) {
        AuthHeaderCard()
        SettingsGroupCard {
            AuthForms(
                status = status,
                statusError = (load as? MapleStatusLoad.Failed)?.message,
                store = store,
                fields = fields,
                linkError = linkError,
                onOpenLink = { url -> requireLegalAgreement { onOpenLink(url) } },
                onNavigate = onNavigate,
                requireLegalAgreement = requireLegalAgreement,
            )
        }
    }
    MapleAccountLegalDialog(
        show = pendingAction != null,
        onOpenLink = onOpenLink,
        linkError = linkError,
        onAgree = {
            val action = pendingAction
            pendingAction = null
            action?.invoke()
        },
    )
}

/** 登录选项读取失败：写明原因并可重试，表单留在下方照常可用。 */
@Composable
private fun StatusFailure(
    message: String?,
    onRetry: () -> Unit,
) {
    val shown = rememberRetained(message)
    MapleExpand(visible = message != null) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FormPadding)
                .padding(bottom = MapleDimens.GroupSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.maple_account_status_failed_title),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                )
                Text(
                    text = shown.orEmpty(),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            MapleInlineButton(
                text = stringResource(R.string.maple_action_retry),
                onClick = onRetry,
                primary = true,
                modifier = Modifier.padding(start = MapleDimens.IconEndPadding),
            )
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
    statusError: String?,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
    requireLegalAgreement: (() -> Unit) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = FormPadding),
    ) {
        StatusFailure(message = statusError, onRetry = { store.loadStatus(force = true) })
        AuthTabs(
            selected = store.tab,
            enabled = !store.busy,
            onSelect = store::selectTab,
            modifier = Modifier.padding(horizontal = FormPadding),
        )
        // 键里带上“服务端是否开启这种表单”：读到的选项与默认不同时，表单与网站入口之间也走淡入淡出。
        val formEnabled = when (store.tab) {
            MapleAuthTab.SignIn -> status.passwordLoginEnabled
            MapleAuthTab.Register -> status.registerEnabled
        }
        MapleCrossfade(
            state = store.tab to formEnabled,
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.TopCenter,
        ) { (tab, enabled) ->
            when (tab) {
                MapleAuthTab.SignIn -> SignInForm(
                    enabled = enabled,
                    store = store,
                    fields = fields,
                    linkError = linkError,
                    onOpenLink = onOpenLink,
                    onNavigate = onNavigate,
                    requireLegalAgreement = requireLegalAgreement,
                )
                MapleAuthTab.Register -> RegisterForm(
                    enabled = enabled,
                    status = status,
                    store = store,
                    fields = fields,
                    linkError = linkError,
                    onOpenLink = onOpenLink,
                    requireLegalAgreement = requireLegalAgreement,
                )
            }
        }
        OAuthSection(
            status = status,
            enabled = !store.busy,
            onNavigate = { route -> requireLegalAgreement { onNavigate(route) } },
        )
    }
}

/**
 * 第三方登录：只列出服务端开启的提供方，统一进入应用内授权页。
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
    val shown = rememberRetained(providers.takeIf { it.isNotEmpty() }).orEmpty()
    // 默认选项不含第三方登录：读到服务端开启的提供方后展开，不硬切。
    MapleExpand(visible = providers.isNotEmpty(), modifier = modifier) {
        Column(modifier = Modifier.fillMaxWidth()) {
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
            shown.forEach { provider ->
                MapleSecondaryButton(
                    text = stringResource(R.string.maple_account_oauth_continue, provider.name),
                    leadingIcon = if (provider.id == "github") ImageVector.vectorResource(R.drawable.ic_github_outline) else null,
                    onClick = { onNavigate(AppRoute.MapleAccountOAuth(providerId = provider.id)) },
                    enabled = enabled,
                    modifier = Modifier
                        .padding(top = MapleDimens.GroupSpacing)
                        .padding(horizontal = FormPadding),
                )
            }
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
    enabled: Boolean,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onNavigate: (AppRoute) -> Unit,
    requireLegalAgreement: (() -> Unit) -> Unit,
) {
    if (!enabled) {
        WebOnlyNotice(
            message = stringResource(R.string.maple_account_sign_in_disabled),
            linkError = linkError,
            onOpenLink = onOpenLink,
            onManualKey = { onNavigate(AppRoute.ModelProviders) },
            modifier = Modifier.padding(top = MapleDimens.GroupSpacing),
        )
        return
    }
    val passwordFocus = remember { FocusRequester() }
    val busy = store.busy
    val canSubmit = !busy && fields.signInUsername.text.isNotBlank() && fields.signInPassword.text.isNotEmpty()
    val submit: () -> Unit = {
        if (canSubmit) requireLegalAgreement {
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
            loading = store.signingIn,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .fillMaxWidth(),
        )
    }
}

@Composable
private fun RegisterForm(
    enabled: Boolean,
    status: MapleServiceStatus,
    store: MapleAuthStore,
    fields: MapleAuthFields,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    requireLegalAgreement: (() -> Unit) -> Unit,
) {
    if (!enabled) {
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
    // 同一注册表单发码后无需再次确认；更换用户名、邮箱或离开注册页即失效。
    var registrationAgreed by remember(
        store.tab,
        fields.registerUsername.text.toString(),
        fields.registerEmail.text.toString(),
    ) { mutableStateOf(false) }
    val confirmRegistration: (() -> Unit) -> Unit = { action ->
        if (registrationAgreed) {
            action()
        } else {
            requireLegalAgreement {
                registrationAgreed = true
                action()
            }
        }
    }
    val passwordFocus = remember { FocusRequester() }
    val confirmFocus = remember { FocusRequester() }
    val emailFocus = remember { FocusRequester() }
    val codeFocus = remember { FocusRequester() }
    val inviteFocus = remember { FocusRequester() }
    val busy = store.busy
    val issue = MapleRegistrationIssue.check(fields.registerUsername.text, fields.registerPassword.text)
    val canSubmit = !busy && issue == null &&
        fields.registerConfirm.text.isNotEmpty() &&
        (!needsEmail || (fields.registerEmail.text.isNotBlank() && isMapleEmailVerificationCode(fields.registerCode.text)))
    val mismatchMessage = stringResource(R.string.maple_account_password_mismatch)
    val submit: () -> Unit = {
        if (canSubmit) confirmRegistration {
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
            label = stringResource(R.string.maple_register_username_hint),
            icon = Icons.Rounded.Person,
            enabled = !busy,
            onImeAction = { passwordFocus.requestFocus() },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding),
        )
        MapleAccountPasswordField(
            state = fields.registerPassword,
            label = stringResource(R.string.maple_register_password_hint),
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
        // 读到“无需邮箱验证”时邮箱与验证码收起；默认按需要验证显示，提交时以服务端最新选项为准。
        MapleExpand(visible = needsEmail) {
            Column(modifier = Modifier.fillMaxWidth()) {
                MapleAccountTextField(
                    state = fields.registerEmail,
                    label = stringResource(R.string.maple_account_field_email),
                    icon = Icons.Rounded.Email,
                    enabled = !busy,
                    keyboardType = KeyboardType.Email,
                    onImeAction = { codeFocus.requestFocus() },
                    modifier = Modifier
                        .padding(top = MapleDimens.GroupSpacing)
                        .padding(horizontal = FormPadding)
                        .focusRequester(emailFocus),
                )
                SendCodeButton(
                    store = store,
                    email = fields.registerEmail,
                    enabled = !busy,
                    requireLegalAgreement = confirmRegistration,
                    modifier = Modifier
                        .padding(top = MapleDimens.GroupSpacing)
                        .padding(horizontal = FormPadding),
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
                    keyboardType = KeyboardType.Number,
                    inputTransformation = MapleEmailCodeInput,
                    onImeAction = { inviteFocus.requestFocus() },
                    modifier = Modifier
                        .padding(top = MapleDimens.GroupSpacing)
                        .padding(horizontal = FormPadding)
                        .focusRequester(codeFocus),
                )
            }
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
        val showIssue = when (issue) {
            MapleRegistrationIssue.UsernameRequired -> fields.registerUsername.text.isNotEmpty()
            MapleRegistrationIssue.PasswordShort -> fields.registerPassword.text.isNotEmpty()
            else -> true
        }
        MapleInlineError(message = if (issue != null && showIssue) stringResource(issue.resId) else store.registerError)
        MaplePrimaryButton(
            text = stringResource(R.string.maple_account_register_submit),
            onClick = submit,
            enabled = canSubmit,
            loading = store.registering,
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .fillMaxWidth(),
        )
    }
}

/** 邮箱验证使用与其他表单动作同宽同高的按钮，保留发送状态与冷却倒计时。 */
@Composable
private fun SendCodeButton(
    store: MapleAuthStore,
    email: TextFieldState,
    enabled: Boolean,
    requireLegalAgreement: (() -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = when {
        store.sendingCode -> stringResource(R.string.maple_account_sending_code)
        store.cooldownSeconds > 0 -> stringResource(R.string.maple_account_resend_in, store.cooldownSeconds)
        else -> stringResource(R.string.maple_account_send_code)
    }
    MapleSecondaryButton(
        text = label,
        onClick = { requireLegalAgreement { store.sendCode(email.text.toString()) } },
        enabled = enabled && !store.sendingCode && store.cooldownSeconds == 0 && email.text.isNotBlank(),
        modifier = modifier,
    )
}

/** 服务端关闭原生表单时保留网站与手动密钥入口。 */
@Composable
private fun WebOnlyNotice(
    message: String,
    linkError: String?,
    onOpenLink: (String) -> Unit,
    onManualKey: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = message,
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = FormPadding),
        )
        MaplePrimaryButton(
            text = stringResource(R.string.maple_account_open_website),
            onClick = { onOpenLink(MapleBrand.ACCOUNT_BASE_URL) },
            modifier = Modifier
                .padding(top = MapleDimens.GroupSpacing)
                .padding(horizontal = FormPadding)
                .fillMaxWidth(),
        )
        MapleInlineError(message = linkError)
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
