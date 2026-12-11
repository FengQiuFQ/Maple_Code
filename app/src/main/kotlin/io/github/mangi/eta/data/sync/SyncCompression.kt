package io.github.mangi.eta.data.sync

import io.github.mangi.eta.R
import io.github.mangi.eta.core.AppStrings
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/** 压缩发生在加密前；旧版 JSON 明文仍可读取，压缩块在同一认证密文内携带格式标记。 */
internal object SyncCompression {
    const val MAX_PLAIN_BYTES = 16 * 1024 * 1024
    private val header = byteArrayOf(0x4d, 0x53, 0x59, 0x4e, 0x43, 0x02)

    fun encode(plain: ByteArray): ByteArray {
        require(plain.size <= MAX_PLAIN_BYTES) { sizeLimitMessage() }
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            deflater.setInput(plain)
            deflater.finish()
            val result = ByteArrayOutputStream(minOf(plain.size, 64 * 1024))
            result.write(header)
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                result.write(buffer, 0, deflater.deflate(buffer))
                // 已经不比原文小，后续压缩也不会再缩回；直接保留旧格式，避免额外内存。
                if (result.size() >= plain.size) return plain
            }
            return result.toByteArray()
        } finally {
            deflater.end()
        }
    }

    fun decode(plain: ByteArray): ByteArray {
        require(plain.size <= MAX_PLAIN_BYTES) { sizeLimitMessage() }
        if (plain.size < header.size || !header.indices.all { plain[it] == header[it] }) return plain
        val inflater = Inflater()
        try {
            inflater.setInput(plain, header.size, plain.size - header.size)
            val result = ByteArrayOutputStream(minOf(plain.size * 2, 64 * 1024))
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                require(count > 0 || inflater.finished()) { invalidPayloadMessage() }
                require(count <= MAX_PLAIN_BYTES - result.size()) { sizeLimitMessage() }
                result.write(buffer, 0, count)
            }
            require(inflater.remaining == 0) { invalidPayloadMessage() }
            return result.toByteArray()
        } catch (failure: DataFormatException) {
            throw IllegalArgumentException(invalidPayloadMessage(), failure)
        } finally {
            inflater.end()
        }
    }

    private fun sizeLimitMessage() = AppStrings.get(
        R.string.data_sync_decoded_too_large, "同步条目解压后超过 16 MiB 上限",
    )

    private fun invalidPayloadMessage() = AppStrings.get(
        R.string.data_sync_payload_invalid, "同步数据不完整，请重新同步",
    )
}
