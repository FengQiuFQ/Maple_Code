package io.github.mangi.eta.ui.components

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.flow.distinctUntilChanged
import io.github.mangi.eta.ui.app.LocalGlassPageBackdrop
import io.github.mangi.eta.ui.app.LocalGlassSceneBackdrop
import io.github.mangi.eta.ui.theme.LocalThemePageWallpaper
import top.yukonga.miuix.kmp.basic.TextFieldColors
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassTextFieldDefaults
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 页面级玻璃取样层。当前页面画着主题壁纸时（[LocalThemePageWallpaper]），取样底图换成与页面对齐的壁纸
 * 加遮罩，顶栏等玻璃模糊的是真实壁纸；否则垫一块 [containerColor]。根场景不在任何页面里，仍是纯色。
 *
 * [wallpaperVeil]：容器自己铺在壁纸上的半透明底色，一并垫进取样底图，玻璃模糊出的颜色与旁边露出的背景一致。
 * 取样层所在容器在静止的壁纸上平移时（会话侧栏、被侧栏推开的聊天页，见 [LocalGlassSourceShift]），
 * 按平移量逐帧重录，壁纸始终按当前位置对齐。
 */
@Composable
internal fun rememberGlassBackdrop(
    containerColor: Color = MiuixTheme.colorScheme.surface,
    wallpaperVeil: Color = Color.Transparent,
): LayerBackdrop? {
    if (!isRuntimeShaderSupported()) return null
    val pageWallpaper = LocalThemePageWallpaper.current
    val sourceShift = LocalGlassSourceShift.current
    val self = remember { arrayOfNulls<LayerBackdrop>(1) }
    val backdrop = rememberLayerBackdrop {
        if (pageWallpaper != null) {
            // 读取平移量只为订阅：录制时读到它，容器每移动一帧取样层就重录一次。
            sourceShift?.invoke()
            pageWallpaper.drawBackdropBase(this, self[0]?.backdropCoordinates)
            if (wallpaperVeil.alpha > 0f) drawRect(wallpaperVeil)
        } else {
            drawRect(containerColor)
        }
        drawContent()
    }
    self[0] = backdrop
    return backdrop
}

// MIUIX 分别为屏幕和采样层调用 drawContent。两次引用同一个显示列表，避免嵌套采样时重复遍历正文。
internal fun Modifier.captureGlassBackdrop(backdrop: LayerBackdrop?): Modifier =
    if (backdrop == null) this else layerBackdrop(backdrop).graphicsLayer()

/**
 * 取样层所在容器相对壁纸的平移量读数，由“在静止壁纸上平移内容”的容器提供（会话侧栏与被它推开的聊天页）。
 *
 * 壁纸画在页面层，不随这类容器移动；取样底图里的壁纸位置是录制那一刻算出来的。容器只是整体平移时
 * 取样层不会重录，玻璃里的壁纸就跟着容器走、与旁边露出的壁纸错开，直到下一次内容变化才纠正。
 * [rememberGlassBackdrop] 录制时读取这个值，平移每走一帧就按新位置重录：玻璃组件引用取样层，
 * 跟着更新，自身仍不必逐帧重画（[GlassRigidMotion]）。纯色底与位置无关，不读取、不重录。
 */
internal val LocalGlassSourceShift = staticCompositionLocalOf<(() -> Float)?> { null }

/**
 * 整页平移（侧栏滑动、页面转场）期间的玻璃重画闸门。
 *
 * MIUIX 的玻璃组件在自身“窗口内位置”变化时重画模糊。整页平移时玻璃和它取样的内容一起移动，
 * 相对位置不变、模糊结果也不变，但每块玻璃（顶栏、输入框、侧栏底栏、会话行）每帧都会重算一次，
 * 侧栏开合与转场因此掉帧、耗电。平移期间只对 [RigidMotionBackdrop] 暂停按位置重画；平移结束时让它们
 * 统一重画一次，补上期间可能出现的相对位移。只在主线程调用。
 * 壁纸不随容器移动的场景（侧栏推开聊天页）由取样层自己按平移量重录，见 [LocalGlassSourceShift]。
 */
internal object GlassRigidMotion {
    private var activeMotions = 0
    private var settleEpoch by mutableIntStateOf(0)

    val isActive: Boolean get() = activeMotions > 0

