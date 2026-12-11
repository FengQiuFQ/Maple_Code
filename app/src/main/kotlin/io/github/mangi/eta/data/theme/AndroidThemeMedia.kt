package io.github.mangi.eta.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import java.io.File
import java.io.FileOutputStream

/** [ThemeMediaProbe] 的 Android 实现：BitmapFactory 读尺寸与缩略，MediaMetadataRetriever 取视频首帧。 */
internal object AndroidThemeMedia : ThemeMediaProbe {
    private const val MAX_POSTER_DIMENSION = 1920

    override fun isDecodableImage(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    override fun isDecodableVideo(file: File): Boolean = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
        }
    }.getOrDefault(false)

    override fun isDecodableAudio(file: File): Boolean = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
        }
    }.getOrDefault(false)

    override fun extractVideoFrame(video: File, target: File): Boolean = runCatching {
        MediaMetadataRetriever().use { retriever ->
            retriever.setDataSource(video.absolutePath)
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val longest = maxOf(width, height)
            val frame = (
                if (longest > MAX_POSTER_DIMENSION) {
                    val scale = MAX_POSTER_DIMENSION.toFloat() / longest
                    retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1),
                    )
                } else {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
                ) ?: return@use false
            try {
                writeJpeg(frame, target)
            } finally {
                frame.recycle()
            }
        }
    }.getOrDefault(false)

    override fun dominantColor(image: File): Int? = runCatching {
        val bitmap = decodeSampled(image, 64) ?: return@runCatching null
        try {
            val scaled = if (bitmap.width > 64 || bitmap.height > 64) {
                val scale = 64f / maxOf(bitmap.width, bitmap.height)
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            val pixels = IntArray(scaled.width * scaled.height)
            scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
            if (scaled !== bitmap) scaled.recycle()
            ThemeSeedColor.dominant(pixels)
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()

    override fun writeThumbnail(image: File, target: File, maxDimension: Int): Boolean = runCatching {
        val bitmap = decodeSampled(image, maxDimension) ?: return@runCatching false
        try {
            val longest = maxOf(bitmap.width, bitmap.height)
            val scaled = if (longest > maxDimension) {
                val scale = maxDimension.toFloat() / longest
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bitmap
            }
            try {
                writeJpeg(scaled, target)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }.getOrDefault(false)

    /** 按 2 的幂缩小解码，最长边不低于 [target]。 */
    private fun decodeSampled(file: File, target: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun writeJpeg(bitmap: Bitmap, target: File): Boolean {
        val temp = File(target.parentFile, "${target.name}.tmp")
        val written = FileOutputStream(temp).use { output ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, output).also { output.fd.sync() }
        }
        if (!written || !temp.renameTo(target)) {
            temp.delete()
            return false
        }
        return true
    }
}
