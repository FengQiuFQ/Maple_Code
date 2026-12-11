package io.github.mangi.eta.ui.components.maple

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.mangi.eta.ui.components.GlassRigidMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

internal val AlwaysActive: () -> Boolean = { true }

/**
 * 这一子树里的品牌 Banner 现在能否走扫光。聊天页在侧栏展开、被遮住时提供 false，
 * 让 Banner 停在当前帧，不再逐帧重画（也不带动采样它的玻璃重新模糊）。
 */
val LocalMapleBannerActive = staticCompositionLocalOf<() -> Boolean> { AlwaysActive }

/**
 * 品牌 Banner 的扫光，节奏与 Maple_Detect 的品牌 Banner 一致：
 * 开场字标从左向右揭幕，揭幕前沿带着一道流光；之后流光与扫描线循环扫过字标，
 * 扫描线经过枫叶时取景框锁定一次。字标仍是 `tools/render_brand_banners.py` 渲染的位图，
 * 这里只在位图上叠加光效，不重画字形。
 *
 * 省电：只在所在页面处于 RESUMED（导航栈里被盖住的页面仍保留组合，但只到 STARTED）、
 * 且 [isActive] 与 [LocalMapleBannerActive] 都为 true 时走时钟；流光处在两次扫过之间的
 * 空档时不逐帧重画，而是直接等到下一次进场；页面转场或侧栏拖动期间时钟暂停。
 * 系统关闭了动画时返回空 Modifier，只显示静态位图。
 *
 * @param reveal 为 false 时跳过揭幕：字标始终完整显示，流光从字标左侧开始扫，不先停在右侧空档里。
 * @param replayOnActive 每次重新变为可见都重放（侧栏用：收起后不可见，下次展开再来一次）。
 *   揭幕模式重放揭幕；不揭幕时字标不消失，只是流光回到左侧重新扫过。
 *   为 false 时只在首次可见揭幕，之后不可见只是暂停。
 */
@Composable
internal fun rememberMapleBannerSweep(
    wordmark: MapleWordmark,
    dark: Boolean,
    reveal: Boolean,
    isActive: () -> Boolean,
    replayOnActive: Boolean,
): Modifier {
    val motionEnabled = remember { ValueAnimator.areAnimatorsEnabled() }
    if (!motionEnabled) return Modifier
    val state = remember(reveal) { MapleBannerSweepState(revealed = !reveal) }
    val ambientActive = LocalMapleBannerActive.current
    val currentIsActive by rememberUpdatedState(isActive)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()

    LaunchedEffect(state, ambientActive, replayOnActive) {
        coroutineScope {
            var revealJob: Job? = null
            snapshotFlow {
                lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && currentIsActive() && ambientActive()
            }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) {
                        if (replayOnActive) {
                            revealJob?.cancel()
                            state.reset()
                        }
                        return@collectLatest
                    }
                    awaitStillFrame()
                    if (state.reveal.value < 1f && revealJob?.isActive != true) {
                        revealJob = launch {
                            delay(BannerSweepTokens.REVEAL_DELAY_MS)
                            awaitStillFrame()
                            state.reveal.animateTo(1f, MapleMotion.brandReveal())
                        }
                    }
                    state.runClock()
                }
        }
    }

    val art = wordmark.artLayout()
    val palette = if (dark) SweepDark else SweepLight
    return Modifier
        // 流光只照亮字标本身：在独立图层里以 SrcAtop 叠加，透明底不受影响。
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            val metrics = SweepMetrics(size.width, size.height, this, art, palette, sweepFromStart = !reveal)
            state.metrics = metrics
            onDrawWithContent {
                val progress = state.reveal.value
                val settled = progress >= 1f
                val front = if (settled) metrics.width else metrics.revealFront(progress)
                if (front <= 0f) return@onDrawWithContent
                val clock = state.clock
                val center = if (settled) metrics.sheenCenter(clock) else front - metrics.crest

                clipRect(right = if (settled) size.width else front) {
                    this@onDrawWithContent.drawContent()
                    if (center > -metrics.sheenHalf && center < metrics.width + metrics.sheenHalf) {
                        translate(left = center) {
                            drawRect(
                                brush = metrics.sheenBrush,
                                topLeft = Offset(-metrics.sheenHalf, 0f),
                                size = Size(2f * metrics.sheenHalf, metrics.height),
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    }
                }

                val scanX = if (settled) center else front
                if (scanX > -metrics.glowHalf && scanX < metrics.width + metrics.glowHalf) {
                    translate(left = scanX) {
                        drawRect(
                            brush = metrics.glowBrush,
                            topLeft = Offset(-metrics.glowHalf, metrics.glowTop),
                            size = Size(2f * metrics.glowHalf, metrics.glowLength),
                        )
                        drawRect(
                            brush = metrics.lineBrush,
                            topLeft = Offset(-metrics.line / 2f, metrics.scanTop),
                            size = Size(metrics.line, metrics.scanLength),
                        )
                        drawPath(metrics.markers, metrics.markerColor)
                    }
                }
                drawReticle(metrics, clock - state.lockAt)
            }
        }
}