    fun begin() {
        activeMotions += 1
    }

    fun end() {
        if (activeMotions == 0) return
        activeMotions -= 1
        if (activeMotions == 0) settleEpoch += 1
    }

    /** 在玻璃绘制中读取，平移结束时使其重画一次。 */
    fun observeSettle(): Int = settleEpoch
}

/**
 * 只包装“与取样内容同在一个移动容器里”的玻璃（同一页面内录制、同一页面内使用）。
 * 根场景这类不随页面移动的取样源不能用它：页面平移时玻璃相对取样源的位置确实在变。
 */
@Stable
internal class RigidMotionBackdrop(private val delegate: Backdrop) : Backdrop {
    override val isCoordinatesDependent: Boolean
        get() = delegate.isCoordinatesDependent && !GlassRigidMotion.isActive

    override val offsetResidualX: Float
        get() = delegate.offsetResidualX

    override val offsetResidualY: Float
        get() = delegate.offsetResidualY

    override val backdropCoordinates: LayoutCoordinates?
        get() = delegate.backdropCoordinates

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        GlassRigidMotion.observeSettle()
        with(delegate) {
            drawBackdrop(density, coordinates, layerBlock, downscaleFactor)
        }
    }
}

@Composable
internal fun rememberRigidMotionBackdrop(source: LayerBackdrop?): Backdrop? =
    remember(source) { source?.let(::RigidMotionBackdrop) }

/**
 * [isMoving] 为 true 期间打开 [GlassRigidMotion] 闸门；键盘有高度时不打开（键盘动画会让输入框相对
 * 列表移动，必须逐帧重画）。离开组合时自动关闭。
 */
@Composable
internal fun GlassRigidMotionEffect(isMoving: () -> Boolean) {
    val currentIsMoving by rememberUpdatedState(isMoving)
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    LaunchedEffect(ime, density) {
        var active = false
        try {
            snapshotFlow { currentIsMoving() && ime.getBottom(density) == 0 }
                .distinctUntilChanged()
                .collect { moving ->
                    if (moving != active) {
                        active = moving
                        if (moving) GlassRigidMotion.begin() else GlassRigidMotion.end()
                    }
                }
        } finally {
            if (active) GlassRigidMotion.end()
        }
    }
}

/** 主线程上的取样租期：首次取样只投递一次激活，后续绘制只更新时间，不逐帧重排定时任务。 */
@Stable
internal class BackdropSamplingDemand {
    private var lastSampledMillis = 0L
    private var activationPending = false
    private var heldActive = false
    private var disposed = false

    var isActive by mutableStateOf(false)
        private set

    private val expire = object : Runnable {
        override fun run() {
            if (disposed || heldActive || !isActive) return
            val remainingMillis = idleRemainingMillis()
            if (remainingMillis > 0L) {
                mainHandler.postDelayed(this, remainingMillis)
            } else {
                isActive = false
            }
        }
    }
    private val activate = Runnable {
        activationPending = false
        if (!disposed) {
            // 激活可能排在繁忙帧之后，挂载取样层仍需获得完整租期。
            lastSampledMillis = SystemClock.uptimeMillis()
            isActive = true
            scheduleExpiry()
        }
    }

    fun sample() {
        if (disposed) return
        lastSampledMillis = SystemClock.uptimeMillis()
        if (!isActive && !activationPending) {
            activationPending = true
            mainHandler.post(activate)
        }
    }

    fun holdActive(hold: Boolean) {
        if (disposed || heldActive == hold) return
        heldActive = hold
        mainHandler.removeCallbacks(expire)
        scheduleExpiry()
    }

    fun dispose() {
        disposed = true
        activationPending = false
        mainHandler.removeCallbacks(activate)
        mainHandler.removeCallbacks(expire)
        isActive = false
    }

    private fun scheduleExpiry() {
        if (isActive && !heldActive) {
            mainHandler.postDelayed(expire, idleRemainingMillis().coerceAtLeast(0L))
        }
    }

    private fun idleRemainingMillis(): Long = IDLE_TIMEOUT_MILLIS - (SystemClock.uptimeMillis() - lastSampledMillis)

    private companion object {
        const val IDLE_TIMEOUT_MILLIS = 350L
        val mainHandler by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }
    }
}

