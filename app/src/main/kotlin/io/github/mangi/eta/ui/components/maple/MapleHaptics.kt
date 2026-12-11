package io.github.mangi.eta.ui.components.maple

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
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
 * - 进入 Ultra → [ultra]：全应用唯一的重震，只留给这一处
 */
@Stable
class MapleHaptics internal constructor(
    private val feedback: HapticFeedback,
    vibrator: () -> Vibrator?,
) {
    // 普通行只走 Compose 触感；硬件能力仅在 Ultra 首次需要时解析，避免进入页面时逐行查系统服务。
    private val vibrator by lazy(LazyThreadSafetyMode.NONE, vibrator)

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

    /**
     * 进入 Ultra：先一段快速上扬，再一记重击，尾部补一下清脆的点按，手里能明确感到“到顶了”。
     * 触感开关关闭时根主题注入的是 [SilentHapticFeedback]，这里同样不振动。
     */
    fun ultra() {
        if (feedback === SilentHapticFeedback) return
        val target = vibrator?.takeIf { it.hasVibrator() }
        if (target == null) {
            feedback.performHapticFeedback(HapticFeedbackType.LongPress)
            return
        }
        val effect = ultraEffect(target)
        runCatching { target.vibrate(effect) }
            .onFailure { feedback.performHapticFeedback(HapticFeedbackType.LongPress) }
    }

    private fun ultraEffect(target: Vibrator): VibrationEffect {
        if (target.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
            VibrationEffect.Composition.PRIMITIVE_THUD,
            VibrationEffect.Composition.PRIMITIVE_CLICK,
        )) {
            return VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.7f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f, 12)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 70)
                .compose()
        }
        return if (target.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(
                longArrayOf(0, 26, 34, 48, 56, 14),
                intArrayOf(0, 150, 0, 255, 0, 200),
                -1,
            )
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 40, 40, 60), -1)
        }
    }
}

@Composable
fun rememberMapleHaptics(): MapleHaptics {
    val feedback = LocalHapticFeedback.current
    val context = LocalContext.current
    return remember(feedback, context) { MapleHaptics(feedback) { context.systemVibrator() } }
}

private fun Context.systemVibrator(): Vibrator? =
    runCatching {
        (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    }.getOrNull()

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
