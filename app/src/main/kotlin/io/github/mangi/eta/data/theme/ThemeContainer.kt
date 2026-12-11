/*
 * 主题包容器读取。
 *
 * FinaSU `.fpt` 的格式（16 字节 IV + AES/CBC/PKCS5 加密的平铺 ZIP，密钥为固定字符串的 SHA-256）
 * 改编自 LyraVoid/FinaSU（https://github.com/LyraVoid/FinaSU，GPL-3.0）及其在 MapleSU 中的移植；
 * SukiSU `.sukisu` 的格式（`SKTH` + 12 字节 IV + AES/GCM 加密的 ZIP，公开的格式密钥与大小上限）
 * 改编自 SukiSU-Nova/SukiSU-Nova（https://github.com/SukiSU-Nova/SukiSU-Nova，GPL-3.0）。
 * 两处密钥都是公开的文件格式常量，不是任何服务的凭据。
 */
package io.github.mangi.eta.data.theme

import android.annotation.SuppressLint
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 解出的主题包：格式、theme.json 原文与平铺资源（文件名 → 解出位置）。 */
internal class ExtractedThemePackage(
    val format: ThemePackageFormat,
    val config: String,
    val files: Map<String, File>,
)

/** 单个容器格式的大小上限。 */
internal data class ThemeContainerLimits(
    val maxContainer: Long,
    val maxConfig: Long,
    val maxEntry: Long,
    val maxTotal: Long,
    val maxEntries: Int = 256,
)

internal object ThemeContainer {
    const val SUKISU_MAGIC = "SKTH"
    const val CONFIG_ENTRY = "theme.json"

    val FINASU_LIMITS = ThemeContainerLimits(
        maxContainer = 1024L * 1024 * 1024 + 32L * 1024 * 1024,
        maxConfig = 1024L * 1024,
        maxEntry = 1024L * 1024 * 1024,
        maxTotal = 1024L * 1024 * 1024,
    )

    /**
     * SukiSU 商店的包最大 128 MiB。图片条目在 SukiSU 里限 64 MiB，但格式 6 的动态壁纸（MP4）
     * 可以接近整包大小（商店里有 74 MB 的视频条目），单条目上限按整包算；解压总量仍限 256 MiB。
     */
    val SUKISU_LIMITS = ThemeContainerLimits(
        maxContainer = 128L * 1024 * 1024,
        maxConfig = 64L * 1024,
        maxEntry = 128L * 1024 * 1024,
        maxTotal = 256L * 1024 * 1024,
    )

    /** 下载阶段允许的最大包体积（按目录格式）。 */
    fun maxPackageBytes(dialect: ThemeCatalogDialect): Long = when (dialect) {
        ThemeCatalogDialect.FINASU -> FINASU_LIMITS.maxContainer
        ThemeCatalogDialect.SUKISU -> SUKISU_LIMITS.maxContainer
    }

    val maxAnyPackageBytes: Long get() = FINASU_LIMITS.maxContainer

