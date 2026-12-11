package io.github.mangi.eta.ui.components.chat

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/** 每道流光绕边缘一圈的秒数；两道相隔半圈，同一处约 2.6 秒扫过一次。 */
private const val LOOP_SECONDS = 5.2f
private const val STREAKS = 2

/** 进入 Ultra 时线条从零长到全长的秒数。 */
private const val REVEAL_SECONDS = 0.7f

/** 线条主体占周长的比例。 */
private const val STREAK_FRACTION = 0.24f

/** 线条主体的分段数：每段一个透明度与粗细，拼成从头到尾的渐隐。 */
private const val SEGMENTS = 12

/** 线条头部辉光覆盖的比例与分段数。 */
private const val GLOW_FRACTION = 0.3f
private const val GLOW_SEGMENTS = 3

private val LineWidth = 1.8.dp
private val LineTailWidth = 0.6.dp
private val GlowWidth = 5.dp
private val HairlineWidth = 0.75.dp
private val EdgeInset = 1.25.dp

/**
 * Ultra 时输入框边缘的流光：两道长线条沿圆角边缘顺时针快速流动，头部最亮并带一层辉光，
 * 向后逐渐变细变淡直到消失；整圈边缘保留一道很淡的色线。
 * 进入 Ultra 时线条从零长到全长。颜色取 [palette] 的点阵色阶，深浅色各一套。
 *
 * [presence] 与 [time] 只在绘制阶段读取，推进不触发重组；[time] 由 [rememberUltraClock] 提供，
 * 只在 Ultra 且界面可见时逐帧推进。[presence] 为 0 时不画。路径与画笔随尺寸缓存，逐帧绘制不分配对象。
 */
internal fun Modifier.ultraPixelMarquee(
    palette: UltraPalette,
    cornerRadius: Dp,
    presence: () -> Float,
    time: () -> Float,
): Modifier = drawWithCache {
    val streaks = EdgeStreaks(
        width = size.width,
        height = size.height,
        inset = EdgeInset.toPx(),
        cornerRadius = cornerRadius.toPx(),
        palette = palette,
        lineWidth = LineWidth.toPx(),
        tailWidth = LineTailWidth.toPx(),
        glowWidth = GlowWidth.toPx(),
        hairlineWidth = HairlineWidth.toPx(),
    )
    onDrawWithContent {
        drawContent()
        val alpha = presence().coerceIn(0f, 1f)
        if (alpha <= 0.01f || streaks.length <= 0f) return@onDrawWithContent
        drawIntoCanvas { canvas -> streaks.draw(canvas.nativeCanvas, time(), alpha) }
    }
}

