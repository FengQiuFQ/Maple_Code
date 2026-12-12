package io.github.mangi.eta.ui.components.chat

import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import io.github.mangi.eta.ui.components.GlassRigidMotion
import io.github.mangi.eta.ui.components.LocalGlassSourceShift
import io.github.mangi.eta.ui.theme.LocalThemePageWallpaper
import io.github.mangi.eta.ui.theme.ThemePageWallpaper
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.glass.glass
import top.yukonga.miuix.kmp.material.GlassColorBlendMode
import top.yukonga.miuix.kmp.material.GlassColorLayer
import top.yukonga.miuix.kmp.material.GlassEdge
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassReflect
import top.yukonga.miuix.kmp.material.GlassRefract
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.GlassStyle
import top.yukonga.miuix.kmp.material.GlassStyles
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import top.yukonga.miuix.kmp.squircle.addSquircleRect
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max
import kotlin.math.min

/**
 * 聊天气泡与卡片的玻璃。目标是清透的玻璃，不是毛玻璃，也不是塑料：背后的壁纸清楚可见，
 * 立体感来自边缘对壁纸的折射和一条细而锐的高光，而不是重度模糊、乳白底色或宽而软的光泽。
 *
 * 主题壁纸下（系统支持运行时着色器、这一页没有播放视频）走实时液态玻璃：
 * - 取样源只有这一页的壁纸（[WallpaperGlassBackdrop]），气泡在列表里也不会把自己录进去；
 * - 机身：壁纸只做很轻的模糊（[GLASS_BLUR_DP]，壁纸本身模糊更重时与它一致），不加颗粒，
 *   图案、五官、颜色仍认得出来，只是边缘柔一点，文字下的细碎纹理不再抢眼；
 *   可读性靠“亮度收拢”而不是遮盖：明度向浅（深色玻璃向深）收一部分，色相与饱和度不变，
 *   强度跟随主题里的气泡不透明度；再叠一层极淡的气泡底色；
 * - 边缘：MIUIX 玻璃着色器在约 10dp 的边带里按折射率弯折壁纸、混入反射，形成透镜般的厚边；
 * - 描边：MIUIX 的细高光描边（0.8dp），光源在左上，对边有一道弱的回光。
 * 回答超过 [LiquidGlassMaxHeight] 时离屏纹理过大，改回下面的静态玻璃。
 *
 * 没有实时玻璃时（无壁纸、播放视频、超高卡片、不支持着色器）由 [ChatGlassNode] 静态绘制：
 * 有壁纸时是很透的底色加贴边的细光带与对角高光描边；没有壁纸时背后没有可透的东西，
 * 只画平整的底色与外圈细线，不叠任何光效。
 *
 * 深浅两套参数随中性色极性切换（浅色文字用深色玻璃，深色文字用浅色玻璃）。
 * [outline] 指定时（例如编辑中的主色）在玻璃外沿加 1dp 纯色描边。
 */
@Composable
internal fun Modifier.chatGlassSurface(
    tint: Color,
    topStart: Dp,
    topEnd: Dp,
    bottomEnd: Dp,
    bottomStart: Dp,
    outline: Color = Color.Unspecified,
): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val darkNeutrals = MiuixTheme.colorScheme.onSurface.luminance() > 0.5f
    val squircle = LocalSquircleEnabled.current
    val wallpaper = LocalThemePageWallpaper.current
    val drawn = ChatGlassElement(
        tint = tint,
        darkNeutrals = darkNeutrals,
        topLeft = if (rtl) topEnd else topStart,
        topRight = if (rtl) topStart else topEnd,
        bottomRight = if (rtl) bottomStart else bottomEnd,
        bottomLeft = if (rtl) bottomEnd else bottomStart,
        squircle = squircle,
        outline = outline,
        lit = wallpaper != null,
    )
    val backdrop = rememberWallpaperGlassBackdrop(wallpaper)
    if (wallpaper == null || backdrop == null) return this then drawn

    val shape = remember(topStart, topEnd, bottomEnd, bottomStart, squircle) {
        GlassShape(
            topStart = CornerSize(topStart),
            topEnd = CornerSize(topEnd),
            bottomEnd = CornerSize(bottomEnd),
            bottomStart = CornerSize(bottomStart),
            smoothing = if (squircle) 1f else 0f,
        )
    }
    val wallpaperBlur = wallpaper.blurDp
    val material = remember(tint, darkNeutrals, wallpaperBlur) {
        chatGlassMaterial(tint, darkNeutrals, wallpaperBlur)
    }
    val maxHeightPx = with(LocalDensity.current) { LiquidGlassMaxHeight.roundToPx() }
    var tooTall by remember { mutableStateOf(false) }
    val measured = this.onSizeChanged { tooTall = it.height > maxHeightPx }
    if (tooTall) return measured then drawn

    val style = if (darkNeutrals) ChatGlassStyleDark else ChatGlassStyleLight
    val body = if (darkNeutrals) ChatGlassBodyDark else ChatGlassBodyLight
    val stroke = if (darkNeutrals) GlassEdgeStrokes.SmallDark else GlassEdgeStrokes.SmallLight
    val glass = if (backdrop.shared != null) {
        val pipeline = remember(shape, style, body, material, stroke) {
            ChatGlassPipeline(shape, style, body, material, stroke)
        }
        measured.drawBackdrop(backdrop, pipeline)
    } else measured.glass(
        backdrop = backdrop,
        shape = shape,
        style = style,
        tint = body,
        material = material,
        // 轻模糊没有明显色带要掩盖，颗粒只会让机身发灰发糊。
        noiseCoefficient = 0f,
        stroke = stroke,
        shading = true,
    )
    // 滚动使玻璃按页面坐标重新采样；长回复的文字、公式与代码本身没有变化。
    val outlined = if (outline.isSpecified) glass.border(1.dp, outline, shape) else glass
    return outlined.graphicsLayer()
}