    /** FinaSU 公开的格式密钥：SHA-256("FolkPatchThemeSecretKey2025")。 */
    internal val finasuKey: SecretKeySpec
        get() = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest("FolkPatchThemeSecretKey2025".toByteArray(Charsets.UTF_8)),
            "AES",
        )

    /** SukiSU Nova ThemePackageCrypto 公开的格式密钥。 */
    internal val sukisuKey: SecretKeySpec
        get() = SecretKeySpec(
            byteArrayOf(
                0x41, 0xdc.toByte(), 0x17, 0x4e, 0x50, 0x96.toByte(), 0xb4.toByte(), 0xee.toByte(),
                0x93.toByte(), 0x31, 0x1c, 0xc8.toByte(), 0x92.toByte(), 0xb1.toByte(), 0x32, 0xe2.toByte(),
                0x19, 0x61, 0x01, 0x2b, 0x14, 0xcf.toByte(), 0x21, 0x79,
                0x54, 0x0f, 0x20, 0x3c, 0xa7.toByte(), 0x2a, 0xb9.toByte(), 0xc1.toByte(),
            ),
            "AES",
        )

    /** 按开头字节判断格式：`SKTH` 为 SukiSU，其余按 FinaSU 解。 */
    fun sniff(header: ByteArray): ThemePackageFormat =
        if (header.size >= 4 && String(header, 0, 4, Charsets.ISO_8859_1) == SUKISU_MAGIC) {
            ThemePackageFormat.SUKISU
        } else {
            ThemePackageFormat.FINASU
        }

    fun extract(file: File, directory: File, isActive: () -> Boolean = { true }): ExtractedThemePackage =
        file.inputStream().use { extract(it, directory, isActive) }

    /**
     * 流式解密并解压到 [directory]（平铺），全程有大小上限，整个包不会进入内存。
     * 解压结束后读完剩余密文，让 CBC 填充或 GCM 认证标签在返回前得到校验；
     * 校验失败时抛出异常，调用方丢弃整个暂存目录。
     */
    fun extract(input: InputStream, directory: File, isActive: () -> Boolean = { true }): ExtractedThemePackage = try {
        extractUnchecked(input, directory, isActive)
    } catch (error: Throwable) {
        // ZIP 校验（CRC）可能先于认证标签发现篡改；统一归为主题包错误或存储错误。
        throw error.toPackageFailure()
    }

    private fun extractUnchecked(input: InputStream, directory: File, isActive: () -> Boolean): ExtractedThemePackage {
        val source = PushbackInputStream(input, 4)
        val header = readFully(source, 4)
            ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Incomplete theme container")
        val format = sniff(header)
        return when (format) {
            ThemePackageFormat.FINASU -> {
                source.unread(header)
                val limits = FINASU_LIMITS
                val bounded = BoundedInputStream(source, limits.maxContainer)
                val iv = readFully(bounded, 16)
                    ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Incomplete FPT header")
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(Cipher.DECRYPT_MODE, finasuKey, IvParameterSpec(iv))
                readZip(format, CipherStreamInput(bounded, cipher), directory, limits, isActive)
            }
            ThemePackageFormat.SUKISU -> {
                val limits = SUKISU_LIMITS
                val bounded = BoundedInputStream(source, limits.maxContainer - header.size)
                val iv = readFully(bounded, 12)
                    ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Incomplete SukiSU header")
                readZip(format, GcmDecryptingInputStream(bounded, sukisuKey, iv), directory, limits, isActive)
            }
        }
    }

    /** 条目名必须是平铺的普通文件名：不含路径分隔符、`..`、NUL 或控制字符。 */
    fun isSafeEntryName(name: String): Boolean =
        name.isNotBlank() &&
            name.length <= 255 &&
            name != "." &&
            name != ".." &&
            '/' !in name &&
            '\\' !in name &&
            name.none { it.code < 0x20 || it.code == 0x7F }

    internal fun readZip(
        format: ThemePackageFormat,
        input: InputStream,
        directory: File,
        limits: ThemeContainerLimits,
        isActive: () -> Boolean = { true },
    ): ExtractedThemePackage {
        ThemeFiles.ensureDirectory(directory)
        val entries = linkedMapOf<String, File>()
        var config: ByteArray? = null
        var total = 0L
        val zip = ZipInputStream(BufferedInputStream(input, 64 * 1024))
        var entry = zip.nextEntry
        while (entry != null) {
            if (!isActive()) throw kotlinx.coroutines.CancellationException("Theme extraction cancelled")
            val name = entry.name
            if (entry.isDirectory || !isSafeEntryName(name)) {
                throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Unsafe entry name: ${name.take(80)}")
            }
            if (name in entries || (name == CONFIG_ENTRY && config != null)) {
                throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Duplicate entry: $name")
            }
            if (entries.size >= limits.maxEntries) {
                throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "More than ${limits.maxEntries} entries")
            }
            if (name == CONFIG_ENTRY) {
                val bytes = copyToMemory(zip, minOf(limits.maxConfig, limits.maxTotal - total))
                total += bytes.size
                config = bytes
            } else {
                val target = File(directory, name)
                val budget = minOf(limits.maxEntry, limits.maxTotal - total)
                val written = FileOutputStream(target).use { copyBounded(zip, it, budget, isActive) }
                total += written
                if (written > 0) entries[name] = target else target.delete()
            }
            zip.closeEntry()
            entry = zip.nextEntry
        }
        // ZIP 读到中央目录就停；把剩余密文读完，让解密器校验最后的填充或认证标签。
        drain(input)
        val text = config ?: throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "theme.json is missing")
        return ExtractedThemePackage(format, String(text, Charsets.UTF_8).removePrefix("\uFEFF"), entries)
    }

    private fun copyToMemory(input: InputStream, limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        copyBounded(input, output, limit) { true }
        return output.toByteArray()
    }

    private fun copyBounded(input: InputStream, output: OutputStream, limit: Long, isActive: () -> Boolean): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Theme entry exceeds $limit bytes")
            output.write(buffer, 0, read)
            if (!isActive()) throw kotlinx.coroutines.CancellationException("Theme extraction cancelled")
        }
        return total
    }

    private fun drain(input: InputStream) {
        val sink = ByteArray(64 * 1024)
        while (input.read(sink) >= 0) {
            // 只为让解密器走到结尾。
        }
    }

    internal fun readFully(input: InputStream, size: Int): ByteArray? {
        val buffer = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buffer, offset, size - offset)
            if (read < 0) return null
            offset += read
        }
        return buffer
    }
}

