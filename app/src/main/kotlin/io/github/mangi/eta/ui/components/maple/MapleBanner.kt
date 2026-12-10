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
 *
 * @param sweep 开场揭幕并循环扫光（见 [rememberMapleBannerSweep]）。
 * @param reveal 为 false 时不做揭幕：字标从一开始就完整显示，只循环扫光。
 * @param isActive 扫光只在它返回 true 时走；不可见时返回 false 让它停下。
 * @param replayOnActive 每次重新可见都重放：揭幕模式重放揭幕，不揭幕时流光从左侧重新扫过一遍。
 */
@Composable
fun MapleBanner(
    wordmark: MapleWordmark,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 320.dp,
    sweep: Boolean = false,
    reveal: Boolean = true,
    isActive: () -> Boolean = AlwaysActive,
    replayOnActive: Boolean = false,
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
    val sweepModifier = if (sweep) {
        rememberMapleBannerSweep(wordmark, dark, reveal, isActive, replayOnActive)
    } else {
        Modifier
    }
    Image(
        painter = painterResource(resource),
        contentDescription = stringResource(description),
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .aspectRatio(MAPLE_BANNER_ASPECT_RATIO)
            .then(sweepModifier),
        contentScale = ContentScale.Fit,
    )
}

/** 字标位图的宽高比（1032:300）。 */
internal const val MAPLE_BANNER_ASPECT_RATIO = 1032f / 300f

/** 字标位图左侧自带的留白占宽度的比例：需要字形左缘贴齐内容边时按它向左移回。 */
internal const val MAPLE_BANNER_LEADING_INSET = 0.058f

/**
 * Maple_Code 字标的视觉中线（大写字母顶端到基线的中点，约在位图高度 45% 处）比位图中线偏上的量，
 * 占位图高度的比例。和同一行的图标、按钮视觉居中时按它向下移回。字标重新渲染后按位图重新量。
 */
internal const val MAPLE_CODE_BANNER_OPTICAL_DROP = 0.048f
