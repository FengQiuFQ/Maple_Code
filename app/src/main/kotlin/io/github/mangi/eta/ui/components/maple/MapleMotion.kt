package io.github.mangi.eta.ui.components.maple

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Maple_Code 的动效 token。所有页面的显隐、展开、内容切换、进度与列表位移都从这里取规格，
 * 保证节奏一致：进入用减速曲线，退出更短，位移用带轻微阻尼的弹簧。
 */
object MapleMotion {
    /** 开关态、颜色、透明度等细小变化。 */
    const val FAST_MILLIS = 160

    /** 行内内容切换、显隐、展开收起。 */
    const val STANDARD_MILLIS = 260

    /** 整块区域的出现、页面级状态切换。 */
    const val EMPHASIZED_MILLIS = 380

    /** 进入：先快后慢，落点干净。 */
    val Decelerate: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** 退出：先慢后快，尽快让出画面。 */
    val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)

    /** 位置不变、仅数值变化（进度条、计数）。 */
    val Standard: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)

    fun <T> fast(): FiniteAnimationSpec<T> = tween(FAST_MILLIS, easing = Standard)

    fun <T> standard(): FiniteAnimationSpec<T> = tween(STANDARD_MILLIS, easing = Decelerate)

    fun <T> emphasized(): FiniteAnimationSpec<T> = tween(EMPHASIZED_MILLIS, easing = Decelerate)

    fun <T> exit(): FiniteAnimationSpec<T> = tween(FAST_MILLIS, easing = Accelerate)

    /** 列表条目位移、尺寸变化：无过冲的轻弹簧。 */
    fun <T> placement(): FiniteAnimationSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    /** 行或卡片内的纵向展开。 */
    val ExpandIn: EnterTransition =
        expandVertically(animationSpec = standard(), expandFrom = Alignment.Top) +
            fadeIn(animationSpec = standard())

    val CollapseOut: ExitTransition =
        shrinkVertically(animationSpec = exit(), shrinkTowards = Alignment.Top) +
            fadeOut(animationSpec = exit())

    /** 整块内容的出现：轻微上移并淡入。 */
    val RiseIn: EnterTransition =
        slideInVertically(animationSpec = emphasized<IntOffset>()) { it / 12 } +
            fadeIn(animationSpec = emphasized())

    val SinkOut: ExitTransition =
        slideOutVertically(animationSpec = exit<IntOffset>()) { it / 16 } +
            fadeOut(animationSpec = exit())

    /** 同一位置的内容切换（状态文案、按钮文字、数值）。 */
    val CrossFade: ContentTransform =
        fadeIn(animationSpec = standard()) togetherWith fadeOut(animationSpec = exit())

    /** 页面级状态切换（加载 → 内容 → 错误），带尺寸过渡。 */
    val StateSwap: ContentTransform =
        (fadeIn(animationSpec = emphasized()) togetherWith fadeOut(animationSpec = exit()))
            .using(SizeTransform(clip = false) { _, _ -> placement<IntSize>() })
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

/** 同位内容切换的统一过渡；[state] 相同则不触发动画。 */
@Composable
fun <T> MapleCrossfade(
    state: T,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.CenterStart,
    transform: ContentTransform = MapleMotion.CrossFade,
    content: @Composable (T) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        modifier = modifier,
        transitionSpec = { transform },
        contentAlignment = contentAlignment,
        label = "MapleCrossfade",
    ) { target ->
        content(target)
    }
}

/** 进度值的平滑过渡；真实进度跳变时条形不突跳。 */
@Composable
fun animateMapleProgress(target: Float): State<Float> = animateFloatAsState(
    targetValue = target.coerceIn(0f, 1f),
    animationSpec = MapleMotion.standard(),
    label = "MapleProgress",
)

/** 尺寸随内容变化时的统一过渡。 */
fun Modifier.mapleAnimateContentSize(): Modifier =
    animateContentSize(animationSpec = MapleMotion.placement())

/** 按压时轻微下沉，用于自绘的可点按容器；MIUIX `Card` 请直接用 `pressFeedbackType`。 */
@Composable
fun Modifier.maplePressScale(interactionSource: InteractionSource, pressedScale: Float = 0.97f): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = MapleMotion.fast(),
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
        placementSpec = MapleMotion.placement(),
        fadeOutSpec = MapleMotion.exit(),
    )
}
