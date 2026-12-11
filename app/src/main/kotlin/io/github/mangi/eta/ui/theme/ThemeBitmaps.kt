package io.github.mangi.eta.ui.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 内存命中不访问文件；版本检查与解码都在 IO，同一资源的在途读取由各调用者共享。 */
internal class ThemeFileCache<K, V : Any>(
    maxSize: Int,
    private val weigh: (V) -> Int = { 1 },
    private val decode: (File, K) -> V?,
) {
    private data class Key<K>(val path: String, val variant: K, val contentVersion: Long)
    private data class FileVersion(val exists: Boolean, val modified: Long, val length: Long)
    private data class Entry<V>(val version: FileVersion, val value: V?)

    private val lock = Any()
    private val cache = object : LruCache<Key<K>, Entry<V>>(maxSize) {
        override fun sizeOf(key: Key<K>, value: Entry<V>): Int = value.value?.let(weigh)?.coerceAtLeast(1) ?: 1
    }
    private val loading = mutableMapOf<Key<K>, CompletableDeferred<V?>>()

    fun cached(file: File, variant: K, contentVersion: Long = 0L): V? = synchronized(lock) {
        cache.get(Key(file.absolutePath, variant, contentVersion))?.value
    }

    suspend fun load(file: File, variant: K, contentVersion: Long = 0L): V? = withContext(Dispatchers.IO) {
        val key = Key(file.absolutePath, variant, contentVersion)
        val (pending, ownsLoad) = synchronized(lock) {
            loading[key]?.let { it to false } ?: (CompletableDeferred<V?>().also { loading[key] = it } to true)
        }
        if (!ownsLoad) return@withContext pending.await()
        try {
            val version = fileVersion(file)
            val hit = synchronized(lock) {
                cache.get(key)?.let { entry ->
                    if (entry.version == version) entry else {
                        cache.remove(key)
                        null
                    }
                }
            }
            val decoded = if (hit != null) hit.value else decode(file, variant)
            val unchanged = hit != null || fileVersion(file) == version
            val result = synchronized(lock) {
                // 删除或覆盖期间仍在解码的旧请求，不再回填缓存。
                if (loading[key] !== pending || !unchanged) null else {
                    if (hit == null) cache.put(key, Entry(version, decoded))
                    decoded
                }
            }
            pending.complete(result)
            result
        } catch (cancelled: CancellationException) {
            pending.completeExceptionally(cancelled)
            throw cancelled
        } catch (_: Throwable) {
            pending.complete(null)
            null
        } finally {
            synchronized(lock) { if (loading[key] === pending) loading.remove(key) }
        }
    }

    fun evict(directory: File) {
        val path = directory.absolutePath.removeSuffix(File.separator)
        val prefix = path + File.separator
        synchronized(lock) {
            fun Key<K>.isInside() = this.path == path || this.path.startsWith(prefix)
            cache.snapshot().keys.filter { it.isInside() }.forEach(cache::remove)
            loading.keys.filter { it.isInside() }.forEach(loading::remove)
        }
    }

    private fun fileVersion(file: File) = FileVersion(file.isFile, file.lastModified(), file.length())
}

/**
 * 主题图片的解码与内存缓存：壁纸、分页壁纸、商店预览共用。按目标边长采样解码，
 * 同一文件同一尺寸只解码一次；缓存按字节计量，超出时淘汰最久未用的位图。
 * GIF / 动图 WebP 取首帧。
 */
internal object ThemeBitmaps {
    private const val CACHE_BYTES = 48 * 1024 * 1024

    private val cache = ThemeFileCache<Int, ImageBitmap>(
        maxSize = CACHE_BYTES,
        weigh = { it.width * it.height * 4 },
        decode = ::decode,
    )

    fun cached(file: File, maxDimension: Int, contentVersion: Long = 0L): ImageBitmap? =
        cache.cached(file, maxDimension, contentVersion)

    /** 解码 [file]，长边不超过 [maxDimension] 像素（向下取 2 的幂次采样后再缩放）。失败返回 null。 */
    suspend fun load(file: File, maxDimension: Int, contentVersion: Long = 0L): ImageBitmap? =
        cache.load(file, maxDimension, contentVersion)

    fun evict(directory: File) = cache.evict(directory)

    private fun decode(file: File, maxDimension: Int): ImageBitmap? {
        if (!file.isFile) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        var sample = 1
        while (longest / (sample * 2) >= maxDimension) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        val decodedLongest = maxOf(decoded.width, decoded.height)
        val bitmap = if (decodedLongest > maxDimension) {
            val scale = maxDimension.toFloat() / decodedLongest
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true,
            ).also { if (it !== decoded) decoded.recycle() }
        } else {
            decoded
        }
        bitmap.prepareToDraw()
        return bitmap.asImageBitmap()
    }
}

/** 组合里异步加载 [file]；加载完成前返回缓存或 null。 */
@Composable
internal fun rememberThemeBitmap(file: File?, maxDimension: Int, contentVersion: Long = 0L): ImageBitmap? {
    val initial = file?.let { ThemeBitmaps.cached(it, maxDimension, contentVersion) }
    val bitmap by produceState(initial, file?.absolutePath, maxDimension, contentVersion) {
        value = file?.let { ThemeBitmaps.load(it, maxDimension, contentVersion) }
    }
    return bitmap
}
