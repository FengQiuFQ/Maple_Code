package io.github.mangi.eta.data.theme

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/** 主题数据层共用的 JSON 配置：读宽松、写完整。 */
internal val ThemeJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
}

/*
 * 主题包 theme.json 来自第三方导出器，同一字段可能是布尔、数字或字符串。
 * 以下读取函数只接受能明确解释的值，其余一律当作“未指定”。
 */

internal fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

internal fun JsonObject.string(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    return value.contentOrNull
}

internal fun JsonObject.bool(key: String): Boolean? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    value.booleanOrNull?.let { return it }
    return when (value.content.trim().lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
}

internal fun JsonObject.number(key: String): Double? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    val parsed = value.doubleOrNull ?: value.content.trim().toDoubleOrNull() ?: return null
    return parsed.takeIf { it.isFinite() }
}

internal fun JsonObject.long(key: String): Long? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    return value.longOrNull ?: value.content.trim().toLongOrNull()
        ?: value.doubleOrNull?.takeIf { it.isFinite() && it == Math.floor(it) }?.toLong()
}

/** 颜色整数：JSON 里既有有符号 ARGB（-15575407），也有无符号写法（4282400832）。 */
internal fun JsonObject.colorInt(key: String): Int? = long(key)?.toInt()

/** 数字或字符串形式的标识（FinaSU 的 id 是数字，SukiSU 是字符串）。 */
internal fun JsonObject.idString(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    val text = value.longOrNull?.toString() ?: value.content
    return text.trim().takeIf { it.isNotEmpty() }
}

internal fun JsonElement?.asObjectOrNull(): JsonObject? = this as? JsonObject

internal object ThemeHash {
    fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256Hex(text: String): String = sha256Hex(text.toByteArray(Charsets.UTF_8))

    /** 用作文件名与稳定标识的短摘要（64 位）。 */
    fun short(text: String): String = sha256Hex(text).take(16)

    fun ByteArray.toHex(): String {
        val chars = CharArray(size * 2)
        forEachIndexed { index, byte ->
            val value = byte.toInt() and 0xFF
            chars[index * 2] = HEX[value ushr 4]
            chars[index * 2 + 1] = HEX[value and 0x0F]
        }
        return String(chars)
    }

    private const val HEX = "0123456789abcdef"
}

/** 可靠写入：临时文件 + fsync + 重命名，读者不会看到半截文件。 */
internal object ThemeFiles {
    @Throws(IOException::class)
    fun writeAtomically(target: File, bytes: ByteArray) {
        val parent = target.parentFile ?: throw IOException("No parent for ${target.name}")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("Cannot create ${parent.name}")
        }
        val temp = File(parent, "${target.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(temp).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (!temp.renameTo(target)) {
                // 部分文件系统不允许覆盖式重命名。
                target.delete()
                if (!temp.renameTo(target)) throw IOException("Cannot replace ${target.name}")
            }
        } finally {
            temp.delete()
        }
    }

    fun writeTextAtomically(target: File, text: String) = writeAtomically(target, text.toByteArray(Charsets.UTF_8))

    fun readTextOrNull(file: File, limit: Long = 8L * 1024 * 1024): String? = runCatching {
        if (!file.isFile || file.length() > limit) null else file.readText(Charsets.UTF_8)
    }.getOrNull()

    fun ensureDirectory(directory: File): File {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw ThemeStoreException(ThemeFailureReason.STORAGE, "Cannot create directory ${directory.name}")
        }
        return directory
    }

    fun directorySize(directory: File): Long =
        directory.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** 先改名再递归删除，删除中途失败也不会留下半个“已安装”目录。 */
    fun deleteRecursively(directory: File, trashRoot: File) {
        if (!directory.exists()) return
        val trash = File(trashRoot, "${directory.name}.${System.nanoTime()}")
        trashRoot.mkdirs()
        val victim = if (directory.renameTo(trash)) trash else directory
        victim.deleteRecursively()
    }

    fun readLimited(input: InputStream, limit: Long): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw ThemeStoreException(ThemeFailureReason.TOO_LARGE, "Response exceeds $limit bytes")
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}