private object BannerSweepTokens {
    const val REVEAL_DELAY_MS = 120L

    // 以下长度都以 Banner 高度为单位，任意尺寸下快慢与比例相同（取自 Maple_Detect 约 100dp 高的 Banner）。
    const val SHEEN_HALF = 0.70f
    const val SHEEN_SPEED = 0.58f
    const val SHEEN_REST = 4.4f
    const val CREST = 0.44f
    const val SETTLE = 0.96f
    const val SCAN_GLOW_HALF = 0.055f

    // 以下以字号为单位。
    const val SCAN_OVERHANG_EM = 0.1f
    const val SCAN_MARK_INSET_EM = 0.05f
    const val SCAN_MARK_EM = 0.03f
    const val RETICLE_PAD_EM = 0.035f
    const val RETICLE_ARM_EM = 0.085f

    val SCAN_LINE = 0.75.dp
    val SCAN_GLOW_MIN = 2.dp
    val SCAN_MARK_MIN = 1.dp
    val RETICLE_STROKE = 1.dp

    const val RETICLE_SNAP_SECONDS = 0.22f
    const val RETICLE_FADE_SECONDS = 0.36f
    const val RETICLE_HOLD_SECONDS = 4f

    /** 单帧推进的上限：掉帧或从后台回来时不让流光跳一大段。 */
    const val MAX_FRAME_SECONDS = 0.05f

    /** 空档短于这个时长就照常逐帧走，不值得挂起再唤醒。 */
    const val MIN_IDLE_SECONDS = 0.1f
}

/** Banner 位图的版面（按 1032×300 位图量得：横向占宽、纵向占高的比例）。字标重新渲染后同步这里。 */
private class BannerArtLayout(
    /** 字号 / 位图高度。 */
    val em: Float,
    val contentTop: Float,
    val contentBottom: Float,
    val leafLeft: Float,
    val leafTop: Float,
    val leafRight: Float,
    val leafBottom: Float,
)

private val MapleCodeArt = BannerArtLayout(0.497f, 0.263f, 0.737f, 0.854f, 0.277f, 0.952f, 0.620f)
private val MapleAiArt = BannerArtLayout(0.708f, 0.163f, 0.837f, 0.853f, 0.173f, 0.952f, 0.520f)

private fun MapleWordmark.artLayout(): BannerArtLayout = when (this) {
    MapleWordmark.MapleCode -> MapleCodeArt
    MapleWordmark.MapleAi -> MapleAiArt
}

/** 光效颜色取自品牌家族色板（与 `render_brand_banners.py` 的字标渐变同源）。 */
private class SweepPalette(val sheen: Color, val scan: Color, val scanAlpha: Float, val reticle: Color)

private val SweepDark = SweepPalette(Color(0xFFFFF3E0), Color(0xFFFFF3E0), 0.75f, Color(0xFFF58B55))
private val SweepLight = SweepPalette(Color(0xFFFFE3C4), Color(0xFFBC5A1E), 0.7f, Color(0xFFB23F27))

