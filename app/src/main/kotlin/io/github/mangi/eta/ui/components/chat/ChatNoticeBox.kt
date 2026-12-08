package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleInlineButton
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.model.SystemNoticeCode
import io.github.mangi.eta.ui.model.SystemNoticeMessageUi
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 这些通知以带底色的提示框呈现，而不是混在助手正文里。 */
internal fun SystemNoticeMessageUi.rendersAsNoticeBox(): Boolean =
    code == SystemNoticeCode.RuntimeFailed || code == SystemNoticeCode.ModelRetry

/**
 * 运行失败的错误框：标题说明“运行失败”，正文是服务端或系统给出的原因（可选中复制），
 * 底部给出复制与重试。模型正在重试时用同一个框的提醒色，不给按钮。
 */
@Composable
internal fun ChatNoticeBox(
    message: SystemNoticeMessageUi,
    actionsEnabled: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val failed = message.code == SystemNoticeCode.RuntimeFailed
    val tone = if (failed) MapleTone.Danger else MapleTone.Warning
    val accent = tone.color()
    val detail = message.detail?.trim().orEmpty()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var copied by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_600)
            copied = false
        }
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        cornerRadius = 16.dp,
        insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        colors = CardDefaults.defaultColors(
            color = accent.copy(alpha = 0.10f),
            contentColor = MiuixTheme.colorScheme.onSurface,
        ),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = if (failed) Icons.Rounded.ErrorOutline else Icons.Rounded.Autorenew,
                contentDescription = null,
                modifier = Modifier.padding(top = 1.dp).size(18.dp),
                tint = accent,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (failed) R.string.system_notice_runtime_failed else R.string.system_notice_model_retry,
                    ),
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
                if (detail.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    SelectionContainer {
                        Text(
                            text = detail,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f),
                        )
                    }
                }
            }
        }
        if (failed) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (detail.isNotEmpty()) {
                    MapleCrossfade(state = copied) { done ->
                        MapleInlineButton(
                            text = stringResource(if (done) R.string.maple_action_copied else R.string.maple_action_copy),
                            onClick = {
                                clipboard.setText(AnnotatedString(detail))
                                copied = true
                            },
                        )
                    }
                }
                MapleInlineButton(
                    text = stringResource(R.string.maple_action_retry),
                    onClick = onRetry,
                    enabled = actionsEnabled,
                    primary = true,
                )
            }
        }
    }
}
