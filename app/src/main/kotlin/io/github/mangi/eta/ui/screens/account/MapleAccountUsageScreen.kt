package io.github.mangi.eta.ui.screens.account

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ScaffoldPage

/** 占位骨架：路由与签名已固定，页面内容由对应模块填充。 */
@Composable
internal fun MapleAccountUsageScreen(
    onBack: () -> Unit,
) {
    ScaffoldPage(
        title = stringResource(R.string.maple_route_account_usage),
        onBack = onBack,
    ) {}
}
