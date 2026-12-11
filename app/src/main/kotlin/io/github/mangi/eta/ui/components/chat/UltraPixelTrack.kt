package io.github.mangi.eta.ui.components.chat

import android.graphics.Paint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.mangi.eta.ui.components.maple.LocalMapleDarkTheme
import io.github.mangi.eta.ui.components.maple.MapleFrameClock
import io.github.mangi.eta.ui.components.maple.MapleMotion
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin
import kotlin.random.Random

/**
 * Ultra 档的像素表现：整张调整卡片铺上方格点阵，拉条轨道换成更亮的像素胶囊，滑块保持原样。
 *
 * - 刚进入 Ultra 时一道像素波从左扫到右（[INTRO_SECONDS]），之后点阵持续向右流动、零星闪烁。
 * - 只在 Ultra 档可见时逐帧绘制；离开 Ultra 后帧循环立即停止，不留后台动画。
 * - 每帧把格子按亮度分进少量色阶，每个色阶一次 drawPoints，绘制路径不分配对象。
 */
@Immutable
internal data class UltraPalette(
    val wordStart: Color,
    val wordEnd: Color,
    val base: Color,
    /** 由暗到亮的点阵色阶。 */
    val cells: List<Color>,
    val gain: Float,
    val ceiling: Float,
    val thumb: Color,
    val thumbRing: Color,
) {
    val wordBrush: Brush get() = Brush.linearGradient(listOf(wordStart, wordEnd))
}

private val UltraDark = UltraPalette(
    wordStart = Color(0xFFC4A1FF),
    wordEnd = Color(0xFF8B5CF6),
    base = Color(0xFF160B2E),
    cells = listOf(
        Color(0xFF3B1F7A),
        Color(0xFF5B2EC0),
        Color(0xFF8B5CF6),
        Color(0xFFA780FA),
        Color(0xFFC4A1FF),
        Color(0xFFDDC8FF),
        Color(0xFFF3E8FF),
    ),
    gain = 1.5f,
    ceiling = 1f,
    thumb = Color(0xFFF7F0FF),
    thumbRing = Color(0xFFA780FA),
)

private val UltraLight = UltraPalette(
    wordStart = Color(0xFF7C3AED),
    wordEnd = Color(0xFF5B21B6),
    base = Color(0xFFEDE4FF),
    cells = listOf(
        Color(0xFFC9B6F2),
        Color(0xFFA88AEE),
        Color(0xFF8B5CF6),
        Color(0xFF7C3AED),
        Color(0xFF6D28D9),
        Color(0xFF5B21B6),
        Color(0xFF4C1D95),
    ),
    gain = 1.1f,
    ceiling = 0.92f,
    thumb = Color(0xFFFFFFFF),
    thumbRing = Color(0xFF6D28D9),
)

@Composable
internal fun ultraPalette(): UltraPalette = if (LocalMapleDarkTheme.current) UltraDark else UltraLight

private const val INTRO_SECONDS = 0.9f
private val CellPitch = 4.dp
private val CellSize = 3.dp

/**
 * Ultra 动画时钟：停在 Ultra 时逐帧推进，离开立即停止。只在绘制阶段读取，推进不触发重组。
 * 每次进入 Ultra 从 0 开始，开场扫描因此每次都会重播。
 */
@Composable
internal fun rememberUltraClock(ultra: Boolean): FloatState {
    val time = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ultra, lifecycle) {
        if (!ultra) return@LaunchedEffect
        time.floatValue = 0f
        var start = 0L
        var previous = 0L
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (start == 0L) {
                start = withFrameNanos { it }
                previous = start
            }
            while (isActive) {
                previous = MapleFrameClock.awaitFrame(previous)
                time.floatValue = (previous - start) / 1_000_000_000f
            }
        }
    }
    return time
}

/**
 * 叠在 MIUIX `Slider` 后面绘制像素轨道。调用方在 [presence] > 0 时把 Slider 的轨道、滑块与刻度颜色
 * 过渡到透明，让这里的点阵成为整条拉条。[field] 由 [rememberUltraTrackField] 保留，拖动时不重复分配。
 *
 * @param fraction 滑块位置 0..1，用来决定填充范围与像素滑块的位置
 * @param trackHeight Slider 的轨道高度（MIUIX 默认 28.dp）
 */
