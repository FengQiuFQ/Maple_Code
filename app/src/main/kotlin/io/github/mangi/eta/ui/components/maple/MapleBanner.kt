package io.github.mangi.eta.ui.components.maple

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.R

/**
 * 当前界面实际使用的明暗结果（跟随外观设置，而不是系统夜间模式）。
 * 需要按明暗挑选位图资源时读它，不要用 `isSystemInDarkTheme()`。
 */
val LocalMapleDarkTheme = staticCompositionLocalOf { false }

/** 品牌字标。位图由 `tools/render_brand_banners.py` 按家族规范渲染，应用内只负责摆放。 */
enum class MapleWordmark { MapleCode, MapleAi }

/**
 * 品牌 Banner：透明底字标，明暗各一张，随外观设置切换。
 * 宽度撑满可用空间但不超过 [maxWidth]，高度按原图 1032:300 等比。
 */
@Composable
fun MapleBanner(
    wordmark: MapleWordmark,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 320.dp,
) {
    val dark = LocalMapleDarkTheme.current
    val (resource, description) = when (wordmark) {
        MapleWordmark.MapleCode ->
            (if (dark) R.drawable.maple_code_banner_dark else R.drawable.maple_code_banner_light) to
                R.string.maple_brand_app_name
        MapleWordmark.MapleAi ->
            (if (dark) R.drawable.maple_ai_banner_dark else R.drawable.maple_ai_banner_light) to
                R.string.maple_brand_service_name
    }
    Image(
        painter = painterResource(resource),
        contentDescription = stringResource(description),
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .aspectRatio(BANNER_ASPECT_RATIO),
        contentScale = ContentScale.Fit,
    )
}

private const val BANNER_ASPECT_RATIO = 1032f / 300f
