package io.github.mangi.eta.ui.screens.settings

import android.content.Context
import io.github.mangi.eta.ui.navigation.AppRoute
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.ScaffoldPage

/** 占位骨架：路由与签名已固定，页面内容由对应模块填充。 */
@Composable
internal fun BackgroundRunSettingsScreen(
    context: Context,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    ScaffoldPage(
        title = stringResource(R.string.maple_route_background_run),
        onBack = onBack,
    ) {}
}