@Composable
internal fun Modifier.chatGlassSurface(
    tint: Color,
    cornerRadius: Dp,
    outline: Color = Color.Unspecified,
): Modifier = chatGlassSurface(tint, cornerRadius, cornerRadius, cornerRadius, cornerRadius, outline)

/**
 * 实时玻璃只用于这个高度以内的气泡与卡片；轻模糊时取样层接近原分辨率录制，更高的回答离屏纹理过大，改用静态玻璃。
 */
private val LiquidGlassMaxHeight = 1200.dp

/**
 * 只取壁纸的 Backdrop：按玻璃在页面里的位置截取共享底图。独立预览仍直接绘制原图。
 *
 * - 转场时壁纸和气泡一起移动，侧栏开合时则按位移单独更新气泡在静止壁纸上的取样点。
 * - 不报告取样边界（[backdropCoordinates] 为 null）：报告后 MIUIX 会在贴近页面边缘的一侧把采样边距裁小，
 *   而玻璃着色器仍按未裁的边距定位轮廓，整块玻璃因此向内偏移、靠边一侧被切掉一截。页面外的边距由
 *   [ThemePageWallpaper.drawPage] 的纯色底与遮罩补齐。
 */
@Stable
private class WallpaperGlassBackdrop(
    private val wallpaper: ThemePageWallpaper,
    val shared: ChatWallpaperLayer?,
    private val sourceShift: (() -> Float)?,
) : Backdrop {
    override val isCoordinatesDependent: Boolean get() = !GlassRigidMotion.isActive

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        GlassRigidMotion.observeSettle()
        sourceShift?.invoke()
        val consumer = coordinates?.takeIf { it.isAttached } ?: return
        val page = wallpaper.pageCoordinates?.takeIf { it.isAttached } ?: return
        val offset = try {
            page.localPositionOf(consumer, Offset.Zero)
        } catch (_: RuntimeException) {
            consumer.positionInWindow() - page.positionInWindow()
        }
        val pageSize = page.size.toSize()
        val inv = 1f / downscaleFactor.coerceAtLeast(1f)
        withTransform({
            translate(-offset.x * inv, -offset.y * inv)
            if (inv < 1f) scale(inv, inv, Offset.Zero)
        }) {
            if (shared == null) {
                wallpaper.drawPage(this, pageSize)
            } else {
                val margin = shared.margin.toFloat()
                withTransform({ translate(-margin, -margin) }) { drawLayer(shared.layer) }
            }
        }
    }
}

@Composable
private fun rememberWallpaperGlassBackdrop(wallpaper: ThemePageWallpaper?): WallpaperGlassBackdrop? {
    val shared = LocalChatGlassWallpaper.current
    val shift = LocalGlassSourceShift.current
    val backdrop = remember(wallpaper, shared, shift) {
        if (wallpaper != null && isRuntimeShaderSupported()) WallpaperGlassBackdrop(wallpaper, shared, shift) else null
    }
    return if (wallpaper?.liveVideo == true) null else backdrop
}

/**
 * 清透玻璃的着色参数：沿用 MIUIX 常规玻璃的光源方向，去掉把机身染成乳白或深灰的部分
 * （颜色替换、亮度曲线、整体提亮、暗部压缩），机身只剩柔化后的壁纸，饱和度略提一点让颜色透出来但不发艳；
 * 边带收窄到约 10dp、厚度减薄、折射率放缓，40dp 上下的气泡边缘也只是轻轻弯折壁纸，不会整块变形。
 */
private fun clearChatStyle(base: GlassStyle, bottom: Float, saturation: Float): GlassStyle = base.copy(
    // 实色 tint 完全替代宽域取色且 colorMix 为零。跳过每像素 25 次取色，实际模糊仍由 material 指定。
    blur = base.blur.copy(big = 0f),
    blend = base.blend.copy(amount = 0f, saturation = saturation, brightness = 0f, darker = 0f),
    inner = base.inner.copy(
        bottom = bottom,
        tint = Color.White,
        tintStrength = 1f,
        colorWhite = 0f,
        colorMix = 0f,
        colorPow = 1f,
        alpha = 1f,
    ),
    edge = GlassEdge(width = 30f, pow = 3f, thickness = 54f, reflectOffset = 360f),
    reflect = GlassReflect(lighten = 0.8f, strength = 0.55f),
    refract = GlassRefract(ior = 1.8f),
)

/** 深色文字、浅色玻璃。 */
private val ChatGlassStyleLight = clearChatStyle(GlassStyles.CommonMediumRegularLowLight, bottom = 0.015f, saturation = 1.1f)

/** 浅色文字、深色玻璃。 */
private val ChatGlassStyleDark = clearChatStyle(GlassStyles.CommonMediumRegularDark, bottom = 0.01f, saturation = 1.05f)

/**
 * 着色器里乘到机身上的颜色：白色表示不改变壁纸；深色玻璃只压一点点亮度。
 * 不透明度为 1，表示完全取代样式里的染色。
 */
private val ChatGlassBodyLight = Color.White
private val ChatGlassBodyDark = Color(0.94f, 0.94f, 0.94f)

/**
 * 实时玻璃的轻模糊：只把文字背后的细碎纹理抹平一点，背景仍清楚可见；可读性主要交给下面的亮度收拢。
 * 14dp 会变成遮住背景的毛玻璃，这里只取几 dp。壁纸本身设了更重的模糊时，玻璃按壁纸的半径模糊，
 * 因为取样底图是未模糊的原图，不跟随的话玻璃里反而比玻璃外更清楚。
 */
private const val GLASS_BLUR_DP = 2f
private const val GLASS_BLUR_MAX_DP = 48f

internal fun chatBlurRadius(wallpaperBlurDp: Float): Float =
    max(GLASS_BLUR_DP, wallpaperBlurDp).coerceAtMost(GLASS_BLUR_MAX_DP)

/**
 * 亮度收拢：浅色玻璃把明度向 [LIGHT_GLASS_LUMINANCE] 收、深色玻璃向 [DARK_GLASS_LUMINANCE] 收，
 * 色相与饱和度保持壁纸原样。强度 = 气泡底色不透明度（主题里的“气泡不透明度”）× [LUMINANCE_PER_OPACITY]，
 * 限制在 [MIN_LUMINANCE_PULL]..[MAX_LUMINANCE_PULL]：默认约收拢一半，深色头发一类的暗部也能托住深色文字。
 */
private const val LIGHT_GLASS_LUMINANCE = 0.92f
private const val DARK_GLASS_LUMINANCE = 0.12f
private const val LUMINANCE_PER_OPACITY = 1.1f
private const val MIN_LUMINANCE_PULL = 0.35f
private const val MAX_LUMINANCE_PULL = 0.8f

/** 气泡底色在实时玻璃里只留极淡的一层，玻璃仍带一点主题色，但不遮背景。 */
private const val GLASS_TINT_SHARE = 0.15f

private fun chatGlassMaterial(tint: Color, darkNeutrals: Boolean, wallpaperBlurDp: Float): GlassMaterial {
    val blur = chatBlurRadius(wallpaperBlurDp).dp
    val pull = (tint.alpha * LUMINANCE_PER_OPACITY).coerceIn(MIN_LUMINANCE_PULL, MAX_LUMINANCE_PULL)
    val level = if (darkNeutrals) DARK_GLASS_LUMINANCE else LIGHT_GLASS_LUMINANCE
    return GlassMaterial(
        blurRadius = blur,
        first = GlassColorLayer(Color(level, level, level, pull), GlassColorBlendMode.Luminosity),
        second = GlassColorLayer(tint.copy(alpha = tint.alpha * GLASS_TINT_SHARE), GlassColorBlendMode.SrcOver),
    )
}

private data class ChatGlassElement(
    val tint: Color,
    val darkNeutrals: Boolean,
    val topLeft: Dp,
    val topRight: Dp,
    val bottomRight: Dp,
    val bottomLeft: Dp,
    val squircle: Boolean,
    val outline: Color,
    /** 有壁纸时画光带与高光描边；没有壁纸时只画平整底色与细线。 */
    val lit: Boolean,
) : ModifierNodeElement<ChatGlassNode>() {
    override fun create(): ChatGlassNode = ChatGlassNode(this)

    override fun update(node: ChatGlassNode) = node.update(this)

    override fun InspectorInfo.inspectableProperties() {
        name = "chatGlassSurface"
        properties["tint"] = tint
        properties["darkNeutrals"] = darkNeutrals
    }
}

/**
 * 一套光效参数（透明度）；深色玻璃与浅色玻璃各一套。
 * rim* 是描边沿对角线的四个色标；bandOuter/bandInner 是内侧折射光带外宽、内窄两层的强度。
 */
private class GlassLight(
    val rimTop: Float,
    val rimUpper: Float,
    val rimLower: Float,
    val rimBottom: Float,
    val bandOuter: Float,
    val bandInner: Float,
    val shade: Float,
    val edge: Float,
)

/** 浅色文字、深色玻璃：光带和描边都收着，暗色玻璃靠边缘一圈微光显出轮廓。 */
private val DarkGlass = GlassLight(
    rimTop = 0.42f,
    rimUpper = 0.12f,
    rimLower = 0.03f,
    rimBottom = 0.2f,
    bandOuter = 0.06f,
    bandInner = 0.12f,
    shade = 0.06f,
    edge = 0.14f,
)

/** 深色文字、浅色玻璃：描边更亮，光带仍只贴着边，外圈细线让它在浅色背景上也站得住。 */
private val LightGlass = GlassLight(
    rimTop = 0.9f,
    rimUpper = 0.36f,
    rimLower = 0.08f,
    rimBottom = 0.48f,
    bandOuter = 0.09f,
    bandInner = 0.2f,
    shade = 0.02f,
    edge = 0.08f,
)

private const val RIM_WIDTH_DP = 0.8f
private const val EDGE_WIDTH_DP = 0.5f

/**
 * 光带伸进玻璃内侧的宽度。宽而软的光泽会读成塑料，所以两层都很窄、很淡：
 * 外层 3dp 只是边缘的一点厚度感，内层 1.2dp 紧贴高光描边。
 */
private const val BAND_OUTER_DP = 3f
private const val BAND_INNER_DP = 1.2f

/** 底沿压暗的最大高度，只压一条窄边，不让玻璃变浑。 */
private const val SHADE_HEIGHT_DP = 10f

private fun white(alpha: Float): Int = Color.White.copy(alpha = alpha).toArgb()

private fun black(alpha: Float): Int = Color.Black.copy(alpha = alpha).toArgb()

private class ChatGlassNode(private var spec: ChatGlassElement) : Modifier.Node(), DrawModifierNode {
    private val outlinePath = Path()
    private val rimPath = Path()
    private val matrix = Matrix()
    private var builtSize = Size.Unspecified
    private var builtDensity = 0f
    private var geometryDirty = true

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bandOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bandInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    // 着色器按单位坐标创建，尺寸变化时只改本地矩阵；光带与描边共用同一条对角渐变。
    private var shadeShader: LinearGradient? = null
    private var rimShader: LinearGradient? = null

    init {
        applyLight()
        applyColors()
    }

    fun update(next: ChatGlassElement) {
        val previous = spec
        spec = next
        if (next.darkNeutrals != previous.darkNeutrals || next.lit != previous.lit) {
            applyLight()
            geometryDirty = true
        }
        if (next.topLeft != previous.topLeft || next.topRight != previous.topRight ||
            next.bottomRight != previous.bottomRight || next.bottomLeft != previous.bottomLeft ||
            next.squircle != previous.squircle
        ) {
            geometryDirty = true
        }
        applyColors()
        invalidateDraw()
    }

    private fun applyLight() {
        val light = if (spec.darkNeutrals) DarkGlass else LightGlass
        shadeShader = LinearGradient(0f, 0f, 0f, 1f, black(0f), black(light.shade), Shader.TileMode.CLAMP)
        // 单位坐标里沿 45° 对角线 (0,0)→(1,1)：左上最亮，中段收淡，右下再亮一次。
        rimShader = LinearGradient(
            0f,
            0f,
            1f,
            1f,
            intArrayOf(white(light.rimTop), white(light.rimUpper), white(light.rimLower), white(light.rimBottom)),
            floatArrayOf(0f, 0.3f, 0.7f, 1f),
            Shader.TileMode.CLAMP,
        )
        shadePaint.shader = shadeShader
        bandOuterPaint.shader = rimShader
        bandOuterPaint.alpha = (255f * light.bandOuter).toInt()
        bandInnerPaint.shader = rimShader
        bandInnerPaint.alpha = (255f * light.bandInner).toInt()
        edgePaint.color = black(light.edge)
    }

    private fun applyColors() {
        fillPaint.color = spec.tint.toArgb()
        if (spec.outline.isSpecified) {
            rimPaint.shader = null
            rimPaint.color = spec.outline.toArgb()
        } else {
            rimPaint.shader = rimShader
            rimPaint.color = android.graphics.Color.WHITE
        }
    }

    private fun rebuild(size: Size, density: Float) {
        builtSize = size
        builtDensity = density
        geometryDirty = false
        outlinePath.rewind()
        rimPath.rewind()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return
        val maxRadius = min(w, h) / 2f
        val tl = (spec.topLeft.value * density).coerceIn(0f, maxRadius)
        val tr = (spec.topRight.value * density).coerceIn(0f, maxRadius)
        val br = (spec.bottomRight.value * density).coerceIn(0f, maxRadius)
        val bl = (spec.bottomLeft.value * density).coerceIn(0f, maxRadius)
        outlinePath.addSquircleRect(
            width = w,
            height = h,
            topLeft = tl,
            topRight = tr,
            bottomRight = br,
            bottomLeft = bl,
            squircleEnabled = spec.squircle,
        )
        // 描边沿内缩半个线宽的同形路径走，整条线落在气泡内侧，不压到外面的暗色细线。
        val rim = RIM_WIDTH_DP * density
        val half = rim / 2f
        rimPath.addSquircleRect(
            width = w - rim,
            height = h - rim,
            topLeft = (tl - half).coerceAtLeast(0f),
            topRight = (tr - half).coerceAtLeast(0f),
            bottomRight = (br - half).coerceAtLeast(0f),
            bottomLeft = (bl - half).coerceAtLeast(0f),
            squircleEnabled = spec.squircle,
        )
        rimPath.translate(Offset(half, half))
        rimPaint.strokeWidth = rim
        edgePaint.strokeWidth = EDGE_WIDTH_DP * density
        // 光带沿外轮廓描边、再裁在玻璃内侧，只留下内半边，所以线宽取伸入宽度的两倍；
        // 小气泡上也只占高度的一小部分，中间始终通透。
        bandOuterPaint.strokeWidth = min(BAND_OUTER_DP * density, h * 0.15f) * 2f
        bandInnerPaint.strokeWidth = min(BAND_INNER_DP * density, h * 0.08f) * 2f

        val shadeHeight = min(h * 0.3f, SHADE_HEIGHT_DP * density)
        matrix.setScale(1f, shadeHeight)
        matrix.postTranslate(0f, h - shadeHeight)
        shadeShader?.setLocalMatrix(matrix)

        // 对角渐变按像素空间的 45° 展开：右下角投影在对角线终点，宽气泡两端亮、中段淡，高卡片左上亮、右下回亮。
        val diagonal = (w + h) / 2f
        matrix.setScale(diagonal, diagonal)
        rimShader?.setLocalMatrix(matrix)
    }

    override fun ContentDrawScope.draw() {
        if (geometryDirty || size != builtSize || density != builtDensity) rebuild(size, density)
        if (!outlinePath.isEmpty) {
            drawIntoCanvas { canvas ->
                val native = canvas.nativeCanvas
                val outline = outlinePath.asAndroidPath()
                native.drawPath(outline, fillPaint)
                if (spec.lit) {
                    val saved = native.save()
                    native.clipPath(outline)
                    native.drawPath(outline, shadePaint)
                    native.drawPath(outline, bandOuterPaint)
                    native.drawPath(outline, bandInnerPaint)
                    native.restoreToCount(saved)
                }
                native.drawPath(outline, edgePaint)
                if (spec.lit || spec.outline.isSpecified) {
                    native.drawPath(rimPath.asAndroidPath(), rimPaint)
                }
            }
        }
        drawContent()
    }
}
