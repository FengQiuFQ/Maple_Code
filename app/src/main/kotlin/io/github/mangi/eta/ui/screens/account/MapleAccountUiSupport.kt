package io.github.mangi.eta.ui.screens.account

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleUsageType
import io.github.mangi.eta.ui.components.maple.MapleDimens
import io.github.mangi.eta.ui.components.maple.MapleExpand
import io.github.mangi.eta.ui.components.maple.MapleTone
import io.github.mangi.eta.ui.components.maple.color
import io.github.mangi.eta.ui.components.maple.rememberMapleHaptics
import java.math.BigDecimal
import java.text.NumberFormat
import kotlinx.coroutines.flow.Flow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 账户页动作的结果触感：成功 confirm、失败 reject。点按本身的触感由按钮与行组件给出，这里不重复。 */
internal enum class MapleFeedback { Confirm, Reject }

/** 把 Store 发出的结果事件转成触感；触感开关切换后用最新的实例。 */
@Composable
internal fun MapleFeedbackEffect(events: Flow<MapleFeedback>) {
    val haptics = rememberMapleHaptics()
    val current by rememberUpdatedState(haptics)
    LaunchedEffect(events) {
        events.collect { event ->
            when (event) {
                MapleFeedback.Confirm -> current.confirm()
                MapleFeedback.Reject -> current.reject()
            }
        }
    }
}

/**
 * 保留最近一次非空值：结果文案、错误原因收起时仍显示原文，直到收起动画结束，
 * 不会在动画中途变成空白。值本身不进快照，避免组合期回写。
 */
@Composable
internal fun <T : Any> rememberRetained(value: T?): T? {
    val last = remember { RetainedValue<T>() }
    if (value != null) last.value = value
    return value ?: last.value
}

private class RetainedValue<T : Any> {
    var value: T? = null
}

/**
 * 卡片或弹窗里一行结果说明（成功提示、失败原因），出现与消失走统一展开。
 * 自带上边距，放在不加 spacedBy 的 Column 里，隐藏时不留空隙；左右边距由调用方给。
 */
@Composable
internal fun AccountMessage(
    text: String?,
    tone: MapleTone,
    modifier: Modifier = Modifier,
) {
    val shown = rememberRetained(text)
    MapleExpand(visible = !text.isNullOrBlank(), modifier = modifier) {
        Text(
            text = shown.orEmpty(),
            style = MiuixTheme.textStyles.body2,
            color = tone.color(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MapleDimens.IconEndPadding),
        )
    }
}

/** 用系统浏览器打开 Maple_AI 页面；打不开时返回系统给出的原因，供界面原样展示。 */
internal fun openMapleLink(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    null
} catch (_: ActivityNotFoundException) {
    context.getString(R.string.maple_account_no_browser)
} catch (_: SecurityException) {
    context.getString(R.string.maple_account_browser_blocked)
}

/** 计数按当前语言分组（1,234 / 1 234）。 */
internal fun formatCount(value: Long): String = NumberFormat.getIntegerInstance().format(value)

/** 分组倍率去掉多余的零：1.0 → 1，0.50 → 0.5。 */
internal fun formatRatio(ratio: Double): String =
    BigDecimal.valueOf(ratio).stripTrailingZeros().toPlainString()

/** 日期与时间跟随系统语言与 12/24 小时制。 */
internal fun formatDateTime(context: Context, millis: Long): String =
    DateUtils.formatDateTime(
        context,
        millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE,
    )

@Composable
internal fun usageTypeLabel(type: MapleUsageType): String = stringResource(
    when (type) {
        MapleUsageType.TopUp -> R.string.maple_account_usage_type_top_up
        MapleUsageType.Consume -> R.string.maple_account_usage_type_consume
        MapleUsageType.Manage -> R.string.maple_account_usage_type_manage
        MapleUsageType.System -> R.string.maple_account_usage_type_system
        MapleUsageType.Error -> R.string.maple_account_usage_type_error
        MapleUsageType.Other -> R.string.maple_account_usage_type_other
    },
)