/** 统计实际读入的密文字节（含为校验填充而读的尾部），超过上限即失败。 */
internal class BoundedInputStream(source: InputStream, private val limit: Long) : FilterInputStream(source) {
    private var consumed = 0L

    override fun read(): Int {
        val value = `in`.read()
        if (value >= 0) account(1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = `in`.read(buffer, offset, length)
        if (count > 0) account(count)
        return count
    }

    override fun skip(n: Long): Long {
        val skipped = `in`.skip(n)
        if (skipped > 0) account(skipped)
        return skipped
    }

    private fun account(count: Long) {
        consumed += count
        if (consumed > limit) throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Theme package exceeds $limit bytes")
    }

    private fun account(count: Int) = account(count.toLong())
}

/**
 * 顺序解密流（CBC）。到达结尾时调用 doFinal，填充错误在这里抛出；ZIP 读取方总会把它读完。
 * 调用方负责关闭底层流。
 */
internal class CipherStreamInput(source: InputStream, private val cipher: Cipher) : InputStream() {
    private val source = BufferedInputStream(source, 64 * 1024)
    private val encrypted = ByteArray(64 * 1024)
    private var plain = ByteArray(0)
    private var position = 0
    private var finished = false

    override fun read(): Int {
        if (fill() <= 0) return -1
        return plain[position++].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val available = fill()
        if (available <= 0) return -1
        val count = minOf(length, available)
        System.arraycopy(plain, position, buffer, offset, count)
        position += count
        return count
    }

    override fun available(): Int = plain.size - position

