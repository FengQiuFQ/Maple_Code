package io.github.mangi.eta.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import io.github.mangi.eta.ui.components.GlassRigidMotionEffect
import io.github.mangi.eta.ui.theme.ThemePageHost
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavRole

internal val LocalNavAccessibleRoute = compositionLocalOf<NavKey?> { null }

/** 仅保留当前可操作页面的无障碍子树，避免转场逐帧重复扫描被覆盖页。 */
internal fun Modifier.navPageSemantics(active: Boolean): Modifier =
    if (active) this else clearAndSetSemantics { hideFromAccessibility() }

/**
 * NavDisplay 条目。页面转场（含侧滑返回）期间整页平移、缩放，页内玻璃与它取样的内容一起变换，
 * 这段时间打开玻璃重画闸门，免得每块玻璃逐帧重算模糊（见 [io.github.mangi.eta.ui.components.GlassRigidMotion]）。
 * 主界面使用带壁纸的主题时，每个条目在自己的内容下面画这一页的壁纸（[ThemePageHost]），转场期间各页互不透出。
 */
internal inline fun <reified T : NavKey> NavEntryBuilder.glassEntry(
    swipeDismiss: NavSwipeDirection? = null,
    noinline content: @Composable (T) -> Unit,
) {
    entry<T>(swipeDismiss = swipeDismiss) { route ->
        NavTransitionGlassGate()
        val transition = LocalNavTransitionScope.current
        val moving by remember(transition) { derivedStateOf { transition.isRunning } }
        val currentRoute = LocalNavAccessibleRoute.current
        val active = currentRoute == null || currentRoute == route
        NavPageLifecycle {
            Box {
                ThemePageHost(
                    route = route,
                    // 变换外层时复用页面原尺寸的合成结果；内容变化仍正常失效，静止后释放离屏缓冲。
                    modifier = Modifier.navPageSemantics(active).graphicsLayer {
                        compositingStrategy = if (moving) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                    },
                ) {
                    content(route)
                }
                // 转场期间只挡住已不在栈顶的页面（正在退出或被覆盖的那一页）；栈顶页面从转场第一帧起就能点。
                if (!active) NavInputShield()
            }
        }
    }
}

/** 覆盖整页的透明层，吞掉落在非栈顶页面上的点按与滑动，避免退出中的页面再响应操作。 */
@Composable
private fun BoxScope.NavInputShield() {
    Box(
        modifier = Modifier
            .matchParentSize()
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            },
    )
}

/**
 * 导航原生命周期会在动画中点提升到 RESUMED，页内循环动效此时恢复会抢占转场帧。
 * 转场时保留 STARTED，初次数据仍照常加载；循环动效等到落定再恢复，完全被覆盖后停止展示订阅。
 * 这里只收敛展示生命周期，业务 Store 和安装、请求等任务继续由原作用域持有。
 */
@Composable
internal fun NavPageLifecycle(content: @Composable () -> Unit) {
    val transition = LocalNavTransitionScope.current
    val maxLifecycle by remember(transition) {
        derivedStateOf {
            when {
                transition.isRunning -> Lifecycle.State.STARTED
                transition.role == NavRole.Top -> Lifecycle.State.RESUMED
                else -> Lifecycle.State.CREATED
            }
        }
    }
    val owner = rememberLifecycleOwner(maxLifecycle = maxLifecycle)
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}

@Composable
internal fun NavTransitionGlassGate() {
    val transition = LocalNavTransitionScope.current
    GlassRigidMotionEffect { transition.isRunning }
}
