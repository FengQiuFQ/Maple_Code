package io.github.mangi.eta.data.t3

import java.io.ByteArrayOutputStream
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher

internal class T3RsaFixture {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
    val publicKey = "-----BEGIN PUBLIC KEY-----\n${Base64.getEncoder().encodeToString(pair.public.encoded)}\n-----END PUBLIC KEY-----"

    fun decryptRequest(hex: String): String {
        val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, pair.private) }
        val result = ByteArrayOutputStream()
        for (offset in bytes.indices step 128) result.write(cipher.doFinal(bytes, offset, 128))
        return result.toByteArray().toString(Charsets.UTF_8)
    }

    fun reply(json: String, prefix: Boolean = true, trailer: Boolean = true): String {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, pair.private) }
        val result = ByteArrayOutputStream()
        for (offset in bytes.indices step 117) result.write(cipher.doFinal(bytes, offset, minOf(117, bytes.size - offset)))
        return (if (prefix) "200\n" else "") + Base64.getEncoder().encodeToString(result.toByteArray()) + if (trailer) "0" else ""
    }
}
