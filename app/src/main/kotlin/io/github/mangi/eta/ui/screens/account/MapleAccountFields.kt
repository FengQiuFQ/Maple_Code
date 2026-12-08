package io.github.mangi.eta.ui.screens.account

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MAPLE_EMAIL_CODE_LENGTH
import io.github.mangi.eta.ui.components.TrimWhitespace
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleMotion
import io.github.mangi.eta.ui.components.maple.rememberHapticClick
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldColors
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 未登录页全部输入框的状态。放在页面顶层而不是各个表单里：切换“登录 / 注册”时内容会离开组合，
 * 已填的用户名、邮箱不能因此丢失。
 *
 * 普通字段用可保存的状态，旋转屏幕后还在；口令与两步验证码只放内存，不写进保存的实例状态。
 */
@Stable
internal class MapleAuthFields(
    val signInUsername: TextFieldState,
    val signInPassword: TextFieldState,
    val registerUsername: TextFieldState,
    val registerPassword: TextFieldState,
    val registerConfirm: TextFieldState,
    val registerEmail: TextFieldState,
    val registerCode: TextFieldState,
    val registerInvite: TextFieldState,
    val twoFactorCode: TextFieldState,
) {
    /** 登录成功或离开表单时清掉口令与一次性验证码。 */
    fun clearSecrets() {
        signInPassword.clearText()
        twoFactorCode.clearText()
        clearRegisterSecrets()
    }

    fun clearRegisterSecrets() {
        registerPassword.clearText()
        registerConfirm.clearText()
        registerCode.clearText()
    }
}

@Composable
internal fun rememberMapleAuthFields(): MapleAuthFields {
    val signInUsername = rememberTextFieldState()
    val registerUsername = rememberTextFieldState()
    val registerEmail = rememberTextFieldState()
    val registerCode = rememberTextFieldState()
    val registerInvite = rememberTextFieldState()
    // 口令与两步验证码只放内存：进程被回收或配置变更后需要重新输入，不落进 Bundle。
    val signInPassword = remember { TextFieldState() }
    val registerPassword = remember { TextFieldState() }
    val registerConfirm = remember { TextFieldState() }
    val twoFactorCode = remember { TextFieldState() }
    return remember(signInUsername, registerUsername, registerEmail, registerCode, registerInvite) {
        MapleAuthFields(
            signInUsername = signInUsername,
            signInPassword = signInPassword,
            registerUsername = registerUsername,
            registerPassword = registerPassword,
            registerConfirm = registerConfirm,
            registerEmail = registerEmail,
            registerCode = registerCode,
            registerInvite = registerInvite,
            twoFactorCode = twoFactorCode,
        )
    }
}

/** 输入框行首图标：左侧对齐 MIUIX 输入框的内边距，颜色与占位文字一致。 */
@Composable
private fun FieldIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        modifier = Modifier
            .padding(start = TextFieldDefaults.InsideMargin.width, end = MapleDimens.IconEndPadding)
            .size(MapleDimens.IconSize),
        tint = MiuixTheme.colorScheme.onSecondaryContainer,
    )
}

/** 只接受六位 ASCII 数字；粘贴错误内容时保留原输入，不悄悄改写验证码。 */
internal val MapleEmailCodeInput = InputTransformation {
    with(TrimWhitespace) { transformInput() }
    if (length > MAPLE_EMAIL_CODE_LENGTH || asCharSequence().any { it !in '0'..'9' }) revertAllChanges()
}

/**
 * 账户表单的单行输入框：标签作占位、行首图标、首尾空白自动去掉，
 * 键盘动作由调用方决定（下一项或提交）。
 */
@Composable
internal fun MapleAccountTextField(
    state: TextFieldState,
    label: String,
    icon: ImageVector?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    trailing: (@Composable () -> Unit)? = null,
    inputTransformation: InputTransformation = TrimWhitespace,
) {
    TextField(
        state = state,
        modifier = modifier.fillMaxWidth(),
        label = label,
        useLabelAsPlaceholder = true,
        enabled = enabled,
        inputTransformation = inputTransformation,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        onKeyboardAction = { onImeAction() },
        lineLimits = TextFieldLineLimits.SingleLine,
        leadingIcon = icon?.let { { FieldIcon(it) } },
        trailingIcon = trailing,
    )
}

/** 聚焦描边宽度，与 MIUIX TextField 一致。 */
private val FocusBorderWidth = 2.dp

/**
 * 口令输入框：外观与 [MapleAccountTextField] 一致（行首锁图标、标签作占位、聚焦描边），
 * 底层用安全输入框，输入法不学习、不联想；行尾的眼睛切换明文显示。
 * 显示状态只在内存里，配置变更后回到隐藏。
 */
@Composable
internal fun MapleAccountPasswordField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    imeAction: ImeAction = ImeAction.Next,
    onImeAction: () -> Unit = {},
    colors: TextFieldColors = TextFieldDefaults.textFieldColors(),
) {
    var visible by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    // 描边宽度固定，只渐变颜色：未聚焦时与底色相同，看起来就是淡入淡出，不会突跳。
    val borderColor by animateColorAsState(
        targetValue = if (focused) colors.borderColor else colors.backgroundColor,
        animationSpec = MapleMotion.fast(),
        label = "MaplePasswordBorder",
    )
    val toggle = rememberHapticClick { visible = !visible }
    BasicSecureTextField(
        state = state,
        modifier = modifier
            .fillMaxWidth()
            .semantics { contentDescription = label },
        enabled = enabled,
        textStyle = MiuixTheme.textStyles.main.copy(color = MiuixTheme.colorScheme.onSurface),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = imeAction),
        onKeyboardAction = { onImeAction() },
        interactionSource = interaction,
        cursorBrush = SolidColor(colors.borderColor),
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
        decorator = { inner ->
            Row(
                modifier = Modifier
                    .squircleBackground(color = colors.backgroundColor, cornerRadius = TextFieldDefaults.CornerRadius)
                    .squircleBorder(
                        width = FocusBorderWidth,
                        color = borderColor,
                        cornerRadius = TextFieldDefaults.CornerRadius,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FieldIcon(Icons.Rounded.Lock)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = TextFieldDefaults.InsideMargin.height),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (state.text.isEmpty()) {
                        Text(
                            text = label,
                            style = MiuixTheme.textStyles.main,
                            fontWeight = FontWeight.Medium,
                            color = colors.labelColor,
                        )
                    }
                    inner()
                }
                IconButton(onClick = toggle, enabled = enabled) {
                    Icon(
                        imageVector = if (visible) Icons.Rounded.Visibility else Icons.Rounded.VisibilityOff,
                        contentDescription = stringResource(
                            if (visible) R.string.maple_account_password_hide else R.string.maple_account_password_show,
                        ),
                        modifier = Modifier.size(MapleDimens.IconSize),
                        tint = MiuixTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        },
    )
}
