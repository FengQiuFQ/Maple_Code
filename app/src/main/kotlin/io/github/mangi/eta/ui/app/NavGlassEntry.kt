package io.github.mangi.eta.ui.app

import androidx.compose.runtime.Composable
import io.github.mangi.eta.ui.components.GlassRigidMotionEffect
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

/**
 * NavDisplay 条目。页面转场（含侧滑返回）期间整页平移、缩放，页内玻璃与它取样的内容一起变换，
 * 这段时间打开玻璃重画闸门，免得每块玻璃逐帧重算模糊（见 [io.github.mangi.eta.ui.components.GlassRigidMotion]）。
 */
internal inline fun <reified T : NavKey> NavEntryBuilder.glassEntry(
    swipeDismiss: NavSwipeDirection? = null,
    noinline content: @Composable (T) -> Unit,
) {
    entry<T>(swipeDismiss = swipeDismiss) { route ->
        NavTransitionGlassGate()
        content(route)
    }
}

@Composable
internal fun NavTransitionGlassGate() {
    val transition = LocalNavTransitionScope.current
    GlassRigidMotionEffect { transition.isRunning }
}
