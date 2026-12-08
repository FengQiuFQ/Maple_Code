package io.github.mangi.eta.data.account

import java.security.KeyFactory
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * 服务端开启密码加密登录时的口令封装（password-v2）。
 *
 * 每次登录生成一次性 AES-256 密钥加密口令（GCM，附加数据绑定公钥 ID），再用服务端 RSA 公钥
 * （OAEP / SHA-256，标签 "password-v2"）包裹这把 AES 密钥。结果为
 * `v2.<包裹后的密钥>.<IV>.<密文>`，各段为标准 Base64。口令明文不落盘也不出现在请求里。
 */
internal object MaplePasswordSeal {
    private const val VERSION = "v2"
    private const val LABEL = "password-v2"
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val AES_KEY_BITS = 256

    fun seal(password: String, key: MapleLoginKey, random: SecureRandom = SecureRandom()): String {
        val publicKey = parsePublicKey(key.publicKeyPem)
        val sessionKey = KeyGenerator.getInstance("AES").run {
            init(AES_KEY_BITS, random)
            generateKey()
        }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val plaintext = password.toByteArray(Charsets.UTF_8)
        val ciphertext = try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, sessionKey, GCMParameterSpec(TAG_BITS, iv))
                updateAAD("$LABEL:${key.keyId}".toByteArray(Charsets.UTF_8))
                doFinal(plaintext)
            }
        } finally {
            plaintext.fill(0)
        }
        val wrappedKey = Cipher.getInstance("RSA/ECB/OAEPPadding").run {
            init(
                Cipher.ENCRYPT_MODE,
                publicKey,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified(LABEL.toByteArray(Charsets.UTF_8))),
            )
            doFinal(sessionKey.encoded)
        }
        val encoder = Base64.getEncoder()
        return listOf(VERSION, encoder.encodeToString(wrappedKey), encoder.encodeToString(iv), encoder.encodeToString(ciphertext))
            .joinToString(".")
    }

    private fun parsePublicKey(pem: String): PublicKey {
        val body = pem
            .replace("-----BEGIN PUBLIC KEY-----", "")
            .replace("-----END PUBLIC KEY-----", "")
            .filterNot(Char::isWhitespace)
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(body)))
    }
}