    private fun fill(): Int {
        while (plain.size - position <= 0 && !finished) {
            val read = source.read(encrypted)
            val chunk = if (read < 0) {
                finished = true
                cipher.doFinal()
            } else {
                cipher.update(encrypted, 0, read)
            }
            if (chunk != null && chunk.isNotEmpty()) {
                plain = chunk
                position = 0
            }
        }
        return plain.size - position
    }
}

/**
 * 流式 AES-GCM 解密（96 位 IV、128 位标签）。
 *
 * 平台的 GCM 实现在解密时会把全部密文缓存到 doFinal 才输出，一个 80 MB 的主题包就要占用两倍的堆。
 * 这里用 AES/CTR 产生密钥流、同时计算 GHASH，最后 16 字节作为标签在结尾比对。
 * 结尾之前输出的明文尚未认证，所以调用方只写入暂存目录，认证失败时整个丢弃。
 */
internal class GcmDecryptingInputStream(
    source: InputStream,
    key: SecretKeySpec,
    iv: ByteArray,
) : InputStream() {
    private val source = BufferedInputStream(source, 64 * 1024)
    private val ctr: Cipher
    private val ghash: GHash
    private val tagMask: ByteArray
    private val tail = ByteArray(TAG_SIZE)
    private var tailLength = 0
    private val encrypted = ByteArray(64 * 1024)
    private val work = ByteArray(64 * 1024 + TAG_SIZE)
    private var plain = ByteArray(0)
    private var plainLength = 0
    private var position = 0
    private var finished = false

    init {
        if (iv.size != 12) throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Unsupported GCM IV length")
        // 单块 AES 只用来算 GCM 的哈希子密钥 H = E(K, 0) 与标签掩码 E(K, J0)，不加密任何数据。
        @SuppressLint("GetInstance")
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, key)
        ghash = GHash(ecb.doFinal(ByteArray(16)))
        val j0 = iv + byteArrayOf(0, 0, 0, 1)
        tagMask = ecb.doFinal(j0)
        ctr = Cipher.getInstance("AES/CTR/NoPadding")
        ctr.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv + byteArrayOf(0, 0, 0, 2)))
    }

    override fun read(): Int {
        if (fill() <= 0) return -1
        return plain[position++].toInt() and 0xFF
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val available = fill()
        if (available <= 0) return -1
        val count = minOf(length, available)
        System.arraycopy(plain, position, buffer, offset, count)
        position += count
        return count
    }

    override fun available(): Int = plainLength - position

    private fun fill(): Int {
        while (plainLength - position <= 0 && !finished) {
            val read = source.read(encrypted)
            if (read < 0) {
                finished = true
                finish()
                return 0
            }
            if (read == 0) continue
            // 合并上次留下的尾部，始终保留最后 16 字节作为可能的标签。
            System.arraycopy(tail, 0, work, 0, tailLength)
            System.arraycopy(encrypted, 0, work, tailLength, read)
            val combined = tailLength + read
            val confirmed = combined - TAG_SIZE
            if (confirmed <= 0) {
                System.arraycopy(work, 0, tail, 0, combined)
                tailLength = combined
                continue
            }
            ghash.update(work, 0, confirmed)
            val output = ctr.update(work, 0, confirmed)
            System.arraycopy(work, confirmed, tail, 0, TAG_SIZE)
            tailLength = TAG_SIZE
            if (output != null && output.isNotEmpty()) {
                plain = output
                plainLength = output.size
                position = 0
            }
        }
        return plainLength - position
    }

    private fun finish() {
        if (tailLength != TAG_SIZE) {
            throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Truncated SukiSU package")
        }
        val rest = ctr.doFinal()
        val expected = ghash.digest()
        for (index in expected.indices) expected[index] = (expected[index].toInt() xor tagMask[index].toInt()).toByte()
        if (!MessageDigest.isEqual(expected, tail)) {
            throw ThemeStoreException(ThemeFailureReason.PACKAGE_INVALID, "Authentication tag mismatch")
        }
        if (rest != null && rest.isNotEmpty()) {
            plain = rest
            plainLength = rest.size
            position = 0
        }
    }

    private companion object {
        const val TAG_SIZE = 16
    }
}

/**
 * GCM 的 GHASH（无附加数据）。4 位查表乘法，算法与常见的通用实现一致：
 * 字段 [a] 存块的前 8 字节、[b] 存后 8 字节，按大端读取。
 */
internal class GHash(h: ByteArray) {
    private val tableA = LongArray(16)
    private val tableB = LongArray(16)
    private var a = 0L
    private var b = 0L
    private val block = ByteArray(16)
    private var blockLength = 0
    private var totalBytes = 0L

