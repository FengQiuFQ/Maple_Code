package io.github.mangi.eta.data.sync

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

/** Argon2id 参数与校验块，序列化后作为服务端的 `key_check` 保存；不含口令与密钥。 */
@Serializable
data class SyncKeyCheck(
    val v: Int = 1,
    val kdf: String = "argon2id",
    val salt: String,
    val t: Int = SyncCrypto.DEFAULT_ITERATIONS,
    val m: Int = SyncCrypto.DEFAULT_MEMORY_KB,
    val p: Int = SyncCrypto.DEFAULT_PARALLELISM,
    /** 用派生密钥加密的固定明文；能解开就说明口令正确。 */
    val check: String,
)

class SyncPassphraseException : Exception("wrong sync passphrase")
class SyncKeyCheckException : Exception("invalid sync key check")

/**
 * 云同步的客户端加密：同步口令经 Argon2id 派生 256 位密钥，每个条目用 AES-256-GCM 加密，
 * 附加数据为 `kind/id`，密文挪到别的条目下会解密失败。服务端只接触密文与 [SyncKeyCheck]。
 */
object SyncCrypto {
    const val DEFAULT_ITERATIONS = 3
    const val DEFAULT_MEMORY_KB = 65_536
    const val DEFAULT_PARALLELISM = 1
    private const val KEY_BYTES = 32
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val CHECK_PLAINTEXT = "maple-sync-key-check-v1"
    private const val CHECK_AAD = "key_check"
    private const val MAX_KEY_CHECK_CHARS = 16 * 1024
    private val random = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    class SyncKey internal constructor(internal val bytes: ByteArray)

    fun deriveKey(passphrase: CharArray, salt: ByteArray, iterations: Int, memoryKb: Int, parallelism: Int): SyncKey {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(iterations)
            .withMemoryAsKB(memoryKb)
            .withParallelism(parallelism)
            .withSalt(salt)
            .build()
        val generator = Argon2BytesGenerator()
        generator.init(params)
        val out = ByteArray(KEY_BYTES)
        generator.generateBytes(passphrase, out)
        return SyncKey(out)
    }

    /** 首次开启：生成盐与校验块。返回派生好的密钥与要上传的 key_check 文本。 */
    fun createKeyCheck(
        passphrase: CharArray,
        iterations: Int = DEFAULT_ITERATIONS,
        memoryKb: Int = DEFAULT_MEMORY_KB,
        parallelism: Int = DEFAULT_PARALLELISM,
    ): Pair<SyncKey, String> {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        val key = deriveKey(passphrase, salt, iterations, memoryKb, parallelism)
        val check = SyncKeyCheck(
            salt = b64(salt),
            t = iterations,
            m = memoryKb,
            p = parallelism,
            check = encrypt(key, CHECK_PLAINTEXT.toByteArray(), CHECK_AAD),
        )
        // 服务端把 key_check 当作不透明字节保存，外层同样遵循标准带 padding Base64 合同。
        return key to b64(json.encodeToString(SyncKeyCheck.serializer(), check).toByteArray(Charsets.UTF_8))
    }

    /** 新设备：用服务端的 key_check 验证口令；口令不对时抛出 [SyncPassphraseException]。 */
    fun unlock(passphrase: CharArray, keyCheck: String): SyncKey {
        val (check, salt) = try {
            require(keyCheck.length <= MAX_KEY_CHECK_CHARS)
            // 兼容早期直接保存 JSON 的校验块；新写入只使用标准 Base64。
            val encoded = keyCheck.trim()
            val document = if (encoded.startsWith("{")) encoded else unb64(encoded).decodeToString()
            val parsed = json.decodeFromString(SyncKeyCheck.serializer(), document)
            require(parsed.kdf == "argon2id" && parsed.v == 1)
            require(parsed.t in 1..10 && parsed.p in 1..4 && parsed.m in (8 * parsed.p)..262_144)
            val decodedSalt = unb64(parsed.salt)
            require(decodedSalt.size in SALT_BYTES..64)
            require(unb64(parsed.check).size >= IV_BYTES + TAG_BITS / 8)
            parsed to decodedSalt
        } catch (_: Exception) {
            throw SyncKeyCheckException()
        }
        val key = deriveKey(passphrase, salt, check.t, check.m, check.p)
        val plain = try {
            decrypt(key, check.check, CHECK_AAD)
        } catch (_: AEADBadTagException) {
            throw SyncPassphraseException()
        }
        if (String(plain) != CHECK_PLAINTEXT) throw SyncPassphraseException()
        return key
    }

    /** 输出 base64(IV ‖ 密文 ‖ 标签)。 */
    fun encrypt(key: SyncKey, plaintext: ByteArray, aad: String): String {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.bytes, "AES"), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad.toByteArray())
        return b64(iv + cipher.doFinal(plaintext))
    }

    fun decrypt(key: SyncKey, blob: String, aad: String): ByteArray {
        val raw = unb64(blob)
        require(raw.size > IV_BYTES) { "blob too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key.bytes, "AES"),
            GCMParameterSpec(TAG_BITS, raw, 0, IV_BYTES),
        )
        cipher.updateAAD(aad.toByteArray())
        return cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES)
    }

    fun itemAad(kind: String, id: String): String = "$kind/$id"

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    private fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
