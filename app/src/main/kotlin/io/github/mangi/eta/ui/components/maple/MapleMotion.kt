package io.github.mangi.eta.ui.components.maple

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Maple_Code 的动效 token。所有页面的显隐、展开、内容切换、进度与列表位移都从这里取规格，
 * 保证手感一致：
 * - 空间量（尺寸、位移、缩放、进度）用无过冲的阻尼弹簧：可被打断，改变目标时速度连续，
 *   连点展开/收起或进度连续跳变都不会顿挫。
 * - 透明度与颜色用短缓动：进入减速、退出加速且更短，不参与回弹。
 * - 只有按压回弹带一点弹性，其余落点干净。
 */
object MapleMotion {
    /** 开关态、颜色、透明度等细小变化。 */
    const val FAST_MILLIS = 160

    /** 行内内容切换、显隐、展开收起。 */
    const val STANDARD_MILLIS = 260

    /** 整块区域的出现、页面级状态切换。 */
    const val EMPHASIZED_MILLIS = 380

    /** 品牌 Banner 开场揭幕：字标从左向右显出的时长。 */
    const val BRAND_REVEAL_MILLIS = 900

    /** 进入：先快后慢，落点干净。 */
    val Decelerate: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 退出：先慢后快，尽快让出画面。 */
    val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /** 位置不变、仅数值变化（颜色、计数）。 */
    val Standard: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    /** 品牌揭幕：起步克制、收尾长而平，与 Maple_Detect 的品牌 Banner 同一条曲线。 */
    val BrandReveal: Easing = CubicBezierEasing(0.32f, 0f, 0.24f, 1f)

    // 弹簧刚度：数值越大越快。约 0.32 秒落定的展开、0.26 秒的收起、0.55 秒的进度。
    private const val SPATIAL_STIFFNESS = 420f
    private const val COLLAPSE_STIFFNESS = 650f
    private const val PROGRESS_STIFFNESS = 140f
    private const val PRESS_STIFFNESS = 1400f
    private const val RELEASE_STIFFNESS = 520f
    private const val RELEASE_DAMPING = 0.6f

    /** 整块内容上移进入的最大位移（像素），内容再高也只走这一小段。 */
    private const val RISE_MAX_PX = 72

    fun <T> fast(): FiniteAnimationSpec<T> = tween(FAST_MILLIS, easing = Standard)

    fun <T> standard(): FiniteAnimationSpec<T> = tween(STANDARD_MILLIS, easing = Decelerate)

    fun <T> emphasized(): FiniteAnimationSpec<T> = tween(EMPHASIZED_MILLIS, easing = Decelerate)

    fun <T> exit(): FiniteAnimationSpec<T> = tween(FAST_MILLIS, easing = Accelerate)

    fun <T> brandReveal(): FiniteAnimationSpec<T> = tween(BRAND_REVEAL_MILLIS, easing = BrandReveal)

    /** 空间量的默认规格：无过冲弹簧，可打断。尺寸、位移、缩放、圆角等都用它。 */
    fun <T> spatial(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = SPATIAL_STIFFNESS,
    )

    /** 列表条目位移、尺寸变化；与 [spatial] 同一手感，保留这个名字给已有调用。 */
    fun <T> placement(): FiniteAnimationSpec<T> = spatial()

    /** 按下：迅速贴手。 */
    fun <T> press(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = PRESS_STIFFNESS,
    )

    /** 松开：带一点回弹地复位。 */
    fun <T> release(): FiniteAnimationSpec<T> = spring(
        dampingRatio = RELEASE_DAMPING,
        stiffness = RELEASE_STIFFNESS,
    )