internal fun Modifier.ultraPixelTrack(
    field: UltraTrackField,
    clock: FloatState,
    fraction: Float,
    presence: Float,
    trackHeight: Dp,
): Modifier = this.drawBehind {
    if (presence <= 0.01f) return@drawBehind
    field.draw(
        scope = this,
        time = clock.floatValue,
        fraction = fraction.coerceIn(0f, 1f),
        alpha = presence,
        trackHeightPx = trackHeight.toPx(),
    )
}

/**
 * 整张调整卡片的 Ultra 背景：方格点阵左暗右亮、亮斑持续右移，开场与拉条同一道像素波。
 * 亮度比拉条低得多，文字始终可读。
 */
internal fun Modifier.ultraPixelBackdrop(
    field: UltraAmbientField,
    clock: FloatState,
    presence: Float,
): Modifier = this.drawBehind {
    if (presence <= 0.01f) return@drawBehind
    field.draw(scope = this, time = clock.floatValue, alpha = presence)
}

@Composable
internal fun rememberUltraTrackField(palette: UltraPalette): UltraTrackField =
    remember(palette) { UltraTrackField(palette) }

@Composable
internal fun rememberUltraAmbientField(palette: UltraPalette): UltraAmbientField =
    remember(palette) { UltraAmbientField(palette) }

/** Slider 颜色向透明过渡的进度；Ultra 进出都走短缓动，不硬切。 */
@Composable
internal fun animateUltraPresence(ultra: Boolean): Float {
    val value by animateFloatAsState(
        targetValue = if (ultra) 1f else 0f,
        animationSpec = MapleMotion.standard(),
        label = "ultra_presence",
    )
    return value
}

/** 进入 Ultra 时卡片的一下回弹：先放大一点再由阻尼弹簧收回。 */
internal suspend fun Animatable<Float, AnimationVector1D>.ultraJolt() {
    snapTo(1f)
    animateTo(1.035f, MapleMotion.press())
    animateTo(1f, MapleMotion.release())
}

internal class UltraTrackField(palette: UltraPalette) {
    private val levels = palette.cells.size
    private val levelColors = IntArray(levels) { palette.cells[it].toArgb() }
    private val baseColor = palette.base.toArgb()
    private val gain = palette.gain
    private val ceiling = palette.ceiling
    private val paints = Array(levels) { squarePaint() }
    private val basePaint = squarePaint()
    private val points = Array(levels) { FloatArray(0) }
    private val counts = IntArray(levels)
    private var basePoints = FloatArray(0)

    private var cols = 0
    private var rows = 0
    private var preparedWidth = -1f
    private var preparedHeight = -1f
    private var inside = BooleanArray(0)
    private var noise = FloatArray(0)

