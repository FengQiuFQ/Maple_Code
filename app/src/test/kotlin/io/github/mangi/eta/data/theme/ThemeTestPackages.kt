package io.github.mangi.eta.data.theme

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec

/** 测试里生成最小的加密主题包。 */
internal object ThemeTestPackages {
    /** 1×1 PNG 文件头（足够让字节嗅探识别为 png）。 */
    val PNG_BYTES: ByteArray = byteArrayOf(
        0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A,
        0, 0, 0, 0x0D, 'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte(),
    )

    /** MP4 `ftyp` 头。 */
    val MP4_BYTES: ByteArray = byteArrayOf(0, 0, 0, 0x18) + "ftypmp42".toByteArray() + ByteArray(16)

    fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    fun fpt(plainZip: ByteArray): ByteArray {
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, ThemeContainer.finasuKey, IvParameterSpec(iv))
        return iv + cipher.doFinal(plainZip)
    }

    fun sukisu(plainZip: ByteArray): ByteArray {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, ThemeContainer.sukisuKey, GCMParameterSpec(128, iv))
        return "SKTH".toByteArray(Charsets.ISO_8859_1) + iv + cipher.doFinal(plainZip)
    }

    fun write(directory: File, name: String, bytes: ByteArray): File = File(directory, name).also { it.writeBytes(bytes) }
}

/** 不依赖 Android 的媒体探测：按文件内容开头判断。 */
internal class FakeThemeMedia(
    private val dominant: Int? = 0xFF3366CC.toInt(),
) : ThemeMediaProbe {
    val posters = mutableListOf<String>()
    val thumbnails = mutableListOf<String>()

    override fun isDecodableImage(file: File): Boolean =
        ThemeMediaSniffer.extension(file) in setOf("png", "jpg", "webp", "gif")

    override fun isDecodableVideo(file: File): Boolean = ThemeMediaSniffer.extension(file) in setOf("mp4", "webm")

    override fun extractVideoFrame(video: File, target: File): Boolean {
        posters += video.name
        target.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
        return true
    }

    override fun dominantColor(image: File): Int? = dominant

    override fun writeThumbnail(image: File, target: File, maxDimension: Int): Boolean {
        thumbnails += image.name
        target.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
        return true
    }
}