private class SweepMetrics(
    val width: Float,
    val height: Float,
    density: Density,
    art: BannerArtLayout,
    palette: SweepPalette,
    sweepFromStart: Boolean,
) {
    val sheenHalf = BannerSweepTokens.SHEEN_HALF * height
    val speed = BannerSweepTokens.SHEEN_SPEED * height
    val travel = width + BannerSweepTokens.SHEEN_REST * height
    val crest = BannerSweepTokens.CREST * height
    private val revealSpan = width + 2f * crest + BannerSweepTokens.SETTLE * height

    /**
     * 揭幕结束时流光已在右侧空档里：不会紧接着再扫一遍。
     * 不揭幕时从 0 开始：时钟一走，流光就从字标左缘外进场。
     */
    private val clockStart = if (sweepFromStart) 0f else (width + 2f * sheenHalf) / speed
    val period = travel / speed

    private val em = art.em * height
    val leafX = (art.leafLeft + art.leafRight) / 2f * width
    val scanTop = art.contentTop * height - BannerSweepTokens.SCAN_OVERHANG_EM * em
    val scanLength = art.contentBottom * height + BannerSweepTokens.SCAN_OVERHANG_EM * em - scanTop
    val glowTop = scanTop + scanLength * 0.14f
    val glowLength = scanLength * 0.72f
    val line = with(density) { BannerSweepTokens.SCAN_LINE.toPx() }
    val glowHalf = max(with(density) { BannerSweepTokens.SCAN_GLOW_MIN.toPx() }, BannerSweepTokens.SCAN_GLOW_HALF * height)

    val sheenBrush = Brush.horizontalGradient(
        0f to palette.sheen.copy(alpha = 0f),
        0.5f to palette.sheen.copy(alpha = 0.95f),
        1f to palette.sheen.copy(alpha = 0f),
        startX = -sheenHalf,
        endX = sheenHalf,
    )
    val lineBrush = Brush.verticalGradient(
        0f to palette.scan.copy(alpha = 0f),
        0.14f to palette.scan.copy(alpha = palette.scanAlpha),
        0.86f to palette.scan.copy(alpha = palette.scanAlpha),
        1f to palette.scan.copy(alpha = 0f),
        startY = scanTop,
        endY = scanTop + scanLength,
    )
    val glowBrush = Brush.horizontalGradient(
        0f to palette.scan.copy(alpha = 0f),
        0.5f to palette.scan.copy(alpha = 0.3f),
        1f to palette.scan.copy(alpha = 0f),
        startX = -glowHalf,
        endX = glowHalf,
    )
    val markerColor = palette.scan.copy(alpha = palette.scanAlpha)
    val markers = Path().apply {
        val d = max(with(density) { BannerSweepTokens.SCAN_MARK_MIN.toPx() }, BannerSweepTokens.SCAN_MARK_EM * em)
        val inset = BannerSweepTokens.SCAN_MARK_INSET_EM * em
        for (cy in floatArrayOf(scanTop + inset, scanTop + scanLength - inset)) {
            moveTo(0f, cy - d)
            lineTo(d, cy)
            lineTo(0f, cy + d)
            lineTo(-d, cy)
            close()
        }
    }

    val reticleColor = palette.reticle
    val reticleStroke = Stroke(
        width = with(density) { BannerSweepTokens.RETICLE_STROKE.toPx() },
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )
    val reticleCenter: Offset
    val reticle = Path()

    init {
        val pad = BannerSweepTokens.RETICLE_PAD_EM * em
        val arm = BannerSweepTokens.RETICLE_ARM_EM * em
        val left = art.leafLeft * width - pad
        val top = art.leafTop * height - pad
        val right = art.leafRight * width + pad
        val bottom = art.leafBottom * height + pad
        reticleCenter = Offset((left + right) / 2f, (top + bottom) / 2f)
        reticle.apply {
            moveTo(left, top + arm); lineTo(left, top); lineTo(left + arm, top)
            moveTo(right - arm, top); lineTo(right, top); lineTo(right, top + arm)
            moveTo(right, bottom - arm); lineTo(right, bottom); lineTo(right - arm, bottom)
            moveTo(left + arm, bottom); lineTo(left, bottom); lineTo(left, bottom - arm)
        }
    }

    fun revealFront(progress: Float): Float = -crest + revealSpan * progress

    fun sheenCenter(clock: Float): Float = ((clock + clockStart) * speed) % travel - sheenHalf

    /** 从 [clock] 起画面保持不变的时长：流光在空档里、取景框静止或已消失时才大于 0。 */
    fun idleSeconds(clock: Float, lockAt: Float): Float {
        val center = sheenCenter(clock)
        if (center <= width + sheenHalf) return 0f
        val sheenIdle = (travel - sheenHalf - center) / speed
        if (lockAt.isNaN()) return sheenIdle
        val age = clock - lockAt
        val fadeAt = BannerSweepTokens.RETICLE_HOLD_SECONDS - BannerSweepTokens.RETICLE_FADE_SECONDS
        return when {
            age >= BannerSweepTokens.RETICLE_HOLD_SECONDS -> sheenIdle
            age >= BannerSweepTokens.RETICLE_SNAP_SECONDS && age < fadeAt -> min(sheenIdle, fadeAt - age)
            else -> 0f
        }
    }
}

