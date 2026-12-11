package io.github.mangi.eta.data.theme

import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 安装时用到的媒体能力。Android 实现见 [AndroidThemeMedia]；单元测试换成假实现，
 * 让解析与规范化逻辑不依赖 BitmapFactory / MediaMetadataRetriever。
 */
internal interface ThemeMediaProbe {
    /** 能解出尺寸的静态或动图。 */
    fun isDecodableImage(file: File): Boolean

    /** 能被系统解码器打开、带视频轨的文件。 */
    fun isDecodableVideo(file: File): Boolean

    /** 能被系统解码器打开、带音轨的文件；默认不检查，交给播放时的错误处理。 */
    fun isDecodableAudio(file: File): Boolean = true

    /** 取视频首帧写成 JPEG；失败返回 false。 */
    fun extractVideoFrame(video: File, target: File): Boolean

    /** 64 px 缩略后的主色（ARGB）；没有明显彩色时返回 null。 */
    fun dominantColor(image: File): Int?

    /** 写一张长边不超过 [maxDimension] 的缩略图（JPEG）；失败返回 false。 */
    fun writeThumbnail(image: File, target: File, maxDimension: Int): Boolean
}

/** 按开头字节识别常见媒体类型，给无扩展名的资源补上扩展名，方便渲染层与系统解码器。 */
internal object ThemeMediaSniffer {
    fun extension(file: File): String? {
        val bytes = runCatching { file.inputStream().use { it.readNBytes(32) } }.getOrNull() ?: return null
        fun text(start: Int, count: Int) =
            if (bytes.size >= start + count) String(bytes, start, count, Charsets.ISO_8859_1) else ""
        return when {
            bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() -> "jpg"
            text(1, 3) == "PNG" -> "png"
            text(0, 3) == "GIF" -> "gif"
            text(0, 4) == "RIFF" && text(8, 4) == "WEBP" -> "webp"
            text(4, 4) == "ftyp" -> when (text(8, 4)) {
                "avif", "avis" -> "avif"
                "heic", "heix", "mif1", "msf1" -> "heic"
                else -> "mp4"
            }
            bytes.size >= 4 && bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte() -> "webm"
            text(0, 4) == "OTTO" -> "otf"
            bytes.size >= 4 && bytes[0] == 0.toByte() && bytes[1] == 1.toByte() &&
                bytes[2] == 0.toByte() && bytes[3] == 0.toByte() -> "ttf"
            text(0, 4) == "OggS" -> "ogg"
            text(0, 3) == "ID3" -> "mp3"
            else -> null
        }
    }
}

/**
 * 主色提取：在 64 px 缩略像素上按色相分 24 桶，忽略接近灰色、过暗或过亮的像素，
 * 以饱和度加权计数选出最强的桶，再取桶内加权平均色。
 */
internal object ThemeSeedColor {
    private const val BUCKETS = 24

    fun dominant(pixels: IntArray): Int? {
        val weight = DoubleArray(BUCKETS)
        val red = DoubleArray(BUCKETS)
        val green = DoubleArray(BUCKETS)
        val blue = DoubleArray(BUCKETS)
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha < 128) continue
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val value = maxC / 255.0
            val chroma = (maxC - minC) / 255.0
            val saturation = if (maxC == 0) 0.0 else chroma / value
            if (chroma < 0.12 || saturation < 0.18 || value < 0.12 || value > 0.98 && saturation < 0.25) continue
            val hue = hue(r, g, b, maxC, minC)
            val bucket = ((hue / 360.0) * BUCKETS).toInt().coerceIn(0, BUCKETS - 1)
            // 饱和、明度适中的像素更能代表“主题色”。
            val w = saturation * (1.0 - abs(value - 0.6))
            weight[bucket] += w
            red[bucket] += r * w
            green[bucket] += g * w
            blue[bucket] += b * w
        }
        // 相邻桶合并打分，避免色相恰好落在桶边界时被拆散。
        var best = -1
        var bestScore = 0.0
        for (index in 0 until BUCKETS) {
            val score = weight[index] + 0.5 * (weight[(index + 1) % BUCKETS] + weight[(index + BUCKETS - 1) % BUCKETS])
            if (score > bestScore) {
                bestScore = score
                best = index
            }
        }
        if (best < 0 || weight[best] <= 0.0) return null
        // 太少的彩色像素不足以代表整张图。
        if (weight[best] < pixels.size * 0.01) return null
        val total = weight[best]
        val r = (red[best] / total).roundToInt().coerceIn(0, 255)
        val g = (green[best] / total).roundToInt().coerceIn(0, 255)
        val b = (blue[best] / total).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun hue(r: Int, g: Int, b: Int, maxC: Int, minC: Int): Double {
        val delta = (maxC - minC).toDouble()
        if (delta == 0.0) return 0.0
        val h = when (maxC) {
            r -> ((g - b) / delta) % 6.0
            g -> (b - r) / delta + 2.0
            else -> (r - g) / delta + 4.0
        } * 60.0
        return if (h < 0) h + 360.0 else h
    }
}
