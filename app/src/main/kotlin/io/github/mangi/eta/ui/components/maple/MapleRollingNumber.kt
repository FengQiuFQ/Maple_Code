package io.github.mangi.eta.ui.components.maple

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import top.yukonga.miuix.kmp.basic.Text

/**
 * 会持续变化的计数：只有变了的那几位翻动，变大向上翻、变小向下翻（方向按整体数值判断，
 * 19 → 20 的个位也是向上翻）。位移走 [MapleMotion.RollOffset] 阻尼弹簧，连续快速跳数时
 * 可被打断、不顿挫；行高之外的部分被裁掉，看起来像滚轮。
 *
 * 首次显示时不做动画（滚动回到历史条目不会重播）；之后新增的高位从空白翻入，减少的高位
 * 翻出后宽度收起。[style] 建议带 `tnum`，各位等宽，翻动时不左右晃。
 */
@Composable
fun MapleRollingNumber(
    value: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val digits = value.coerceAtLeast(0).toString()
    val last = remember { intArrayOf(value) }
    val increase = value >= last[0]
    SideEffect { last[0] = value }
    val initialLength = remember { digits.length }
    val slots = remember { intArrayOf(digits.length) }
    if (digits.length > slots[0]) slots[0] = digits.length
    Row(modifier = modifier.clipToBounds(), verticalAlignment = Alignment.CenterVertically) {
        for (position in slots[0] - 1 downTo 0) {
            key(position) {
                RollingDigit(
                    digit = digits.getOrNull(digits.length - 1 - position),
                    animateIn = position >= initialLength,
                    increase = increase,
                    style = style,
                    color = color,
                )
            }
        }
    }
}

@Composable
private fun RollingDigit(
    digit: Char?,
    animateIn: Boolean,
    increase: Boolean,
    style: TextStyle,
    color: Color,
) {
    // 后来才出现的高位先以空白组合一帧，再翻到真实数字。
    var appeared by remember { mutableStateOf(!animateIn) }
    if (!appeared) LaunchedEffect(Unit) { appeared = true }
    AnimatedContent(
        targetState = if (appeared) digit else null,
        transitionSpec = { if (increase) MapleMotion.RollUp else MapleMotion.RollDown },
        contentAlignment = Alignment.CenterEnd,
        label = "MapleRollingDigit",
    ) { shown ->
        Text(
            text = shown?.toString().orEmpty(),
            style = style,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}
