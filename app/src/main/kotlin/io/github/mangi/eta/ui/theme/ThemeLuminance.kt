package io.github.mangi.eta.ui.theme

import android.graphics.BitmapFactory
import io.github.mangi.eta.data.theme.ThemeImageEffects
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 壁纸亮度分布（sRGB 伽马空间，0..1，已计入主题的图像效果）：平均值与最暗 / 最亮 10% 分位。
 * 两端分位取整图与“标题带”中更极端的一个：页面大标题静止时压在图片顶部，
 * 整图分位看不出亮块或暗块集中在顶部的情况。
 * 按约 64 px 采样解码一次，结果按文件路径、安装版本和效果缓存，文件检查在 IO，界面切换不重复解码。
 */
internal object ThemeLuminance {
    private const val SAMPLE_EDGE = 64
    private const val TAIL = 0.1f

    /** 估算标题带用的竖屏比例（1080×2400）；图片按居中裁切铺满页面。 */
    private const val VIEW_ASPECT = 1080f / 2400f

    /** 标题带：裁切后最上面的 20%（顶栏、大标题和第一行内容）。 */
    private const val TOP_BAND = 0.2f

    private val cache = ThemeFileCache<ThemeImageEffects?, ThemeLumaStats>(maxSize = 64) { file, effects ->
        compute(file, ThemeWallpaperMath.effectMatrix(effects))
    }

    fun cached(file: File?, effects: ThemeImageEffects?, contentVersion: Long = 0L): ThemeLumaStats? =
        file?.let { cache.cached(it, effects?.takeUnless { it.isIdentity }, contentVersion) }

    /** 计算失败（文件损坏、无法解码）返回 null，调用方按“亮度未知”处理。 */
    suspend fun load(file: File, effects: ThemeImageEffects?, contentVersion: Long = 0L): ThemeLumaStats? =
        cache.load(file, effects?.takeUnless { it.isIdentity }, contentVersion)

    fun evict(directory: File) = cache.evict(directory)

    private fun compute(file: File, matrix: FloatArray?): ThemeLumaStats? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        while (longest / (sample * 2) >= SAMPLE_EDGE) sample *= 2
        val bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        try {
            val width = bitmap.width
            val height = bitmap.height
            if (width <= 0 || height <= 0) return null
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            val lumas = FloatArray(pixels.size)
            for (index in pixels.indices) {
                val pixel = pixels[index]
                lumas[index] = ThemeWallpaperMath.pixelLuma(
                    (pixel shr 16) and 0xFF,
                    (pixel shr 8) and 0xFF,
                    pixel and 0xFF,
                    matrix,
                )
            }
            return pageStatsOf(lumas, width, height)
        } finally {
            bitmap.recycle()
        }
    }

    /** 整图平均值；两端分位取整图与标题带中更极端的一个。[lumas] 按行排列。 */
    internal fun pageStatsOf(lumas: FloatArray, width: Int, height: Int): ThemeLumaStats {
        val whole = statsOf(lumas, lumas.average().toFloat())
        val band = statsOf(topBandLumas(lumas, width, height), whole.mean)
        return ThemeLumaStats(mean = whole.mean, low = min(whole.low, band.low), high = max(whole.high, band.high))
    }

    /** 按 [VIEW_ASPECT] 居中裁切后最上面 [TOP_BAND] 的像素。 */
    internal fun topBandLumas(lumas: FloatArray, width: Int, height: Int): FloatArray {
        require(width > 0 && height > 0 && lumas.size == width * height)
        val cropWidth: Int
        val cropHeight: Int
        if (width.toFloat() / height > VIEW_ASPECT) {
            cropHeight = height
            cropWidth = (height * VIEW_ASPECT).roundToInt().coerceIn(1, width)
        } else {
            cropWidth = width
            cropHeight = (width / VIEW_ASPECT).roundToInt().coerceIn(1, height)
        }
        val left = (width - cropWidth) / 2
        val top = (height - cropHeight) / 2
        val rows = (cropHeight * TOP_BAND).roundToInt().coerceIn(1, cropHeight)
        val band = FloatArray(cropWidth * rows)
        var index = 0
        for (y in top until top + rows) {
            for (x in left until left + cropWidth) {
                band[index++] = lumas[y * width + x]
            }
        }
        return band
    }

    /** 平均值与两端 [TAIL] 分位；样本不超过 64×64，直接排序。 */
    internal fun statsOf(lumas: FloatArray, mean: Float): ThemeLumaStats {
        val sorted = lumas.copyOf().also { it.sort() }
        val last = sorted.lastIndex
        val low = sorted[(last * TAIL).toInt().coerceIn(0, last)]
        val high = sorted[(last * (1f - TAIL)).toInt().coerceIn(0, last)]
        return ThemeLumaStats(mean = mean, low = low, high = high)
    }
}
