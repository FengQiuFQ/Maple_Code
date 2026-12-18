package io.github.mangi.eta.ui.components.chat

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import io.github.mangi.eta.ui.theme.LocalThemePageWallpaper
import io.github.mangi.eta.ui.theme.ThemePageWallpaper
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import kotlin.math.ceil

internal val LocalChatGlassWallpaper = staticCompositionLocalOf<ChatWallpaperLayer?> { null }

internal class ChatWallpaperLayer(val layer: GraphicsLayer, val margin: Int)

/** 位于侧栏和消息列表之外。只录制壁纸，外层缓存滤镜的输出，所有气泡引用同一张纹理。 */
@Composable
internal fun ChatGlassWallpaper(): ChatWallpaperLayer? {
    val wallpaper = LocalThemePageWallpaper.current ?: return null
    if (wallpaper.liveVideo || !isRuntimeShaderSupported()) return null
    val radius = chatBlurRadius(wallpaper.blurDp) * LocalDensity.current.density
    // 包含页面以外的核边距：第一行和最后一行的反射也能读到带遮罩的底色。
    val margin = ceil(radius * 3f).toInt().coerceAtLeast(14)
    // MIUIX recreates this layer with its shared graphics-resource generation after a reset.
    val layer = rememberLayerBackdrop().graphicsLayer
    val cache = remember(layer, margin) { ChatWallpaperLayer(layer, margin) }
    val source = remember(wallpaper, margin) { WallpaperSource(wallpaper, margin) }
    Spacer(
        Modifier.fillMaxSize()
            .layout { measurable, constraints ->
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val child = measurable.measure(Constraints.fixed(w + 2 * margin, h + 2 * margin))
                layout(w, h) { child.place(-margin, -margin) }
            }
            .graphicsLayer()
            .drawWithContent {
                layer.compositingStrategy = CompositingStrategy.Offscreen
                layer.record { this@drawWithContent.drawContent() }
            }
            .drawBackdrop(source, shape = { RectangleShape }, effects = { blur(radius) }),
    )
    return cache
}

private class WallpaperSource(private val wallpaper: ThemePageWallpaper, private val margin: Int) : Backdrop {
    override val isCoordinatesDependent = false

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        val page = wallpaper.pageCoordinates?.takeIf { it.isAttached } ?: return
        val scale = 1f / downscaleFactor
        withTransform({
            scale(scale, scale, Offset.Zero)
            translate(margin.toFloat(), margin.toFloat())
        }) { wallpaper.drawPage(this, page.size.toSize()) }
    }
}