    init {
        require(h.size == 16)
        val ha = readLong(h, 0)
        val hb = readLong(h, 8)
        tableA[reverse(1)] = ha
        tableB[reverse(1)] = hb
        var i = 2
        while (i < 16) {
            val half = reverse(i / 2)
            val sourceA = tableA[half]
            val sourceB = tableB[half]
            val msbSet = (sourceB and 1L) == 1L
            var doubleA = sourceA ushr 1
            val doubleB = (sourceB ushr 1) or (sourceA shl 63)
            if (msbSet) doubleA = doubleA xor REDUCTION_TOP
            tableA[reverse(i)] = doubleA
            tableB[reverse(i)] = doubleB
            tableA[reverse(i + 1)] = doubleA xor ha
            tableB[reverse(i + 1)] = doubleB xor hb
            i += 2
        }
    }

    fun update(data: ByteArray, offset: Int, length: Int) {
        totalBytes += length
        var index = offset
        var remaining = length
        if (blockLength > 0) {
            val take = minOf(16 - blockLength, remaining)
            System.arraycopy(data, index, block, blockLength, take)
            blockLength += take
            index += take
            remaining -= take
            if (blockLength == 16) {
                absorb(block, 0)
                blockLength = 0
            }
        }
        while (remaining >= 16) {
            absorb(data, index)
            index += 16
            remaining -= 16
        }
        if (remaining > 0) {
            System.arraycopy(data, index, block, 0, remaining)
            blockLength = remaining
        }
    }

    /** 补零最后一块，加入长度块，返回 GHASH 值。 */
    fun digest(): ByteArray {
        if (blockLength > 0) {
            java.util.Arrays.fill(block, blockLength, 16, 0)
            absorb(block, 0)
            blockLength = 0
        }
        // 长度块：附加数据位数（0）‖ 密文位数。
        b = b xor (totalBytes * 8)
        multiply()
        val out = ByteArray(16)
        writeLong(out, 0, a)
        writeLong(out, 8, b)
        return out
    }

    private fun absorb(data: ByteArray, offset: Int) {
        a = a xor readLong(data, offset)
        b = b xor readLong(data, offset + 8)
        multiply()
    }

    private fun multiply() {
        var za = 0L
        var zb = 0L
        for (round in 0 until 2) {
            var word = if (round == 0) b else a
            var bit = 0
            while (bit < 64) {
                val msw = (zb and 0xF).toInt()
                zb = (zb ushr 4) or (za shl 60)
                za = (za ushr 4) xor (REDUCTION[msw].toLong() shl 48)
                val index = (word and 0xF).toInt()
                za = za xor tableA[index]
                zb = zb xor tableB[index]
                word = word ushr 4
                bit += 4
            }
        }
        a = za
        b = zb
    }

    private companion object {
        const val REDUCTION_TOP = -0x1f00000000000000L // 0xe100000000000000
        val REDUCTION = intArrayOf(
            0x0000, 0x1c20, 0x3840, 0x2460, 0x7080, 0x6ca0, 0x48c0, 0x54e0,
            0xe100, 0xfd20, 0xd940, 0xc560, 0x9180, 0x8da0, 0xa9c0, 0xb5e0,
        )

        fun reverse(value: Int): Int {
            var i = value
            i = ((i shl 2) and 0xc) or ((i shr 2) and 0x3)
            i = ((i shl 1) and 0xa) or ((i shr 1) and 0x5)
            return i
        }

        fun readLong(data: ByteArray, offset: Int): Long {
            var value = 0L
            for (i in 0 until 8) value = (value shl 8) or (data[offset + i].toLong() and 0xFF)
            return value
        }

        fun writeLong(out: ByteArray, offset: Int, value: Long) {
            for (i in 0 until 8) out[offset + i] = (value ushr (56 - 8 * i)).toByte()
        }
    }
}