    // 带可见阈值的具体类型规格：差值小于 1 像素即结束，不拖长尾帧。
    internal val SpatialSize: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = SPATIAL_STIFFNESS,
        visibilityThreshold = IntSize.VisibilityThreshold,
    )
    internal val CollapseSize: FiniteAnimationSpec<IntSize> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = COLLAPSE_STIFFNESS,
        visibilityThreshold = IntSize.VisibilityThreshold,
    )
    internal val SpatialOffset: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = SPATIAL_STIFFNESS,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )
    /** 数字逐位翻动的位移：比 [SpatialOffset] 稍快，连续跳数时上一位还没停稳也不拖沓。 */
    internal val RollOffset: FiniteAnimationSpec<IntOffset> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = COLLAPSE_STIFFNESS,
        visibilityThreshold = IntOffset.VisibilityThreshold,
    )
    internal val Progress: FiniteAnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = PROGRESS_STIFFNESS,
        visibilityThreshold = 0.0005f,
    )

    /** 行或卡片内的纵向展开：高度走弹簧，内容稍后淡入，避免文字在未展开的空间里挤压。 */
    val ExpandIn: EnterTransition =
        expandVertically(animationSpec = SpatialSize, expandFrom = Alignment.Top) +
            fadeIn(animationSpec = tween(STANDARD_MILLIS, delayMillis = 40, easing = Decelerate))

    val CollapseOut: ExitTransition =
        shrinkVertically(animationSpec = CollapseSize, shrinkTowards = Alignment.Top) +
            fadeOut(animationSpec = tween(110, easing = Accelerate))

    /** 整块内容的出现：轻微上移并淡入。 */
    val RiseIn: EnterTransition =
        slideInVertically(animationSpec = SpatialOffset) { minOf(it / 12, RISE_MAX_PX) } +
            fadeIn(animationSpec = emphasized())

    val SinkOut: ExitTransition =
        slideOutVertically(animationSpec = exit<IntOffset>()) { minOf(it / 16, RISE_MAX_PX / 2) } +
            fadeOut(animationSpec = exit())

    /**
     * 同一位置的内容切换（状态文案、按钮文字、数值）：旧内容先快速淡出，新内容随后淡入，
     * 两者宽高不同时容器尺寸走弹簧，不突跳。
     */
    val CrossFade: ContentTransform = ContentTransform(
        targetContentEnter = fadeIn(animationSpec = tween(220, delayMillis = 60, easing = Decelerate)),
        initialContentExit = fadeOut(animationSpec = tween(100, easing = Accelerate)),
        sizeTransform = SizeTransform(clip = false) { _, _ -> SpatialSize },
    )

    /**
     * 数值变大时逐位上翻：新数字从下方升起、旧数字向上退出；配合裁切（见 MapleRollingNumber）
     * 像滚轮一样换位。位宽变化走弹簧。
     */
    val RollUp: ContentTransform = roll(up = true)

    /** 数值变小时逐位下翻，与 [RollUp] 方向相反。 */
    val RollDown: ContentTransform = roll(up = false)

    private fun roll(up: Boolean): ContentTransform {
        val direction = if (up) 1 else -1
        return ContentTransform(
            targetContentEnter = slideInVertically(animationSpec = RollOffset) { it * direction } +
                fadeIn(animationSpec = fast()),
            initialContentExit = slideOutVertically(animationSpec = RollOffset) { -it * direction } +
                fadeOut(animationSpec = exit()),
            sizeTransform = SizeTransform(clip = false) { _, _ -> SpatialSize },
        )
    }

    /** 页面级状态切换（加载 → 内容 → 错误）：淡出后新内容轻微上移淡入，带尺寸过渡。 */
    val StateSwap: ContentTransform = ContentTransform(
        targetContentEnter =
            fadeIn(animationSpec = tween(EMPHASIZED_MILLIS, delayMillis = 80, easing = Decelerate)) +
                slideInVertically(animationSpec = SpatialOffset) { minOf(it / 16, RISE_MAX_PX / 2) },
        initialContentExit = fadeOut(animationSpec = tween(120, easing = Accelerate)),
        sizeTransform = SizeTransform(clip = false) { _, _ -> SpatialSize },
    )
}

/** 展开/收起的统一显隐。 */
@Composable
fun MapleExpand(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = MapleMotion.ExpandIn,
        exit = MapleMotion.CollapseOut,
    ) {
        content()
    }
}

/**
 * 同位内容切换的统一过渡；[state] 相同则不触发动画。
 * [contentKey] 相同的状态视为同一内容、原地更新不过渡（例如只在阶段变化时切换，阶段内的数值照常刷新）；
 * 退场中的内容拿到的是它自己的旧状态。
 */
@Composable
fun <T> MapleCrossfade(
    state: T,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.CenterStart,
    transform: ContentTransform = MapleMotion.CrossFade,
    contentKey: (T) -> Any? = { it },
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        modifier = modifier,
        transitionSpec = { transform },
        contentAlignment = contentAlignment,
        label = "MapleCrossfade",
        contentKey = contentKey,
    ) { target ->
        content(target)
    }
}

/**
 * 居中通知弹窗（公告、更新、频道）的淡入：每次弹出时面板从透明按 [MapleMotion.emphasized] 的缓出淡入，
 * 节奏与 Maple 检测的弹窗一致；MIUIX 自带的缩放入场与退场不受影响（收起时保持不透明，交给 MIUIX 淡出）。
 * 作为 GlassDialog 的 modifier 传入。
 */
@Composable
fun Modifier.mapleDialogFadeIn(show: Boolean): Modifier {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(show) {
        if (show) {
            alpha.snapTo(0f)
            alpha.animateTo(1f, MapleMotion.emphasized())
        }
    }
    return graphicsLayer { this.alpha = alpha.value }
}

/** 进度值的平滑过渡：弹簧会保留速度，真实进度连续跳变时条形匀顺前进而不是一段段重启。 */
@Composable
fun animateMapleProgress(target: Float): State<Float> = animateFloatAsState(
    targetValue = target.coerceIn(0f, 1f),
    animationSpec = MapleMotion.Progress,
    label = "MapleProgress",
)

/** 尺寸随内容变化时的统一过渡。 */
fun Modifier.mapleAnimateContentSize(): Modifier =
    animateContentSize(animationSpec = MapleMotion.SpatialSize)

/** 按压时轻微下沉、松开回弹，用于自绘的可点按容器；MIUIX `Card` 请直接用 `pressFeedbackType`。 */
@Composable
fun Modifier.maplePressScale(interactionSource: InteractionSource, pressedScale: Float = 0.97f): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = if (pressed) MapleMotion.press() else MapleMotion.release(),
        label = "MaplePressScale",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** Lazy 条目的插入、移除与位移动画，替代裸 `animateItem()` 以统一节奏。 */
fun LazyItemScope.mapleAnimateItem(modifier: Modifier = Modifier): Modifier = with(this) {
    modifier.animateItem(
        fadeInSpec = MapleMotion.standard(),
        placementSpec = MapleMotion.SpatialOffset,
        fadeOutSpec = MapleMotion.exit(),
    )
}