    private fun squarePaint() = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.SQUARE
    }

    private fun prepare(width: Float, height: Float, pitch: Float) {
        if (width == preparedWidth && height == preparedHeight) return
        preparedWidth = width
        preparedHeight = height
        cols = (width / pitch).toInt().coerceAtLeast(1)
        rows = (height / pitch).toInt().coerceAtLeast(1)
        val total = cols * rows
        val random = Random(0x4D61706C)
        noise = FloatArray(total) { random.nextFloat() }
        inside = BooleanArray(total)
        val originX = (width - cols * pitch) / 2f
        val originY = (height - rows * pitch) / 2f
        val radius = height / 2f
        for (r in 0 until rows) {
            val y = originY + (r + 0.5f) * pitch
            for (c in 0 until cols) {
                val x = originX + (c + 0.5f) * pitch
                inside[r * cols + c] = insideCapsule(x, y, width, radius)
            }
        }
        for (i in 0 until levels) points[i] = FloatArray(total * 2)
        basePoints = FloatArray(total * 2)
    }

    /** 胶囊形状内的格子才画，两端自然呈台阶状的像素圆角。 */
    private fun insideCapsule(x: Float, y: Float, width: Float, radius: Float): Boolean {
        val dy = y - radius
        val cx = when {
            x < radius -> radius
            x > width - radius -> width - radius
            else -> return true
        }
        val dx = x - cx
        return dx * dx + dy * dy <= radius * radius
    }

    fun draw(scope: DrawScope, time: Float, fraction: Float, alpha: Float, trackHeightPx: Float) = with(scope) {
        val width = size.width
        val height = trackHeightPx.coerceAtMost(size.height)
        val top = (size.height - height) / 2f
        val pitch = floor(CellPitch.toPx()).coerceAtLeast(2f)
        val cell = floor(CellSize.toPx()).coerceAtLeast(1f)
        prepare(width, height, pitch)
        counts.fill(0)
        var baseCount = 0

        val originX = (width - cols * pitch) / 2f
        val originY = top + (height - rows * pitch) / 2f
        val radius = height / 2f
        // 与 MIUIX Slider 一致：滑块圆心在 [radius, width - radius] 之间随数值移动；填充亮到滑块为止，
        // 滑块本身仍由 Slider 绘制（原样的白色圆钮）。
        val thumbX = radius + fraction * (width - 2f * radius)

        val intro = (time / INTRO_SECONDS).coerceIn(0f, 1f)
        val introEase = 1f - (1f - intro) * (1f - intro) * (1f - intro)
        val crest = pitch * 9f
        val front = -crest + introEase * (width + crest * 2f)
        val introActive = intro < 1f

        val rowLast = (rows - 1).coerceAtLeast(1).toFloat()
        for (r in 0 until rows) {
            val y = originY + (r + 0.5f) * pitch
            val rowCenter = kotlin.math.abs(2f * r / rowLast - 1f)
            val envelope = 1f - rowCenter * rowCenter * 0.5f
            for (c in 0 until cols) {
                val index = r * cols + c
                if (!inside[index]) continue
                val x = originX + (c + 0.5f) * pitch
                basePoints[baseCount] = x
                basePoints[baseCount + 1] = y
                baseCount += 2

                val n = noise[index]
                val filled = x <= thumbX
                val u = if (thumbX > 0f) (x / thumbX).coerceIn(0f, 1f) else 0f
                val swell = wave(x / (pitch * 42f) - time * 0.28f)
                val spot = wave(x / (pitch * 15f) - time * 1.15f + r / 9f + n * 0.1f)
                val tw = wave(x / (pitch * 6f) - time * 3.9f + n)
                val tw2 = tw * tw
                val twinkle = tw2 * tw2 * tw
                var v = if (filled) {
                    val ramp = 0.18f + 0.82f * u * u
                    ramp * (0.36f + 0.24f * swell + 0.28f * spot) + twinkle * 0.42f * u
                } else {
                    0.06f + twinkle * 0.16f
                }
                v *= envelope * (0.74f + 0.26f * n)
                if (introActive) {
                    val ahead = x - front
                    if (ahead > pitch * 3f * n) {
                        v *= 0.15f
                    } else {
                        val behind = -ahead
                        val glow = (1f - behind / crest).coerceIn(0f, 1f) * (0.6f + 0.4f * n)
                        v = v * (behind / (crest * 2f)).coerceIn(0f, 1f) + glow
                    }
                }
                if (v < 0.04f) continue
                val level = (v * levels).toInt().coerceIn(0, levels - 1)
                val slot = points[level]
                val at = counts[level]
                slot[at] = x
                slot[at + 1] = y
                counts[level] = at + 2
            }
        }

        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            basePaint.strokeWidth = cell
            basePaint.color = withAlpha(baseColor, alpha)
            if (baseCount > 0) native.drawPoints(basePoints, 0, baseCount, basePaint)
            for (level in 0 until levels) {
                val count = counts[level]
                if (count == 0) continue
                val opacity = (((level + 0.5f) / levels) * gain + 0.15f).coerceAtMost(ceiling) * alpha
                val paint = paints[level]
                paint.strokeWidth = cell
                paint.color = withAlpha(levelColors[level], opacity)
                native.drawPoints(points[level], 0, count, paint)
            }
        }
    }
}

/**
 * 卡片背景点阵：整块矩形网格，左侧几乎不亮、向右渐亮；上下边缘收淡，不画出硬边。
 * 与拉条共用波形与开场扫描，只是整体亮度更低。
 */
