package io.github.mangi.eta.ui.components.maple

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Maple_Code 的触感语义层。页面只表达“发生了什么”（点按、切换、步进、成功、失败），
 * 具体波形交给系统；外观设置里的触感开关通过根主题替换 [LocalHapticFeedback] 统一生效，
 * 因此这里与 MIUIX 组件自带的触感共用同一个出口。
 *
 * 约定：
 * - 行点击、按钮、卡片点按 → [click]
 * - 开关 → MIUIX `Switch` 已自带，不要重复触发
 * - 拉条跨过档位、分段切换 → [step]
 * - 连续拖动中的细粒度刻度 → [tick]
 * - 操作成功（登录、兑换、安装完成、保存） → [confirm]
 * - 操作失败或被拒绝 → [reject]
 * - 长按唤出菜单 → [longPress]
 * - 拖拽/下拉越过触发阈值 → [threshold]
 */
@Stable
class MapleHaptics internal constructor(private val feedback: HapticFeedback) {
    fun click() = feedback.performHapticFeedback(HapticFeedbackType.ContextClick)

    fun toggle(on: Boolean) = feedback.performHapticFeedback(
        if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff,
    )

    fun step() = feedback.performHapticFeedback(HapticFeedbackType.SegmentTick)

    fun tick() = feedback.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)

    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)

    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)

    fun longPress() = feedback.performHapticFeedback(HapticFeedbackType.LongPress)

    fun threshold() = feedback.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
}

@Composable
fun rememberMapleHaptics(): MapleHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { MapleHaptics(feedback) }
}

/** 给点击回调套上 [MapleHaptics.click]；回调更新不会让返回的 lambda 失效。 */
@Composable
fun rememberHapticClick(onClick: () -> Unit): () -> Unit {
    val haptics = rememberMapleHaptics()
    val current = rememberUpdatedState(onClick)
    return remember(haptics) {
        {
            haptics.click()
            current.value()
        }
    }
}

/** 触感开关关闭时注入根主题的空实现。 */
internal object SilentHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}
