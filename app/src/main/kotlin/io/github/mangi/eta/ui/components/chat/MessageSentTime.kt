package io.github.mangi.eta.ui.components.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import io.github.mangi.eta.R
import java.time.ZoneId
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Only composed while the timestamp is expanded, including its exit animation. */
@Composable
internal fun MessageSentTime(sentAtMillis: Long, modifier: Modifier = Modifier) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sentAtMillis) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(60_000L - nowMillis % 60_000L)
        }
    }
    Text(
        text = MessageTimeLabels.label(
            timestampMillis = sentAtMillis,
            nowMillis = nowMillis,
            locale = LocalConfiguration.current.locales[0],
            zoneId = ZoneId.systemDefault(),
            timePattern = stringResource(R.string.maple_chat_message_time_today),
            weekPattern = stringResource(R.string.maple_chat_message_time_week),
            datePattern = stringResource(R.string.maple_chat_message_time_date),
        ),
        modifier = modifier,
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        textAlign = TextAlign.End,
        maxLines = 1,
        softWrap = false,
    )
}