internal class UltraAmbientField(palette: UltraPalette) {
    private val levels = palette.cells.size
    private val levelColors = IntArray(levels) { palette.cells[it].toArgb() }
    private val gain = palette.gain
    private val ceiling = palette.ceiling
    private val paints = Array(levels) {
        Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.SQUARE
        }
    }
    private val points = Array(levels) { FloatArray(0) }
    private val counts = IntArray(levels)
    private var cols = 0
    private var rows = 0
    private var preparedWidth = -1f
    private var preparedHeight = -1f
    private var noise = FloatArray(0)
    private var ramp = FloatArray(0)
    private var rowEnvelope = FloatArray(0)

    private fun prepare(width: Float, height: Float, pitch: Float) {
        if (width == preparedWidth && height == preparedHeight) return
        preparedWidth = width
        preparedHeight = height
        cols = (width / pitch).toInt().coerceAtLeast(1)
        rows = (height / pitch).toInt().coerceAtLeast(1)
        val total = cols * rows
        val random = Random(0x55_6C_74_72)
        noise = FloatArray(total) { random.nextFloat() }
        for (i in 0 until levels) points[i] = FloatArray(total * 2)
        val last = (cols - 1).coerceAtLeast(1).toFloat()
        ramp = FloatArray(cols) { c ->
            val u = c / last
            val rising = ((u - 0.12f) / 0.88f).coerceIn(0f, 1f)
            rising * rising
        }
        val rowLast = (rows - 1).coerceAtLeast(1).toFloat()
        rowEnvelope = FloatArray(rows) { r ->
            val v = kotlin.math.abs(2f * r / rowLast - 1f)
            1f - v * v * 0.85f
        }
    }

    fun draw(scope: DrawScope, time: Float, alpha: Float) = with(scope) {
        val width = size.width
        val height = size.height
        val pitch = floor(CellPitch.toPx()).coerceAtLeast(2f)
        val cell = floor((CellSize.toPx() * 0.8f)).coerceAtLeast(1f)
        prepare(width, height, pitch)
        counts.fill(0)
        val originX = (width - cols * pitch) / 2f
        val originY = (height - rows * pitch) / 2f
        val intro = (time / INTRO_SECONDS).coerceIn(0f, 1f)
        val introEase = 1f - (1f - intro) * (1f - intro) * (1f - intro)
        val crest = pitch * 12f
        val front = -crest + introEase * (width + crest * 2f)
        val introActive = intro < 1f
        for (r in 0 until rows) {
            val y = originY + (r + 0.5f) * pitch
            val envelope = rowEnvelope[r]
            for (c in 0 until cols) {
                val x = originX + (c + 0.5f) * pitch
                val n = noise[r * cols + c]
                val swell = wave(x / (pitch * 48f) - time * 0.22f)
                val spot = wave(x / (pitch * 17f) - time * 0.9f + r / 11f + n * 0.12f)
                val tw = wave(x / (pitch * 6f) - time * 3.2f + n)
                val tw2 = tw * tw
                val twinkle = tw2 * tw2 * tw
                var v = (ramp[c] * (0.20f + 0.16f * swell + 0.20f * spot) + twinkle * 0.26f * ramp[c]) *
                    envelope * (0.7f + 0.3f * n)
                if (introActive) {
                    val ahead = x - front
                    if (ahead > pitch * 3f * n) {
                        v = 0f
                    } else {
                        val behind = -ahead
                        val glow = (1f - behind / crest).coerceIn(0f, 1f) * (0.4f + 0.3f * n) * envelope
                        v = v * (behind / (crest * 2f)).coerceIn(0f, 1f) + glow
                    }
                }
                if (v < 0.05f) continue
                val level = (v * levels).toInt().coerceIn(0, levels - 1)
                val slot = points[level]
                val at = counts[level]
                slot[at] = x
                slot[at + 1] = y
                counts[level] = at + 2
            }
        }
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            for (level in 0 until levels) {
                val count = counts[level]
                if (count == 0) continue
                val opacity = (((level + 0.5f) / levels) * gain * 0.7f + 0.08f).coerceAtMost(ceiling) * alpha
                val paint = paints[level]
                paint.strokeWidth = cell
                paint.color = withAlpha(levelColors[level], opacity)
                native.drawPoints(points[level], 0, count, paint)
            }
        }
    }
}

private const val LUT_SIZE = 1024
private const val LUT_MASK = LUT_SIZE - 1

/** 0..1 的正弦表：上百个格子每帧都要算，查表没有 double 运算。 */
private val WaveLut = FloatArray(LUT_SIZE) { i -> (0.5 + 0.5 * sin(2.0 * PI * i / LUT_SIZE)).toFloat() }

private fun wave(cycles: Float): Float = WaveLut[(cycles * LUT_SIZE).toInt() and LUT_MASK]

private fun withAlpha(argb: Int, alpha: Float): Int {
    val a = (alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return (argb and 0x00FFFFFF) or (a shl 24)
}
