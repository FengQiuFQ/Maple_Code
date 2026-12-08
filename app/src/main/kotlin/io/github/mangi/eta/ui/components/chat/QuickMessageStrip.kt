package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Quickreply
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R
import io.github.mangi.eta.data.lore.QuickMessage
import io.github.mangi.eta.ui.components.maple.mapleAnimateItem
import io.github.mangi.eta.ui.components.maple.maplePressScale
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 输入框上方的快捷消息：点按把内容填进输入框，由用户确认后再发送。
 * 与附件条同一套底色、圆角和条目动画。
 */
@Composable
internal fun QuickMessageStrip(
    messages: List<QuickMessage>,
    onPick: (QuickMessage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMapleHaptics()
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(messages, key = { it.id }) { message ->
            val interaction = remember { MutableInteractionSource() }
            val description = stringResource(R.string.maple_quick_insert, message.title)
            Row(
                modifier = mapleAnimateItem()
                    .widthIn(max = 200.dp)
                    .maplePressScale(interaction)
                    .squircleBackground(MiuixTheme.colorScheme.surfaceContainerHigh, 12.dp)
                    .clickable(interactionSource = interaction, indication = null) {
                        haptics.click()
                        onPick(message)
                    }
                    .semantics { contentDescription = description }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Quickreply,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
                Text(
                    text = message.title,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
