package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.data.account.MapleAccountState
import io.github.mangi.eta.data.account.MapleQuotaFormat

/**
 * 设置主页“Maple_AI 账户”一行的摘要。设置页只调用这里，账户文案集中在账户模块维护。
 * 未登录时写点进去能做什么；已登录时是名字与余额；启动读取会话时如实说明。
 */
@Composable
internal fun mapleAccountSummary(state: MapleAccountState): String = when (state) {
    MapleAccountState.Restoring -> stringResource(R.string.maple_account_summary_restoring)
    MapleAccountState.SignedOut -> stringResource(R.string.maple_account_summary_signed_out)
    is MapleAccountState.SignedIn -> stringResource(
        R.string.maple_account_summary_signed_in,
        state.user.displayName.ifBlank { state.user.username },
        MapleQuotaFormat.format(state.user.quota, state.status),
    )
}