/** 一种尺寸下的边缘路径与画笔；尺寸或配色变化时由 drawWithCache 重建。 */
private class EdgeStreaks(
    width: Float,
    height: Float,
    inset: Float,
    cornerRadius: Float,
    palette: UltraPalette,
    private val lineWidth: Float,
    private val tailWidth: Float,
    private val glowWidth: Float,
    hairlineWidth: Float,
) {
    private val ring = Path()
    private val measure = PathMeasure()
    private val scratch = Path()
    private val pos = FloatArray(2)
    private val tan = FloatArray(2)
    val length: Float
    private val lineColors: IntArray
    private val glowColor: Int
    private val headColor: Int
    private val glowAlpha: Float
    private val hairAlpha: Float
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
        strokeJoin = Paint.Join.ROUND
    }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = lineWidth * 1.35f
    }
    private val hairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = hairlineWidth
    }

    init {
        val w = width - inset * 2f
        val h = height - inset * 2f
        if (w > 0f && h > 0f) {
            // 顺时针，起点在左上圆角之后的上边。
            val r = (cornerRadius - inset).coerceIn(0f, min(w, h) / 2f)
            val left = inset
            val top = inset
            val right = inset + w
            val bottom = inset + h
            val oval = RectF()
            ring.moveTo(left + r, top)
            ring.lineTo(right - r, top)
            oval.set(right - 2f * r, top, right, top + 2f * r)
            ring.arcTo(oval, -90f, 90f, false)
            ring.lineTo(right, bottom - r)
            oval.set(right - 2f * r, bottom - 2f * r, right, bottom)
            ring.arcTo(oval, 0f, 90f, false)
            ring.lineTo(left + r, bottom)
            oval.set(left, bottom - 2f * r, left + 2f * r, bottom)
            ring.arcTo(oval, 90f, 90f, false)
            ring.lineTo(left, top + r)
            oval.set(left, top, left + 2f * r, top + 2f * r)
            ring.arcTo(oval, 180f, 90f, false)
            ring.close()
        }
        measure.setPath(ring, true)
        length = measure.length

        val cells = palette.cells
        val last = cells.lastIndex
        lineColors = IntArray(SEGMENTS) { index ->
            // index 0 是头部：取最亮的色阶，越往尾部越暗。
            val k = 1f - index.toFloat() / (SEGMENTS - 1).coerceAtLeast(1)
            cells[(1 + (last - 1) * k).roundToInt().coerceIn(0, last)].toArgb()
        }
        headColor = cells[last].toArgb()
        glowColor = cells[(last - 1).coerceAtLeast(0)].toArgb()
        val dark = palette.base.luminance() < 0.5f
        glowAlpha = if (dark) 0.22f else 0.12f
        hairAlpha = if (dark) 0.16f else 0.2f
        hairPaint.color = cells[2.coerceAtMost(last)].toArgb()
    }

    fun draw(canvas: Canvas, time: Float, presence: Float) {
        val revealLinear = (time / REVEAL_SECONDS).coerceIn(0f, 1f)
        val reveal = 1f - (1f - revealLinear) * (1f - revealLinear) * (1f - revealLinear)
        hairPaint.alpha = (255f * presence * reveal * hairAlpha).toInt()
        canvas.drawPath(ring, hairPaint)

        val streakLength = length * STREAK_FRACTION * reveal
        val laps = time / LOOP_SECONDS
        for (streak in 0 until STREAKS) {
            val head = fraction(laps + streak.toFloat() / STREAKS) * length
            drawStreak(canvas, head, streakLength, presence)
        }
    }

    /** 线条主体：从尾到头逐段绘制，头部在最上层；再叠一层头部辉光和一个亮点。 */
    private fun drawStreak(canvas: Canvas, head: Float, streakLength: Float, presence: Float) {
        if (streakLength < 1f) return
        val piece = streakLength / SEGMENTS
        for (index in SEGMENTS - 1 downTo 0) {
            val k = 1f - index.toFloat() / SEGMENTS
            val end = head - piece * index
            if (!segment(end - piece, end)) continue
            linePaint.color = lineColors[index]
            // 头部不透明，向尾部平滑减淡；中段仍清楚，整条读起来是一根长线。
            linePaint.alpha = (255f * presence * k * (0.35f + 0.65f * k)).toInt()
            linePaint.strokeWidth = tailWidth + (lineWidth - tailWidth) * k
            canvas.drawPath(scratch, linePaint)
        }
        val glowPiece = streakLength * GLOW_FRACTION / GLOW_SEGMENTS
        linePaint.color = glowColor
        linePaint.strokeWidth = glowWidth
        for (index in GLOW_SEGMENTS - 1 downTo 0) {
            val end = head - glowPiece * index
            if (!segment(end - glowPiece, end)) continue
            val k = 1f - index.toFloat() / GLOW_SEGMENTS
            linePaint.alpha = (255f * presence * glowAlpha * k * k).toInt()
            canvas.drawPath(scratch, linePaint)
        }
        measure.getPosTan(wrap(head), pos, tan)
        headPaint.color = headColor
        headPaint.alpha = (255f * presence).toInt()
        canvas.drawPoint(pos[0], pos[1], headPaint)
    }

    /** 把周长上 [from]..[to] 这一段写进 [scratch]，跨过起点时拆成两段。 */
    private fun segment(from: Float, to: Float): Boolean {
        scratch.reset()
        val span = to - from
        if (span <= 0.01f || length <= 0f) return false
        if (span >= length) {
            scratch.set(ring)
            return true
        }
        val a = wrap(from)
        val b = a + span
        if (b <= length) {
            measure.getSegment(a, b, scratch, true)
        } else {
            measure.getSegment(a, length, scratch, true)
            measure.getSegment(0f, b - length, scratch, true)
        }
        return true
    }

    private fun wrap(distance: Float): Float {
        val value = distance % length
        return if (value < 0f) value + length else value
    }

    private fun fraction(value: Float): Float = value - floor(value)
}
