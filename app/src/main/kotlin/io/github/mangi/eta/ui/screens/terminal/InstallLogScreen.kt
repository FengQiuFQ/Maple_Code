package io.github.mangi.eta.ui.screens.terminal

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ScaffoldPage

/** 占位骨架：路由与签名已固定，页面内容由对应模块填充。 */
@Composable
internal fun InstallLogScreen(
    targetId: String,
    onBack: () -> Unit,
) {
    ScaffoldPage(
        title = stringResource(R.string.maple_route_install_log),
        onBack = onBack,
    ) {}
}
