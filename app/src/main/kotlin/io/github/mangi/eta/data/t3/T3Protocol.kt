package io.github.mangi.eta.data.t3

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import org.json.JSONObject
import org.json.JSONTokener

/** Matches the generated SDK: RSA/PKCS1 values as HEX, ordered MD5 signature, RSA/Base64 replies. */
internal class T3Protocol(publicKey: String, private val appKey: String) {
    private val key = KeyFactory.getInstance("RSA").generatePublic(
        X509EncodedKeySpec(
            Base64.getMimeDecoder().decode(
                publicKey.replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", ""),
            ),
        ),
    ) as RSAPublicKey
    private val blockSize = (key.modulus.bitLength() + 7) / 8

    fun encode(parameters: List<Pair<String, String>>, timestamp: Long): List<Pair<String, String>> {
        check(appKey.isNotBlank()) { "T3 configuration is missing" }
        val encoded = (parameters + ("t" to timestamp.toString())).map { (name, value) -> name to encrypt(value) }
        val signature = md5(encoded.joinToString("&") { (name, value) -> "$name=$value" } + "&$appKey")
        return encoded + ("s" to encrypt(signature))
    }

    fun decode(raw: String): JSONObject {
        // The service may prefix a status line and append its literal 0 trailer.
        val lines = raw.trim().lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        val candidates = buildList {
            add(lines.joinToString(""))
            if (lines.size > 1) add(lines.drop(1).joinToString(""))
        }
        for (candidate in candidates) {
            for (text in listOf(candidate, candidate.removeSuffix("0")).distinct()) {
                val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: continue
                if (bytes.isEmpty() || bytes.size % blockSize != 0) continue
                val json = runCatching {
                    val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                    cipher.init(Cipher.DECRYPT_MODE, key)
                    val decoded = ByteArrayOutputStream()
                    for (offset in bytes.indices step blockSize) {
                        decoded.write(cipher.doFinal(bytes, offset, blockSize))
                    }
                    parseJson(decoded.toString(Charsets.UTF_8))
                }.getOrNull()
                if (json != null) return json
            }
        }
        throw IOException("Invalid T3 RSA response")
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val bytes = value.toByteArray(Charsets.UTF_8)
        val result = ByteArrayOutputStream()
        if (bytes.isEmpty()) result.write(cipher.doFinal(bytes))
        for (offset in bytes.indices step (blockSize - 11)) {
            result.write(cipher.doFinal(bytes, offset, minOf(blockSize - 11, bytes.size - offset)))
        }
        return result.toByteArray().toHex()
    }

    companion object {
        fun parseJson(text: String): JSONObject {
            val tokens = JSONTokener(text)
            val json = tokens.nextValue() as? JSONObject ?: throw IOException("Invalid T3 JSON response")
            if (tokens.nextClean() != '\u0000') throw IOException("Trailing T3 response data")
            return json
        }

        fun md5(text: String): String = MessageDigest.getInstance("MD5")
            .digest(text.toByteArray(Charsets.UTF_8)).toHex()
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }
