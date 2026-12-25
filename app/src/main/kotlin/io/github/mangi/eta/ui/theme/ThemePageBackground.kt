package io.github.mangi.eta.ui.theme

import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.mangi.eta.data.theme.ThemePageSlot
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.components.maple.MapleCrossfade
import io.github.mangi.eta.ui.components.maple.MapleMotion
import kotlin.math.max
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 当前页面正在显示的壁纸（由 [ThemePageHost] 提供）。页面里的玻璃取样层用它垫底，
 * 顶栏、输入框等玻璃模糊的就是真实壁纸而不是一块纯色。未使用壁纸时为 null。
 */
internal val LocalThemePageWallpaper = staticCompositionLocalOf<ThemePageWallpaper?> { null }

/** 一页壁纸的绘制状态：图片、颜色效果、遮罩与页面坐标。只在主线程读写。 */
@Stable
internal class ThemePageWallpaper(initialScrim: Float) {
    internal var image: ImageBitmap? by mutableStateOf(null)
    internal var colorFilter: ColorFilter? by mutableStateOf(null)
    internal var baseColor: Color by mutableStateOf(Color.Unspecified)

    /** 这一页在图片之上播放着主页视频：视频画不进取样底图，只取壁纸的玻璃此时不可用。 */
    internal var liveVideo: Boolean by mutableStateOf(false)

    /** 页面上显示的壁纸模糊半径（dp）；取样底图是未模糊的原图，玻璃的模糊不应比周围更清楚。 */
    internal var blurDp: Float by mutableFloatStateOf(0f)

    /** 带符号遮罩（守卫后的值，带过渡）。 */
    internal val scrim = Animatable(initialScrim)

    /** 页面根节点坐标；玻璃取样层据此把壁纸对齐到页面，而不是按自身尺寸重新裁切。 */
    internal var pageCoordinates: LayoutCoordinates? = null

    /**
     * 作为玻璃取样层的底图：纯色底 → 壁纸（含颜色效果）→ 遮罩。模糊不在这里做，玻璃自己会模糊。
     * [layerCoordinates] 为取样层自身坐标，可用时壁纸与页面上显示的位置对齐。位置按录制那一刻算：
     * 取样层所在容器在静止的壁纸上平移时，由容器提供平移量让取样层逐帧重录（见 `LocalGlassSourceShift`）。
     */
    fun drawBackdropBase(
        scope: DrawScope,
        layerCoordinates: LayoutCoordinates?,
    ) = with(scope) {
        if (baseColor.isSpecified) drawRect(baseColor)
        image?.let { current ->
            val page = pageCoordinates?.takeIf { it.isAttached }
            val layer = layerCoordinates?.takeIf { it.isAttached }
            if (page != null && layer != null) {
                val origin = page.localPositionOf(layer, Offset.Zero)
                val pageSize = page.size
                drawWallpaperCrop(
                    image = current,
                    dstOffset = Offset(-origin.x, -origin.y),
                    dstSize = Size(pageSize.width.toFloat(), pageSize.height.toFloat()),
                    colorFilter = colorFilter,
                )
            } else {
                drawWallpaperCrop(current, Offset.Zero, size, colorFilter)
            }
        }
        val scrimColor = scrimColor(scrim.value)
        if (scrimColor.alpha > 0f) drawRect(scrimColor)
    }

    /**
     * 按页面坐标画一整页底图：纯色底 → 壁纸（含颜色效果）→ 遮罩。调用方先把画布平移到页面原点；
     * 只取壁纸的玻璃（聊天气泡）用它，不必依赖任何录制层。纯色底与遮罩向页面四周各多铺一页，
     * 贴边的玻璃采样到页面外的边距、或侧栏开合时气泡移到页面外，取到的也是与页面一致的底色而不是透明。
     */
    fun drawPage(scope: DrawScope, pageSize: Size) = with(scope) {
        val bleedOrigin = Offset(-pageSize.width, -pageSize.height)
        val bleedSize = pageSize * 3f
        if (baseColor.isSpecified) drawRect(baseColor, topLeft = bleedOrigin, size = bleedSize)
        image?.let { current -> drawWallpaperCrop(current, Offset.Zero, pageSize, colorFilter) }
        val scrimColor = scrimColor(scrim.value)
        if (scrimColor.alpha > 0f) drawRect(scrimColor, topLeft = bleedOrigin, size = bleedSize)
    }
}

/**
 * 每个 NavDisplay 条目的壁纸宿主：主界面使用带壁纸的主题时，在页面内容下面画这一页的壁纸，
 * 转场期间各页互相不透。容器结构与有无壁纸无关，应用或停用主题时页面状态（滚动位置、输入）不丢；
 * 未使用壁纸时容器只是一层同尺寸的 Box，绘制结果不变。
 *
 * 浅色模式下，这一页图片的明暗与主页不同时，页面改用另一套中性色（文字、表面），状态栏图标跟随最上层页面。
 */
@Composable
internal fun ThemePageHost(
    route: NavKey?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val spec = LocalThemeWallpaper.current
    val pluginBackdrop = spec == null && LocalPluginTheme.current != null
    val slot = themePageSlotFor(route)
    val pageDark = spec?.darkNeutralsFor(slot)
    val holder = if (spec != null && pageDark != null) {
        // 只按页面位置记住：主题调整（遮罩、明暗）变化时沿用同一份状态，遮罩平滑过渡到新值。
        remember(slot) {
            val file = spec.imageFor(slot)
            ThemePageWallpaper(
                initialScrim = ThemeWallpaperMath.guardedDim(
                    spec.dim,
                    ThemeLuminance.cached(file, spec.effects, spec.contentVersion),
                    pageDark,
                ),
            )
        }
    } else {
        null
    }
    val polarity = LocalThemePagePolarity.current
    if (polarity != null && pageDark != null) {
        val token = remember { Any() }
        SideEffect { polarity.report(token, pageDark) }
        DisposableEffect(polarity, token) { onDispose { polarity.remove(token) } }
    }
    // 同极性页面直接继承根主题；只有中性色翻转时才创建页面主题。
    // 页面在两条主题路径之间移动时保留同一份组合状态，输入与滚动位置不随之重建。
    val palettes = LocalThemeNeutralPalettes.current
    val flips = palettes != null && pageDark != null && palettes.flips(pageDark)
    val movablePage = remember {
        movableContentOf<@Composable () -> Unit> { inner -> inner() }
    }
    val page: @Composable () -> Unit = {
        Box(
            modifier = modifier
                .fillMaxSize()
                .then(if (holder != null) Modifier.onPlaced { holder.pageCoordinates = it } else Modifier),
        ) {
            if (spec != null && holder != null && pageDark != null) {
                ThemePageBackground(spec = spec, slot = slot, darkNeutrals = pageDark, holder = holder)
            }
            if (pluginBackdrop) PluginThemeBackground()
            CompositionLocalProvider(
                LocalThemePageWallpaper provides holder,
                LocalPluginThemeBackdrop provides pluginBackdrop,
            ) {
                content()
            }
        }
    }
    if (palettes != null && flips) {
        val pageColors = palettes.forDarkNeutrals(pageDark == true)
        MiuixTheme(colors = pageColors, textStyles = palettes.textStyles) {
            CompositionLocalProvider(
                LocalContentColor provides pageColors.onBackground,
                LocalMapleDarkTheme provides (pageDark == true),
                LocalPluginTheme provides LocalPluginTheme.current?.copy(dark = pageDark == true),
            ) {
                movablePage(page)
            }
        }
    } else {
        movablePage(page)
    }
}

/** 一页壁纸：纯色底 → 图片（裁切、模糊、颜色效果）→ 主页视频 → 带符号遮罩（含可读性守卫）。 */
@Composable
internal fun ThemePageBackground(
    spec: ThemeWallpaperSpec,
    slot: ThemePageSlot,
    darkNeutrals: Boolean,
    holder: ThemePageWallpaper,
    modifier: Modifier = Modifier,
) {
    val file = spec.imageFor(slot)
    val image = rememberThemeBitmap(file, spec.maxDimension, spec.contentVersion)
    val stats by produceState(
        ThemeLuminance.cached(file, spec.effects, spec.contentVersion),
        file,
        spec.effects,
        spec.contentVersion,
    ) {
        value = file?.let { ThemeLuminance.load(it, spec.effects, spec.contentVersion) }
    }
    val targetScrim = ThemeWallpaperMath.guardedDim(spec.dim, stats, darkNeutrals)
    LaunchedEffect(holder, targetScrim) {
        holder.scrim.animateTo(targetScrim, MapleMotion.standard())
    }
    val matrix = spec.colorMatrix
    val colorFilter = remember(matrix) { matrix?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    // 视频没有 drawImage 可用，颜色效果走图层的 RenderEffect。
    val videoColorEffect = remember(matrix) {
        matrix?.let { RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(it)).asComposeRenderEffect() }
    }
    // 图片解码前与图片四周的底色：当前配色的背景色，恢复为不透明。
    val baseColor = MiuixTheme.colorScheme.background.copy(alpha = 1f)
    val liveVideo = slot == ThemePageSlot.HOME && spec.sources.homeVideo != null
    SideEffect {
        holder.image = image
        holder.colorFilter = colorFilter
        holder.baseColor = baseColor
        holder.liveVideo = liveVideo
        holder.blurDp = spec.blurDp
    }
    val blurModifier = if (spec.blurDp > 0f) {
        Modifier.blur(spec.blurDp.dp, BlurredEdgeTreatment.Rectangle)
    } else {
        Modifier
    }
    Box(modifier = modifier.fillMaxSize().drawBehind { drawRect(baseColor) }) {
        MapleCrossfade(
            state = image,
            modifier = Modifier.fillMaxSize(),
            transform = WallpaperSwap,
        ) { current ->
            if (current != null) {
                Spacer(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blurModifier)
                        .drawBehind { drawWallpaperCrop(current, Offset.Zero, size, colorFilter) },
                )
            } else {
                Spacer(modifier = Modifier.fillMaxSize())
            }
        }
        val video = spec.sources.homeVideo
        if (slot == ThemePageSlot.HOME && video != null) {
            ThemeVideoWallpaper(
                file = video,
                modifier = Modifier
                    .fillMaxSize()
                    .then(blurModifier)
                    .then(
                        if (videoColorEffect != null) {
                            Modifier.graphicsLayer { renderEffect = videoColorEffect }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        Spacer(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val color = scrimColor(holder.scrim.value)
                    if (color.alpha > 0f) drawRect(color)
                },
        )
    }
}

/**
 * 壁纸切换：新图在旧图之上淡入；旧图等新图完全显出后才退场（此时已被盖住），中途不露底色；尺寸不做过渡。
 */
private val WallpaperSwap = ContentTransform(
    targetContentEnter = fadeIn(animationSpec = MapleMotion.standard()),
    initialContentExit = fadeOut(
        animationSpec = tween(
            durationMillis = MapleMotion.FAST_MILLIS,
            delayMillis = MapleMotion.STANDARD_MILLIS,
            easing = MapleMotion.Accelerate,
        ),
    ),
    targetContentZIndex = 1f,
    sizeTransform = null,
)

/** 带符号遮罩的颜色：正值叠黑色压暗，负值叠白色提亮。 */
internal fun scrimColor(dim: Float): Color = when {
    dim > 0f -> Color.Black.copy(alpha = dim.coerceAtMost(1f))
    dim < 0f -> Color.White.copy(alpha = (-dim).coerceAtMost(1f))
    else -> Color.Transparent
}

/** 居中裁切（ContentScale.Crop）地把 [image] 画到 [dstOffset]、[dstSize] 指定的区域。 */
internal fun DrawScope.drawWallpaperCrop(
    image: ImageBitmap,
    dstOffset: Offset,
    dstSize: Size,
    colorFilter: ColorFilter?,
) {
    val imageWidth = image.width
    val imageHeight = image.height
    if (imageWidth <= 0 || imageHeight <= 0 || dstSize.width <= 0f || dstSize.height <= 0f) return
    val scale = max(dstSize.width / imageWidth, dstSize.height / imageHeight)
    val srcWidth = (dstSize.width / scale).roundToInt().coerceIn(1, imageWidth)
    val srcHeight = (dstSize.height / scale).roundToInt().coerceIn(1, imageHeight)
    drawImage(
        image = image,
        srcOffset = IntOffset((imageWidth - srcWidth) / 2, (imageHeight - srcHeight) / 2),
        srcSize = IntSize(srcWidth, srcHeight),
        dstOffset = IntOffset(dstOffset.x.roundToInt(), dstOffset.y.roundToInt()),
        dstSize = IntSize(dstSize.width.roundToInt(), dstSize.height.roundToInt()),
        colorFilter = colorFilter,
    )
}
