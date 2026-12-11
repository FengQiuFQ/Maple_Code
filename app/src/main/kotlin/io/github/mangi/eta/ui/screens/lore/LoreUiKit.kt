package io.github.mangi.eta.ui.screens.lore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.lore.LorePosition
import io.github.mangi.eta.data.lore.LoreRole
import io.github.mangi.eta.ui.components.DialogActions
import io.github.mangi.eta.ui.components.EtaMonospace
import io.github.mangi.eta.ui.components.currentGlassOverlayBackdrop
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleInlineError
import io.github.mangi.eta.ui.components.rememberDraftTextFieldState
import androidx.compose.ui.res.stringResource
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 世界书、正则与快捷消息页共用的输入框：MIUIX TextField，左右边距与其他表单页一致。 */
@Composable
internal fun LoreTextField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 2,
    maxLines: Int = Int.MAX_VALUE,
    monospace: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    horizontalPadding: Dp = MapleDimens.PageHorizontal,
) {
    val fieldState = rememberDraftTextFieldState(value, onChange)
    TextField(
        state = fieldState,
        lineLimits = if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines.coerceAtLeast(minLines))
        },
        label = label,
        useLabelAsPlaceholder = !singleLine,
        textStyle = if (monospace) MiuixTheme.textStyles.main.copy(fontFamily = EtaMonospace) else MiuixTheme.textStyles.main,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .padding(bottom = MapleDimens.GroupSpacing),
    )
}

/** 单个文字字段的编辑弹窗（名称、说明）。[validate] 返回非空时显示原因并禁用确认。 */
@Composable
internal fun LoreTextDialog(
    show: Boolean,
    title: String,
    label: String,
    initial: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    singleLine: Boolean = true,
    confirmText: String = stringResource(R.string.maple_lore_save),
    validate: (String) -> String? = { null },
) {
    val state = rememberTextFieldState(initial)
    LaunchedEffect(show, initial) {
        if (show) state.setTextAndPlaceCursorAtEnd(initial)
    }
    GlassDialog(
        show = show,
        backdrop = currentGlassOverlayBackdrop(),
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column {
            TextField(
                state = state,
                label = label,
                lineLimits = if (singleLine) TextFieldLineLimits.SingleLine else TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8),
                modifier = Modifier.fillMaxWidth().padding(bottom = MapleDimens.GroupSpacing),
            )
            val problem = validate(state.text.toString())
            MapleInlineError(message = problem?.takeIf { it.isNotEmpty() })
            DialogActions(
                confirmText = confirmText,
                onCancel = onDismiss,
                onConfirm = { onConfirm(state.text.toString().trim()) },
                confirmEnabled = problem == null,
            )
        }
    }
}

/** 页面说明文字：与分组标题同一左缘。 */
@Composable
internal fun LoreNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MapleDimens.PageHorizontal + MapleDimens.CardContentPadding)
            .padding(top = 4.dp, bottom = MapleDimens.GroupSpacing),
    )
}

/** 关键词输入：逗号（中英文）或换行分隔，去掉空项与重复项。 */
internal fun parseKeys(text: String): List<String> =
    text.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty).distinct()

internal fun formatKeys(keys: List<String>): String = keys.joinToString(", ")

@Composable
internal fun LorePosition.label(): String = stringResource(
    when (this) {
        LorePosition.SYSTEM_START -> R.string.maple_lore_position_system_start
        LorePosition.SYSTEM_END -> R.string.maple_lore_position_system_end
        LorePosition.AT_DEPTH -> R.string.maple_lore_position_at_depth
    },
)

@Composable
internal fun LoreRole.label(): String = stringResource(
    when (this) {
        LoreRole.SYSTEM -> R.string.maple_lore_role_system
        LoreRole.USER -> R.string.maple_lore_role_user
        LoreRole.ASSISTANT -> R.string.maple_lore_role_assistant
    },
)
