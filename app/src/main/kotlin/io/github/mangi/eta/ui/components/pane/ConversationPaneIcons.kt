package io.github.mangi.eta.ui.components.pane

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 侧边栏专用品牌矢量标识；功能与操作图标统一复用 `MiuixIcons.Glass`。
 */
internal object ConversationPaneIcons {
    /**
     * Maple_Code 枫叶标识，与启动图标、通知图标是同一片叶子（同一倾角与叶柄），
     * 几何取自 `tools/render_app_icons.py` 生成的 `ic_notification.xml`。
     * 用矢量而非资源引用，是为了在非 Composable 上下文里也能直接拿到并按主题着色。
     */
    val BrandMark: ImageVector by lazy {
        ImageVector.Builder(
            name = "PaneBrandMapleLeaf",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = addPathNodes(LEAF_PATH),
                fill = SolidColor(Color.Black),
            )
            addPath(
                pathData = addPathNodes(STEM_PATH),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 0.62f,
                strokeLineCap = StrokeCap.Round,
            )
        }.build()
    }

    private const val LEAF_PATH =
        "M15.28,2.74 L15.63,8.20 L17.69,7.41 L15.56,11.99 L20.36,10.64 L19.18,13.27 L22.03,14.54 " +
            "L17.14,16.87 L17.79,18.62 L12.05,17.61 L10.50,19.10 L9.37,18.70 L8.89,16.49 L3.56,13.59 " +
            "L5.17,12.63 L2.83,7.74 L6.08,8.63 L6.58,5.76 L9.46,9.83 L10.69,4.93 L11.79,6.84 Z"
    private const val STEM_PATH = "M10.24,16.97 L8.71,22.02"
}
