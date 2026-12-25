package io.github.mangi.eta.data.theme

import kotlin.math.pow
import kotlin.math.roundToInt

/** Retains readable theme colors, adjusting only the minimum amount toward a readable endpoint. */
internal fun pluginThemeReadableArgb(foreground: Int, background: Int): Int {
    val backdrop = background or 0xFF000000.toInt()
    if (pluginThemeContrastRatio(foreground, backdrop) >= 4.5) return foreground
    val black = 0xFF000000.toInt()
    val white = 0xFFFFFFFF.toInt()
    val target = if (pluginThemeContrastRatio(black, backdrop) >= pluginThemeContrastRatio(white, backdrop)) black else white
    var lower = 0.0
    var upper = 1.0
    repeat(16) {
        val amount = (lower + upper) / 2.0
        if (pluginThemeContrastRatio(blend(foreground, target, amount), backdrop) >= 4.5) upper = amount else lower = amount
    }
    return blend(foreground, target, upper)
}

internal fun pluginThemeContrastRatio(foreground: Int, background: Int): Double {
    fun luminance(color: Int, under: Int): Double {
        val alpha = (color ushr 24) / 255.0
        fun channel(shift: Int): Double {
            val value = (((color ushr shift) and 255) * alpha + ((under ushr shift) and 255) * (1.0 - alpha)) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
    val fg = luminance(foreground, background)
    val bg = luminance(background, background)
    return (maxOf(fg, bg) + 0.05) / (minOf(fg, bg) + 0.05)
}

private fun blend(first: Int, second: Int, amount: Double): Int {
    var result = 0xFF000000.toInt()
    for (shift in listOf(16, 8, 0)) {
        val start = (first ushr shift) and 255
        val end = (second ushr shift) and 255
        result = result or ((start + (end - start) * amount).roundToInt().coerceIn(0, 255) shl shift)
    }
    return result
}