/**
 * 按需录制根场景的 Backdrop 代理：仅当弹窗、底部抽屉或气泡菜单实际采样时才将根容器
 * 挂载到 `layerBackdrop`，避免常态列表滚动与页面转场每帧额外重绘整屏离屏纹理。
 */
@Stable
internal class DemandSceneBackdrop(
    delegate: Backdrop?,
    private val fallbackColor: Color = Color.Transparent,
    /** 取样源与使用它的玻璃在同一页面里（页面级 Backdrop）时为 true，转场期间暂停按位置重画。 */
    private val movesWithConsumers: Boolean = false,
) : Backdrop {
    private val demand = BackdropSamplingDemand()

    private var delegate by mutableStateOf(delegate)
    private var delegateAttached by mutableStateOf(false)

    val isActive: Boolean get() = demand.isActive

    override val isCoordinatesDependent: Boolean
        get() = (delegate?.isCoordinatesDependent != false) && !(movesWithConsumers && GlassRigidMotion.isActive)

    override val offsetResidualX: Float
        get() = delegate?.offsetResidualX ?: 0f

    override val offsetResidualY: Float
        get() = delegate?.offsetResidualY ?: 0f

    override val backdropCoordinates: LayoutCoordinates?
        get() = delegate?.backdropCoordinates

    fun setDelegate(delegate: Backdrop?, attached: Boolean) {
        this.delegate = delegate
        delegateAttached = attached
    }

    fun setDelegateAttached(attached: Boolean, holdActive: Boolean = false) {
        delegateAttached = attached
        demand.holdActive(holdActive)
    }

    fun dispose() = demand.dispose()

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Float,
    ) {
        if (movesWithConsumers) GlassRigidMotion.observeSettle()
        demand.sample()
        val source = delegate
        if (!delegateAttached || source == null) {
            if (fallbackColor.alpha > 0f) {
                drawRect(fallbackColor)
            }
            return
        }
        with(source) {
            drawBackdrop(density, coordinates, layerBlock, downscaleFactor)
        }
    }
}

internal data class PageGlassBackdrop(
    val source: LayerBackdrop?,
    val overlay: DemandSceneBackdrop?,
    val captureActive: Boolean,
)

/** 新页面未被采样时不创建离屏图层；首次需要后保留源，避免回到列表顶部再滚动时反复分配。 */
@Composable
internal fun rememberPageGlassBackdrop(
    captureRequired: Boolean,
    containerColor: Color,
): PageGlassBackdrop {
    if (!isRuntimeShaderSupported()) return PageGlassBackdrop(null, null, false)
    val overlay = remember(containerColor) {
        DemandSceneBackdrop(null, containerColor, movesWithConsumers = true)
    }
    DisposableEffect(overlay) {
        onDispose { overlay.dispose() }
    }
    val captureActive = captureRequired || overlay.isActive
    var sourceRetained by remember { mutableStateOf(false) }
    val source = if (captureActive || sourceRetained) rememberGlassBackdrop(containerColor) else null
    SideEffect {
        if (source != null) sourceRetained = true
        overlay.setDelegate(source, attached = captureActive)
    }
    return PageGlassBackdrop(source, overlay, captureActive)
}

@Composable
internal fun rememberDemandSceneBackdrop(
    delegate: LayerBackdrop?,
    fallbackColor: Color = Color.Transparent,
    movesWithConsumers: Boolean = false,
): DemandSceneBackdrop? {
    val backdrop = remember(delegate, fallbackColor, movesWithConsumers) {
        delegate?.let { DemandSceneBackdrop(it, fallbackColor, movesWithConsumers) }
    }
    DisposableEffect(backdrop) {
        onDispose { backdrop?.dispose() }
    }
    return backdrop
}

@Composable
internal fun currentGlassOverlayBackdrop(): Backdrop? =
    LocalGlassSceneBackdrop.current ?: LocalGlassPageBackdrop.current

/**
 * 玻璃弹窗 / 底部抽屉内输入框与嵌套容器的通透底色：直接复用 `GlassTextFieldDefaults`
 * 的背景色，自动对齐浅/深色与动态取色下的对比度。
 */
@Composable
internal fun glassOverlayFieldBackgroundColor(): Color =
    GlassTextFieldDefaults.textFieldColors().backgroundColor

@Composable
internal fun glassOverlayTextFieldColors(): TextFieldColors =
    GlassTextFieldDefaults.textFieldColors()
