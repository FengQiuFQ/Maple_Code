package io.github.mangi.eta.ui.components.pane

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastRoundToInt
import io.github.mangi.eta.R
import io.github.mangi.eta.ui.components.maple.MapleMotion
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Link
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
internal data class ConversationDragItem(val id: String, val title: String)

/**
 * 从侧栏把会话拖进聊天区：记录正在拖的会话、手指的窗口坐标和落点区域。
 * 落在聊天区时通过 [insertions] 通知输入框插入引用；菜单里的“插入引用”走同一条路径。
 */
@Stable
internal class ConversationDragState {
    var item by mutableStateOf<ConversationDragItem?>(null)
        private set

    /** 手指的窗口坐标；只在布局与绘制阶段读取，移动时不触发重组。 */
    var pointer by mutableStateOf(Offset.Zero)
        private set

    /** 聊天区在窗口中的范围，由侧栏容器在布局后写入；只在变化时更新。 */
    var targetBounds by mutableStateOf(Rect.Zero)

    val hovering: Boolean
        get() = item != null && targetBounds.contains(pointer)

    private val mutableInsertions = MutableSharedFlow<String>(
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val insertions: SharedFlow<String> = mutableInsertions

    fun start(item: ConversationDragItem, position: Offset) {
        pointer = position
        this.item = item
    }

    fun move(position: Offset) {
        pointer = position
    }

    /** 松手：落在聊天区时插入引用并返回 true，否则只结束拖动。 */
    fun end(): Boolean {
        val dropped = item?.takeIf { targetBounds.contains(pointer) }
        item = null
        dropped?.let { mutableInsertions.tryEmit(it.id) }
        return dropped != null
    }

    fun cancel() {
        item = null
    }

    fun insert(id: String) {
        mutableInsertions.tryEmit(id)
    }
}

internal val LocalConversationDragState = staticCompositionLocalOf<ConversationDragState?> { null }

/**
 * 会话行的拖动手势：长按之后继续移动才开始拖动；长按不动、松手时不拦截，长按菜单照常弹出。
 * 只在 Initial 阶段观察事件，长按前的滚动和点按都交还给列表与行本身；开始拖动后才消费移动。
 */
internal fun Modifier.conversationDragSource(
    coordinates: () -> LayoutCoordinates?,
    onDragStart: (Offset) -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
): Modifier = pointerInput(Unit) {
    fun window(local: Offset): Offset =
        coordinates()?.takeIf { it.isAttached }?.localToWindow(local) ?: local

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        // 长按前抬起或移动超过阈值：普通点按或滚动，不处理。
        val endedEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var ended = false
            while (!ended) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes
                    .firstOrNull { it.id == down.id }
                ended = change == null || !change.pressed || change.isConsumed ||
                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            }
            true
        }
        if (endedEarly != null) return@awaitEachGesture

        var origin: Offset? = null
        var dragging = false
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes
                .firstOrNull { it.id == down.id }
            if (change == null) {
                if (dragging) onDragCancel()
                return@awaitEachGesture
            }
            val start = origin ?: change.previousPosition.also { origin = it }
            if (!change.pressed) {
                if (dragging) {
                    change.consume()
                    onDragEnd()
                }
                return@awaitEachGesture
            }
            if (!dragging && (change.position - start).getDistance() > viewConfiguration.touchSlop) {
                dragging = true
                onDragStart(window(change.position))
            }
            if (dragging) {
                change.consume()
                onDrag(window(change.position))
            }
        }
    }
}

/**
 * 拖动中的浮层：手指上方跟随一枚会话标题胶囊；聊天区描出落点边框，悬停时加深。
 * [origin] 是浮层容器在窗口中的位置，用来把手指的窗口坐标换算成本地坐标。
 */
@Composable
internal fun ConversationDragOverlay(
    state: ConversationDragState,
    origin: () -> Offset,
    modifier: Modifier = Modifier,
) {
    val item = state.item
    var shown by remember { mutableStateOf(item) }
    if (item != null && item != shown) shown = item
    val colors = MiuixTheme.colorScheme
    // 只在“是否悬停在聊天区”翻转时重组，手指移动只更新胶囊图层。
    val hovering by remember(state) { derivedStateOf { state.hovering } }
    val targetAlpha by animateFloatAsState(
        targetValue = when {
            item == null -> 0f
            hovering -> 1f
            else -> 0.45f
        },
        animationSpec = MapleMotion.fast(),
        label = "conversation_drop_target",
    )
    Box(modifier = modifier.fillMaxSize()) {
        // 平常滑动侧栏不订阅落点边界；退场时保留边框直到淡出结束。
        if (item != null || targetAlpha > 0f) Box(
            modifier = Modifier
                .layout { measurable, constraints ->
                    val bounds = state.targetBounds
                    val base = origin()
                    val width = bounds.width.fastRoundToInt().coerceAtLeast(0)
                    val height = bounds.height.fastRoundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = width, maxWidth = width, minHeight = height, maxHeight = height),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        placeable.place((bounds.left - base.x).fastRoundToInt(), (bounds.top - base.y).fastRoundToInt())
                    }
                }
                .graphicsLayer { alpha = targetAlpha }
                .padding(8.dp)
                .border(1.5.dp, colors.primary.copy(alpha = 0.7f), DropTargetShape),
        )
        val chipColor by animateColorAsState(
            targetValue = if (hovering) colors.primary else colors.surfaceContainerHigh,
            animationSpec = MapleMotion.fast(),
            label = "conversation_drag_chip",
        )
        val contentColor by animateColorAsState(
            targetValue = if (hovering) colors.onPrimary else colors.onSurface,
            animationSpec = MapleMotion.fast(),
            label = "conversation_drag_chip_content",
        )
        AnimatedVisibility(
            visible = item != null,
            enter = fadeIn(MapleMotion.fast()) +
                scaleIn(MapleMotion.spatial(), initialScale = 0.85f, transformOrigin = TransformOrigin(0.5f, 1f)),
            exit = fadeOut(MapleMotion.exit()) +
                scaleOut(MapleMotion.exit(), targetScale = 0.9f, transformOrigin = TransformOrigin(0.5f, 1f)),
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                layout(constraints.maxWidth, constraints.maxHeight) {
                    placeable.placeWithLayer(0, 0) {
                        val base = origin()
                        translationX = (state.pointer.x - base.x - size.width / 2f)
                            .coerceIn(0f, (constraints.maxWidth - size.width).coerceAtLeast(0f))
                        translationY = (state.pointer.y - base.y - size.height - 56.dp.toPx()).coerceAtLeast(0f)
                    }
                }
            },
        ) {
            val current = shown ?: return@AnimatedVisibility
            Row(
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .graphicsLayer {
                        shadowElevation = 12.dp.toPx()
                        shape = DragChipShape
                        clip = false
                    }
                    .squircleSurface(color = chipColor, cornerRadius = 18.dp)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = MiuixIcons.Glass.Link,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.padding(start = 8.dp)) {
                    Text(
                        text = current.title,
                        style = MiuixTheme.textStyles.body2,
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            if (hovering) R.string.maple_conv_drag_release else R.string.maple_conv_drag_hint,
                        ),
                        style = MiuixTheme.textStyles.footnote2,
                        color = contentColor.copy(alpha = 0.75f),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private val DropTargetShape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp)
private val DragChipShape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp)

internal fun LayoutCoordinates.windowBoundsOrZero(): Rect = if (isAttached) boundsInWindow() else Rect.Zero
