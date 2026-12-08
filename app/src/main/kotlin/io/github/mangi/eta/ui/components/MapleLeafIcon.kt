package io.github.mangi.eta.ui.components

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Maple_AI 的枫叶标识。用矢量而不是位图，是为了让它和 MIUIX 图标一样按主题色着色，
 * 明暗模式与 Monet 取色下都不用另备资源。叶片是一条闭合轮廓，叶柄是单独的一笔描边。
 */
internal object MapleLeafIcon {
    val Leaf: ImageVector by lazy {
        ImageVector.Builder(
            name = "MapleLeaf",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 96f,
            viewportHeight = 96f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(48f, 7f)
                lineTo(57f, 28f)
                lineTo(64f, 22f)
                lineTo(62f, 43f)
                lineTo(79f, 31f)
                lineTo(78f, 43f)
                lineTo(91f, 44f)
                lineTo(75f, 60f)
                lineTo(80f, 66f)
                lineTo(56f, 70f)
                lineTo(52f, 78f)
                lineTo(47f, 78f)
                lineTo(42f, 70f)
                lineTo(17f, 66f)
                lineTo(22f, 60f)
                lineTo(6f, 44f)
                lineTo(20f, 43f)
                lineTo(18f, 31f)
                lineTo(35f, 43f)
                lineTo(33f, 22f)
                lineTo(40f, 28f)
                close()
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.6f,
                strokeLineCap = StrokeCap.Round,
            ) {
                moveTo(48f, 70f)
                lineTo(49f, 92f)
            }
        }.build()
    }
}

/** 服务商、模型行里的 Maple_AI 标识：与位图品牌图标同尺寸，颜色跟随主题主色。 */
@Composable
internal fun MapleLeafMark(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Icon(
        imageVector = MapleLeafIcon.Leaf,
        contentDescription = null,
        modifier = modifier.size(size),
        tint = MiuixTheme.colorScheme.primary,
    )
}