@Stable
private class MapleBannerSweepState(private val revealed: Boolean) {
    /** 揭幕进度；不揭幕的 Banner 一开始就是 1，始终完整显示。 */
    val reveal = Animatable(if (revealed) 1f else 0f)
    var clock by mutableFloatStateOf(0f)

    // 以下只在时钟协程里写、在绘制里读；时钟每次推进都会触发重画，不必做成快照状态。
    var lockAt = Float.NaN
    private var lastScanX = Float.NaN
    var metrics: SweepMetrics? = null

    suspend fun reset() {
        reveal.snapTo(if (revealed) 1f else 0f)
        clock = 0f
        lockAt = Float.NaN
        lastScanX = Float.NaN
    }

    suspend fun runClock() {
        var last = 0L
        while (true) {
            val metrics = metrics
            if (metrics != null && reveal.value >= 1f) {
                val idle = metrics.idleSeconds(clock, lockAt)
                if (idle > BannerSweepTokens.MIN_IDLE_SECONDS) {
                    delay((idle * 1000f).toLong())
                    clock += idle
                    last = 0L
                    continue
                }
            }
            withFrameNanos { now ->
                if (GlassRigidMotion.isActive) {
                    last = 0L
                } else {
                    if (last != 0L) {
                        clock += ((now - last) / 1_000_000_000f).coerceIn(0f, BannerSweepTokens.MAX_FRAME_SECONDS)
                    }
                    last = now
                }
            }
            if (metrics != null) track(metrics)
        }
    }

    private fun track(metrics: SweepMetrics) {
        val progress = reveal.value
        val scanX = if (progress >= 1f) metrics.sheenCenter(clock) else metrics.revealFront(progress)
        if (!lastScanX.isNaN() && lastScanX < metrics.leafX && scanX >= metrics.leafX) lockAt = clock
        lastScanX = scanX
        // 长时间停留时把时钟按整周期回卷，避免浮点精度随时长下降；画面不变。
        if (clock > metrics.period * 64f) {
            val shift = metrics.period * 63f
            clock -= shift
            if (!lockAt.isNaN()) lockAt -= shift
        }
    }
}

/** 等一帧，再等页面转场、侧栏拖动这类整体平移结束。 */
private suspend fun awaitStillFrame() {
    withFrameNanos { }
    while (GlassRigidMotion.isActive) withFrameNanos { }
}

private fun DrawScope.drawReticle(metrics: SweepMetrics, age: Float) {
    if (age.isNaN() || age < 0f || age > BannerSweepTokens.RETICLE_HOLD_SECONDS) return
    val snap = BannerSweepTokens.RETICLE_SNAP_SECONDS
    val fade = BannerSweepTokens.RETICLE_FADE_SECONDS
    val fadeAt = BannerSweepTokens.RETICLE_HOLD_SECONDS - fade
    val factor: Float
    val alpha: Float
    when {
        age < snap -> {
            val rest = 1f - age / snap
            factor = 1.28f - 0.28f * (1f - rest * rest * rest)
            alpha = 1f
        }
        age > fadeAt -> {
            val t = ((age - fadeAt) / fade).coerceIn(0f, 1f)
            factor = 1f + 0.04f * t
            alpha = 1f - t * t
        }
        else -> {
            factor = 1f
            alpha = 1f
        }
    }
    scale(factor, pivot = metrics.reticleCenter) {
        drawPath(metrics.reticle, metrics.reticleColor, alpha = alpha, style = metrics.reticleStroke)
    }
}
